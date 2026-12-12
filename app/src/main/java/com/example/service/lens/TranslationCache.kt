package com.example.service.lens

import android.util.LruCache
import com.example.data.local.HistoryRepository
import com.example.domain.model.AppLanguage
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationResult
import com.example.domain.model.TranslationStyle

/**
 * Dual-tier translation cache for the Floating Translation Lens:
 * - L1: fast in-memory LRU cache to eliminate redundant OCR/Argos/network calls while panning or re-scanning.
 * - L2: SQLite Room persistence (`translation_cache`) shared with the main translator.
 */
class TranslationCache(
  private val historyRepository: HistoryRepository? = null,
  maxMemoryEntries: Int = 256,
) {
  private val memoryCache = LruCache<String, TranslationResult>(maxMemoryEntries.coerceAtLeast(32))

  suspend fun get(
    text: String,
    sourceLanguage: AppLanguage,
    targetLanguage: AppLanguage,
    style: TranslationStyle,
    allowDatabaseCache: Boolean = true,
  ): TranslationResult? {
    val key = buildKey(text, sourceLanguage, targetLanguage, style)
    memoryCache.get(key)?.let { cached ->
      return cached.copy(fromCache = true, latencyMs = 0L)
    }

    if (allowDatabaseCache && historyRepository != null) {
      val dbCached =
        historyRepository.lookupCache(
          sourceText = text.trim(),
          sourceCode = sourceLanguage.code,
          targetCode = targetLanguage.code,
          styleName = style.name,
        )
      if (dbCached != null) {
        val reconstructed =
          TranslationResult(
            sourceText = text.trim(),
            translatedText = dbCached.translatedText,
            effectiveSourceLanguage = sourceLanguage,
            targetLanguage = targetLanguage,
            detectedLanguage = sourceLanguage,
            modeUsed = TranslationMode.OFFLINE,
            engineLabel = "${dbCached.providerName} (Cached)",
            styleApplied = style,
            fromCache = true,
            latencyMs = 0L,
          )
        memoryCache.put(key, reconstructed)
        return reconstructed
      }
    }
    return null
  }

  suspend fun put(result: TranslationResult, persistToDatabase: Boolean = true) {
    val key =
      buildKey(
        text = result.sourceText,
        sourceLanguage = result.effectiveSourceLanguage,
        targetLanguage = result.targetLanguage,
        style = result.styleApplied,
      )
    memoryCache.put(key, result.copy(fromCache = false))

    if (persistToDatabase && historyRepository != null) {
      runCatching {
        historyRepository?.saveCache(
          sourceText = result.sourceText.trim(),
          translatedText = result.translatedText,
          sourceCode = result.effectiveSourceLanguage.code,
          targetCode = result.targetLanguage.code,
          styleName = result.styleApplied.name,
          providerName = result.engineLabel,
        )
      }
    }
  }

  fun clearMemory() {
    memoryCache.evictAll()
  }

  fun memorySize(): Int = memoryCache.size()

  private fun buildKey(
    text: String,
    sourceLanguage: AppLanguage,
    targetLanguage: AppLanguage,
    style: TranslationStyle,
  ): String {
    val normalized = text.trim().replace(WHITESPACE_REGEX, " ")
    return "${sourceLanguage.code}|${targetLanguage.code}|${style.name}|$normalized"
  }

  companion object {
    private val WHITESPACE_REGEX = Regex("""\s+""")
  }
}
