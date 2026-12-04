package com.example.data.translation

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import android.util.LruCache
import com.example.data.local.TranslationMemoryDao
import com.example.data.local.TranslationMemoryEntity
import com.example.data.offline.OfflineNeuralModelManager
import com.example.model.ConnectionStatus
import com.example.model.CustomApiConfig
import com.example.model.TranslationProviderId
import com.example.model.TranslatorSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Collections

data class TranslationInput(
    val id: String,
    val sourceText: String
)

data class TranslationResultItem(
    val id: String,
    val sourceText: String,
    val translatedText: String,
    val fromCache: Boolean,
    val isOffline: Boolean,
    val engineLabel: String,
    val isRtl: Boolean
)

data class BatchTranslationOutcome(
    val results: Map<String, TranslationResultItem>,
    val status: ConnectionStatus,
    val latencyMs: Long,
    val cacheHits: Int,
    val cloudCount: Int,
    val offlineCount: Int,
    val engineLabel: String,
    val usedOffline: Boolean,
    val detectedSourceLang: String? = null,
    val errorMessage: String? = null
)

/**
 * Intelligent multi-engine translation router:
 * 1. L1 LRU & L2 Room Cache (exact sourceLang -> targetLang -> gamePackage)
 * 2. Installed Offline Neural Model (direct or intermediate EN pivot, zero internet)
 * 3. Online Provider Chain with automatic failover (LibreTranslate, MyMemory, Gemini AI, Google Translate, Custom API)
 */
class GameTranslationEngine(
    private val context: Context,
    private val dao: TranslationMemoryDao,
    val offlineModelManager: OfflineNeuralModelManager = OfflineNeuralModelManager(context)
) {
    companion object {
        private const val TAG = "GameTranslationEngine"
    }

    private val libreProvider = LibreTranslateProvider(TranslationProviderId.LIBRE_TRANSLATE, useCustomEndpoint = false)
    private val customProvider = LibreTranslateProvider(TranslationProviderId.CUSTOM_API, useCustomEndpoint = true)
    private val myMemoryProvider = MyMemoryProvider()
    private val googleProvider = GoogleTranslateProvider()
    private val geminiProvider = GeminiTranslationProvider()

    private val l1Cache = object : LruCache<String, CachedEntry>(800) {}
    private val inFlightKeys = Collections.synchronizedSet(mutableSetOf<String>())
    private val preloadMutex = Mutex()
    private var lastPreloadKey: String? = null

    private data class CachedEntry(
        val translatedText: String,
        val engineLabel: String,
        val isOffline: Boolean
    )

    suspend fun preloadForGame(gamePackage: String, targetLang: String) {
        val preloadKey = "$gamePackage|$targetLang"
        preloadMutex.withLock {
            if (lastPreloadKey == preloadKey) return
            withContext(Dispatchers.IO) {
                val entries = dao.getPreloadEntries(gamePackage, targetLang)
                for (entry in entries) {
                    val formatted = ArabicTextFormatter.formatForDisplay(entry.translatedText, targetLang)
                    val cached = CachedEntry(formatted, entry.engineLabel, isOffline = false)
                    l1Cache.put(cacheKey(entry.sourceLang, entry.targetLang, entry.gamePackage, entry.normalizedKey), cached)
                    if (entry.gamePackage.isEmpty()) {
                        l1Cache.put(cacheKey(entry.sourceLang, entry.targetLang, gamePackage, entry.normalizedKey), cached)
                    }
                }
                lastPreloadKey = preloadKey
            }
        }
    }

    suspend fun syncProviderLanguages(libreUrl: String) {
        val discovered = libreProvider.fetchLanguages(libreUrl)
        LanguageCatalog.mergeDynamicLanguages(discovered)
    }

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    suspend fun translateBatch(
        inputs: List<TranslationInput>,
        settings: TranslatorSettings,
        gamePackage: String = settings.lastSelectedPackage,
        gameName: String = settings.lastSelectedAppName
    ): BatchTranslationOutcome = withContext(Dispatchers.IO) {
        val targetLang = LanguageCatalog.normalizeLangCode(settings.targetLanguageCode)
        val configuredSource = LanguageCatalog.normalizeLangCode(settings.sourceLanguageCode)
        val isTargetRtl = ArabicTextFormatter.isRtlLanguage(targetLang)

        if (inputs.isEmpty()) {
            return@withContext BatchTranslationOutcome(
                results = emptyMap(),
                status = ConnectionStatus.READY,
                latencyMs = 0L,
                cacheHits = 0,
                cloudCount = 0,
                offlineCount = 0,
                engineLabel = settings.preferredProvider.shortLabel,
                usedOffline = false
            )
        }

        preloadForGame(gamePackage, targetLang)

        val resolved = LinkedHashMap<String, TranslationResultItem>(inputs.size)
        val pendingItems = mutableListOf<PendingItem>()
        var cacheHits = 0

        for (item in inputs) {
            val clean = item.sourceText.trim().replace(Regex("\\s+"), " ")
            if (clean.isEmpty()) continue
            val norm = ArabicTextFormatter.normalizeSourceKey(clean)

            // Resolve auto-detect source locally first so cache & offline models match cleanly
            val effectiveSource = if (configuredSource == LanguageCatalog.AUTO_DETECT) {
                LanguageCatalog.detectLanguageOnDevice(clean) ?: LanguageCatalog.AUTO_DETECT
            } else {
                configuredSource
            }

            if (effectiveSource == targetLang) {
                resolved[item.id] = TranslationResultItem(
                    id = item.id,
                    sourceText = clean,
                    translatedText = ArabicTextFormatter.formatForDisplay(clean, targetLang),
                    fromCache = true,
                    isOffline = true,
                    engineLabel = "Same Language",
                    isRtl = isTargetRtl
                )
                continue
            }

            val key = cacheKey(effectiveSource, targetLang, gamePackage, norm)
            val l1Hit = l1Cache.get(key) ?: l1Cache.get(cacheKey(effectiveSource, targetLang, "", norm))
            if (l1Hit != null) {
                resolved[item.id] = TranslationResultItem(
                    id = item.id,
                    sourceText = clean,
                    translatedText = l1Hit.translatedText,
                    fromCache = true,
                    isOffline = l1Hit.isOffline,
                    engineLabel = "Cache (${l1Hit.engineLabel})",
                    isRtl = isTargetRtl
                )
                cacheHits++
                continue
            }

            val dbHit = dao.findExact(norm, effectiveSource, targetLang, gamePackage)
            if (dbHit != null) {
                val formatted = ArabicTextFormatter.formatForDisplay(dbHit.translatedText, targetLang)
                l1Cache.put(key, CachedEntry(formatted, dbHit.engineLabel, isOffline = false))
                dao.incrementHit(dbHit.id)
                resolved[item.id] = TranslationResultItem(
                    id = item.id,
                    sourceText = clean,
                    translatedText = formatted,
                    fromCache = true,
                    isOffline = false,
                    engineLabel = "Memory (${dbHit.engineLabel})",
                    isRtl = isTargetRtl
                )
                cacheHits++
                continue
            }

            if (pendingItems.none { it.norm == norm } && !inFlightKeys.contains(key)) {
                pendingItems.add(PendingItem(item.id, clean, norm, effectiveSource, key))
            }
        }

        if (pendingItems.isEmpty()) {
            return@withContext BatchTranslationOutcome(
                results = resolved,
                status = if (cacheHits > 0) ConnectionStatus.CACHED_HIT else ConnectionStatus.READY,
                latencyMs = 0L,
                cacheHits = cacheHits,
                cloudCount = 0,
                offlineCount = 0,
                engineLabel = "Memory Cache",
                usedOffline = false
            )
        }

        pendingItems.forEach { inFlightKeys.add(it.cacheKey) }
        val startMs = System.currentTimeMillis()
        var offlineCount = 0
        var cloudCount = 0
        var lastEngine = settings.preferredProvider.shortLabel
        var detectedLangOut: String? = null
        val entitiesToSave = mutableListOf<TranslationMemoryEntity>()

        try {
            // STEP 1 & 2: Check installed offline neural models when AUTO or OFFLINE_ONLY is selected
            val remainingForOnline = mutableListOf<PendingItem>()
            val tryOfflineFirst = settings.preferredProvider == TranslationProviderId.AUTO ||
                settings.preferredProvider == TranslationProviderId.OFFLINE_ONLY

            if (tryOfflineFirst) {
                for (pending in pendingItems) {
                    val srcForOffline = if (pending.effectiveSource == LanguageCatalog.AUTO_DETECT) {
                        LanguageCatalog.detectLanguageOnDevice(pending.cleanText) ?: "en"
                    } else {
                        pending.effectiveSource
                    }
                    val offlineReady = offlineModelManager.isPairReadyOffline(srcForOffline, targetLang)
                    if (offlineReady) {
                        val protected = protectGameTokens(pending.cleanText)
                        val offlineRes = offlineModelManager.translateOffline(protected.maskedText, srcForOffline, targetLang)
                        val outcome = offlineRes.getOrNull()
                        if (outcome != null && outcome.translatedText.isNotBlank()) {
                            val restoredRaw = restoreGameTokens(outcome.translatedText, protected.tokens)
                            val label = if (outcome.usedPivotRoute != null) {
                                "Offline (${outcome.usedPivotRoute})"
                            } else {
                                "Offline Model"
                            }
                            val formatted = ArabicTextFormatter.formatForDisplay(restoredRaw, targetLang)
                            l1Cache.put(pending.cacheKey, CachedEntry(formatted, label, isOffline = true))
                            entitiesToSave.add(
                                TranslationMemoryEntity(
                                    normalizedKey = pending.norm,
                                    sourceText = pending.cleanText,
                                    translatedText = restoredRaw,
                                    sourceLang = srcForOffline,
                                    targetLang = targetLang,
                                    engineLabel = label,
                                    gamePackage = gamePackage
                                )
                            )
                            resolved[pending.id] = TranslationResultItem(
                                id = pending.id,
                                sourceText = pending.cleanText,
                                translatedText = formatted,
                                fromCache = false,
                                isOffline = true,
                                engineLabel = label,
                                isRtl = isTargetRtl
                            )
                            offlineCount++
                            lastEngine = label
                            detectedLangOut = srcForOffline
                            continue
                        }
                    }
                    remainingForOnline.add(pending)
                }
            } else {
                remainingForOnline.addAll(pendingItems)
            }

            if (remainingForOnline.isEmpty()) {
                if (entitiesToSave.isNotEmpty()) dao.upsertAll(entitiesToSave)
                fillDuplicateIds(inputs, resolved, configuredSource, targetLang, gamePackage, isTargetRtl)
                return@withContext BatchTranslationOutcome(
                    results = resolved,
                    status = ConnectionStatus.OFFLINE_LOCAL,
                    latencyMs = System.currentTimeMillis() - startMs,
                    cacheHits = cacheHits,
                    cloudCount = 0,
                    offlineCount = offlineCount,
                    engineLabel = lastEngine,
                    usedOffline = true,
                    detectedSourceLang = detectedLangOut
                )
            }

            // If user selected OFFLINE_ONLY, never fall back silently to internet!
            if (settings.preferredProvider == TranslationProviderId.OFFLINE_ONLY) {
                if (entitiesToSave.isNotEmpty()) dao.upsertAll(entitiesToSave)
                val sampleSrc = remainingForOnline.first().effectiveSource.uppercase()
                return@withContext BatchTranslationOutcome(
                    results = resolved,
                    status = ConnectionStatus.OFFLINE_NO_MODEL,
                    latencyMs = System.currentTimeMillis() - startMs,
                    cacheHits = cacheHits,
                    cloudCount = 0,
                    offlineCount = offlineCount,
                    engineLabel = "Offline Only",
                    usedOffline = offlineCount > 0,
                    errorMessage = "Offline model ($sampleSrc → ${targetLang.uppercase()}) is not installed. Download it in Offline Manager."
                )
            }

            // STEP 3: Check internet availability before hitting online providers
            if (!isNetworkAvailable()) {
                if (entitiesToSave.isNotEmpty()) dao.upsertAll(entitiesToSave)
                return@withContext BatchTranslationOutcome(
                    results = resolved,
                    status = ConnectionStatus.OFFLINE_NO_MODEL,
                    latencyMs = System.currentTimeMillis() - startMs,
                    cacheHits = cacheHits,
                    cloudCount = 0,
                    offlineCount = offlineCount,
                    engineLabel = if (offlineCount > 0) lastEngine else "Offline",
                    usedOffline = offlineCount > 0,
                    errorMessage = "No internet connection and offline model for this language pair is not installed."
                )
            }

            // STEP 4: Execute Online Multi-Provider Failover Chain
            val providerChain = buildOnlineProviderChain(settings)
            val protectedById = remainingForOnline.associate { it.id to protectGameTokens(it.cleanText) }
            val querySource = if (configuredSource == LanguageCatalog.AUTO_DETECT) {
                remainingForOnline.firstOrNull()?.effectiveSource ?: LanguageCatalog.AUTO_DETECT
            } else {
                configuredSource
            }

            val failureReasons = mutableListOf<String>()
            var onlineSuccess: ProviderBatchResult.Success? = null

            for (provider in providerChain) {
                val useTokenProtection = provider.id != TranslationProviderId.GEMINI_AI
                val batchInputs = remainingForOnline.map { pending ->
                    val textToSend = if (useTokenProtection) {
                        protectedById[pending.id]?.maskedText ?: pending.cleanText
                    } else {
                        pending.cleanText
                    }
                    TranslationInput(pending.id, textToSend)
                }
                val res = provider.translateBatch(
                    items = batchInputs,
                    sourceLang = querySource,
                    targetLang = targetLang,
                    gameName = gameName,
                    config = settings.customApiConfig
                )
                when (res) {
                    is ProviderBatchResult.Success -> {
                        onlineSuccess = if (useTokenProtection) {
                            res.copy(
                                translationsById = res.translationsById.mapValues { (id, translated) ->
                                    val tokens = protectedById[id]?.tokens.orEmpty()
                                    restoreGameTokens(translated, tokens)
                                }
                            )
                        } else {
                            res
                        }
                        break
                    }
                    is ProviderBatchResult.Failure -> {
                        Log.w(TAG, "Provider ${provider.id} failed: ${res.reason}")
                        failureReasons.add("${provider.id.shortLabel}: ${res.reason}")
                    }
                }
            }

            if (onlineSuccess != null) {
                lastEngine = onlineSuccess.engineLabel
                detectedLangOut = onlineSuccess.detectedSourceLang ?: querySource

                for (pending in remainingForOnline) {
                    val rawTranslated = onlineSuccess.translationsById[pending.id]?.trim().orEmpty()
                    if (rawTranslated.isEmpty()) continue
                    val formatted = ArabicTextFormatter.formatForDisplay(rawTranslated, targetLang)
                    l1Cache.put(pending.cacheKey, CachedEntry(formatted, onlineSuccess.engineLabel, isOffline = false))
                    entitiesToSave.add(
                        TranslationMemoryEntity(
                            normalizedKey = pending.norm,
                            sourceText = pending.cleanText,
                            translatedText = rawTranslated,
                            sourceLang = pending.effectiveSource,
                            targetLang = targetLang,
                            engineLabel = onlineSuccess.engineLabel,
                            gamePackage = gamePackage
                        )
                    )
                    resolved[pending.id] = TranslationResultItem(
                        id = pending.id,
                        sourceText = pending.cleanText,
                        translatedText = formatted,
                        fromCache = false,
                        isOffline = false,
                        engineLabel = onlineSuccess.engineLabel,
                        isRtl = isTargetRtl
                    )
                    cloudCount++
                }
                if (entitiesToSave.isNotEmpty()) dao.upsertAll(entitiesToSave)
                fillDuplicateIds(inputs, resolved, configuredSource, targetLang, gamePackage, isTargetRtl)

                return@withContext BatchTranslationOutcome(
                    results = resolved,
                    status = ConnectionStatus.READY,
                    latencyMs = System.currentTimeMillis() - startMs,
                    cacheHits = cacheHits,
                    cloudCount = cloudCount,
                    offlineCount = offlineCount,
                    engineLabel = lastEngine,
                    usedOffline = false,
                    detectedSourceLang = detectedLangOut
                )
            }

            // All online providers failed
            if (entitiesToSave.isNotEmpty()) dao.upsertAll(entitiesToSave)
            return@withContext BatchTranslationOutcome(
                results = resolved,
                status = ConnectionStatus.ERROR,
                latencyMs = System.currentTimeMillis() - startMs,
                cacheHits = cacheHits,
                cloudCount = 0,
                offlineCount = offlineCount,
                engineLabel = "Failed",
                usedOffline = false,
                errorMessage = failureReasons.firstOrNull() ?: "All translation providers failed."
            )
        } catch (e: CancellationException) {
            throw e
        } finally {
            pendingItems.forEach { inFlightKeys.remove(it.cacheKey) }
        }
    }

    private fun buildOnlineProviderChain(settings: TranslatorSettings): List<OnlineTranslationProvider> {
        val cfg = settings.customApiConfig
        val hasCustom = cfg.customEndpointUrl.isNotBlank()
        val hasLibreReady = cfg.libreTranslateApiKey.isNotBlank() ||
            !cfg.libreTranslateUrl.contains("libretranslate.com", ignoreCase = true)

        val defaultChain = buildList {
            if (hasCustom) add(customProvider)
            if (hasLibreReady) add(libreProvider)
            if (!geminiProvider.isAppCheckUnavailableForSession) add(geminiProvider)
            add(myMemoryProvider)
            if (settings.enableGoogleTranslateFallback) add(googleProvider)
            if (!hasLibreReady) add(libreProvider)
        }

        val preferred = when (settings.preferredProvider) {
            TranslationProviderId.LIBRE_TRANSLATE -> libreProvider
            TranslationProviderId.MY_MEMORY -> myMemoryProvider
            TranslationProviderId.GOOGLE_TRANSLATE -> googleProvider
            TranslationProviderId.GEMINI_AI -> geminiProvider
            TranslationProviderId.CUSTOM_API -> customProvider
            else -> null
        } ?: return defaultChain

        return listOf(preferred) + defaultChain.filter { it.id != preferred.id }
    }

    private fun fillDuplicateIds(
        inputs: List<TranslationInput>,
        resolved: MutableMap<String, TranslationResultItem>,
        configuredSource: String,
        targetLang: String,
        gamePackage: String,
        isTargetRtl: Boolean
    ) {
        for (input in inputs) {
            if (resolved.containsKey(input.id)) continue
            val norm = ArabicTextFormatter.normalizeSourceKey(input.sourceText)
            val cached = l1Cache.get(cacheKey(configuredSource, targetLang, gamePackage, norm))
                ?: l1Cache.get(cacheKey("en", targetLang, gamePackage, norm))
            if (cached != null) {
                resolved[input.id] = TranslationResultItem(
                    id = input.id,
                    sourceText = input.sourceText.trim(),
                    translatedText = cached.translatedText,
                    fromCache = true,
                    isOffline = cached.isOffline,
                    engineLabel = cached.engineLabel,
                    isRtl = isTargetRtl
                )
            }
        }
    }

    fun clearL1Cache() {
        l1Cache.evictAll()
        lastPreloadKey = null
    }

    private fun cacheKey(
        sourceLang: String,
        targetLang: String,
        gamePackage: String,
        normalizedKey: String
    ): String = "$sourceLang|$targetLang|$gamePackage|$normalizedKey"

    private data class PendingItem(
        val id: String,
        val cleanText: String,
        val norm: String,
        val effectiveSource: String,
        val cacheKey: String
    )

    private data class ProtectedTokens(
        val maskedText: String,
        val tokens: List<String>
    )

    private fun protectGameTokens(text: String): ProtectedTokens {
        val tokenRegex = Regex("(\\[[A-Za-z0-9_+\\-/]{1,6}\\]|\\{\\d+\\}|%(?:\\d+\\$)?[sdfox])")
        val tokens = mutableListOf<String>()
        val masked = tokenRegex.replace(text) { match ->
            val idx = tokens.size
            tokens.add(match.value)
            "[GT$idx]"
        }
        return ProtectedTokens(masked, tokens)
    }

    private fun restoreGameTokens(translated: String, tokens: List<String>): String {
        if (tokens.isEmpty()) return translated
        var out = translated
        tokens.forEachIndexed { idx, original ->
            val markerRegex = Regex("\\[\\s*GT\\s*$idx\\s*\\]", RegexOption.IGNORE_CASE)
            if (markerRegex.containsMatchIn(out)) {
                out = markerRegex.replace(out, Regex.escapeReplacement(original))
            }
        }
        return out
    }
}
