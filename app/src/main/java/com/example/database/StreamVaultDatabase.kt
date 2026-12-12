package com.example.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [DownloadEntity::class, BookmarkEntity::class],
  version = 1,
  exportSchema = false,
)
abstract class StreamVaultDatabase : RoomDatabase() {
  abstract fun downloadDao(): DownloadDao
  abstract fun bookmarkDao(): BookmarkDao

  companion object {
    fun build(context: Context): StreamVaultDatabase =
      Room.databaseBuilder(
        context.applicationContext,
        StreamVaultDatabase::class.java,
        "streamvault.db",
      )
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()
  }
}
