package com.example.data.offline

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

enum class ArgosPackageStatus {
    AVAILABLE,
    DOWNLOADING,
    PAUSED,
    VERIFYING,
    INSTALLED,
    ERROR
}

data class ArgosPackageInfo(
    val id: String,
    val fromCode: String,
    val fromName: String,
    val toCode: String,
    val toName: String,
    val packageVersion: String,
    val downloadUrl: String,
    val status: ArgosPackageStatus = ArgosPackageStatus.AVAILABLE,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val installedSizeBytes: Long = 0L,
    val errorMessage: String? = null,
    val isManuallyImported: Boolean = false
)

/**
 * Manages real `.argosmodel` packages from the official Argos Open Tech package index
 * (`argospm-index`) or manual file imports. Implements resumable HTTP Range downloads
 * (pause, resume, cancel, retry), ZIP + metadata.json + model.bin verification,
 * app-private storage, and persistence across app restarts.
 */
class ArgosPackageManager(private val context: Context) {
    companion object {
        private const val TAG = "ArgosPackageManager"
        private const val INDEX_URL =
            "https://raw.githubusercontent.com/argosopentech/argospm-index/main/index.json"
        private const val BUFFER_SIZE = 16 * 1024
        private const val SAFETY_STORAGE_BUFFER = 40L * 1024L * 1024L
    }

    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stagingDir = File(context.filesDir, "argos_staging").apply { mkdirs() }
    private val installedDir = File(context.filesDir, "argos_installed").apply { mkdirs() }
    private val registryFile = File(installedDir, "registry.json")

    private val downloadJobs = ConcurrentHashMap<String, Job>()

    private val _packages = MutableStateFlow<List<ArgosPackageInfo>>(emptyList())
    val packages: StateFlow<List<ArgosPackageInfo>> = _packages.asStateFlow()

    private val _isRefreshingIndex = MutableStateFlow(false)
    val isRefreshingIndex: StateFlow<Boolean> = _isRefreshingIndex.asStateFlow()

    private val _indexError = MutableStateFlow<String?>(null)
    val indexError: StateFlow<String?> = _indexError.asStateFlow()

    init {
        loadInstalledRegistryFromDisk()
    }

    fun getAvailableStorageBytes(): Long {
        return runCatching {
            StatFs(context.filesDir.absolutePath).availableBytes
        }.getOrDefault(0L)
    }

    fun getTotalInstalledArgosBytes(): Long {
        return _packages.value
            .filter { it.status == ArgosPackageStatus.INSTALLED }
            .sumOf { it.installedSizeBytes }
    }

    private fun loadInstalledRegistryFromDisk() {
        val loaded = readRegistryEntries().mapNotNull { entry ->
            val pkgDir = File(installedDir, entry.id)
            if (verifyInstalledDirectory(pkgDir)) {
                entry.copy(
                    status = ArgosPackageStatus.INSTALLED,
                    installedSizeBytes = dirSize(pkgDir)
                )
            } else {
                null
            }
        }
        _packages.value = loaded
    }

    suspend fun refreshRemoteIndex() = withContext(Dispatchers.IO) {
        _isRefreshingIndex.value = true
        _indexError.value = null
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(INDEX_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 12000
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                _indexError.value = "Argos index returned HTTP $code"
                return@withContext
            }
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(raw)
            val remoteList = ArrayList<ArgosPackageInfo>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val fromCode = obj.optString("from_code").trim()
                val toCode = obj.optString("to_code").trim()
                val version = obj.optString("package_version").trim()
                val links = obj.optJSONArray("links") ?: continue
                val firstLink = (0 until links.length())
                    .mapNotNull { links.optString(it).takeIf { s -> s.startsWith("http") } }
                    .firstOrNull() ?: continue

                val id = sanitizeId("${fromCode}_${toCode}_$version")
                remoteList.add(
                    ArgosPackageInfo(
                        id = id,
                        fromCode = fromCode,
                        fromName = obj.optString("from_name").ifBlank { fromCode.uppercase() },
                        toCode = toCode,
                        toName = obj.optString("to_name").ifBlank { toCode.uppercase() },
                        packageVersion = version,
                        downloadUrl = firstLink
                    )
                )
            }

            // Merge with existing installed / downloading / paused states
            val existingById = _packages.value.associateBy { it.id }
            val merged = remoteList.map { remote ->
                val prev = existingById[remote.id]
                when {
                    prev != null && prev.status == ArgosPackageStatus.INSTALLED -> prev
                    prev != null && (prev.status == ArgosPackageStatus.DOWNLOADING ||
                        prev.status == ArgosPackageStatus.PAUSED ||
                        prev.status == ArgosPackageStatus.VERIFYING) -> prev
                    else -> {
                        val partFile = File(stagingDir, "${remote.id}.argosmodel.part")
                        if (partFile.exists() && partFile.length() > 0L) {
                            remote.copy(
                                status = ArgosPackageStatus.PAUSED,
                                bytesDownloaded = partFile.length()
                            )
                        } else {
                            remote
                        }
                    }
                }
            } + existingById.values.filter { existing ->
                existing.isManuallyImported && remoteList.none { it.id == existing.id }
            }

            _packages.value = merged.sortedWith(
                compareByDescending<ArgosPackageInfo> { it.status == ArgosPackageStatus.INSTALLED }
                    .thenBy { it.fromName }
                    .thenBy { it.toName }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed fetching Argos package index", e)
            _indexError.value = e.localizedMessage ?: "Failed to load Argos index."
        } finally {
            conn?.disconnect()
            _isRefreshingIndex.value = false
        }
    }

    fun startOrResumeDownload(pkgId: String) {
        if (downloadJobs[pkgId]?.isActive == true) return
        val pkg = _packages.value.firstOrNull { it.id == pkgId } ?: return
        if (pkg.downloadUrl.isBlank()) return

        val job = managerScope.launch {
            val partFile = File(stagingDir, "${pkg.id}.argosmodel.part")
            var existingBytes = if (partFile.exists()) partFile.length() else 0L
            var conn: HttpURLConnection? = null

            updatePackage(pkgId) {
                it.copy(
                    status = ArgosPackageStatus.DOWNLOADING,
                    bytesDownloaded = existingBytes,
                    errorMessage = null
                )
            }

            try {
                conn = (URL(pkg.downloadUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    instanceFollowRedirects = true
                    if (existingBytes > 0L) {
                        setRequestProperty("Range", "bytes=$existingBytes-")
                    }
                }

                val code = conn.responseCode
                val isPartial = code == HttpURLConnection.HTTP_PARTIAL
                if (!isPartial) {
                    // Server ignored Range or returned 200 OK; start from 0
                    if (code !in 200..299) {
                        throw IllegalStateException("Download failed with HTTP $code")
                    }
                    existingBytes = 0L
                }

                val contentLength = conn.contentLengthLong
                val totalExpected = when {
                    contentLength <= 0L -> pkg.totalBytes
                    isPartial -> existingBytes + contentLength
                    else -> contentLength
                }

                // Storage safety check
                val remainingNeeded = (totalExpected - existingBytes).coerceAtLeast(0L)
                val avail = getAvailableStorageBytes()
                if (totalExpected > 0L && avail < remainingNeeded + SAFETY_STORAGE_BUFFER) {
                    throw IllegalStateException(
                        "Insufficient device storage (${avail / (1024 * 1024)} MB free)."
                    )
                }

                updatePackage(pkgId) {
                    it.copy(totalBytes = totalExpected, bytesDownloaded = existingBytes)
                }

                val buffer = ByteArray(BUFFER_SIZE)
                var downloaded = existingBytes
                var lastEmitTime = 0L

                BufferedInputStream(conn.inputStream, BUFFER_SIZE).use { input ->
                    FileOutputStream(partFile, isPartial).use { fos ->
                        while (isActive) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            fos.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastEmitTime >= 150L) {
                                lastEmitTime = now
                                updatePackage(pkgId) {
                                    it.copy(bytesDownloaded = downloaded, totalBytes = totalExpected)
                                }
                            }
                        }
                    }
                }

                if (!isActive) {
                    // Paused or cancelled
                    return@launch
                }

                updatePackage(pkgId) {
                    it.copy(
                        status = ArgosPackageStatus.VERIFYING,
                        bytesDownloaded = downloaded,
                        totalBytes = totalExpected.coerceAtLeast(downloaded)
                    )
                }

                val installed = FileInputStream(partFile).use { fis ->
                    verifyAndInstallZipStream(fis, expectedPkg = pkg)
                }
                partFile.delete()

                updatePackage(pkgId) {
                    installed.copy(
                        id = pkgId,
                        downloadUrl = pkg.downloadUrl,
                        bytesDownloaded = downloaded,
                        totalBytes = totalExpected.coerceAtLeast(downloaded)
                    )
                }
                persistRegistry()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Argos download error for $pkgId", e)
                updatePackage(pkgId) {
                    it.copy(
                        status = ArgosPackageStatus.ERROR,
                        errorMessage = e.localizedMessage ?: "Download interrupted."
                    )
                }
            } finally {
                conn?.disconnect()
                downloadJobs.remove(pkgId)
            }
        }
        downloadJobs[pkgId] = job
    }

    fun pauseDownload(pkgId: String) {
        downloadJobs.remove(pkgId)?.cancel()
        val partBytes = File(stagingDir, "${pkgId}.argosmodel.part")
            .takeIf { it.exists() }?.length() ?: 0L
        updatePackage(pkgId) {
            it.copy(status = ArgosPackageStatus.PAUSED, bytesDownloaded = partBytes)
        }
    }

    fun cancelDownload(pkgId: String) {
        downloadJobs.remove(pkgId)?.cancel()
        File(stagingDir, "${pkgId}.argosmodel.part").delete()
        updatePackage(pkgId) {
            it.copy(
                status = ArgosPackageStatus.AVAILABLE,
                bytesDownloaded = 0L,
                errorMessage = null
            )
        }
    }

    suspend fun importArgosModelFromUri(uri: Uri): Result<ArgosPackageInfo> = withContext(Dispatchers.IO) {
        try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("Unable to open selected file."))
            val installed = stream.use { verifyAndInstallZipStream(it, expectedPkg = null) }
            _packages.update { list ->
                (list.filterNot { it.id == installed.id } + installed).sortedBy { it.fromName }
            }
            persistRegistry()
            Result.success(installed)
        } catch (e: Exception) {
            Log.e(TAG, "Failed importing .argosmodel file", e)
            Result.failure(e)
        }
    }

    suspend fun deleteInstalledPackage(pkgId: String): Result<Unit> = withContext(Dispatchers.IO) {
        downloadJobs.remove(pkgId)?.cancel()
        File(stagingDir, "${pkgId}.argosmodel.part").delete()
        val dir = File(installedDir, pkgId)
        val deleted = if (dir.exists()) dir.deleteRecursively() else true
        if (!deleted) {
            return@withContext Result.failure(IllegalStateException("Could not delete package files."))
        }
        _packages.update { list ->
            list.mapNotNull { pkg ->
                if (pkg.id != pkgId) pkg
                else if (pkg.isManuallyImported) null
                else pkg.copy(
                    status = ArgosPackageStatus.AVAILABLE,
                    bytesDownloaded = 0L,
                    installedSizeBytes = 0L,
                    errorMessage = null
                )
            }
        }
        persistRegistry()
        Result.success(Unit)
    }

    private fun verifyAndInstallZipStream(
        inputStream: InputStream,
        expectedPkg: ArgosPackageInfo?
    ): ArgosPackageInfo {
        val tempExtractDir = File(stagingDir, "extract_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val tempRootCanonical = tempExtractDir.canonicalPath + File.separator
            var metadataJsonText: String? = null
            var hasModelBin = false
            var hasTokenizer = false

            ZipInputStream(BufferedInputStream(inputStream, BUFFER_SIZE)).use { zis ->
                val buf = ByteArray(BUFFER_SIZE)
                var entry = zis.nextEntry
                while (entry != null) {
                    val outFile = File(tempExtractDir, entry.name)
                    if (!outFile.canonicalPath.startsWith(tempRootCanonical)) {
                        throw SecurityException("Invalid zip entry path: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        BufferedOutputStream(FileOutputStream(outFile), BUFFER_SIZE).use { out ->
                            var read: Int
                            while (zis.read(buf).also { read = it } != -1) {
                                out.write(buf, 0, read)
                            }
                        }
                        val lowerName = outFile.name.lowercase()
                        if (lowerName == "metadata.json") {
                            metadataJsonText = outFile.readText()
                        } else if (lowerName == "model.bin" && outFile.length() > 0L) {
                            hasModelBin = true
                        } else if ((lowerName.endsWith(".model") || lowerName.contains("vocabulary")) && outFile.length() > 0L) {
                            hasTokenizer = true
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            val metaRaw = metadataJsonText
                ?: throw IllegalArgumentException("Invalid .argosmodel archive: missing metadata.json")
            if (!hasModelBin || !hasTokenizer) {
                throw IllegalArgumentException("Corrupt .argosmodel archive: missing CTranslate2 model.bin or tokenizer")
            }

            val meta = JSONObject(metaRaw)
            val fromCode = meta.optString("from_code").trim().ifBlank { expectedPkg?.fromCode.orEmpty() }
            val toCode = meta.optString("to_code").trim().ifBlank { expectedPkg?.toCode.orEmpty() }
            if (fromCode.isBlank() || toCode.isBlank()) {
                throw IllegalArgumentException("Invalid metadata.json: missing from_code or to_code")
            }

            val fromName = meta.optString("from_name").ifBlank { expectedPkg?.fromName ?: fromCode.uppercase() }
            val toName = meta.optString("to_name").ifBlank { expectedPkg?.toName ?: toCode.uppercase() }
            val version = meta.optString("package_version").ifBlank { expectedPkg?.packageVersion ?: "1.0" }
            val pkgId = expectedPkg?.id ?: sanitizeId("${fromCode}_${toCode}_$version")

            val finalDir = File(installedDir, pkgId)
            if (finalDir.exists()) finalDir.deleteRecursively()
            if (!tempExtractDir.renameTo(finalDir)) {
                tempExtractDir.copyRecursively(finalDir, overwrite = true)
                tempExtractDir.deleteRecursively()
            }

            if (!verifyInstalledDirectory(finalDir)) {
                finalDir.deleteRecursively()
                throw IllegalStateException("Post-install verification failed for $pkgId")
            }

            return ArgosPackageInfo(
                id = pkgId,
                fromCode = fromCode,
                fromName = fromName,
                toCode = toCode,
                toName = toName,
                packageVersion = version,
                downloadUrl = expectedPkg?.downloadUrl.orEmpty(),
                status = ArgosPackageStatus.INSTALLED,
                installedSizeBytes = dirSize(finalDir),
                isManuallyImported = expectedPkg == null
            )
        } catch (e: Exception) {
            tempExtractDir.deleteRecursively()
            throw e
        }
    }

    private fun verifyInstalledDirectory(dir: File): Boolean {
        if (!dir.exists() || !dir.isDirectory) return false
        var foundMeta = false
        var foundModel = false
        dir.walkTopDown().forEach { f ->
            if (f.isFile && f.length() > 0L) {
                val n = f.name.lowercase()
                if (n == "metadata.json") foundMeta = true
                if (n == "model.bin") foundModel = true
            }
        }
        return foundMeta && foundModel
    }

    private fun readRegistryEntries(): List<ArgosPackageInfo> {
        if (!registryFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(registryFile.readText())
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                ArgosPackageInfo(
                    id = obj.optString("id"),
                    fromCode = obj.optString("fromCode"),
                    fromName = obj.optString("fromName"),
                    toCode = obj.optString("toCode"),
                    toName = obj.optString("toName"),
                    packageVersion = obj.optString("packageVersion"),
                    downloadUrl = obj.optString("downloadUrl"),
                    status = ArgosPackageStatus.INSTALLED,
                    installedSizeBytes = obj.optLong("installedSizeBytes"),
                    isManuallyImported = obj.optBoolean("isManuallyImported", false)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun persistRegistry() {
        val installed = _packages.value.filter { it.status == ArgosPackageStatus.INSTALLED }
        val arr = JSONArray()
        for (pkg in installed) {
            arr.put(JSONObject().apply {
                put("id", pkg.id)
                put("fromCode", pkg.fromCode)
                put("fromName", pkg.fromName)
                put("toCode", pkg.toCode)
                put("toName", pkg.toName)
                put("packageVersion", pkg.packageVersion)
                put("downloadUrl", pkg.downloadUrl)
                put("installedSizeBytes", pkg.installedSizeBytes)
                put("isManuallyImported", pkg.isManuallyImported)
            })
        }
        runCatching { registryFile.writeText(arr.toString()) }
    }

    private fun updatePackage(pkgId: String, transform: (ArgosPackageInfo) -> ArgosPackageInfo) {
        _packages.update { list ->
            list.map { if (it.id == pkgId) transform(it) else it }
        }
    }

    private fun sanitizeId(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9_.-]"), "_")

    private fun dirSize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
