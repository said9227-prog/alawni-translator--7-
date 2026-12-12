package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TranslationDao {

  @Query("SELECT * FROM translation_history ORDER BY createdAtEpochMs DESC")
  fun observeAllHistory(): Flow<List<TranslationHistoryEntity>>

  @Query(
    """
    SELECT * FROM translation_history
    WHERE sourceText LIKE '%' || :query || '%'
       OR translatedText LIKE '%' || :query || '%'
       OR sourceLanguageCode LIKE '%' || :query || '%'
       OR targetLanguageCode LIKE '%' || :query || '%'
    ORDER BY createdAtEpochMs DESC
    """
  )
  fun searchHistory(query: String): Flow<List<TranslationHistoryEntity>>

  @Query("SELECT * FROM translation_history WHERE isFavorite = 1 ORDER BY createdAtEpochMs DESC")
  fun observeFavorites(): Flow<List<TranslationHistoryEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertHistory(entry: TranslationHistoryEntity): Long

  @Query("UPDATE translation_history SET isFavorite = :favorite WHERE id = :id")
  suspend fun setFavorite(id: Long, favorite: Boolean)

  @Query("DELETE FROM translation_history WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM translation_history")
  suspend fun clearAllHistory()

  @Query("SELECT * FROM translation_cache WHERE cacheKey = :cacheKey LIMIT 1")
  suspend fun getCacheEntry(cacheKey: String): TranslationCacheEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun putCacheEntry(entry: TranslationCacheEntity)

  @Query("DELETE FROM translation_cache")
  suspend fun clearCache()
}
