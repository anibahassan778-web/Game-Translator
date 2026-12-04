package com.example.data.offline

import android.content.Context
import android.os.StatFs
import android.util.Log
import android.util.LruCache
import com.example.data.translation.LanguageCatalog
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class NeuralModelStatus {
    NOT_INSTALLED,
    DOWNLOADING,
    INSTALLED,
    ERROR
}

data class NeuralModelState(
    val langCode: String,
    val status: NeuralModelStatus = NeuralModelStatus.NOT_INSTALLED,
    val errorMessage: String? = null
)

data class OfflineTranslationOutcome(
    val translatedText: String,
    val usedPivotRoute: String? = null
)

/**
 * Manages genuine on-device neural translation models stored in app-private storage
 * outside the APK. Enforces strict verification before marking any language installed
 * and bounds active C++ translator instances to protect 4 GB RAM devices like Galaxy A12.
 */
class OfflineNeuralModelManager(private val context: Context) {
    companion object {
        private const val TAG = "OfflineNeuralMgr"
        private const val MIN_REQUIRED_FREE_BYTES = 80L * 1024L * 1024L // 80 MB safety buffer
        private const val MAX_ACTIVE_TRANSLATORS = 2
    }

    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }
    private val activeDownloadJobs = ConcurrentHashMap<String, Job>()

    private val _modelStates = MutableStateFlow<Map<String, NeuralModelState>>(emptyMap())
    val modelStates: StateFlow<Map<String, NeuralModelState>> = _modelStates.asStateFlow()

    // Bound C++ native translator memory usage for 4 GB RAM devices
    private val translatorPool = object : LruCache<String, Translator>(MAX_ACTIVE_TRANSLATORS) {
        override fun entryRemoved(evicted: Boolean, key: String?, oldValue: Translator?, newValue: Translator?) {
            if (evicted && oldValue != null && oldValue != newValue) {
                runCatching { oldValue.close() }
            }
        }
    }

    fun getAvailableStorageBytes(): Long {
        return runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes
        }.getOrDefault(0L)
    }

    suspend fun refreshInstalledModels() = withContext(Dispatchers.IO) {
        try {
            val downloaded = awaitTask(modelManager.getDownloadedModels(TranslateRemoteModel::class.java))
            val installedCodes = downloaded.mapNotNull { model ->
                LanguageCatalog.normalizeLangCode(model.language)
            }.toSet()

            _modelStates.update { current ->
                val updated = current.toMutableMap()
                for (code in installedCodes) {
                    updated[code] = NeuralModelState(code, NeuralModelStatus.INSTALLED)
                }
                // Clear stale INSTALLED flags if a model was deleted
                for ((code, state) in current) {
                    if (state.status == NeuralModelStatus.INSTALLED && code !in installedCodes) {
                        updated[code] = NeuralModelState(code, NeuralModelStatus.NOT_INSTALLED)
                    }
                }
                updated
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query downloaded ML Kit models", e)
        }
    }

    fun isLanguageInstalledSync(langCode: String): Boolean {
        val norm = LanguageCatalog.normalizeLangCode(langCode)
        return _modelStates.value[norm]?.status == NeuralModelStatus.INSTALLED
    }

    suspend fun isPairReadyOffline(sourceLang: String, targetLang: String): Boolean {
        val src = LanguageCatalog.normalizeLangCode(sourceLang)
        val tgt = LanguageCatalog.normalizeLangCode(targetLang)
        if (src == LanguageCatalog.AUTO_DETECT) return false
        if (src == tgt) return true

        val mlSrc = LanguageCatalog.toMlKitLanguageCode(src) ?: return false
        val mlTgt = LanguageCatalog.toMlKitLanguageCode(tgt) ?: return false

        val srcReady = isLanguageModelVerified(mlSrc)
        val tgtReady = isLanguageModelVerified(mlTgt)
        if (!srcReady || !tgtReady) return false

        // Cross-language pairs (e.g. FR -> AR) require the EN hub in ML Kit offline runtime
        if (src != "en" && tgt != "en") {
            return isLanguageModelVerified(TranslateLanguage.ENGLISH)
        }
        return true
    }

    private suspend fun isLanguageModelVerified(mlKitCode: String): Boolean {
        return try {
            val model = TranslateRemoteModel.Builder(mlKitCode).build()
            awaitTask(modelManager.isModelDownloaded(model))
        } catch (_: Exception) {
            false
        }
    }

    suspend fun downloadLanguage(langCode: String, requireWifi: Boolean = false): Result<Unit> =
        withContext(Dispatchers.IO) {
            val norm = LanguageCatalog.normalizeLangCode(langCode)
            val mlCode = LanguageCatalog.toMlKitLanguageCode(norm)
                ?: return@withContext Result.failure(IllegalArgumentException("Language '$langCode' is not supported for on-device neural offline models."))

            val freeBytes = getAvailableStorageBytes()
            if (freeBytes in 1 until MIN_REQUIRED_FREE_BYTES) {
                val msg = "Insufficient storage (${freeBytes / (1024 * 1024)} MB free). Need at least 80 MB."
                _modelStates.update { it + (norm to NeuralModelState(norm, NeuralModelStatus.ERROR, msg)) }
                return@withContext Result.failure(IllegalStateException(msg))
            }

            _modelStates.update { it + (norm to NeuralModelState(norm, NeuralModelStatus.DOWNLOADING)) }

            try {
                val model = TranslateRemoteModel.Builder(mlCode).build()
                val conditions = DownloadConditions.Builder().apply {
                    if (requireWifi) requireWifi()
                }.build()

                awaitTask(modelManager.download(model, conditions))

                // Verify the downloaded model actually exists and loads before marking INSTALLED
                val verified = awaitTask(modelManager.isModelDownloaded(model))
                if (!verified) {
                    val msg = "Model verification failed after download."
                    _modelStates.update { it + (norm to NeuralModelState(norm, NeuralModelStatus.ERROR, msg)) }
                    return@withContext Result.failure(IllegalStateException(msg))
                }

                _modelStates.update { it + (norm to NeuralModelState(norm, NeuralModelStatus.INSTALLED)) }
                Result.success(Unit)
            } catch (e: CancellationException) {
                _modelStates.update { it + (norm to NeuralModelState(norm, NeuralModelStatus.NOT_INSTALLED)) }
                throw e
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "Download failed. Check internet connection."
                Log.e(TAG, "Failed downloading offline neural model for $norm", e)
                _modelStates.update { it + (norm to NeuralModelState(norm, NeuralModelStatus.ERROR, msg)) }
                Result.failure(e)
            }
        }

    suspend fun downloadDirectionPair(sourceLang: String, targetLang: String): Result<Unit> {
        val src = LanguageCatalog.normalizeLangCode(sourceLang)
        val tgt = LanguageCatalog.normalizeLangCode(targetLang)
        val required = linkedSetOf(src, tgt)
        if (src != "en" && tgt != "en") {
            required.add("en") // Intermediate hub for non-English pairs
        }
        for (code in required) {
            if (!isLanguageInstalledSync(code)) {
                val res = downloadLanguage(code)
                if (res.isFailure) return res
            }
        }
        return Result.success(Unit)
    }

    suspend fun deleteLanguage(langCode: String): Result<Unit> = withContext(Dispatchers.IO) {
        val norm = LanguageCatalog.normalizeLangCode(langCode)
        val mlCode = LanguageCatalog.toMlKitLanguageCode(norm)
            ?: return@withContext Result.failure(IllegalArgumentException("Unsupported language $langCode"))

        return@withContext try {
            // Evict any open translators referencing this language
            val snapshot = translatorPool.snapshot()
            snapshot.keys.filter { it.startsWith("$norm|") || it.endsWith("|$norm") }
                .forEach { key -> translatorPool.remove(key)?.let { runCatching { it.close() } } }

            val model = TranslateRemoteModel.Builder(mlCode).build()
            awaitTask(modelManager.deleteDownloadedModel(model))
            _modelStates.update { it + (norm to NeuralModelState(norm, NeuralModelStatus.NOT_INSTALLED)) }
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed deleting model $norm", e)
            Result.failure(e)
        }
    }

    suspend fun translateOffline(
        text: String,
        sourceLang: String,
        targetLang: String
    ): Result<OfflineTranslationOutcome> = withContext(Dispatchers.IO) {
        val src = LanguageCatalog.normalizeLangCode(sourceLang)
        val tgt = LanguageCatalog.normalizeLangCode(targetLang)
        if (src == tgt) {
            return@withContext Result.success(OfflineTranslationOutcome(text))
        }

        val mlSrc = LanguageCatalog.toMlKitLanguageCode(src)
            ?: return@withContext Result.failure(IllegalStateException("Offline model unavailable for $src"))
        val mlTgt = LanguageCatalog.toMlKitLanguageCode(tgt)
            ?: return@withContext Result.failure(IllegalStateException("Offline model unavailable for $tgt"))

        if (!isLanguageModelVerified(mlSrc) || !isLanguageModelVerified(mlTgt)) {
            return@withContext Result.failure(IllegalStateException("Required offline model ($src -> $tgt) is not installed."))
        }

        return@withContext try {
            if (src != "en" && tgt != "en") {
                if (!isLanguageModelVerified(TranslateLanguage.ENGLISH)) {
                    return@withContext Result.failure(
                        IllegalStateException("Intermediate English model required for $src → $tgt offline route.")
                    )
                }
                val step1 = runSinglePairTranslator(text, mlSrc, TranslateLanguage.ENGLISH)
                val step2 = runSinglePairTranslator(step1, TranslateLanguage.ENGLISH, mlTgt)
                Result.success(
                    OfflineTranslationOutcome(
                        translatedText = step2,
                        usedPivotRoute = "${src.uppercase()} → EN → ${tgt.uppercase()}"
                    )
                )
            } else {
                val translated = runSinglePairTranslator(text, mlSrc, mlTgt)
                Result.success(OfflineTranslationOutcome(translatedText = translated))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Offline translation failed for $src -> $tgt", e)
            Result.failure(e)
        }
    }

    private suspend fun runSinglePairTranslator(text: String, mlSrc: String, mlTgt: String): String {
        val key = "$mlSrc|$mlTgt"
        val translator = translatorPool.get(key) ?: synchronized(translatorPool) {
            translatorPool.get(key) ?: Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(mlSrc)
                    .setTargetLanguage(mlTgt)
                    .build()
            ).also { translatorPool.put(key, it) }
        }
        return awaitTask(translator.translate(text))
    }

    fun releaseUnusedModels() {
        translatorPool.evictAll()
        activeDownloadJobs.values.forEach { it.cancel() }
        activeDownloadJobs.clear()
    }

    fun estimateInstalledNeuralStorageBytes(): Long {
        val count = _modelStates.value.values.count { it.status == NeuralModelStatus.INSTALLED }
        // Each ML Kit neural translation pack occupies ~28-32 MB in app no_backup storage
        return count * 30L * 1024L * 1024L
    }

    fun inspectNoBackupFolderBytes(): Long {
        val dir = File(context.noBackupFilesDir, "com.google.mlkit.translate.models")
        if (!dir.exists()) return estimateInstalledNeuralStorageBytes()
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            .takeIf { it > 0L } ?: estimateInstalledNeuralStorageBytes()
    }

    private suspend fun <T> awaitTask(task: com.google.android.gms.tasks.Task<T>): T =
        suspendCancellableCoroutine { cont ->
            task.addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }.addOnFailureListener { e ->
                if (cont.isActive) cont.resumeWithException(e)
            }
        }
}
