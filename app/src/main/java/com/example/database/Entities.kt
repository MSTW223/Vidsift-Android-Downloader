package com.example.database

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.DownloadRecord
import com.example.data.DownloadStatus
import com.example.data.DownloadType
import com.example.data.MediaType

@Entity(tableName = "downloads")
data class DownloadEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val sourceUrl: String,
  val streamUrl: String,
  val fileName: String,
  val title: String,
  val thumbnailUrl: String?,
  val resolutionLabel: String,
  val formatContainer: String,
  val mimeType: String,
  val mediaType: String,
  val downloadType: String,
  val status: String,
  val downloadedBytes: Long,
  val totalBytes: Long,
  val speedBytesPerSec: Double,
  val etaSeconds: Long,
  val supportsRange: Boolean,
  val completedSegments: Int,
  val totalSegments: Int,
  val localTempPath: String,
  val outputUri: String?,
  val systemDownloadId: Long?,
  val errorMessage: String?,
  val createdAtMs: Long,
  val updatedAtMs: Long,
) {
  fun toDomain(): DownloadRecord =
    DownloadRecord(
      id = id,
      sourceUrl = sourceUrl,
      streamUrl = streamUrl,
      fileName = fileName,
      title = title,
      thumbnailUrl = thumbnailUrl,
      resolutionLabel = resolutionLabel,
      formatContainer = formatContainer,
      mimeType = mimeType,
      mediaType = runCatching { MediaType.valueOf(mediaType) }.getOrDefault(MediaType.VIDEO),
      downloadType = runCatching { DownloadType.valueOf(downloadType) }.getOrDefault(DownloadType.DIRECT),
      status = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.FAILED),
      downloadedBytes = downloadedBytes,
      totalBytes = totalBytes,
      speedBytesPerSec = speedBytesPerSec,
      etaSeconds = etaSeconds,
      supportsRange = supportsRange,
      completedSegments = completedSegments,
      totalSegments = totalSegments,
      localTempPath = localTempPath,
      outputUri = outputUri,
      systemDownloadId = systemDownloadId,
      errorMessage = errorMessage,
      createdAtMs = createdAtMs,
      updatedAtMs = updatedAtMs,
    )

  companion object {
    fun fromDomain(record: DownloadRecord): DownloadEntity =
      DownloadEntity(
        id = record.id,
        sourceUrl = record.sourceUrl,
        streamUrl = record.streamUrl,
        fileName = record.fileName,
        title = record.title,
        thumbnailUrl = record.thumbnailUrl,
        resolutionLabel = record.resolutionLabel,
        formatContainer = record.formatContainer,
        mimeType = record.mimeType,
        mediaType = record.mediaType.name,
        downloadType = record.downloadType.name,
        status = record.status.name,
        downloadedBytes = record.downloadedBytes,
        totalBytes = record.totalBytes,
        speedBytesPerSec = record.speedBytesPerSec,
        etaSeconds = record.etaSeconds,
        supportsRange = record.supportsRange,
        completedSegments = record.completedSegments,
        totalSegments = record.totalSegments,
        localTempPath = record.localTempPath,
        outputUri = record.outputUri,
        systemDownloadId = record.systemDownloadId,
        errorMessage = record.errorMessage,
        createdAtMs = record.createdAtMs,
        updatedAtMs = record.updatedAtMs,
      )
  }
}

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val title: String,
  val url: String,
  val category: String,
  val createdAtMs: Long,
) {
  fun toDomain(): com.example.data.BookmarkRecord =
    com.example.data.BookmarkRecord(
      id = id,
      title = title,
      url = url,
      category = category,
      createdAtMs = createdAtMs,
    )

  companion object {
    fun fromDomain(record: com.example.data.BookmarkRecord): BookmarkEntity =
      BookmarkEntity(
        id = record.id,
        title = record.title,
        url = record.url,
        category = record.category,
        createdAtMs = record.createdAtMs,
      )
  }
}
