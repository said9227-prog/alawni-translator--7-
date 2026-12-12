package com.example.data.local

import com.example.domain.model.TranslationResult
import java.security.MessageDigest
import kotlinx.coroutines.flow.Flow

class HistoryRepository(private val dao: TranslationDao) {

  val allHistory: Flow<List<TranslationHistoryEntity>> = dao.observeAllHistory()
  val favorites: Flow<List<TranslationHistoryEntity>> = dao.observeFavorites()

  fun searchHistory(query: String): Flow<List<TranslationHistoryEntity>> =
    if (query.isBlank()) allHistory else dao.searchHistory(query.trim())

  suspend fun saveTranslation(result: TranslationResult, isFavorite: Boolean = false): Long {
    val entity =
      TranslationHistoryEntity(
        sourceText = result.sourceText,
        translatedText = result.translatedText,
        sourceLanguageCode = result.effectiveSourceLanguage.code,
        targetLanguageCode = result.targetLanguage.code,
        modeUsed = result.modeUsed.name,
        styleUsed = result.styleApplied.name,
        engineLabel = result.engineLabel,
        isPivotTranslation = result.isPivotTranslation,
        intermediateText = result.intermediateEnglishText,
        isFavorite = isFavorite,
      )
    return dao.insertHistory(entity)
  }

  suspend fun setFavorite(id: Long, favorite: Boolean) {
    dao.setFavorite(id, favorite)
  }

  suspend fun deleteEntry(id: Long) {
    dao.deleteById(id)
  }

  suspend fun clearHistory() {
    dao.clearAllHistory()
  }

  suspend fun lookupCache(
    sourceText: String,
    sourceCode: String,
    targetCode: String,
    styleName: String,
  ): TranslationCacheEntity? {
    val key = buildCacheKey(sourceText, sourceCode, targetCode, styleName)
    return dao.getCacheEntry(key)
  }

  suspend fun saveCache(
    sourceText: String,
    translatedText: String,
    sourceCode: String,
    targetCode: String,
    styleName: String,
    providerName: String,
  ) {
    val key = buildCacheKey(sourceText, sourceCode, targetCode, styleName)
    dao.putCacheEntry(
      TranslationCacheEntity(
        cacheKey = key,
        sourceText = sourceText,
        translatedText = translatedText,
        sourceLanguageCode = sourceCode,
        targetLanguageCode = targetCode,
        styleUsed = styleName,
        providerName = providerName,
      )
    )
  }

  suspend fun clearCache() {
    dao.clearCache()
  }

  companion object {
    fun buildCacheKey(
      sourceText: String,
      sourceCode: String,
      targetCode: String,
      styleName: String,
    ): String {
      val digest = MessageDigest.getInstance("SHA-256")
      val raw = "$sourceCode|$targetCode|$styleName|${sourceText.trim()}"
      val hex = digest.digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
      return "${sourceCode}_${targetCode}_${styleName}_$hex"
    }
  }
}
