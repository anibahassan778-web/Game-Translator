package com.example.data.translation

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import android.util.LruCache
import com.example.data.local.TranslationMemoryDao
import com.example.data.local.TranslationMemoryEntity
import com.example.model.ConnectionStatus
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections

data class TranslationInput(
    val id: String,
    val sourceText: String
)

data class TranslationResultItem(
    val id: String,
    val sourceText: String,
    val arabicText: String,
    val fromCache: Boolean
)

data class BatchTranslationOutcome(
    val results: Map<String, TranslationResultItem>,
    val status: ConnectionStatus,
    val latencyMs: Long,
    val cacheHits: Int,
    val cloudCount: Int,
    val errorMessage: String? = null
)

class GameTranslationEngine(
    private val context: Context,
    private val dao: TranslationMemoryDao
) {
    companion object {
        private const val TAG = "GameTranslationEngine"
        private const val PRIMARY_TIMEOUT_MS = 14_000L
        private const val FALLBACK_TIMEOUT_MS = 22_000L
        private const val MAX_RETRIES = 2

        private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_PHRASES = listOf(
            "unavailable", "overloaded", "high demand",
            "resource exhausted", "resource_exhausted",
            "quota", "rate limit", "too many requests", "deadline exceeded"
        )
    }

    // L1 memory cache: composite key "$gamePackage|$normalizedKey" -> formatted Arabic text
    private val l1Cache = object : LruCache<String, String>(600) {}
    private val inFlightKeys = Collections.synchronizedSet(mutableSetOf<String>())
    private val preloadMutex = Mutex()
    private var preloadedPackage: String? = null

    private val batchResponseSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "translations" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "id" to Schema.string(description = "Original item id"),
                            "arabic" to Schema.string(description = "Natural Arabic translation")
                        )
                    ),
                    description = "Translated items matching input ids"
                )
            )
        )
    }

    private val systemPrompt by lazy {
        content {
            text(
                """
                You are an expert English-to-Arabic video game localizer.
                Translate English in-game UI labels, HUD notifications, menus, items, and RPG dialogue into natural, idiomatic Modern Standard Arabic (الفصحى السلسة المألوفة في الألعاب).

                Rules:
                1. Prioritize natural meaning and gaming tone over literal word-for-word translation.
                2. Preserve character names, proper nouns, fantasy/sci-fi brand names, and stat tokens (e.g. HP, MP, XP, Lv. 12, +50, % values, keybinds).
                3. Keep UI button and HUD labels concise so they fit cleanly over the game screen.
                4. Keep Arabic script properly punctuated; keep mixed English proper nouns or numbers clean.
                5. Return strictly valid JSON matching the schema with the exact matching id for every item.
                """.trimIndent()
            )
        }
    }

    private fun buildModel(modelName: String, level: ThinkingLevel): GenerativeModel {
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = batchResponseSchema
                maxOutputTokens = 2048
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = systemPrompt
        )
    }

    // Fast latency-sensitive primary model with automatic fallback to flagship efficiency model
    private val primaryModel by lazy {
        buildModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }

    private val fallbackModel by lazy {
        buildModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }

    suspend fun preloadForGame(gamePackage: String) {
        preloadMutex.withLock {
            if (preloadedPackage == gamePackage) return
            withContext(Dispatchers.IO) {
                val entries = dao.getPreloadEntries(gamePackage)
                for (entry in entries) {
                    val formatted = ArabicTextFormatter.formatForRtlDisplay(entry.arabicText)
                    l1Cache.put(cacheKey(entry.gamePackage, entry.normalizedKey), formatted)
                    if (entry.gamePackage.isEmpty()) {
                        l1Cache.put(cacheKey(gamePackage, entry.normalizedKey), formatted)
                    }
                }
                preloadedPackage = gamePackage
            }
        }
    }

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    suspend fun translateBatch(
        inputs: List<TranslationInput>,
        gamePackage: String,
        gameName: String
    ): BatchTranslationOutcome = withContext(Dispatchers.IO) {
        if (inputs.isEmpty()) {
            return@withContext BatchTranslationOutcome(
                results = emptyMap(),
                status = ConnectionStatus.READY,
                latencyMs = 0L,
                cacheHits = 0,
                cloudCount = 0
            )
        }

        preloadForGame(gamePackage)

        val resolved = LinkedHashMap<String, TranslationResultItem>(inputs.size)
        val pendingCloud = mutableListOf<PendingTranslation>()
        var cacheHits = 0

        for (item in inputs) {
            val cleanSource = item.sourceText.trim().replace(Regex("\\s+"), " ")
            if (cleanSource.isEmpty()) continue
            val normalized = ArabicTextFormatter.normalizeSourceKey(cleanSource)
            val key = cacheKey(gamePackage, normalized)

            // L1 Check
            val l1Hit = l1Cache.get(key) ?: l1Cache.get(cacheKey("", normalized))
            if (l1Hit != null) {
                resolved[item.id] = TranslationResultItem(
                    id = item.id,
                    sourceText = cleanSource,
                    arabicText = l1Hit,
                    fromCache = true
                )
                cacheHits++
                continue
            }

            // L2 Check (Room Translation Memory)
            val dbHit = dao.findExact(normalized, gamePackage)
            if (dbHit != null) {
                val formatted = ArabicTextFormatter.formatForRtlDisplay(dbHit.arabicText)
                l1Cache.put(key, formatted)
                dao.incrementHit(dbHit.id)
                resolved[item.id] = TranslationResultItem(
                    id = item.id,
                    sourceText = cleanSource,
                    arabicText = formatted,
                    fromCache = true
                )
                cacheHits++
                continue
            }

            // Deduplicate identical phrases within the same batch or currently in flight
            if (pendingCloud.none { it.normalized == normalized } && !inFlightKeys.contains(key)) {
                pendingCloud.add(PendingTranslation(item.id, cleanSource, normalized, key))
            }
        }

        if (pendingCloud.isEmpty()) {
            return@withContext BatchTranslationOutcome(
                results = resolved,
                status = if (cacheHits > 0) ConnectionStatus.CACHED_HIT else ConnectionStatus.READY,
                latencyMs = 0L,
                cacheHits = cacheHits,
                cloudCount = 0
            )
        }

        if (!isNetworkAvailable()) {
            return@withContext BatchTranslationOutcome(
                results = resolved,
                status = ConnectionStatus.OFFLINE,
                latencyMs = 0L,
                cacheHits = cacheHits,
                cloudCount = 0,
                errorMessage = "No internet connection. Using cached game dictionary."
            )
        }

        pendingCloud.forEach { inFlightKeys.add(it.cacheKey) }
        val startMs = System.currentTimeMillis()
        try {
            val payloadJson = JSONObject().apply {
                if (gameName.isNotBlank()) put("game", gameName)
                put("items", JSONArray().apply {
                    pendingCloud.forEach { p ->
                        put(JSONObject().apply {
                            put("id", p.id)
                            put("text", p.sourceText)
                        })
                    }
                })
            }.toString()

            val prompt = "Translate the following game text items into Arabic:\n$payloadJson"
            val rawJson = executeWithRetryAndFailover(prompt)
            val parsed = JSONObject(rawJson)
            val translationsArr = parsed.optJSONArray("translations") ?: JSONArray()

            val translatedById = HashMap<String, String>(translationsArr.length())
            for (i in 0 until translationsArr.length()) {
                val obj = translationsArr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val arabic = obj.optString("arabic").trim()
                if (id.isNotBlank() && arabic.isNotBlank()) {
                    translatedById[id] = arabic
                }
            }

            val entitiesToSave = mutableListOf<TranslationMemoryEntity>()
            var cloudCount = 0

            for (pending in pendingCloud) {
                val rawArabic = translatedById[pending.id] ?: continue
                val formatted = ArabicTextFormatter.formatForRtlDisplay(rawArabic)
                if (formatted.isBlank()) continue

                l1Cache.put(pending.cacheKey, formatted)
                entitiesToSave.add(
                    TranslationMemoryEntity(
                        normalizedKey = pending.normalized,
                        sourceText = pending.sourceText,
                        arabicText = rawArabic,
                        gamePackage = gamePackage,
                        hitCount = 1,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                resolved[pending.id] = TranslationResultItem(
                    id = pending.id,
                    sourceText = pending.sourceText,
                    arabicText = formatted,
                    fromCache = false
                )
                cloudCount++
            }

            // Also fulfill any duplicate ids inside inputs that shared the same normalized text
            for (input in inputs) {
                if (resolved.containsKey(input.id)) continue
                val norm = ArabicTextFormatter.normalizeSourceKey(input.sourceText)
                val cached = l1Cache.get(cacheKey(gamePackage, norm))
                if (cached != null) {
                    resolved[input.id] = TranslationResultItem(
                        id = input.id,
                        sourceText = input.sourceText.trim(),
                        arabicText = cached,
                        fromCache = false
                    )
                }
            }

            if (entitiesToSave.isNotEmpty()) {
                dao.upsertAll(entitiesToSave)
            }

            return@withContext BatchTranslationOutcome(
                results = resolved,
                status = ConnectionStatus.READY,
                latencyMs = System.currentTimeMillis() - startMs,
                cacheHits = cacheHits,
                cloudCount = cloudCount
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Translation timed out after failover", e)
            return@withContext BatchTranslationOutcome(
                results = resolved,
                status = ConnectionStatus.ERROR,
                latencyMs = System.currentTimeMillis() - startMs,
                cacheHits = cacheHits,
                cloudCount = 0,
                errorMessage = "Translation timed out. Retrying on next screen update."
            )
        } catch (e: Exception) {
            Log.e(TAG, "Translation batch failed", e)
            return@withContext BatchTranslationOutcome(
                results = resolved,
                status = ConnectionStatus.ERROR,
                latencyMs = System.currentTimeMillis() - startMs,
                cacheHits = cacheHits,
                cloudCount = 0,
                errorMessage = e.localizedMessage ?: "Translation service error."
            )
        } finally {
            pendingCloud.forEach { inFlightKeys.remove(it.cacheKey) }
        }
    }

    private suspend fun executeWithRetryAndFailover(prompt: String): String {
        var lastError: Exception? = null
        for (attempt in 0 until MAX_RETRIES) {
            try {
                return runWithModelFailover { model ->
                    val buffer = StringBuilder()
                    model.generateContentStream(prompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            buffer.append(delta)
                        }
                    }
                    val result = buffer.toString()
                    if (result.isBlank()) throw IllegalStateException("Empty model response")
                    result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (!isTransientAiFailure(e) || attempt == MAX_RETRIES - 1) {
                    throw e
                }
                delay(450L * (attempt + 1))
            }
        }
        throw lastError ?: IllegalStateException("Translation failed")
    }

    private suspend fun <T> runWithModelFailover(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out; failing over to gemini-4-hydrogen", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model transient error; failing over to gemini-4-hydrogen", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) {
                return false
            }
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
                TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private fun cacheKey(gamePackage: String, normalizedKey: String): String =
        "$gamePackage|$normalizedKey"

    private data class PendingTranslation(
        val id: String,
        val sourceText: String,
        val normalized: String,
        val cacheKey: String
    )
}
