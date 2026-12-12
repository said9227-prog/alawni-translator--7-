package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [TranslationHistoryEntity::class, TranslationCacheEntity::class],
  version = 1,
  exportSchema = false,
)
abstract class AlawniDatabase : RoomDatabase() {
  abstract fun translationDao(): TranslationDao

  companion object {
    @Volatile private var INSTANCE: AlawniDatabase? = null

    fun getInstance(context: Context): AlawniDatabase =
      INSTANCE
        ?: synchronized(this) {
          INSTANCE
            ?: Room.databaseBuilder(
                context.applicationContext,
                AlawniDatabase::class.java,
                "alawni_translator.db",
              )
              .build()
              .also { INSTANCE = it }
        }
  }
}
