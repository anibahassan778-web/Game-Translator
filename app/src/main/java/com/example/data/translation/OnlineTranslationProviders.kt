package com.example.data.translation

import android.util.Log
import com.example.model.CustomApiConfig
import com.example.model.TranslationProviderId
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

sealed interface ProviderBatchResult {
    data class Success(
        val translationsById: Map<String, String>,
        val detectedSourceLang: String? = null,
        val engineLabel: String
    ) : ProviderBatchResult

    data class Failure(
        val reason: String,
        val isQuotaOrRateLimit: Boolean = false,
        val isAuthOrAppCheckError: Boolean = false
    ) : ProviderBatchResult
}

interface OnlineTranslationProvider {
    val id: TranslationProviderId
    suspend fun translateBatch(
        items: List<TranslationInput>,
        sourceLang: String,
        targetLang: String,
        gameName: String,
        config: CustomApiConfig
    ): ProviderBatchResult
}

/**
 * Open-source LibreTranslate provider (also supports any compatible self-hosted Argos/LibreTranslate API).
 */
class LibreTranslateProvider(
    override val id: TranslationProviderId = TranslationProviderId.LIBRE_TRANSLATE,
    private val useCustomEndpoint: Boolean = false
) : OnlineTranslationProvider {

    companion object {
        private const val TAG = "LibreTranslateProvider"
        private const val CONNECT_TIMEOUT_MS = 6500
        private const val READ_TIMEOUT_MS = 9500
    }

    suspend fun fetchLanguages(baseUrl: String): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val root = normalizeBaseUrl(baseUrl)
        if (root.isBlank()) return@withContext emptyList()
        var conn: HttpURLConnection? = null
        try {
            val url = URL("$root/languages")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return@withContext emptyList()
            val body = readStream(conn)
            val arr = JSONArray(body)
            val list = ArrayList<Pair<String, String>>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val code = obj.optString("code").trim()
                val name = obj.optString("name").trim()
                if (code.isNotBlank()) list.add(code to name)
            }
            list
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch LibreTranslate languages from $root", e)
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    override suspend fun translateBatch(
        items: List<TranslationInput>,
        sourceLang: String,
        targetLang: String,
        gameName: String,
        config: CustomApiConfig
    ): ProviderBatchResult = withContext(Dispatchers.IO) {
        val rawBase = if (useCustomEndpoint) config.customEndpointUrl else config.libreTranslateUrl
        val apiKey = if (useCustomEndpoint) config.customApiKey else config.libreTranslateApiKey
        val baseUrl = normalizeBaseUrl(rawBase)

        if (baseUrl.isBlank()) {
            return@withContext ProviderBatchResult.Failure(
                if (useCustomEndpoint) "Custom API endpoint URL is not configured."
                else "LibreTranslate endpoint URL is empty."
            )
        }

        val translateUrl = if (baseUrl.endsWith("/translate")) baseUrl else "$baseUrl/translate"
        val resolvedSource = if (sourceLang == LanguageCatalog.AUTO_DETECT) "auto" else sourceLang

        val output = LinkedHashMap<String, String>(items.size)
        var detectedLang: String? = null

        // LibreTranslate supports batch array `q` on modern instances, or single string fallback
        val singleQueryResult = postTranslateJson(
            endpoint = translateUrl,
            texts = items.map { it.sourceText },
            source = resolvedSource,
            target = targetLang,
            apiKey = apiKey
        )

        when (singleQueryResult) {
            is LibreHttpOutcome.Success -> {
                val results = singleQueryResult.translatedTexts
                items.forEachIndexed { idx, input ->
                    val text = results.getOrNull(idx)?.trim().orEmpty()
                    if (text.isNotEmpty()) output[input.id] = text
                }
                detectedLang = singleQueryResult.detectedLang
                if (output.isEmpty()) {
                    return@withContext ProviderBatchResult.Failure("LibreTranslate returned empty text.")
                }
                return@withContext ProviderBatchResult.Success(
                    translationsById = output,
                    detectedSourceLang = detectedLang,
                    engineLabel = if (useCustomEndpoint) "Custom API" else "LibreTranslate"
                )
            }
            is LibreHttpOutcome.Error -> {
                return@withContext ProviderBatchResult.Failure(
                    reason = singleQueryResult.message,
                    isQuotaOrRateLimit = singleQueryResult.code == 429,
                    isAuthOrAppCheckError = singleQueryResult.code == 401 || singleQueryResult.code == 403
                )
            }
        }
    }

    private sealed interface LibreHttpOutcome {
        data class Success(val translatedTexts: List<String>, val detectedLang: String?) : LibreHttpOutcome
        data class Error(val code: Int, val message: String) : LibreHttpOutcome
    }

    private fun postTranslateJson(
        endpoint: String,
        texts: List<String>,
        source: String,
        target: String,
        apiKey: String
    ): LibreHttpOutcome {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }

            val payload = JSONObject().apply {
                if (texts.size == 1) {
                    put("q", texts.first())
                } else {
                    put("q", JSONArray(texts))
                }
                put("source", source)
                put("target", target)
                put("format", "text")
                if (apiKey.isNotBlank()) put("api_key", apiKey)
            }

            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = conn.responseCode
            val body = readStream(conn)
            if (code !in 200..299) {
                val errMsg = runCatching { JSONObject(body).optString("error") }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: "HTTP $code"
                return LibreHttpOutcome.Error(code, "LibreTranslate: $errMsg")
            }

            val json = JSONObject(body)
            val detected = json.optJSONObject("detectedLanguage")?.optString("language")?.takeIf { it.isNotBlank() }
            val translatedOpt = json.opt("translatedText")
            val list = when (translatedOpt) {
                is JSONArray -> (0 until translatedOpt.length()).map { translatedOpt.optString(it) }
                is String -> listOf(translatedOpt)
                else -> emptyList()
            }
            LibreHttpOutcome.Success(list, detected)
        } catch (e: Exception) {
            LibreHttpOutcome.Error(-1, "LibreTranslate connection failed: ${e.localizedMessage ?: "Network error"}")
        } finally {
            conn?.disconnect()
        }
    }

    private fun normalizeBaseUrl(raw: String): String =
        raw.trim().trimEnd('/')
}

/**
 * MyMemory API provider with automatic on-device source language detection when source="auto"
 * and honest daily quota error surfacing.
 */
class MyMemoryProvider : OnlineTranslationProvider {
    override val id = TranslationProviderId.MY_MEMORY

    companion object {
        private const val CONNECT_TIMEOUT_MS = 5500
        private const val READ_TIMEOUT_MS = 8000
    }

    override suspend fun translateBatch(
        items: List<TranslationInput>,
        sourceLang: String,
        targetLang: String,
        gameName: String,
        config: CustomApiConfig
    ): ProviderBatchResult = withContext(Dispatchers.IO) {
        val results = ConcurrentHashMap<String, String>(items.size)
        val resolvedDetected = AtomicReference<String?>(null)
        val firstFailure = AtomicReference<ProviderBatchResult.Failure?>(null)
        val semaphore = Semaphore(3)

        coroutineScope {
            items.map { item ->
                async {
                    if (firstFailure.get() != null) return@async
                    semaphore.withPermit {
                        if (firstFailure.get() != null) return@withPermit
                        val effectiveSource = if (sourceLang == LanguageCatalog.AUTO_DETECT) {
                            val detected = LanguageCatalog.detectLanguageOnDevice(item.sourceText) ?: "en"
                            resolvedDetected.compareAndSet(null, detected)
                            detected
                        } else {
                            sourceLang
                        }

                        if (effectiveSource == targetLang) {
                            results[item.id] = item.sourceText
                            return@withPermit
                        }

                        var conn: HttpURLConnection? = null
                        try {
                            val encodedQ = URLEncoder.encode(item.sourceText, "UTF-8")
                            val pair = URLEncoder.encode("$effectiveSource|$targetLang", "UTF-8")
                            val emailParam = config.myMemoryEmail.trim()
                                .takeIf { it.isNotBlank() }
                                ?.let { "&de=${URLEncoder.encode(it, "UTF-8")}" }
                                .orEmpty()
                            val url = URL("https://api.mymemory.translated.net/get?q=$encodedQ&langpair=$pair$emailParam")

                            conn = (url.openConnection() as HttpURLConnection).apply {
                                requestMethod = "GET"
                                connectTimeout = CONNECT_TIMEOUT_MS
                                readTimeout = READ_TIMEOUT_MS
                                setRequestProperty("Accept", "application/json")
                            }

                            val httpCode = conn.responseCode
                            val body = readStream(conn)
                            if (httpCode == 429) {
                                firstFailure.compareAndSet(
                                    null,
                                    ProviderBatchResult.Failure(
                                        reason = "MyMemory daily quota reached (HTTP 429).",
                                        isQuotaOrRateLimit = true
                                    )
                                )
                                return@withPermit
                            }
                            if (httpCode !in 200..299) {
                                firstFailure.compareAndSet(null, ProviderBatchResult.Failure("MyMemory HTTP $httpCode"))
                                return@withPermit
                            }

                            val json = JSONObject(body)
                            val status = json.optInt("responseStatus", 200)
                            val responseData = json.optJSONObject("responseData")
                            val translated = unescapeHtmlEntities(responseData?.optString("translatedText")?.trim().orEmpty())
                            val details = json.optString("responseDetails").trim()

                            if (status == 429 || translated.contains("MYMEMORY WARNING", ignoreCase = true)) {
                                firstFailure.compareAndSet(
                                    null,
                                    ProviderBatchResult.Failure(
                                        reason = details.ifBlank { "MyMemory free daily character quota exceeded." },
                                        isQuotaOrRateLimit = true
                                    )
                                )
                                return@withPermit
                            }
                            if (status !in 200..299 || translated.isBlank()) {
                                firstFailure.compareAndSet(
                                    null,
                                    ProviderBatchResult.Failure(details.ifBlank { "MyMemory returned status $status" })
                                )
                                return@withPermit
                            }
                            results[item.id] = translated
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            firstFailure.compareAndSet(
                                null,
                                ProviderBatchResult.Failure("MyMemory network error: ${e.localizedMessage ?: "Timeout"}")
                            )
                        } finally {
                            conn?.disconnect()
                        }
                    }
                }
            }.awaitAll()
        }

        if (results.isNotEmpty()) {
            ProviderBatchResult.Success(
                translationsById = LinkedHashMap(results),
                detectedSourceLang = resolvedDetected.get(),
                engineLabel = "MyMemory"
            )
        } else {
            firstFailure.get() ?: ProviderBatchResult.Failure("MyMemory produced no translations.")
        }
    }
}

/**
 * Optional Google Translate provider (supports official Cloud Translation API v2 key when configured,
 * or standard client=gtx web endpoint as an optional secondary provider — never primary dependency).
 */
class GoogleTranslateProvider : OnlineTranslationProvider {
    override val id = TranslationProviderId.GOOGLE_TRANSLATE

    companion object {
        private const val CONNECT_TIMEOUT_MS = 5500
        private const val READ_TIMEOUT_MS = 8000
    }

    override suspend fun translateBatch(
        items: List<TranslationInput>,
        sourceLang: String,
        targetLang: String,
        gameName: String,
        config: CustomApiConfig
    ): ProviderBatchResult = withContext(Dispatchers.IO) {
        val cloudKey = config.googleCloudApiKey.trim()
        if (cloudKey.isNotEmpty()) {
            return@withContext translateViaOfficialCloudV2(items, sourceLang, targetLang, cloudKey)
        }
        translateViaStandardWebEndpoint(items, sourceLang, targetLang)
    }

    private fun translateViaOfficialCloudV2(
        items: List<TranslationInput>,
        sourceLang: String,
        targetLang: String,
        apiKey: String
    ): ProviderBatchResult {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("https://translation.googleapis.com/language/translate/v2?key=${URLEncoder.encode(apiKey, "UTF-8")}")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            val payload = JSONObject().apply {
                put("q", JSONArray(items.map { it.sourceText }))
                put("target", targetLang)
                put("format", "text")
                if (sourceLang != LanguageCatalog.AUTO_DETECT) {
                    put("source", sourceLang)
                }
            }
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use {
                it.write(payload.toString())
                it.flush()
            }
            val code = conn.responseCode
            val body = readStream(conn)
            if (code !in 200..299) {
                return ProviderBatchResult.Failure(
                    reason = "Google Cloud Translate HTTP $code",
                    isQuotaOrRateLimit = code == 429,
                    isAuthOrAppCheckError = code == 401 || code == 403
                )
            }
            val translations = JSONObject(body)
                .optJSONObject("data")
                ?.optJSONArray("translations")
                ?: return ProviderBatchResult.Failure("Invalid Google Cloud Translate response")

            val out = LinkedHashMap<String, String>(items.size)
            var detected: String? = null
            items.forEachIndexed { idx, input ->
                val obj = translations.optJSONObject(idx) ?: return@forEachIndexed
                val text = unescapeHtmlEntities(obj.optString("translatedText").trim())
                if (text.isNotEmpty()) out[input.id] = text
                if (detected == null) {
                    detected = obj.optString("detectedSourceLanguage").takeIf { it.isNotBlank() }
                }
            }
            if (out.isEmpty()) ProviderBatchResult.Failure("Google Cloud Translate returned empty result")
            else ProviderBatchResult.Success(out, detected, "Google Cloud")
        } catch (e: Exception) {
            ProviderBatchResult.Failure("Google Cloud Translate error: ${e.localizedMessage ?: "Network error"}")
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun translateViaStandardWebEndpoint(
        items: List<TranslationInput>,
        sourceLang: String,
        targetLang: String
    ): ProviderBatchResult = coroutineScope {
        val out = ConcurrentHashMap<String, String>(items.size)
        val detected = AtomicReference<String?>(null)
        val firstFailure = AtomicReference<ProviderBatchResult.Failure?>(null)
        val sl = if (sourceLang == LanguageCatalog.AUTO_DETECT) "auto" else sourceLang
        val semaphore = Semaphore(3)

        items.map { item ->
            async {
                if (firstFailure.get() != null) return@async
                semaphore.withPermit {
                    if (firstFailure.get() != null) return@withPermit
                    var conn: HttpURLConnection? = null
                    try {
                        val q = URLEncoder.encode(item.sourceText, "UTF-8")
                        val url = URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=$targetLang&dt=t&q=$q")
                        conn = (url.openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = CONNECT_TIMEOUT_MS
                            readTimeout = READ_TIMEOUT_MS
                            setRequestProperty("User-Agent", "Mozilla/5.0 (Android)")
                        }
                        val code = conn.responseCode
                        val body = readStream(conn)
                        if (code == 429) {
                            firstFailure.compareAndSet(
                                null,
                                ProviderBatchResult.Failure("Google Translate rate limited (HTTP 429)", isQuotaOrRateLimit = true)
                            )
                            return@withPermit
                        }
                        if (code !in 200..299) {
                            firstFailure.compareAndSet(null, ProviderBatchResult.Failure("Google Translate HTTP $code"))
                            return@withPermit
                        }
                        val root = JSONArray(body)
                        val sentences = root.optJSONArray(0) ?: return@withPermit
                        val sb = StringBuilder()
                        for (i in 0 until sentences.length()) {
                            val seg = sentences.optJSONArray(i) ?: continue
                            val piece = seg.optString(0)
                            if (!piece.isNullOrEmpty() && piece != "null") sb.append(piece)
                        }
                        val translated = sb.toString().trim()
                        if (translated.isNotEmpty()) out[item.id] = translated
                        val det = root.optString(2).takeIf { it.isNotBlank() && it != "null" }
                        if (det != null) detected.compareAndSet(null, det)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        firstFailure.compareAndSet(
                            null,
                            ProviderBatchResult.Failure("Google Translate error: ${e.localizedMessage ?: "Network error"}")
                        )
                    } finally {
                        conn?.disconnect()
                    }
                }
            }
        }.awaitAll()

        if (out.isNotEmpty()) {
            ProviderBatchResult.Success(LinkedHashMap(out), detected.get(), "Google Translate")
        } else {
            firstFailure.get() ?: ProviderBatchResult.Failure("Google Translate returned empty response")
        }
    }
}

/**
 * Firebase AI Logic (Gemini) context-aware game localization provider.
 * Automatically tracks session App Check errors (e.g., on sideloaded APKs) so AUTO failover never stalls.
 */
class GeminiTranslationProvider : OnlineTranslationProvider {
    override val id = TranslationProviderId.GEMINI_AI

    companion object {
        private const val TAG = "GeminiProvider"
        private const val PRIMARY_TIMEOUT_MS = 10_000L
        private const val FALLBACK_TIMEOUT_MS = 16_000L
        private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val AUTH_HTTP_REGEX = Regex("\\b(?:401|403)\\b")
    }

    @Volatile
    var isAppCheckUnavailableForSession: Boolean = false
        private set

    private val batchResponseSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "translations" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "id" to Schema.string(description = "Original item id"),
                            "text" to Schema.string(description = "Natural translated text")
                        )
                    )
                )
            )
        )
    }

    private val systemPrompt by lazy {
        content {
            text(
                """
                You are an expert video game localizer.
                Translate in-game UI buttons, HUD prompts, RPG dialogue, and lore accurately and naturally into the requested target language.
                Preserve proper nouns, character names, numbers, variables, and stat tokens (HP, MP, XP, Lv., +50, keybinds).
                Keep UI labels concise so they fit neatly over game buttons.
                Return strictly valid JSON matching the schema.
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

    private val primaryModel by lazy { buildModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL) }
    private val fallbackModel by lazy { buildModel("gemini-4-hydrogen", ThinkingLevel.LOW) }

    override suspend fun translateBatch(
        items: List<TranslationInput>,
        sourceLang: String,
        targetLang: String,
        gameName: String,
        config: CustomApiConfig
    ): ProviderBatchResult {
        val targetDescriptor = LanguageCatalog.findByCode(targetLang)
        val sourceDesc = if (sourceLang == LanguageCatalog.AUTO_DETECT) {
            "auto-detected language"
        } else {
            LanguageCatalog.findByCode(sourceLang)?.englishName ?: sourceLang
        }
        val targetName = targetDescriptor?.englishName ?: targetLang

        val payloadJson = JSONObject().apply {
            if (gameName.isNotBlank()) put("game", gameName)
            put("sourceLanguage", sourceDesc)
            put("targetLanguage", "$targetName ($targetLang)")
            put("items", JSONArray().apply {
                items.forEach { item ->
                    put(JSONObject().apply {
                        put("id", item.id)
                        put("text", item.sourceText)
                    })
                }
            })
        }.toString()

        val prompt = "Translate these game text items from $sourceDesc into $targetName:\n$payloadJson"

        return try {
            val rawJson = runWithFailover(prompt)
            val parsed = JSONObject(rawJson)
            val arr = parsed.optJSONArray("translations") ?: JSONArray()
            val out = LinkedHashMap<String, String>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val translated = obj.optString("text").trim()
                if (id.isNotBlank() && translated.isNotBlank()) out[id] = translated
            }
            if (out.isEmpty()) {
                ProviderBatchResult.Failure("Gemini returned empty translations")
            } else {
                ProviderBatchResult.Success(out, null, "Gemini AI")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TimeoutCancellationException) {
            ProviderBatchResult.Failure("Gemini AI timed out")
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: e.message ?: "Gemini AI error"
            val lower = msg.lowercase()
            val isAuth = "app check" in lower || AUTH_HTTP_REGEX.containsMatchIn(lower)
            if (isAuth) {
                isAppCheckUnavailableForSession = true
            }
            Log.w(TAG, "Gemini provider error (authBlocked=$isAuth): $msg")
            ProviderBatchResult.Failure(
                reason = msg,
                isQuotaOrRateLimit = e is QuotaExceededException || TRANSIENT_HTTP_REGEX.containsMatchIn(lower),
                isAuthOrAppCheckError = isAuth
            )
        }
    }

    private suspend fun runWithFailover(prompt: String): String {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { streamToString(primaryModel, prompt) }
        } catch (e: CancellationException) {
            if (e !is TimeoutCancellationException) throw e
        } catch (e: Exception) {
            if (!isTransient(e)) throw e
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { streamToString(fallbackModel, prompt) }
    }

    private suspend fun streamToString(model: GenerativeModel, prompt: String): String {
        val sb = StringBuilder()
        model.generateContentStream(prompt).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) sb.append(delta)
        }
        val text = sb.toString()
        if (text.isBlank()) throw IllegalStateException("Empty Gemini response")
        return text
    }

    private fun isTransient(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || AUTH_HTTP_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg)
        }
        return false
    }
}

private fun readStream(conn: HttpURLConnection): String {
    val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
    if (stream == null) return ""
    return BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
}

private fun unescapeHtmlEntities(raw: String): String {
    if (!raw.contains('&')) return raw
    return raw
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}
