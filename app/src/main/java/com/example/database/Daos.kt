package com.example.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

  @Query("SELECT * FROM downloads ORDER BY createdAtMs DESC")
  fun observeAll(): Flow<List<DownloadEntity>>

  @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
  suspend fun getById(id: Long): DownloadEntity?

  @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
  fun observeById(id: Long): Flow<DownloadEntity?>

  @Query("SELECT * FROM downloads WHERE streamUrl = :streamUrl AND resolutionLabel = :resolutionLabel AND status IN ('QUEUED', 'DOWNLOADING', 'PAUSED', 'COMPLETED') LIMIT 1")
  suspend fun findDuplicate(streamUrl: String, resolutionLabel: String): DownloadEntity?

  @Query("SELECT * FROM downloads WHERE status IN ('QUEUED', 'DOWNLOADING') ORDER BY createdAtMs ASC")
  suspend fun getActiveOrQueued(): List<DownloadEntity>

  @Query("SELECT COUNT(*) FROM downloads WHERE status = 'DOWNLOADING'")
  suspend fun countActiveDownloading(): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: DownloadEntity): Long

  @Update
  suspend fun update(entity: DownloadEntity)

  @Query(
    """
    UPDATE downloads
    SET status = :status,
        downloadedBytes = :downloadedBytes,
        totalBytes = :totalBytes,
        speedBytesPerSec = :speedBytesPerSec,
        etaSeconds = :etaSeconds,
        supportsRange = :supportsRange,
        completedSegments = :completedSegments,
        totalSegments = :totalSegments,
        updatedAtMs = :updatedAtMs
    WHERE id = :id
    """
  )
  suspend fun updateProgress(
    id: Long,
    status: String,
    downloadedBytes: Long,
    totalBytes: Long,
    speedBytesPerSec: Double,
    etaSeconds: Long,
    supportsRange: Boolean,
    completedSegments: Int,
    totalSegments: Int,
    updatedAtMs: Long,
  )

  @Query("UPDATE downloads SET status = :status, errorMessage = :errorMessage, speedBytesPerSec = 0.0, updatedAtMs = :updatedAtMs WHERE id = :id")
  suspend fun updateStatus(id: Long, status: String, errorMessage: String?, updatedAtMs: Long)

  @Query("UPDATE downloads SET status = 'COMPLETED', outputUri = :outputUri, downloadedBytes = :finalBytes, totalBytes = :finalBytes, speedBytesPerSec = 0.0, etaSeconds = 0, errorMessage = NULL, updatedAtMs = :updatedAtMs WHERE id = :id")
  suspend fun markCompleted(id: Long, outputUri: String, finalBytes: Long, updatedAtMs: Long)

  @Query("UPDATE downloads SET systemDownloadId = :systemId WHERE id = :id")
  suspend fun setSystemDownloadId(id: Long, systemId: Long)

  @Query("UPDATE downloads SET status = 'PAUSED', speedBytesPerSec = 0.0, updatedAtMs = :updatedAtMs WHERE status = 'DOWNLOADING'")
  suspend fun pauseInterruptedOnStartup(updatedAtMs: Long)

  @Query("DELETE FROM downloads WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM downloads WHERE status IN ('COMPLETED', 'FAILED', 'CANCELED')")
  suspend fun clearHistory()
}

@Dao
interface BookmarkDao {

  @Query("SELECT * FROM bookmarks ORDER BY createdAtMs DESC")
  fun observeAll(): Flow<List<BookmarkEntity>>

  @Query("SELECT COUNT(*) FROM bookmarks")
  suspend fun count(): Int

  @Query("SELECT * FROM bookmarks WHERE url = :url LIMIT 1")
  suspend fun findByUrl(url: String): BookmarkEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: BookmarkEntity): Long

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertAll(entities: List<BookmarkEntity>)

  @Query("DELETE FROM bookmarks WHERE id = :id")
  suspend fun deleteById(id: Long)
}
