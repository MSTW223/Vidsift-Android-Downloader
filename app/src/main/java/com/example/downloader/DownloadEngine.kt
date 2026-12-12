package com.example.downloader

import android.content.Context
import com.example.data.DownloadRecord
import com.example.data.DownloadType
import com.example.network.HlsDashManifestAdapter
import com.example.network.NetworkClient
import com.example.utils.AppLogger
import com.example.utils.StorageSpaceUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class DownloadProgressUpdate(
  val downloadedBytes: Long,
  val totalBytes: Long,
  val speedBytesPerSec: Double,
  val etaSeconds: Long,
  val supportsRange: Boolean,
  val completedSegments: Int,
  val totalSegments: Int,
)

sealed class DownloadExecutionResult {
  data class Completed(val finalBytes: Long, val outputFile: File) : DownloadExecutionResult()
  data class Paused(val downloadedBytes: Long, val completedSegments: Int) : DownloadExecutionResult()
  data object Canceled : DownloadExecutionResult()
  data class Failed(val reason: String, val isRetryable: Boolean = true) : DownloadExecutionResult()
}

class DownloadEngine(
  private val context: Context,
  private val client: OkHttpClient = NetworkClient.okHttpClient,
) {

  suspend fun executeDownload(
    record: DownloadRecord,
    tempFile: File,
    shouldPause: () -> Boolean,
    shouldCancel: () -> Boolean,
    onProgress: suspend (DownloadProgressUpdate) -> Unit,
  ): DownloadExecutionResult = withContext(Dispatchers.IO) {
    tempFile.parentFile?.mkdirs()

    if (!StorageSpaceUtils.hasEnoughSpace(context, record.totalBytes.coerceAtLeast(0L), tempFile.parentFile)) {
      return@withContext DownloadExecutionResult.Failed(
        reason = "Insufficient device storage space available for this download.",
        isRetryable = false,
      )
    }

    return@withContext when (record.downloadType) {
      DownloadType.HLS -> downloadHlsStream(record, tempFile, shouldPause, shouldCancel, onProgress)
      DownloadType.DASH -> downloadDashStream(record, tempFile, shouldPause, shouldCancel, onProgress)
      DownloadType.DIRECT, DownloadType.SYSTEM_DM ->
        downloadDirectHttp(
          url = record.streamUrl,
          knownTotalBytes = record.totalBytes,
          tempFile = tempFile,
          refererUrl = record.sourceUrl.takeIf { it.isNotBlank() && it != record.streamUrl },
          shouldPause = shouldPause,
          shouldCancel = shouldCancel,
          onProgress = onProgress,
        )
    }
  }

  private suspend fun downloadDirectHttp(
    url: String,
    knownTotalBytes: Long,
    tempFile: File,
    refererUrl: String? = null,
    shouldPause: () -> Boolean,
    shouldCancel: () -> Boolean,
    onProgress: suspend (DownloadProgressUpdate) -> Unit,
  ): DownloadExecutionResult {
    var existingBytes = if (tempFile.exists()) tempFile.length() else 0L
    if (knownTotalBytes > 0L && existingBytes == knownTotalBytes) {
      return DownloadExecutionResult.Completed(existingBytes, tempFile)
    }
    if (knownTotalBytes > 0L && existingBytes > knownTotalBytes) {
      tempFile.delete()
      existingBytes = 0L
    }

    val requestBuilder = Request.Builder().url(url).get()
    if (!refererUrl.isNullOrBlank()) {
      requestBuilder.header("Referer", refererUrl)
    }
    if (existingBytes > 0L) {
      requestBuilder.header("Range", "bytes=$existingBytes-")
    }

    return try {
      client.newCall(requestBuilder.build()).execute().use { response ->
        if (response.code == 416) {
          // Range invalid or file changed on server: restart cleanly
          tempFile.delete()
          return downloadDirectHttp(url, -1L, tempFile, refererUrl, shouldPause, shouldCancel, onProgress)
        }

        if (!response.isSuccessful && response.code != 206) {
          return DownloadExecutionResult.Failed(
            reason = "Server returned HTTP ${response.code} ${response.message}",
            isRetryable = response.code in listOf(408, 429, 500, 502, 503, 504),
          )
        }

        val isPartial = response.code == 206
        val supportsRange =
          isPartial ||
            response.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true

        if (!isPartial && existingBytes > 0L) {
          // Server ignored Range header and returned full 200 OK
          tempFile.delete()
          existingBytes = 0L
        }

        val body = response.body ?: return DownloadExecutionResult.Failed("Empty response body from server")
        val contentLength = body.contentLength()
        val totalBytes =
          if (isPartial) {
            val rangeHeader = response.header("Content-Range")
            val fromRange = rangeHeader?.substringAfterLast('/')?.toLongOrNull()
            fromRange ?: if (contentLength > 0L) existingBytes + contentLength else -1L
          } else {
            if (contentLength > 0L) contentLength else knownTotalBytes
          }

        if (!StorageSpaceUtils.hasEnoughSpace(context, (totalBytes - existingBytes).coerceAtLeast(0L), tempFile.parentFile)) {
          return DownloadExecutionResult.Failed(
            reason = "Insufficient storage space to complete download.",
            isRetryable = false,
          )
        }

        val buffer = ByteArray(32 * 1024)
        var downloaded = existingBytes
        var lastEmitTimeMs = System.currentTimeMillis()
        var lastEmitBytes = downloaded
        var emaSpeedBytesPerSec = 0.0
        var lastSpaceCheckBytes = downloaded

        FileOutputStream(tempFile, isPartial).use { output ->
          body.byteStream().use { input ->
            while (true) {
              if (shouldCancel()) {
                output.flush()
                tempFile.delete()
                return DownloadExecutionResult.Canceled
              }
              if (shouldPause()) {
                output.flush()
                return DownloadExecutionResult.Paused(downloaded, 0)
              }

              val read = input.read(buffer)
              if (read == -1) break
              output.write(buffer, 0, read)
              downloaded += read

              // Periodic storage space check every 5 MB
              if (downloaded - lastSpaceCheckBytes >= 5L * 1024L * 1024L) {
                lastSpaceCheckBytes = downloaded
                if (!StorageSpaceUtils.hasEnoughSpace(context, 1024L * 1024L, tempFile.parentFile)) {
                  output.flush()
                  return DownloadExecutionResult.Failed(
                    reason = "Device storage became full during download.",
                    isRetryable = false,
                  )
                }
              }

              val now = System.currentTimeMillis()
              val elapsedMs = now - lastEmitTimeMs
              if (elapsedMs >= 350L) {
                val deltaBytes = downloaded - lastEmitBytes
                val instantSpeed = (deltaBytes * 1000.0) / elapsedMs.coerceAtLeast(1L)
                emaSpeedBytesPerSec =
                  if (emaSpeedBytesPerSec <= 0.0) instantSpeed else (0.35 * instantSpeed + 0.65 * emaSpeedBytesPerSec)
                val etaSec =
                  if (totalBytes > downloaded && emaSpeedBytesPerSec > 1.0) {
                    ((totalBytes - downloaded) / emaSpeedBytesPerSec).toLong()
                  } else {
                    -1L
                  }
                onProgress(
                  DownloadProgressUpdate(
                    downloadedBytes = downloaded,
                    totalBytes = totalBytes,
                    speedBytesPerSec = emaSpeedBytesPerSec,
                    etaSeconds = etaSec,
                    supportsRange = supportsRange,
                    completedSegments = 0,
                    totalSegments = 0,
                  )
                )
                lastEmitTimeMs = now
                lastEmitBytes = downloaded
              }
            }
            output.flush()
          }
        }

        if (totalBytes > 0L && downloaded < totalBytes) {
          return DownloadExecutionResult.Failed(
            reason = "Stream closed prematurely after $downloaded of $totalBytes bytes.",
            isRetryable = true,
          )
        }

        val finalTotal = if (totalBytes > 0L) totalBytes else downloaded
        onProgress(
          DownloadProgressUpdate(
            downloadedBytes = downloaded,
            totalBytes = finalTotal,
            speedBytesPerSec = 0.0,
            etaSeconds = 0L,
            supportsRange = supportsRange,
            completedSegments = 1,
            totalSegments = 1,
          )
        )
        DownloadExecutionResult.Completed(downloaded, tempFile)
      }
    } catch (e: IOException) {
      AppLogger.e("DownloadEngine", "Network I/O interrupted for $url", e)
      DownloadExecutionResult.Failed(
        reason = e.message ?: "Network connection interrupted.",
        isRetryable = true,
      )
    } catch (e: Exception) {
      AppLogger.e("DownloadEngine", "Unexpected error downloading $url", e)
      DownloadExecutionResult.Failed(
        reason = e.message ?: "Download failed unexpectedly.",
        isRetryable = false,
      )
    }
  }

  private suspend fun downloadHlsStream(
    record: DownloadRecord,
    tempFile: File,
    shouldPause: () -> Boolean,
    shouldCancel: () -> Boolean,
    onProgress: suspend (DownloadProgressUpdate) -> Unit,
  ): DownloadExecutionResult {
    return try {
      val refererUrl = record.sourceUrl.takeIf { it.isNotBlank() && it != record.streamUrl }
      var playlistUrl = record.streamUrl
      var playlistText = fetchText(playlistUrl, refererUrl)

      // If master playlist was passed directly, resolve first variant
      if (playlistText.contains("#EXT-X-STREAM-INF")) {
        val nextUri =
          playlistText.lines()
            .map { it.trim() }
            .dropWhile { !it.startsWith("#EXT-X-STREAM-INF") }
            .drop(1)
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
            ?: return DownloadExecutionResult.Failed("Master HLS playlist contains no playable variants.")
        playlistUrl = HlsDashManifestAdapter.resolveRelativeUrl(playlistUrl, nextUri)
        playlistText = fetchText(playlistUrl, refererUrl)
      }

      val lines = playlistText.lines().map { it.trim() }.filter { it.isNotEmpty() }
      val hasDrm =
        lines.any {
          (it.startsWith("#EXT-X-KEY") || it.startsWith("#EXT-X-SESSION-KEY")) &&
            !it.contains("METHOD=NONE", ignoreCase = true)
        }
      if (hasDrm) {
        return DownloadExecutionResult.Failed(
          reason = "Encrypted/DRM HLS streams are not supported.",
          isRetryable = false,
        )
      }

      val initMapUri =
        lines.firstOrNull { it.startsWith("#EXT-X-MAP:") }
          ?.let { Regex("""URI="([^"]+)"""").find(it)?.groupValues?.getOrNull(1) }
          ?.let { HlsDashManifestAdapter.resolveRelativeUrl(playlistUrl, it) }

      val segments = mutableListOf<String>()
      if (initMapUri != null) segments.add(initMapUri)
      for (line in lines) {
        if (!line.startsWith("#")) {
          segments.add(HlsDashManifestAdapter.resolveRelativeUrl(playlistUrl, line))
        }
      }

      if (segments.isEmpty()) {
        return DownloadExecutionResult.Failed("No media segments found in HLS playlist.")
      }

      val startIndex = record.completedSegments.coerceIn(0, segments.size)
      if (startIndex == 0 && tempFile.exists()) {
        tempFile.delete()
      }

      var downloadedBytes = if (tempFile.exists()) tempFile.length() else 0L
      val startTimeMs = System.currentTimeMillis()
      var bytesThisRun = 0L

      FileOutputStream(tempFile, startIndex > 0).use { out ->
        for (idx in startIndex until segments.size) {
          if (shouldCancel()) {
            out.flush()
            tempFile.delete()
            return DownloadExecutionResult.Canceled
          }
          if (shouldPause()) {
            out.flush()
            return DownloadExecutionResult.Paused(downloadedBytes, idx)
          }

          val segBytes = fetchBytes(segments[idx], refererUrl)
          out.write(segBytes)
          downloadedBytes += segBytes.size
          bytesThisRun += segBytes.size

          val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000.0).coerceAtLeast(0.1)
          val speed = bytesThisRun / elapsedSec
          val avgSegBytes = downloadedBytes.toDouble() / (idx + 1).coerceAtLeast(1)
          val remainingBytes = ((segments.size - (idx + 1)) * avgSegBytes).toLong()
          val eta = if (speed > 1.0) (remainingBytes / speed).toLong() else -1L

          onProgress(
            DownloadProgressUpdate(
              downloadedBytes = downloadedBytes,
              totalBytes = (avgSegBytes * segments.size).toLong(),
              speedBytesPerSec = speed,
              etaSeconds = eta,
              supportsRange = true,
              completedSegments = idx + 1,
              totalSegments = segments.size,
            )
          )
        }
        out.flush()
      }

      DownloadExecutionResult.Completed(downloadedBytes, tempFile)
    } catch (e: IOException) {
      AppLogger.e("DownloadEngine", "HLS download interrupted", e)
      DownloadExecutionResult.Failed(e.message ?: "HLS network error", isRetryable = true)
    } catch (e: Exception) {
      AppLogger.e("DownloadEngine", "HLS download failed", e)
      DownloadExecutionResult.Failed(e.message ?: "HLS download failed", isRetryable = false)
    }
  }

  private suspend fun downloadDashStream(
    record: DownloadRecord,
    tempFile: File,
    shouldPause: () -> Boolean,
    shouldCancel: () -> Boolean,
    onProgress: suspend (DownloadProgressUpdate) -> Unit,
  ): DownloadExecutionResult {
    // If DASH probe resolved a direct BaseURL media file, download via HTTP Range engine directly!
    return if (!record.streamUrl.lowercase().contains(".mpd")) {
      val refererUrl = record.sourceUrl.takeIf { it.isNotBlank() && it != record.streamUrl }
      downloadDirectHttp(record.streamUrl, record.totalBytes, tempFile, refererUrl, shouldPause, shouldCancel, onProgress)
    } else {
      DownloadExecutionResult.Failed(
        reason = "Segmented DASH MPD without single BaseURL requires live streaming playback.",
        isRetryable = false,
      )
    }
  }

  private fun fetchText(url: String, refererUrl: String? = null): String {
    val req =
      Request.Builder()
        .url(url)
        .apply { if (!refererUrl.isNullOrBlank()) header("Referer", refererUrl) }
        .get()
        .build()
    client.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} fetching $url")
      return resp.body?.string().orEmpty()
    }
  }

  private fun fetchBytes(url: String, refererUrl: String? = null): ByteArray {
    val req =
      Request.Builder()
        .url(url)
        .apply { if (!refererUrl.isNullOrBlank()) header("Referer", refererUrl) }
        .get()
        .build()
    client.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} fetching segment")
      return resp.body?.bytes() ?: ByteArray(0)
    }
  }
}
