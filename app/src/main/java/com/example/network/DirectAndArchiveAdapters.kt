package com.example.network

import android.net.Uri
import com.example.data.DownloadType
import com.example.data.MediaFormatOption
import com.example.data.MediaPlatform
import com.example.data.MediaProbeResult
import com.example.data.ProbeFailureKind
import com.example.utils.AppLogger
import com.example.utils.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale

class ArchiveOrgSourceAdapter(
  private val api: InternetArchiveApi = NetworkClient.archiveApi,
  private val client: OkHttpClient = NetworkClient.okHttpClient,
) : MediaSourceAdapter {

  override val name: String = "Internet Archive (Public / CC Media)"

  override fun canHandle(url: String): Boolean {
    val host = Uri.parse(url).host?.lowercase(Locale.US) ?: return false
    return (host == "archive.org" || host.endsWith(".archive.org")) &&
      url.contains("/details/", ignoreCase = true)
  }

  override suspend fun probe(url: String): MediaProbeResult = withContext(Dispatchers.IO) {
    val pathSegments = Uri.parse(url).pathSegments
    val detailsIdx = pathSegments.indexOfFirst { it.equals("details", ignoreCase = true) }
    val identifier =
      if (detailsIdx >= 0 && detailsIdx + 1 < pathSegments.size) {
        pathSegments[detailsIdx + 1]
      } else {
        return@withContext MediaProbeResult(
          sourceUrl = url,
          title = "Archive.org Item",
          adapterName = name,
          isSupported = false,
          unsupportedReason = "Could not extract Internet Archive item identifier from URL.",
          platform = MediaPlatform.INTERNET_ARCHIVE,
          failureKind = ProbeFailureKind.INVALID_URL,
        )
      }

    val metadata = api.getMetadata(identifier)
    val title = metadata.metadata?.title ?: identifier
    val files = metadata.files.orEmpty()

    val mediaFormats =
      files.mapNotNull { entry ->
        val fileName = entry.name ?: return@mapNotNull null
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        val isVideo = ext in setOf("mp4", "webm", "mkv", "mov")
        val isAudio = ext in setOf("mp3", "m4a", "flac", "ogg", "wav")
        if (!isVideo && !isAudio) return@mapNotNull null

        val height = entry.height?.toIntOrNull() ?: 0
        val width = entry.width?.toIntOrNull() ?: 0
        val bytes = entry.size?.toLongOrNull() ?: -1L
        val mime = FormatUtils.guessMimeFromExtension(fileName)
        val label =
          if (isAudio) {
            "Audio (${ext.uppercase(Locale.US)})"
          } else {
            HlsDashManifestAdapter.mapResolutionLabel(height, width, isAudioOnly = false)
          }
        val downloadUrl = "https://archive.org/download/$identifier/${Uri.encode(fileName, "/")}"

        MediaFormatOption(
          id = "ia_${fileName.hashCode()}",
          resolutionLabel = label,
          heightPx = height,
          widthPx = width,
          formatContainer = ext.uppercase(Locale.US),
          videoCodec = entry.format,
          audioAvailable = true,
          isAudioOnly = isAudio,
          downloadType = DownloadType.DIRECT,
          estimatedBytes = bytes,
          streamUrl = downloadUrl,
          mimeType = mime,
        )
      }
        .sortedByDescending { it.heightPx }

    MediaProbeResult(
      sourceUrl = url,
      title = title,
      thumbnailUrl = "https://archive.org/services/img/$identifier",
      adapterName = name,
      isSupported = mediaFormats.isNotEmpty(),
      unsupportedReason = if (mediaFormats.isEmpty()) "No downloadable MP4/WebM/MKV/MP3/FLAC/OGG files found in this item." else null,
      supportsRange = true,
      formats = mediaFormats,
      platform = MediaPlatform.INTERNET_ARCHIVE,
      failureKind = if (mediaFormats.isEmpty()) ProbeFailureKind.NO_MEDIA_FOUND else null,
    )
  }
}

class DirectMediaSourceAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val hlsDashAdapter: HlsDashManifestAdapter = HlsDashManifestAdapter(client),
  private val onRedirectToPlatformUrl: (suspend (String) -> MediaProbeResult)? = null,
) : MediaSourceAdapter {

  override val name: String = "Direct Media & Open Web Adapter"

  override fun canHandle(url: String): Boolean = FormatUtils.isValidHttpUrl(url)

  override suspend fun probe(url: String): MediaProbeResult = withContext(Dispatchers.IO) {
    val headReq = Request.Builder().url(url).head().build()
    var finalUrl = url
    var contentType = ""
    var contentLength = -1L
    var acceptRanges = false
    var contentDisposition: String? = null
    var statusCode = 0
    var statusMsg = ""
    var headException: IOException? = null

    try {
      client.newCall(headReq).execute().use { resp ->
        statusCode = resp.code
        statusMsg = resp.message
        finalUrl = resp.request.url.toString()
        contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        contentLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L
        acceptRanges = resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
        contentDisposition = resp.header("Content-Disposition")
      }
    } catch (e: IOException) {
      headException = e
    }

    // If shortlink/redirect landed on a different host (e.g., bit.ly -> facebook/x/youtube/archive), delegate back
    if (statusCode in 200..399 && hasHostChanged(url, finalUrl)) {
      val targetHost = Uri.parse(finalUrl).host.orEmpty()
      val targetPlatform = UrlNormalizer.classifyPlatform(targetHost, Uri.parse(finalUrl).path.orEmpty(), finalUrl)
      if (targetPlatform != MediaPlatform.DIRECT && targetPlatform != MediaPlatform.OPEN_WEB) {
        onRedirectToPlatformUrl?.let { delegate ->
          AppLogger.d("DirectAdapter", "Redirected to $targetPlatform (${UrlNormalizer.redactUrlForLog(finalUrl)})")
          return@withContext delegate(finalUrl).copy(sourceUrl = url, resolvedUrl = finalUrl)
        }
      }
    }

    // Fallback to ranged GET only if HEAD failed, returned 403/405/501, or 2xx with blank Content-Type
    val shouldFallbackGet =
      statusCode == 0 ||
        statusCode == 403 ||
        statusCode == 405 ||
        statusCode == 501 ||
        (statusCode in 200..299 && contentType.isBlank())

    if (statusCode >= 400 && !shouldFallbackGet) {
      return@withContext httpErrorResult(url, finalUrl, statusCode, statusMsg)
    }

    if (shouldFallbackGet) {
      val probeReq = Request.Builder().url(url).header("Range", "bytes=0-1023").get().build()
      try {
        client.newCall(probeReq).execute().use { resp ->
          statusCode = resp.code
          statusMsg = resp.message
          finalUrl = resp.request.url.toString()
          if (!resp.isSuccessful && resp.code != 206) {
            return@withContext httpErrorResult(url, finalUrl, statusCode, statusMsg)
          }
          contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
          contentDisposition = resp.header("Content-Disposition")
          val contentRange = resp.header("Content-Range")
          val totalFromRange = contentRange?.substringAfterLast('/')?.toLongOrNull()
          contentLength = totalFromRange ?: resp.header("Content-Length")?.toLongOrNull() ?: -1L
          acceptRanges =
            resp.code == 206 ||
              resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
        }
      } catch (e: IOException) {
        val err = headException ?: e
        AppLogger.e("DirectAdapter", "Network error probing ${UrlNormalizer.redactUrlForLog(url)}", err)
        return@withContext MediaProbeResult(
          sourceUrl = url,
          title = FormatUtils.guessFileNameFromUrl(url, null, null),
          adapterName = name,
          isSupported = false,
          unsupportedReason = "Network error while connecting: ${err.message ?: err.javaClass.simpleName}",
          platform = MediaPlatform.DIRECT,
          failureKind = ProbeFailureKind.NETWORK_ERROR,
          requiresBrowserFallback = true,
        )
      }
    }

    if (hasHostChanged(url, finalUrl)) {
      val targetHost = Uri.parse(finalUrl).host.orEmpty()
      val targetPlatform = UrlNormalizer.classifyPlatform(targetHost, Uri.parse(finalUrl).path.orEmpty(), finalUrl)
      if (targetPlatform != MediaPlatform.DIRECT && targetPlatform != MediaPlatform.OPEN_WEB) {
        onRedirectToPlatformUrl?.let { delegate ->
          return@withContext delegate(finalUrl).copy(sourceUrl = url, resolvedUrl = finalUrl)
        }
      }
    }

    // Delegate if server returned an HLS/DASH content type
    if (contentType.contains("mpegurl") || contentType.contains("dash+xml") || hlsDashAdapter.canHandle(finalUrl)) {
      return@withContext hlsDashAdapter.probe(finalUrl).copy(
        sourceUrl = url,
        resolvedUrl = finalUrl,
        platform = MediaPlatform.HLS_DASH,
      )
    }

    val guessedName = FormatUtils.guessFileNameFromUrl(finalUrl, contentDisposition, contentType)
    val isVideo = FormatUtils.isVideoFile(contentType, guessedName)
    val isAudio = FormatUtils.isAudioFile(contentType, guessedName)

    if (isVideo || isAudio || contentType == "application/octet-stream") {
      val effectiveMime =
        if (contentType.isBlank() || contentType == "application/octet-stream") {
          FormatUtils.guessMimeFromExtension(guessedName)
        } else {
          contentType
        }
      val audioOnly = FormatUtils.isAudioFile(effectiveMime, guessedName)
      val ext = guessedName.substringAfterLast('.', "mp4").uppercase(Locale.US)
      val formatOption =
        MediaFormatOption(
          id = "direct_original",
          resolutionLabel = if (audioOnly) "Audio ($ext)" else "Original",
          heightPx = 0,
          widthPx = 0,
          formatContainer = ext,
          videoCodec = null,
          audioAvailable = true,
          isAudioOnly = audioOnly,
          downloadType = DownloadType.DIRECT,
          estimatedBytes = contentLength,
          streamUrl = finalUrl,
          mimeType = effectiveMime,
        )
      return@withContext MediaProbeResult(
        sourceUrl = url,
        title = guessedName.substringBeforeLast('.'),
        adapterName = name,
        isSupported = true,
        supportsRange = acceptRanges,
        formats = listOf(formatOption),
        platform = MediaPlatform.DIRECT,
        resolvedUrl = finalUrl,
      )
    }

    // If HTML web page, inspect OpenGraph, JSON-LD, <video>/<audio>/<source>, and direct media links
    if (contentType.contains("html")) {
      return@withContext probeHtmlPage(url, finalUrl)
    }

    MediaProbeResult(
      sourceUrl = url,
      title = guessedName,
      adapterName = name,
      isSupported = false,
      unsupportedReason = "Unsupported format or content type: ${contentType.ifBlank { "unknown" }}",
      platform = MediaPlatform.OPEN_WEB,
      failureKind = ProbeFailureKind.NO_MEDIA_FOUND,
      resolvedUrl = finalUrl,
      requiresBrowserFallback = true,
    )
  }

  private fun httpErrorResult(
    sourceUrl: String,
    finalUrl: String,
    code: Int,
    message: String,
  ): MediaProbeResult {
    val isAuth = code == 401 || code == 403
    return MediaProbeResult(
      sourceUrl = sourceUrl,
      title = FormatUtils.guessFileNameFromUrl(sourceUrl, null, null),
      adapterName = name,
      isSupported = false,
      unsupportedReason =
        if (isAuth) {
          "Access denied (HTTP $code). This source may require signing in inside the integrated Browser."
        } else {
          "Server returned HTTP $code ${message.ifBlank { "Error" }}."
        },
      platform = MediaPlatform.OPEN_WEB,
      failureKind = if (isAuth) ProbeFailureKind.LOGIN_REQUIRED else ProbeFailureKind.UNAVAILABLE,
      resolvedUrl = finalUrl,
      requiresBrowserFallback = isAuth,
    )
  }

  private fun hasHostChanged(originalUrl: String, finalUrl: String): Boolean {
    val h1 = Uri.parse(originalUrl).host?.lowercase(Locale.US)
    val h2 = Uri.parse(finalUrl).host?.lowercase(Locale.US)
    return h1 != null && h2 != null && h1 != h2
  }

  private fun probeHtmlPage(sourceUrl: String, pageUrl: String): MediaProbeResult {
    val req = Request.Builder().url(pageUrl).get().build()
    val html =
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          return httpErrorResult(sourceUrl, pageUrl, resp.code, resp.message)
        }
        resp.body?.string().orEmpty().take(750_000)
      }

    val title = HtmlMediaExtractor.extractTitle(html, Uri.parse(pageUrl).host ?: "Web Media")
    val thumb = HtmlMediaExtractor.extractThumbnail(html)

    val mediaSrcRegex =
      Regex(
        """(?:src|href)=["']([^"']+\.(?:mp4|webm|mkv|m4v|mp3|m4a|aac|flac|ogg|wav|m3u8|mpd)(?:\?[^"']*)?)["']""",
        RegexOption.IGNORE_CASE,
      )
    val regexUrls =
      mediaSrcRegex
        .findAll(html)
        .map { HlsDashManifestAdapter.resolveRelativeUrl(pageUrl, HtmlMediaExtractor.unescapeUrl(it.groupValues[1])) }
        .toList()

    val urls =
      (HtmlMediaExtractor.extractOgVideoUrls(html, pageUrl) +
        HtmlMediaExtractor.extractJsonLdVideoUrls(html, pageUrl) +
        HtmlMediaExtractor.extractHtmlVideoAudioTags(html, pageUrl) +
        regexUrls)
        .filter { FormatUtils.isValidHttpUrl(it) }
        .distinct()
        .take(15)

    val formats =
      urls.mapIndexed { idx, mediaUrl ->
        val fileName = FormatUtils.guessFileNameFromUrl(mediaUrl, null, null)
        val ext = fileName.substringAfterLast('.', "mp4").lowercase(Locale.US)
        val isAudio = FormatUtils.isAudioFile(null, fileName)
        val downloadType =
          when {
            ext == "m3u8" || mediaUrl.contains(".m3u8", true) -> DownloadType.HLS
            ext == "mpd" || mediaUrl.contains(".mpd", true) -> DownloadType.DASH
            else -> DownloadType.DIRECT
          }
        val (sizeBytes, _) =
          if (idx < 3 && downloadType == DownloadType.DIRECT) {
            HtmlMediaExtractor.probeDirectMetadata(client, mediaUrl, referer = pageUrl)
          } else {
            -1L to false
          }
        MediaFormatOption(
          id = "html_${idx}_$ext",
          resolutionLabel = if (isAudio) "Audio (${ext.uppercase(Locale.US)})" else "Original (${ext.uppercase(Locale.US)})",
          heightPx = 0,
          widthPx = 0,
          formatContainer = ext.uppercase(Locale.US),
          videoCodec = null,
          audioAvailable = true,
          isAudioOnly = isAudio,
          downloadType = downloadType,
          estimatedBytes = sizeBytes,
          streamUrl = mediaUrl,
          mimeType = FormatUtils.guessMimeFromExtension(fileName),
        )
      }

    return MediaProbeResult(
      sourceUrl = sourceUrl,
      title = title,
      thumbnailUrl = thumb,
      adapterName = name,
      isSupported = formats.isNotEmpty(),
      unsupportedReason =
        if (formats.isEmpty()) {
          "No directly downloadable video or audio tags were found on this webpage. Open it in the integrated Browser if the video loads via JavaScript or login."
        } else {
          null
        },
      formats = formats,
      headers = mapOf("Referer" to pageUrl),
      platform = MediaPlatform.OPEN_WEB,
      failureKind = if (formats.isEmpty()) ProbeFailureKind.NO_MEDIA_FOUND else null,
      resolvedUrl = pageUrl,
      requiresBrowserFallback = formats.isEmpty(),
    )
  }
}
