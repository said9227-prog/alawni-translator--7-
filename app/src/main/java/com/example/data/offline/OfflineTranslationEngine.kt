package com.example.data.offline

import com.example.domain.model.AppLanguage
import com.example.domain.model.TranslationResult
import com.example.domain.model.TranslationStyle

/**
 * Modular offline translation engine contract.
 * Implementations must:
 * 1. Never simulate or return placeholder translations.
 * 2. Avoid loading all models into RAM simultaneously.
 * 3. Release native memory promptly when requested or when finished.
 */
interface OfflineTranslationEngine {
  val engineName: String

  suspend fun getInstalledLanguages(): Set<AppLanguage>

  suspend fun downloadLanguageModel(
    language: AppLanguage,
    requireWifi: Boolean = false,
  )

  suspend fun deleteLanguageModel(language: AppLanguage)

  suspend fun translate(
    text: String,
    source: AppLanguage,
    target: AppLanguage,
    style: TranslationStyle,
    enableTwoStepPivot: Boolean,
    releaseMemoryAfter: Boolean,
  ): TranslationResult

  fun releaseMemory()
}
