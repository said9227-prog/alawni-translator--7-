package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "translation_history")
data class TranslationHistoryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val sourceText: String,
  val translatedText: String,
  val sourceLanguageCode: String,
  val targetLanguageCode: String,
  val modeUsed: String,
  val styleUsed: String,
  val engineLabel: String,
  val isPivotTranslation: Boolean = false,
  val intermediateText: String? = null,
  val isFavorite: Boolean = false,
  val createdAtEpochMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "translation_cache")
data class TranslationCacheEntity(
  @PrimaryKey val cacheKey: String,
  val sourceText: String,
  val translatedText: String,
  val sourceLanguageCode: String,
  val targetLanguageCode: String,
  val styleUsed: String,
  val providerName: String,
  val createdAtEpochMs: Long = System.currentTimeMillis(),
)
