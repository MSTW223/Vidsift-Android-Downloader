package com.example.workers

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.StreamVaultApplication
import com.example.data.DownloadStatus
import com.example.downloader.DownloadExecutionResult
import com.example.utils.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class DownloadWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  companion object {
    const val KEY_DOWNLOAD_ID = "download_id"
  }

  override suspend fun doWork(): Result {
    val downloadId = inputData.getLong(KEY_DOWNLOAD_ID, -1L)
    if (downloadId <= 0L) return Result.failure()

    val container = (applicationContext as StreamVaultApplication).container
    val dao = container.database.downloadDao()
    val notificationManager = container.notificationManager
    val storageManager = container.storageManager
    val engine = container.downloadEngine

    return try {
      val settings = container.settingsRepository.settings.first()
      val entity = dao.getById(downloadId) ?: return Result.failure()
    var record = entity.toDomain()

    if (record.status == DownloadStatus.PAUSED || record.status == DownloadStatus.CANCELED || record.status == DownloadStatus.COMPLETED) {
      return Result.success()
    }

    val tempFile =
      if (record.localTempPath.isNotBlank()) {
        File(record.localTempPath)
      } else {
        storageManager.allocateTempFile(downloadId, record.fileName).also { allocated ->
          dao.update(entity.copy(localTempPath = allocated.absolutePath))
          record = record.copy(localTempPath = allocated.absolutePath)
        }
      }

    dao.updateStatus(downloadId, DownloadStatus.DOWNLOADING.name, null, System.currentTimeMillis())

    runCatching {
      setForeground(createForegroundInfo(downloadId, record.title, record.downloadedBytes, record.totalBytes, 0.0, -1L))
    }.onFailure {
      AppLogger.w("DownloadWorker", "Foreground promotion skipped/deferred: ${it.message}")
    }

    val pauseRequested = AtomicBoolean(false)
    val cancelRequested = AtomicBoolean(false)

    val execResult =
      coroutineScope {
        val statusObserverJob =
          launch {
            dao.observeById(downloadId).collect { latest ->
              val status = latest?.status
              if (status == DownloadStatus.PAUSED.name) pauseRequested.set(true)
              if (status == DownloadStatus.CANCELED.name) cancelRequested.set(true)
            }
          }
        try {
          engine.executeDownload(
            record = record,
            tempFile = tempFile,
            shouldPause = { pauseRequested.get() || isStopped },
            shouldCancel = { cancelRequested.get() },
            onProgress = { progress ->
          dao.updateProgress(
            id = downloadId,
            status = DownloadStatus.DOWNLOADING.name,
            downloadedBytes = progress.downloadedBytes,
            totalBytes = progress.totalBytes,
            speedBytesPerSec = progress.speedBytesPerSec,
            etaSeconds = progress.etaSeconds,
            supportsRange = progress.supportsRange,
            completedSegments = progress.completedSegments,
            totalSegments = progress.totalSegments,
            updatedAtMs = System.currentTimeMillis(),
          )
                runCatching {
                  setForegroundAsync(
                    createForegroundInfo(
                      downloadId = downloadId,
                      title = record.title,
                      downloaded = progress.downloadedBytes,
                      total = progress.totalBytes,
                      speed = progress.speedBytesPerSec,
                      eta = progress.etaSeconds,
                    )
                  )
                }
              },
            )
        } finally {
          statusObserverJob.cancel()
        }
      }

    val outcome =
      when (execResult) {
        is DownloadExecutionResult.Completed -> {
          val committed =
            storageManager.commitCompletedFile(
              tempFile = execResult.outputFile,
              desiredFileName = record.fileName,
              mimeType = record.mimeType,
              mediaType = record.mediaType,
              safFolderUri = settings.safFolderUri,
            )
          committed.fold(
            onSuccess = { savedUri ->
              dao.markCompleted(
                id = downloadId,
                outputUri = savedUri.toString(),
                finalBytes = execResult.finalBytes,
                updatedAtMs = System.currentTimeMillis(),
              )
              notificationManager.notifyCompleted(downloadId, record.title)
              container.analyticsManager.logDownloadCompleted(
                mediaType = record.mediaType,
                downloadType = record.downloadType,
                finalBytes = execResult.finalBytes,
              )
              AppLogger.d("DownloadWorker", "Completed #$downloadId -> $savedUri")
              Result.success(workDataOf(KEY_DOWNLOAD_ID to downloadId))
            },
            onFailure = { err ->
              val msg = err.message ?: "Failed saving downloaded file"
              dao.updateStatus(downloadId, DownloadStatus.FAILED.name, msg, System.currentTimeMillis())
              notificationManager.notifyFailed(downloadId, record.title, msg)
              container.analyticsManager.logDownloadFailed(
                mediaType = record.mediaType,
                downloadType = record.downloadType,
                rawReason = "storage",
              )
              Result.failure()
            },
          )
        }
        is DownloadExecutionResult.Paused -> {
          dao.updateProgress(
            id = downloadId,
            status = DownloadStatus.PAUSED.name,
            downloadedBytes = execResult.downloadedBytes,
            totalBytes = record.totalBytes,
            speedBytesPerSec = 0.0,
            etaSeconds = -1L,
            supportsRange = record.supportsRange,
            completedSegments = execResult.completedSegments,
            totalSegments = record.totalSegments,
            updatedAtMs = System.currentTimeMillis(),
          )
          Result.success()
        }
        DownloadExecutionResult.Canceled -> {
          dao.updateStatus(downloadId, DownloadStatus.CANCELED.name, "Canceled by user", System.currentTimeMillis())
          Result.success()
        }
        is DownloadExecutionResult.Failed -> {
          dao.updateStatus(downloadId, DownloadStatus.FAILED.name, execResult.reason, System.currentTimeMillis())
          notificationManager.notifyFailed(downloadId, record.title, execResult.reason)
          container.analyticsManager.logDownloadFailed(
            mediaType = record.mediaType,
            downloadType = record.downloadType,
            rawReason = execResult.reason,
          )
          Result.failure()
        }
      }

      container.downloadRepository.promoteQueuedDownloads()
      outcome
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppLogger.e("DownloadWorker", "Unexpected failure on #$downloadId", e)
      runCatching {
        dao.updateStatus(
          downloadId,
          DownloadStatus.FAILED.name,
          e.message ?: "Download worker error",
          System.currentTimeMillis(),
        )
      }
      runCatching { notificationManager.notifyFailed(downloadId, "Download", e.message ?: "Download failed") }
      runCatching {
        container.analyticsManager.logDownloadFailed(
          mediaType = com.example.data.MediaType.VIDEO,
          downloadType = com.example.data.DownloadType.DIRECT,
          rawReason = "worker",
        )
      }
      runCatching { container.downloadRepository.promoteQueuedDownloads() }
      Result.failure()
    }
  }

  private fun createForegroundInfo(
    downloadId: Long,
    title: String,
    downloaded: Long,
    total: Long,
    speed: Double,
    eta: Long,
  ): ForegroundInfo {
    val notification =
      (applicationContext as StreamVaultApplication).container.notificationManager
        .buildProgressNotification(downloadId, title, downloaded, total, speed, eta)
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ForegroundInfo(
        downloadId.toInt(),
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
      )
    } else {
      ForegroundInfo(downloadId.toInt(), notification)
    }
  }
}
