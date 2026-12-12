package com.example.service.lens

import com.example.data.TranslationCoordinator
import com.example.data.local.AppSettings
import com.example.data.offline.LanguageDetector
import com.example.domain.model.AppLanguage
import com.example.domain.model.OcrTextBlock
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationOutcome
import com.example.domain.model.TranslationRequest
import com.example.domain.model.TranslationResult
import kotlinx.coroutines.CancellationException

data class LensBlockTranslation(
  val block: OcrTextBlock,
  val result: TranslationResult,
)

sealed class LensTranslationBatchOutcome {
  data class Success(val items: List<LensBlockTranslation>) : LensTranslationBatchOutcome()

  data class Failure(
    val titleArabic: String,
    val messageArabic: String,
    val isMissingModel: Boolean = false,
    val missingLanguages: List<AppLanguage> = emptyList(),
  ) : LensTranslationBatchOutcome()
}

/**
 * Lens-focused translation facade combining LanguageDetector, TranslationCache, and
 * ALAWNI TRANSLATOR's TranslationCoordinator (Argos Offline CTranslate2 + LibreTranslate Online).
 */
class TranslationEngine(
  private val coordinator: TranslationCoordinator,
  private val languageDetector: LanguageDetector,
  val cache: TranslationCache,
) {

  suspend fun translateBlocks(
    blocks: List<OcrTextBlock>,
    settings: AppSettings,
  ): LensTranslationBatchOutcome {
    if (blocks.isEmpty()) {
      return LensTranslationBatchOutcome.Failure(
        titleArabic = "لا يوجد نص",
        messageArabic = "لم يتم العثور على نص قابل للترجمة داخل نطاق العدسة.",
      )
    }

    val translatedItems = ArrayList<LensBlockTranslation>(blocks.size)
    var firstFailure: LensTranslationBatchOutcome.Failure? = null

    for (block in blocks) {
      val cleanText = block.text.trim()
      if (cleanText.isEmpty()) continue

      val outcome = translateSingleText(cleanText, settings)
      when (outcome) {
        is TranslationOutcome.Success -> {
          translatedItems.add(LensBlockTranslation(block = block, result = outcome.result))
        }
        is TranslationOutcome.Failure -> {
          if (firstFailure == null) {
            firstFailure = localizeFailureToArabic(outcome, settings)
          }
        }
      }
    }

    return if (translatedItems.isNotEmpty()) {
      LensTranslationBatchOutcome.Success(translatedItems)
    } else {
      firstFailure
        ?: LensTranslationBatchOutcome.Failure(
          titleArabic = "تعذّرت الترجمة",
          messageArabic = "لم تكتمل ترجمة النص. تحقق من الاتصال أو النماذج المحلية.",
        )
    }
  }

  suspend fun translateSingleText(
    rawText: String,
    settings: AppSettings,
  ): TranslationOutcome {
    val clean = rawText.trim()
    if (clean.isEmpty()) {
      return TranslationOutcome.Failure(
        title = "لا يوجد نص",
        message = "لم يتم العثور على نص.",
      )
    }

    val detected =
      if (settings.lensAutoDetectSource) languageDetector.detect(clean)
      else null
    val effectiveSource =
      (if (settings.lensAutoDetectSource) detected?.language else settings.lensSourceLanguage)
        ?: settings.lensSourceLanguage

    val effectiveTarget = settings.lensTargetLanguage
    if (effectiveSource == effectiveTarget) {
      return TranslationOutcome.Success(
        TranslationResult(
          sourceText = clean,
          translatedText = clean,
          effectiveSourceLanguage = effectiveSource,
          targetLanguage = effectiveTarget,
          detectedLanguage = detected?.language,
          modeUsed = settings.lensTranslationMode,
          engineLabel = "Same Language",
          styleApplied = settings.translationStyle,
          fromCache = false,
          latencyMs = 0L,
        )
      )
    }

    // Fast L1/L2 cache hit before triggering CTranslate2 or network
    val cached =
      cache.get(
        text = clean,
        sourceLanguage = effectiveSource,
        targetLanguage = effectiveTarget,
        style = settings.translationStyle,
        allowDatabaseCache = settings.enableOnlineCache,
      )
    if (cached != null) {
      return TranslationOutcome.Success(cached.copy(detectedLanguage = detected?.language))
    }

    val request =
      TranslationRequest(
        text = clean,
        sourceLanguage = effectiveSource,
        targetLanguage = effectiveTarget,
        mode = settings.lensTranslationMode,
        style = settings.translationStyle,
        allowOnlineTransmission = settings.lensTranslationMode != TranslationMode.OFFLINE,
        enableTwoStepPivot = settings.enableTwoStepPivot,
      )

    return try {
      // Lens translations use cache + keep history clean without spamming main history list
      val outcome = coordinator.translate(request, settings, saveToHistory = false)
      if (outcome is TranslationOutcome.Success) {
        cache.put(outcome.result, persistToDatabase = settings.enableOnlineCache)
      }
      outcome
    } catch (cancel: CancellationException) {
      throw cancel
    } catch (ex: Exception) {
      TranslationOutcome.Failure(
        title = "خطأ في الترجمة",
        message = ex.message ?: "تعذّر تنفيذ الترجمة.",
      )
    }
  }

  fun clearMemoryCache() {
    cache.clearMemory()
  }

  private fun localizeFailureToArabic(
    failure: TranslationOutcome.Failure,
    settings: AppSettings,
  ): LensTranslationBatchOutcome.Failure {
    if (failure.isMissingModel) {
      val missingNames =
        failure.missingLanguages.joinToString(" و ") { it.arabicName }.ifBlank { "اللغة المطلوبة" }
      return LensTranslationBatchOutcome.Failure(
        titleArabic = "نموذج الترجمة غير مثبّت",
        messageArabic =
          "يرجى تنزيل نموذج Argos للغة ($missingNames) من شاشة النماذج، أو تفعيل وضع الإنترنت.",
        isMissingModel = true,
        missingLanguages = failure.missingLanguages,
      )
    }

    val msg = failure.message.lowercase()
    val arabicMessage =
      when {
        "no internet" in msg || "network" in msg || "connectivity" in msg ->
          "لا يوجد اتصال بالإنترنت في وضع (${settings.lensTranslationMode.arabicLabel}). فعّل الترجمة دون إنترنت أو تحقق من الشبكة."
        "resolve host" in msg || "failed to connect" in msg || "timeout" in msg ->
          "تعذّر الاتصال بخادم الترجمة عبر الإنترنت. جرّب الوضع دون إنترنت أو التلقائي."
        else -> "تعذّرت الترجمة: ${failure.message}"
      }
    return LensTranslationBatchOutcome.Failure(
      titleArabic = "فشلت الترجمة",
      messageArabic = arabicMessage,
      isMissingModel = false,
      missingLanguages = failure.missingLanguages,
    )
  }
}
