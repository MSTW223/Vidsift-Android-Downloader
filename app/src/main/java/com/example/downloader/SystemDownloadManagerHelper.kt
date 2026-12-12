package com.example.downloader

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.example.data.MediaType
import com.example.utils.AppLogger
import com.example.utils.FormatUtils

class SystemDownloadManagerHelper(private val context: Context) {

  private val systemDm: DownloadManager?
    get() = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager

  fun enqueue(
    url: String,
    title: String,
    fileName: String,
    mimeType: String,
    mediaType: MediaType,
    wifiOnly: Boolean,
  ): Long? {
    val dm = systemDm ?: return null
    return try {
      val cleanName = FormatUtils.sanitizeFileName(fileName, FormatUtils.guessExtensionFromMime(mimeType) ?: "mp4")
      val dir =
        when (mediaType) {
          MediaType.VIDEO -> Environment.DIRECTORY_MOVIES
          MediaType.AUDIO -> Environment.DIRECTORY_MUSIC
        }
      val request =
        DownloadManager.Request(Uri.parse(url))
          .setTitle(title)
          .setDescription("StreamVault Download")
          .setMimeType(mimeType)
          .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
          .setDestinationInExternalPublicDir(dir, "StreamVault/$cleanName")
          .setAllowedOverMetered(!wifiOnly)
          .setAllowedOverRoaming(!wifiOnly)
      dm.enqueue(request)
    } catch (e: Exception) {
      AppLogger.e("SystemDM", "Failed enqueueing via Android DownloadManager", e)
      null
    }
  }

  fun queryStatus(systemDownloadId: Long): SystemDmProgress? {
    val dm = systemDm ?: return null
    val query = DownloadManager.Query().setFilterById(systemDownloadId)
    return runCatching {
      dm.query(query)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        val bytesSoFar = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
        val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
        val localUri = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
        SystemDmProgress(status, bytesSoFar, total, localUri)
      }
    }.getOrNull()
  }

  fun remove(systemDownloadId: Long) {
    runCatching { systemDm?.remove(systemDownloadId) }
  }
}

data class SystemDmProgress(
  val status: Int,
  val bytesDownloaded: Long,
  val totalBytes: Long,
  val localUri: String?,
)
