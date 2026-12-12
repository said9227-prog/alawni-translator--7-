package com.example.data

import com.example.data.local.AppSettings
import com.example.data.local.HistoryRepository
import com.example.data.local.SecureKeyVault
import com.example.data.offline.IndonesianArabicLinguistics
import com.example.data.offline.LanguageDetector
import com.example.data.offline.OfflineTranslationEngine
import com.example.data.online.NetworkMonitor
import com.example.data.online.OnlineProviderConfig
import com.example.data.online.OnlineTranslationProvider
import com.example.domain.model.AppLanguage
import com.example.domain.model.MissingOfflineModelException
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationOutcome
import com.example.domain.model.TranslationRequest
import com.example.domain.model.TranslationResult
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException

/**
 * Coordinates language detection, cache lookup, explicit online transmission guard,
 * ONLINE / OFFLINE / AUTO routing, automatic fallback to offline translation,
 * and post-translation memory release.
 */
class TranslationCoordinator(
  private val languageDetector: LanguageDetector,
  private val offlineEngine: OfflineTranslationEngine,
  private val onlineProvider: OnlineTranslationProvider,
  private val networkMonitor: NetworkMonitor,
  private val historyRepository: HistoryRepository,
  private val secureKeyVault: SecureKeyVault,
) {

  private val autoEndpointBackoffUntil = ConcurrentHashMap<String, Long>()

  fun clearOnlineBackoff() {
    autoEndpointBackoffUntil.clear()
  }

  private fun isEndpointInAutoBackoff(endpoint: String): Boolean {
    val until = autoEndpointBackoffUntil[endpoint] ?: return false
    if (System.currentTimeMillis() >= until) {
      autoEndpointBackoffUntil.remove(endpoint)
      return false
    }
    return true
  }

  suspend fun translate(
    request: TranslationRequest,
    settings: AppSettings,
    saveToHistory: Boolean = true,
  ): TranslationOutcome {
    val cleanInput = request.text.trim()
    if (cleanInput.isEmpty()) {
      return TranslationOutcome.Failure(
        title = "Nothing to translate",
        message = "Enter or paste text in Arabic, English, or Indonesian first.",
      )
    }

    val detected =
      if (request.sourceLanguage == null) {
        languageDetector.detect(cleanInput)
      } else null

    val effectiveSource =
      request.sourceLanguage ?: detected?.language ?: settings.sourceLanguage

    val effectiveTarget =
      if (effectiveSource == request.targetLanguage) {
        // Avoid no-op auto-detect collision when pasted text matches current target language
        if (effectiveSource == AppLanguage.ENGLISH) AppLanguage.ARABIC else AppLanguage.ENGLISH
      } else {
        request.targetLanguage
      }

    // 1. Check local translation cache when appropriate
    if (settings.enableOnlineCache && request.mode != TranslationMode.OFFLINE) {
      val cached =
        historyRepository.lookupCache(
          sourceText = cleanInput,
          sourceCode = effectiveSource.code,
          targetCode = effectiveTarget.code,
          styleName = request.style.name,
        )
      if (cached != null) {
        val result =
          TranslationResult(
            sourceText = cleanInput,
            translatedText = cached.translatedText,
            effectiveSourceLanguage = effectiveSource,
            targetLanguage = effectiveTarget,
            detectedLanguage = detected?.language,
            modeUsed = TranslationMode.ONLINE,
            engineLabel = "${cached.providerName} (Cached)",
            styleApplied = request.style,
            fromCache = true,
            latencyMs = 0L,
          )
        if (saveToHistory) {
          historyRepository.saveTranslation(result)
        }
        return TranslationOutcome.Success(result)
      }
    }

    // 2. Check instant idiomatic phrase lookup (common greetings & conversational expressions)
    val idiomatic =
      IndonesianArabicLinguistics.lookupIdiomaticChatPhrase(cleanInput, effectiveSource, effectiveTarget)
    if (idiomatic != null) {
      val isPivot =
        request.enableTwoStepPivot &&
          ((effectiveSource == AppLanguage.ARABIC && effectiveTarget == AppLanguage.INDONESIAN) ||
            (effectiveSource == AppLanguage.INDONESIAN && effectiveTarget == AppLanguage.ARABIC))
      val result =
        TranslationResult(
          sourceText = cleanInput,
          translatedText = idiomatic,
          effectiveSourceLanguage = effectiveSource,
          targetLanguage = effectiveTarget,
          detectedLanguage = detected?.language,
          modeUsed = request.mode,
          engineLabel = "Alawni Idiomatic Translation",
          isPivotTranslation = isPivot,
          intermediateEnglishText = if (isPivot) idiomatic else null,
          pivotRouteLabel = if (isPivot) "${effectiveSource.code} → en → ${effectiveTarget.code}" else null,
          styleApplied = request.style,
          fromCache = false,
          latencyMs = 0L,
        )
      if (settings.enableOnlineCache) {
        historyRepository.saveCache(
          sourceText = cleanInput,
          translatedText = result.translatedText,
          sourceCode = effectiveSource.code,
          targetCode = effectiveTarget.code,
          styleName = request.style.name,
          providerName = result.engineLabel,
        )
      }
      if (saveToHistory) {
        historyRepository.saveTranslation(result)
      }
      return TranslationOutcome.Success(result)
    }

    // 3. Enforce privacy rule: never transmit user text online without explicit action
    val canUseOnline =
      request.allowOnlineTransmission && request.mode != TranslationMode.OFFLINE

    return when (request.mode) {
      TranslationMode.OFFLINE ->
        runOffline(
          text = cleanInput,
          source = effectiveSource,
          target = effectiveTarget,
          detectedLanguage = detected?.language,
          request = request,
          settings = settings,
          fallbackNotice = null,
          saveToHistory = saveToHistory,
        )

      TranslationMode.ONLINE -> {
        if (!canUseOnline) {
          return TranslationOutcome.Failure(
            title = "Explicit action required",
            message = "Tap Translate to send text to the configured online provider.",
          )
        }
        if (!networkMonitor.isOnline()) {
          return TranslationOutcome.Failure(
            title = "No internet connection",
            message = "Online mode requires connectivity. Switch to Auto or Offline mode.",
          )
        }
        runOnlineOnly(
          text = cleanInput,
          source = effectiveSource,
          target = effectiveTarget,
          detectedLanguage = detected?.language,
          request = request,
          settings = settings,
          saveToHistory = saveToHistory,
        )
      }

      TranslationMode.AUTO -> {
        val apiKey = secureKeyVault.getApiKey(settings.onlineProviderType)
        val endpoint =
          settings.onlineEndpointUrl.ifBlank { settings.onlineProviderType.defaultEndpoint }
        val providerConfigured = endpoint.isNotBlank()
        val inBackoff = providerConfigured && isEndpointInAutoBackoff(endpoint)

        if (canUseOnline && networkMonitor.isOnline() && providerConfigured && !inBackoff) {
          try {
            val onlineInput =
              if (effectiveSource == AppLanguage.INDONESIAN) {
                IndonesianArabicLinguistics.normalizeIndonesianForTranslation(cleanInput)
              } else {
                cleanInput
              }
            val rawOnlineResult =
              onlineProvider
                .translate(
                  text = onlineInput,
                  source = effectiveSource,
                  target = effectiveTarget,
                  style = request.style,
                  config =
                    OnlineProviderConfig(
                      providerType = settings.onlineProviderType,
                      endpointUrl = endpoint,
                      apiKey = apiKey,
                      timeoutSeconds = settings.onlineTimeoutSeconds,
                      modelName = settings.onlineModelName,
                    ),
                )
            autoEndpointBackoffUntil.remove(endpoint)
            val polishedText =
              if (effectiveTarget == AppLanguage.ARABIC) {
                IndonesianArabicLinguistics.postProcessArabicOutput(rawOnlineResult.translatedText)
              } else {
                rawOnlineResult.translatedText
              }
            val onlineResult =
              rawOnlineResult.copy(
                sourceText = cleanInput,
                translatedText = polishedText,
                detectedLanguage = detected?.language,
              )

            if (settings.enableOnlineCache) {
              historyRepository.saveCache(
                sourceText = cleanInput,
                translatedText = onlineResult.translatedText,
                sourceCode = effectiveSource.code,
                targetCode = effectiveTarget.code,
                styleName = request.style.name,
                providerName = onlineResult.engineLabel,
              )
            }
            if (saveToHistory) {
              historyRepository.saveTranslation(onlineResult)
            }
            TranslationOutcome.Success(onlineResult)
          } catch (cancel: CancellationException) {
            throw cancel
          } catch (ex: Exception) {
            autoEndpointBackoffUntil[endpoint] = System.currentTimeMillis() + AUTO_BACKOFF_MS
            // Automatic fallback to offline translation
            runOffline(
              text = cleanInput,
              source = effectiveSource,
              target = effectiveTarget,
              detectedLanguage = detected?.language,
              request = request,
              settings = settings,
              fallbackNotice =
                "Online provider failed (${ex.message ?: "error"}). Switched to offline engine.",
              saveToHistory = saveToHistory,
            )
          }
        } else {
          val reason =
            when {
              !networkMonitor.isOnline() -> "No internet connection — translated offline."
              !providerConfigured ->
                "Online API key/endpoint not configured — translated offline."
              inBackoff ->
                "Online server cooling down after timeout — translated instantly offline."
              else -> "Translated offline."
            }
          runOffline(
            text = cleanInput,
            source = effectiveSource,
            target = effectiveTarget,
            detectedLanguage = detected?.language,
            request = request,
            settings = settings,
            fallbackNotice = reason,
            saveToHistory = saveToHistory,
          )
        }
      }
    }
  }

  private suspend fun runOnlineOnly(
    text: String,
    source: AppLanguage,
    target: AppLanguage,
    detectedLanguage: AppLanguage?,
    request: TranslationRequest,
    settings: AppSettings,
    saveToHistory: Boolean,
  ): TranslationOutcome {
    return try {
      val apiKey = secureKeyVault.getApiKey(settings.onlineProviderType)
      val endpoint =
        settings.onlineEndpointUrl.ifBlank { settings.onlineProviderType.defaultEndpoint }
      val onlineInput =
        if (source == AppLanguage.INDONESIAN) {
          IndonesianArabicLinguistics.normalizeIndonesianForTranslation(text)
        } else {
          text
        }
      val rawResult =
        onlineProvider
          .translate(
            text = onlineInput,
            source = source,
            target = target,
            style = request.style,
            config =
              OnlineProviderConfig(
                providerType = settings.onlineProviderType,
                endpointUrl = endpoint,
                apiKey = apiKey,
                timeoutSeconds = settings.onlineTimeoutSeconds,
                modelName = settings.onlineModelName,
              ),
          )
      val polishedText =
        if (target == AppLanguage.ARABIC) {
          IndonesianArabicLinguistics.postProcessArabicOutput(rawResult.translatedText)
        } else {
          rawResult.translatedText
        }
      val result =
        rawResult.copy(
          sourceText = text,
          translatedText = polishedText,
          detectedLanguage = detectedLanguage,
        )

      if (settings.enableOnlineCache) {
        historyRepository.saveCache(
          sourceText = text,
          translatedText = result.translatedText,
          sourceCode = source.code,
          targetCode = target.code,
          styleName = request.style.name,
          providerName = result.engineLabel,
        )
      }
      if (saveToHistory) {
        historyRepository.saveTranslation(result)
      }
      TranslationOutcome.Success(result)
    } catch (cancel: CancellationException) {
      throw cancel
    } catch (ex: Exception) {
      TranslationOutcome.Failure(
        title = "Online translation failed",
        message = ex.message ?: "Unable to reach configured online translation provider.",
      )
    }
  }

  private suspend fun runOffline(
    text: String,
    source: AppLanguage,
    target: AppLanguage,
    detectedLanguage: AppLanguage?,
    request: TranslationRequest,
    settings: AppSettings,
    fallbackNotice: String?,
    saveToHistory: Boolean,
  ): TranslationOutcome {
    return try {
      val result =
        offlineEngine
          .translate(
            text = text,
            source = source,
            target = target,
            style = request.style,
            enableTwoStepPivot = request.enableTwoStepPivot,
            releaseMemoryAfter = settings.releaseMemoryAfterTranslation,
          )
          .copy(
            detectedLanguage = detectedLanguage,
            fallbackNotice = fallbackNotice,
          )
      if (saveToHistory) {
        historyRepository.saveTranslation(result)
      }
      TranslationOutcome.Success(result)
    } catch (missing: MissingOfflineModelException) {
      TranslationOutcome.Failure(
        title = "Offline model required",
        message = missing.message ?: "Download the required offline language model first.",
        isMissingModel = true,
        missingLanguages = missing.missingLanguages,
      )
    } catch (cancel: CancellationException) {
      throw cancel
    } catch (ex: Exception) {
      TranslationOutcome.Failure(
        title = "Offline translation failed",
        message = ex.message ?: "Unexpected offline engine error.",
      )
    }
  }

  companion object {
    private const val AUTO_BACKOFF_MS = 45_000L
  }
}
