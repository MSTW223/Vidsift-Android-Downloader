package com.example.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.ads.RewardManager
import com.example.analytics.AnalyticsManager
import com.example.database.BookmarkDao
import com.example.database.BookmarkEntity
import com.example.database.DownloadDao
import com.example.database.DownloadEntity
import com.example.downloader.SystemDownloadManagerHelper
import com.example.platforms.PlatformDownloadCapability
import com.example.settings.SettingsRepository
import com.example.storage.MediaStorageManager
import com.example.utils.AppLogger
import com.example.utils.FormatUtils
import com.example.workers.DownloadWorker
import kotlinx.coroutines.CancellationException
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
  private val rewardManager: RewardManager? = null,
  private val analyticsManager: AnalyticsManager? = null,
) {

  private val workManager: WorkManager by lazy { WorkManager.getInstance(context) }

  val downloads: Flow<List<DownloadRecord>> =
    downloadDao.observeAll().map { entities -> entities.map { it.toDomain() } }

  suspend fun recoverInterruptedDownloads() {
    runCatching { downloadDao.pauseInterruptedOnStartup(System.currentTimeMillis()) }
      .onFailure { AppLogger.w("DownloadRepo", "recoverInterruptedDownloads failed: ${it.message}") }
  }

  suspend fun enqueueDownload(
    probe: MediaProbeResult,
    format: MediaFormatOption,
    customFileName: String? = null,
    allowDuplicate: Boolean = false,
  ): EnqueueOutcome {
    if (!probe.isSupported ||
      probe.isDrmProtected ||
      (probe.capability != null && probe.capability != PlatformDownloadCapability.Supported)
    ) {
      return EnqueueOutcome.Error(probe.unsupportedReason ?: "This link cannot be downloaded")
    }

    if (!FormatUtils.isValidHttpUrl(format.streamUrl)) {
      return EnqueueOutcome.Error("Invalid download stream URL")
    }

    if (format.mimeType.contains("html", ignoreCase = true) || format.mimeType.contains("xhtml", ignoreCase = true)) {
      return EnqueueOutcome.Error("Resolved resource is a web page, not a downloadable media stream")
    }

    if (probe.socialPlatformId != null && format.streamUrl.trim().equals(probe.sourceUrl.trim(), ignoreCase = true)) {
      return EnqueueOutcome.Error("Stream URL points to the post page rather than a playable media file")
    }

    var insertedId = -1L
    return try {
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

      insertedId =
        downloadDao.insert(
          DownloadEntity(
            sourceUrl = probe.sourceUrl.ifBlank { format.streamUrl },
            streamUrl = format.streamUrl,
            fileName = fileName,
            title = probe.title.ifBlank { fileName },
            thumbnailUrl = probe.thumbnailUrl,
            resolutionLabel = format.resolutionLabel.ifBlank { "Default" },
            formatContainer = format.formatContainer.ifBlank { ext.uppercase() },
            mimeType = format.mimeType.ifBlank { "video/mp4" },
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
          analyticsManager?.logDownloadStarted(mediaType, DownloadType.SYSTEM_DM, probe)
          return EnqueueOutcome.Enqueued(insertedId)
        }
      }

      analyticsManager?.logDownloadStarted(mediaType, format.downloadType, probe)
      promoteQueuedDownloads()
      EnqueueOutcome.Enqueued(insertedId)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppLogger.e("DownloadRepo", "Failed to enqueue download", e)
      if (insertedId > 0L) {
        runCatching { downloadDao.deleteById(insertedId) }
      }
      EnqueueOutcome.Error("Could not enqueue download: ${e.message ?: e.javaClass.simpleName}")
    }
  }

  suspend fun promoteQueuedDownloads() {
    try {
      val settings = settingsRepository.settings.first()
      val extraSlots = rewardManager?.effectiveExtraConcurrentSlots() ?: 0
      val maxConcurrent = (settings.maxSimultaneousDownloads.coerceIn(1, 5) + extraSlots).coerceAtMost(8)
      val activeCount = downloadDao.countActiveDownloading()
      val slotsAvailable = (maxConcurrent - activeCount).coerceAtLeast(0)
      if (slotsAvailable == 0) return

      val queuedCandidates =
        downloadDao.getActiveOrQueued()
          .filter { it.status == DownloadStatus.QUEUED.name }
      val prioritized =
        if (rewardManager?.isQueuePriorityActive() == true) {
          // Promote newly added or smaller quick-complete downloads ahead of older stalled queue entries
          queuedCandidates.sortedByDescending { it.createdAtMs }
        } else {
          queuedCandidates
        }
      val queued = prioritized.take(slotsAvailable)

      for (item in queued) {
        scheduleWorker(item.id, settings.wifiOnlyDownloads)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppLogger.w("DownloadRepo", "promoteQueuedDownloads failed: ${e.message}")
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
    try {
      downloadDao.updateStatus(downloadId, DownloadStatus.PAUSED.name, null, System.currentTimeMillis())
      runCatching { workManager.cancelUniqueWork("sv_download_$downloadId") }
      promoteQueuedDownloads()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppLogger.w("DownloadRepo", "pauseDownload failed: ${e.message}")
    }
  }

  suspend fun resumeDownload(downloadId: Long) {
    try {
      val entity = downloadDao.getById(downloadId) ?: return
      if (entity.status == DownloadStatus.COMPLETED.name) return
      downloadDao.updateStatus(downloadId, DownloadStatus.QUEUED.name, null, System.currentTimeMillis())
      promoteQueuedDownloads()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppLogger.w("DownloadRepo", "resumeDownload failed: ${e.message}")
    }
  }

  suspend fun retryDownload(downloadId: Long) {
    try {
      val entity = downloadDao.getById(downloadId) ?: return
      downloadDao.updateStatus(downloadId, DownloadStatus.QUEUED.name, null, System.currentTimeMillis())
      if (entity.status == DownloadStatus.FAILED.name || entity.status == DownloadStatus.CANCELED.name) {
        promoteQueuedDownloads()
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppLogger.w("DownloadRepo", "retryDownload failed: ${e.message}")
    }
  }

  suspend fun cancelDownload(downloadId: Long) {
    try {
      val entity = downloadDao.getById(downloadId)
      downloadDao.updateStatus(downloadId, DownloadStatus.CANCELED.name, "Canceled by user", System.currentTimeMillis())
      runCatching { workManager.cancelUniqueWork("sv_download_$downloadId") }
      entity?.systemDownloadId?.let { runCatching { systemDownloadManagerHelper.remove(it) } }
      if (!entity?.localTempPath.isNullOrBlank()) {
        runCatching { File(entity!!.localTempPath).delete() }
      }
      promoteQueuedDownloads()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppLogger.w("DownloadRepo", "cancelDownload failed: ${e.message}")
    }
  }

  suspend fun deleteDownloadRecord(downloadId: Long, deleteOutputFile: Boolean = false) {
    try {
      val entity = downloadDao.getById(downloadId)
      runCatching { workManager.cancelUniqueWork("sv_download_$downloadId") }
      entity?.systemDownloadId?.let { runCatching { systemDownloadManagerHelper.remove(it) } }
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
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppLogger.w("DownloadRepo", "deleteDownloadRecord failed: ${e.message}")
    }
  }

  suspend fun clearHistory() {
    runCatching { downloadDao.clearHistory() }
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
