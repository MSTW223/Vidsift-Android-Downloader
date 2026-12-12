package com.example.network

import android.net.Uri
import com.example.data.DownloadType
import com.example.data.MediaFormatOption
import com.example.data.MediaProbeResult
import com.example.utils.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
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
    )
  }
}

class DirectMediaSourceAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val hlsDashAdapter: HlsDashManifestAdapter = HlsDashManifestAdapter(client),
) : MediaSourceAdapter {

  override val name: String = "Direct Media & Open Web Adapter"

  override fun canHandle(url: String): Boolean = FormatUtils.isValidHttpUrl(url)

  override suspend fun probe(url: String): MediaProbeResult = withContext(Dispatchers.IO) {
    // Try HEAD first to inspect headers cheaply
    val headReq = Request.Builder().url(url).head().build()
    var finalUrl = url
    var contentType = ""
    var contentLength = -1L
    var acceptRanges = false
    var contentDisposition: String? = null
    var statusCode = 0
    var statusMsg = ""

    runCatching {
      client.newCall(headReq).execute().use { resp ->
        statusCode = resp.code
        statusMsg = resp.message
        finalUrl = resp.request.url.toString()
        contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        contentLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L
        acceptRanges = resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
        contentDisposition = resp.header("Content-Disposition")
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
      return@withContext MediaProbeResult(
        sourceUrl = url,
        title = FormatUtils.guessFileNameFromUrl(url, null, null),
        adapterName = name,
        isSupported = false,
        unsupportedReason = "Server returned HTTP $statusCode $statusMsg",
      )
    }

    if (shouldFallbackGet) {
      val probeReq = Request.Builder().url(url).header("Range", "bytes=0-1023").get().build()
      client.newCall(probeReq).execute().use { resp ->
        statusCode = resp.code
        statusMsg = resp.message
        if (!resp.isSuccessful && resp.code != 206) {
          return@withContext MediaProbeResult(
            sourceUrl = url,
            title = FormatUtils.guessFileNameFromUrl(url, null, null),
            adapterName = name,
            isSupported = false,
            unsupportedReason = "Server returned HTTP $statusCode $statusMsg",
          )
        }
        finalUrl = resp.request.url.toString()
        contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        contentDisposition = resp.header("Content-Disposition")
        val contentRange = resp.header("Content-Range")
        val totalFromRange = contentRange?.substringAfterLast('/')?.toLongOrNull()
        contentLength = totalFromRange ?: resp.header("Content-Length")?.toLongOrNull() ?: -1L
        acceptRanges =
          resp.code == 206 ||
            resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
      }
    }

    // Delegate if server returned an HLS/DASH content type
    if (contentType.contains("mpegurl") || contentType.contains("dash+xml") || hlsDashAdapter.canHandle(finalUrl)) {
      return@withContext hlsDashAdapter.probe(finalUrl)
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
      )
    }

    // If HTML web page, inspect open <video>, <audio>, <source>, and direct media links
    if (contentType.contains("html")) {
      return@withContext probeHtmlPage(finalUrl)
    }

    MediaProbeResult(
      sourceUrl = url,
      title = guessedName,
      adapterName = name,
      isSupported = false,
      unsupportedReason = "Unsupported format or content type: ${contentType.ifBlank { "unknown" }}",
    )
  }

  private fun probeHtmlPage(pageUrl: String): MediaProbeResult {
    val req = Request.Builder().url(pageUrl).get().build()
    val html =
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          return MediaProbeResult(
            sourceUrl = pageUrl,
            title = pageUrl,
            adapterName = name,
            isSupported = false,
            unsupportedReason = "Unable to load page: HTTP ${resp.code}",
          )
        }
        resp.body?.string().orEmpty().take(512_000)
      }

    val title =
      Regex("""<meta\s+property=["']og:title["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        .find(html)?.groupValues?.getOrNull(1)
        ?: Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)
          .find(html)?.groupValues?.getOrNull(1)?.trim()
        ?: Uri.parse(pageUrl).host
        ?: "Web Media"

    val thumb =
      Regex("""<meta\s+property=["']og:image["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        .find(html)?.groupValues?.getOrNull(1)

    val mediaSrcRegex =
      Regex(
        """(?:src|href)=["']([^"']+\.(?:mp4|webm|mkv|m4v|mp3|m4a|aac|flac|ogg|wav|m3u8|mpd)(?:\?[^"']*)?)["']""",
        RegexOption.IGNORE_CASE,
      )
    val urls =
      mediaSrcRegex
        .findAll(html)
        .map { HlsDashManifestAdapter.resolveRelativeUrl(pageUrl, it.groupValues[1]) }
        .distinct()
        .take(15)
        .toList()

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
          estimatedBytes = -1L,
          streamUrl = mediaUrl,
          mimeType = FormatUtils.guessMimeFromExtension(fileName),
        )
      }

    return MediaProbeResult(
      sourceUrl = pageUrl,
      title = title,
      thumbnailUrl = thumb,
      adapterName = name,
      isSupported = formats.isNotEmpty(),
      unsupportedReason =
        if (formats.isEmpty()) {
          "No directly downloadable video or audio tags found on this webpage. Some platforms require authorization or use protected players."
        } else {
          null
        },
      formats = formats,
    )
  }
}
