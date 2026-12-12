package com.example.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.database.BookmarkDao
import com.example.database.BookmarkEntity
import com.example.database.DownloadDao
import com.example.database.DownloadEntity
import com.example.downloader.SystemDownloadManagerHelper
import com.example.settings.SettingsRepository
import com.example.storage.MediaStorageManager
import com.example.utils.AppLogger
import com.example.utils.FormatUtils
import com.example.workers.DownloadWorker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

sealed class EnqueueOutcome {
  data class Enqueued(val downloadId: Long) : EnqueueOutcome()
  data class DuplicateFound(val existing: DownloadRecord) : EnqueueOutcome()
  data class Error(val message: String) : EnqueueOutcome()
}

class DownloadRepository(
  private val context: Context,
  private val downloadDao: DownloadDao,
  private val storageManager: MediaStorageManager,
  private val settingsRepository: SettingsRepository,
  private val systemDownloadManagerHelper: SystemDownloadManagerHelper,
) {

  private val workManager: WorkManager by lazy { WorkManager.getInstance(context) }

  val downloads: Flow<List<DownloadRecord>> =
    downloadDao.observeAll().map { entities -> entities.map { it.toDomain() } }

  suspend fun recoverInterruptedDownloads() {
    downloadDao.pauseInterruptedOnStartup(System.currentTimeMillis())
  }

  suspend fun enqueueDownload(
    probe: MediaProbeResult,
    format: MediaFormatOption,
    customFileName: String? = null,
    allowDuplicate: Boolean = false,
  ): EnqueueOutcome {
    if (!FormatUtils.isValidHttpUrl(format.streamUrl)) {
      return EnqueueOutcome.Error("Invalid download stream URL")
    }

    if (!allowDuplicate) {
      val existing = downloadDao.findDuplicate(format.streamUrl, format.resolutionLabel)
      if (existing != null) {
        return EnqueueOutcome.DuplicateFound(existing.toDomain())
      }
    }

    val settings = settingsRepository.settings.first()
    val ext = FormatUtils.guessExtensionFromMime(format.mimeType) ?: "mp4"
    val fileName = FormatUtils.sanitizeFileName(customFileName ?: probe.title, ext)
    val mediaType = if (format.isAudioOnly) MediaType.AUDIO else MediaType.VIDEO

    val useSystemDm = settings.useSystemDownloadManager && format.downloadType == DownloadType.DIRECT
    val initialStatus = DownloadStatus.QUEUED

    val insertedId =
      downloadDao.insert(
        DownloadEntity(
          sourceUrl = probe.sourceUrl,
          streamUrl = format.streamUrl,
          fileName = fileName,
          title = probe.title.ifBlank { fileName },
          thumbnailUrl = probe.thumbnailUrl,
          resolutionLabel = format.resolutionLabel,
          formatContainer = format.formatContainer,
          mimeType = format.mimeType,
          mediaType = mediaType.name,
          downloadType = if (useSystemDm) DownloadType.SYSTEM_DM.name else format.downloadType.name,
          status = initialStatus.name,
          downloadedBytes = 0L,
          totalBytes = format.estimatedBytes,
          speedBytesPerSec = 0.0,
          etaSeconds = -1L,
          supportsRange = probe.supportsRange,
          completedSegments = 0,
          totalSegments = 0,
          localTempPath = "",
          outputUri = null,
          systemDownloadId = null,
          errorMessage = null,
          createdAtMs = System.currentTimeMillis(),
          updatedAtMs = System.currentTimeMillis(),
        )
      )

    val tempFile = storageManager.allocateTempFile(insertedId, fileName)
    downloadDao.getById(insertedId)?.let {
      downloadDao.update(it.copy(localTempPath = tempFile.absolutePath))
    }

    if (useSystemDm) {
      val dmId =
        systemDownloadManagerHelper.enqueue(
          url = format.streamUrl,
          title = probe.title.ifBlank { fileName },
          fileName = fileName,
          mimeType = format.mimeType,
          mediaType = mediaType,
          wifiOnly = settings.wifiOnlyDownloads,
        )
      if (dmId != null) {
        downloadDao.setSystemDownloadId(insertedId, dmId)
        downloadDao.updateStatus(insertedId, DownloadStatus.DOWNLOADING.name, null, System.currentTimeMillis())
        return EnqueueOutcome.Enqueued(insertedId)
      }
    }

    promoteQueuedDownloads()
    return EnqueueOutcome.Enqueued(insertedId)
  }

  suspend fun promoteQueuedDownloads() {
    val settings = settingsRepository.settings.first()
    val maxConcurrent = settings.maxSimultaneousDownloads.coerceIn(1, 5)
    val activeCount = downloadDao.countActiveDownloading()
    val slotsAvailable = (maxConcurrent - activeCount).coerceAtLeast(0)
    if (slotsAvailable == 0) return

    val queued =
      downloadDao.getActiveOrQueued()
        .filter { it.status == DownloadStatus.QUEUED.name }
        .take(slotsAvailable)

    for (item in queued) {
      scheduleWorker(item.id, settings.wifiOnlyDownloads)
    }
  }

  private fun scheduleWorker(downloadId: Long, wifiOnly: Boolean) {
    val constraints =
      Constraints.Builder()
        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .build()

    val request =
      OneTimeWorkRequestBuilder<DownloadWorker>()
        .setInputData(workDataOf(DownloadWorker.KEY_DOWNLOAD_ID to downloadId))
        .setConstraints(constraints)
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .addTag("download_$downloadId")
        .build()

    workManager.enqueueUniqueWork("sv_download_$downloadId", ExistingWorkPolicy.KEEP, request)
    AppLogger.d("DownloadRepo", "Scheduled DownloadWorker for #$downloadId")
  }

  suspend fun pauseDownload(downloadId: Long) {
    downloadDao.updateStatus(downloadId, DownloadStatus.PAUSED.name, null, System.currentTimeMillis())
    workManager.cancelUniqueWork("sv_download_$downloadId")
    promoteQueuedDownloads()
  }

  suspend fun resumeDownload(downloadId: Long) {
    val entity = downloadDao.getById(downloadId) ?: return
    if (entity.status == DownloadStatus.COMPLETED.name) return
    downloadDao.updateStatus(downloadId, DownloadStatus.QUEUED.name, null, System.currentTimeMillis())
    promoteQueuedDownloads()
  }

  suspend fun retryDownload(downloadId: Long) {
    val entity = downloadDao.getById(downloadId) ?: return
    downloadDao.updateStatus(downloadId, DownloadStatus.QUEUED.name, null, System.currentTimeMillis())
    if (entity.status == DownloadStatus.FAILED.name || entity.status == DownloadStatus.CANCELED.name) {
      promoteQueuedDownloads()
    }
  }

  suspend fun cancelDownload(downloadId: Long) {
    val entity = downloadDao.getById(downloadId)
    downloadDao.updateStatus(downloadId, DownloadStatus.CANCELED.name, "Canceled by user", System.currentTimeMillis())
    workManager.cancelUniqueWork("sv_download_$downloadId")
    entity?.systemDownloadId?.let { systemDownloadManagerHelper.remove(it) }
    if (!entity?.localTempPath.isNullOrBlank()) {
      runCatching { File(entity!!.localTempPath).delete() }
    }
    promoteQueuedDownloads()
  }

  suspend fun deleteDownloadRecord(downloadId: Long, deleteOutputFile: Boolean = false) {
    val entity = downloadDao.getById(downloadId)
    workManager.cancelUniqueWork("sv_download_$downloadId")
    entity?.systemDownloadId?.let { systemDownloadManagerHelper.remove(it) }
    if (!entity?.localTempPath.isNullOrBlank()) {
      runCatching { File(entity!!.localTempPath).delete() }
    }
    if (deleteOutputFile && !entity?.outputUri.isNullOrBlank()) {
      runCatching {
        context.contentResolver.delete(android.net.Uri.parse(entity!!.outputUri), null, null)
      }
    }
    downloadDao.deleteById(downloadId)
    promoteQueuedDownloads()
  }

  suspend fun clearHistory() {
    downloadDao.clearHistory()
  }
}

class BookmarkRepository(private val bookmarkDao: BookmarkDao) {
  val bookmarks: Flow<List<BookmarkRecord>> =
    bookmarkDao.observeAll().map { list -> list.map { it.toDomain() } }

  suspend fun ensureDefaultBookmarks() {
    if (bookmarkDao.count() > 0) return
    val defaults =
      listOf(
        BookmarkEntity(
          title = "Internet Archive — Movies",
          url = "https://archive.org/details/movies",
          category = "Public Domain",
          createdAtMs = System.currentTimeMillis(),
        ),
        BookmarkEntity(
          title = "Internet Archive — Audio",
          url = "https://archive.org/details/audio",
          category = "Creative Commons",
          createdAtMs = System.currentTimeMillis() - 1000L,
        ),
        BookmarkEntity(
          title = "Wikimedia Commons Media",
          url = "https://commons.wikimedia.org/wiki/Commons:Featured_media/Video",
          category = "Open Media",
          createdAtMs = System.currentTimeMillis() - 2000L,
        ),
        BookmarkEntity(
          title = "Blender Open Movies",
          url = "https://studio.blender.org/films/",
          category = "Creative Commons",
          createdAtMs = System.currentTimeMillis() - 3000L,
        ),
      )
    bookmarkDao.insertAll(defaults)
  }

  suspend fun addBookmark(title: String, url: String, category: String = "Saved") {
    if (bookmarkDao.findByUrl(url) != null) return
    bookmarkDao.insert(
      BookmarkEntity(
        title = title.ifBlank { url },
        url = url,
        category = category,
        createdAtMs = System.currentTimeMillis(),
      )
    )
  }

  suspend fun removeBookmark(id: Long) {
    bookmarkDao.deleteById(id)
  }
}
