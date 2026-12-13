package com.example.network

import android.net.Uri
import android.util.Xml
import com.example.data.DownloadType
import com.example.data.MediaFormatOption
import com.example.data.MediaProbeResult
import com.example.data.ProbeFailureKind
import com.example.utils.AppLogger
import com.example.utils.FormatUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.StringReader
import java.net.URL
import java.util.Locale

class HlsDashManifestAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
) : MediaSourceAdapter {

  override val name: String = "HLS / DASH Manifest Adapter"

  override fun canHandle(url: String): Boolean {
    val path = runCatching { Uri.parse(url).path?.lowercase(Locale.US) }.getOrNull() ?: return false
    return path.endsWith(".m3u8") ||
      path.contains(".m3u8?") ||
      path.endsWith(".mpd") ||
      path.contains(".mpd?") ||
      url.lowercase(Locale.US).contains(".m3u8") ||
      url.lowercase(Locale.US).contains(".mpd")
  }

  override suspend fun probe(url: String): MediaProbeResult = withContext(Dispatchers.IO) {
    try {
      if (!FormatUtils.isValidHttpUrl(url)) {
        return@withContext MediaProbeResult(
          sourceUrl = url,
          title = "Invalid Manifest URL",
          adapterName = name,
          isSupported = false,
          unsupportedReason = "Invalid HLS/DASH URL.",
          failureKind = ProbeFailureKind.INVALID_URL,
        )
      }
      val request = Request.Builder().url(url).get().build()
      client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
          return@withContext MediaProbeResult(
            sourceUrl = url,
            title = FormatUtils.guessFileNameFromUrl(url, null, null),
            adapterName = name,
            isSupported = false,
            unsupportedReason = "Server returned HTTP ${response.code} ${response.message}",
            failureKind = if (response.code == 401 || response.code == 403) ProbeFailureKind.LOGIN_REQUIRED else ProbeFailureKind.UNAVAILABLE,
          )
        }
        val body =
          response.body?.charStream()?.use { reader ->
            val buf = CharArray(8192)
            val sb = StringBuilder()
            while (sb.length < 1_500_000) {
              val read = reader.read(buf, 0, minOf(buf.size, 1_500_000 - sb.length))
              if (read <= 0) break
              sb.appendRange(buf, 0, read)
            }
            sb.toString()
          }.orEmpty()
        val contentType = response.header("Content-Type")?.lowercase(Locale.US).orEmpty()
        val finalUrl = response.request.url.toString()

        return@withContext when {
          body.trimStart().startsWith("#EXTM3U") ||
            contentType.contains("mpegurl") ||
            finalUrl.lowercase(Locale.US).contains(".m3u8") -> {
            parseHlsPlaylist(finalUrl, body)
          }
          body.contains("<MPD") ||
            contentType.contains("dash+xml") ||
            finalUrl.lowercase(Locale.US).contains(".mpd") -> {
            parseDashManifest(finalUrl, body)
          }
          else -> {
            MediaProbeResult(
              sourceUrl = url,
              title = FormatUtils.guessFileNameFromUrl(url, null, contentType),
              adapterName = name,
              isSupported = false,
              unsupportedReason = "Response is not a valid HLS (.m3u8) or DASH (.mpd) manifest.",
              failureKind = ProbeFailureKind.NO_MEDIA_FOUND,
            )
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: IOException) {
      AppLogger.e("HlsDashAdapter", "Network error probing ${UrlNormalizer.redactUrlForLog(url)}", e)
      MediaProbeResult(
        sourceUrl = url,
        title = FormatUtils.guessFileNameFromUrl(url, null, null),
        adapterName = name,
        isSupported = false,
        unsupportedReason = "Network error fetching manifest: ${e.message ?: e.javaClass.simpleName}",
        failureKind = ProbeFailureKind.NETWORK_ERROR,
      )
    } catch (e: Exception) {
      AppLogger.e("HlsDashAdapter", "Failed probing manifest ${UrlNormalizer.redactUrlForLog(url)}", e)
      MediaProbeResult(
        sourceUrl = url,
        title = FormatUtils.guessFileNameFromUrl(url, null, null),
        adapterName = name,
        isSupported = false,
        unsupportedReason = "Unable to parse manifest: ${e.message ?: e.javaClass.simpleName}",
        failureKind = ProbeFailureKind.UNAVAILABLE,
      )
    }
  }

  internal fun parseHlsPlaylist(playlistUrl: String, content: String): MediaProbeResult {
    val lines = content.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val baseTitle =
      runCatching {
        Uri.parse(playlistUrl).lastPathSegment
          ?.substringBeforeLast('.')
          ?.ifBlank { "HLS Stream" }
      }.getOrNull() ?: "HLS Stream"

    // Check for DRM encryption keys
    val keyLines = lines.filter { it.startsWith("#EXT-X-KEY") || it.startsWith("#EXT-X-SESSION-KEY") }
    val hasDrm =
      keyLines.any { line ->
        val upper = line.uppercase(Locale.US)
        !upper.contains("METHOD=NONE") &&
          (upper.contains("SAMPLE-AES") ||
            upper.contains("KEYFORMAT=") ||
            upper.contains("AES-128"))
      }
    if (hasDrm) {
      return MediaProbeResult(
        sourceUrl = playlistUrl,
        title = baseTitle,
        adapterName = name,
        isSupported = false,
        isDrmProtected = true,
        unsupportedReason = "This HLS stream is encrypted or DRM-protected (#EXT-X-KEY) and cannot be downloaded.",
        failureKind = ProbeFailureKind.DRM_OR_POLICY,
      )
    }

    val formats = mutableListOf<MediaFormatOption>()
    var totalDurationSec = 0.0
    for (line in lines) {
      if (line.startsWith("#EXTINF:")) {
        val durStr = line.removePrefix("#EXTINF:").substringBefore(',').trim()
        totalDurationSec += durStr.toDoubleOrNull() ?: 0.0
      }
    }

    val hasAudioRendition = lines.any { it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") }

    var i = 0
    while (i < lines.size) {
      val line = lines[i]
      if (line.startsWith("#EXT-X-STREAM-INF:")) {
        val attrs = line.removePrefix("#EXT-X-STREAM-INF:")
        val nextUrl = lines.drop(i + 1).firstOrNull { !it.startsWith("#") }
        if (nextUrl != null) {
          val resolvedUrl = resolveRelativeUrl(playlistUrl, nextUrl)
          if (FormatUtils.isValidHttpUrl(resolvedUrl)) {
            val bandwidth = extractAttr(attrs, "BANDWIDTH")?.toLongOrNull() ?: 0L
            val resolution = extractAttr(attrs, "RESOLUTION")
            val codecs = extractQuotedOrPlainAttr(attrs, "CODECS")
            val (width, height) = parseResolution(resolution)
            val label = mapResolutionLabel(height, width, isAudioOnly = false)
            val estBytes =
              if (totalDurationSec > 0 && bandwidth > 0) {
                ((bandwidth / 8.0) * totalDurationSec).toLong()
              } else {
                -1L
              }
            val videoCodec =
              codecs
                ?.split(",")
                ?.firstOrNull { !it.startsWith("mp4a", true) && !it.startsWith("opus", true) }
                ?.trim()
            val audioAvail =
              hasAudioRendition ||
                (codecs?.contains("mp4a", true) == true) ||
                (codecs?.contains("opus", true) == true) ||
                codecs == null
            formats.add(
              MediaFormatOption(
                id = "hls_${formats.size}_$height",
                resolutionLabel = label,
                heightPx = height,
                widthPx = width,
                formatContainer = "TS / HLS",
                videoCodec = videoCodec,
                audioAvailable = audioAvail,
                isAudioOnly = false,
                downloadType = DownloadType.HLS,
                estimatedBytes = estBytes,
                streamUrl = resolvedUrl,
                mimeType = "video/mp2t",
                bitrateBps = bandwidth,
              )
            )
          }
        }
      } else if (line.startsWith("#EXT-X-MEDIA:") && line.contains("TYPE=AUDIO")) {
        val uriAttr = extractQuotedOrPlainAttr(line.removePrefix("#EXT-X-MEDIA:"), "URI")
        if (!uriAttr.isNullOrBlank()) {
          val resolved = resolveRelativeUrl(playlistUrl, uriAttr)
          val lang = extractQuotedOrPlainAttr(line, "NAME") ?: "Audio"
          formats.add(
            MediaFormatOption(
              id = "hls_audio_${formats.size}",
              resolutionLabel = "Audio ($lang)",
              heightPx = 0,
              widthPx = 0,
              formatContainer = "TS / Audio",
              videoCodec = null,
              audioAvailable = true,
              isAudioOnly = true,
              downloadType = DownloadType.HLS,
              estimatedBytes = -1L,
              streamUrl = resolved,
              mimeType = "audio/aac",
            )
          )
        }
      }
      i++
    }

    // If this was a single media playlist (no #EXT-X-STREAM-INF), expose Original HLS stream
    if (formats.isEmpty() && lines.any { it.startsWith("#EXTINF:") }) {
      formats.add(
        MediaFormatOption(
          id = "hls_original",
          resolutionLabel = "Original",
          heightPx = 0,
          widthPx = 0,
          formatContainer = "TS / HLS",
          videoCodec = null,
          audioAvailable = true,
          isAudioOnly = false,
          downloadType = DownloadType.HLS,
          estimatedBytes = -1L,
          streamUrl = playlistUrl,
          mimeType = "video/mp2t",
        )
      )
    }

    val deduped = formats.distinctBy { "${it.resolutionLabel}|${it.streamUrl}" }.sortedByDescending { it.heightPx }
    return MediaProbeResult(
      sourceUrl = playlistUrl,
      title = baseTitle,
      durationMs = (totalDurationSec * 1000.0).toLong(),
      adapterName = name,
      isSupported = deduped.isNotEmpty(),
      unsupportedReason = if (deduped.isEmpty()) "No downloadable HLS variants found in playlist." else null,
      formats = deduped,
    )
  }

  internal fun parseDashManifest(mpdUrl: String, xmlContent: String): MediaProbeResult {
    val baseTitle =
      Uri.parse(mpdUrl).lastPathSegment
        ?.substringBeforeLast('.')
        ?.ifBlank { "DASH Stream" }
        ?: "DASH Stream"

    var hasDrm = false
    var durationMs = 0L
    val formats = mutableListOf<MediaFormatOption>()

    try {
      val parser = Xml.newPullParser()
      parser.setInput(StringReader(xmlContent))
      var currentMime: String? = null
      var currentContentType: String? = null
      var currentCodecs: String? = null
      var currentWidth = 0
      var currentHeight = 0
      var currentBandwidth = 0L
      var currentRepId: String? = null
      var currentBaseUrl: String? = null
      var insideRep = false
      var mpdBaseUrl: String? = null

      var eventType = parser.eventType
      while (eventType != XmlPullParser.END_DOCUMENT) {
        when (eventType) {
          XmlPullParser.START_TAG -> {
            when (parser.name) {
              "MPD" -> {
                val durAttr = parser.getAttributeValue(null, "mediaPresentationDuration")
                durationMs = parseIsoDurationMs(durAttr)
              }
              "ContentProtection" -> {
                hasDrm = true
              }
              "AdaptationSet" -> {
                currentMime = parser.getAttributeValue(null, "mimeType")
                currentContentType = parser.getAttributeValue(null, "contentType")
                currentCodecs = parser.getAttributeValue(null, "codecs")
              }
              "Representation" -> {
                insideRep = true
                currentRepId = parser.getAttributeValue(null, "id")
                currentMime = parser.getAttributeValue(null, "mimeType") ?: currentMime
                currentCodecs = parser.getAttributeValue(null, "codecs") ?: currentCodecs
                currentWidth = parser.getAttributeValue(null, "width")?.toIntOrNull() ?: 0
                currentHeight = parser.getAttributeValue(null, "height")?.toIntOrNull() ?: 0
                currentBandwidth = parser.getAttributeValue(null, "bandwidth")?.toLongOrNull() ?: 0L
                currentBaseUrl = null
              }
              "BaseURL" -> {
                val text = parser.nextText().trim()
                if (insideRep) {
                  currentBaseUrl = text
                } else if (mpdBaseUrl == null) {
                  mpdBaseUrl = text
                }
              }
            }
          }
          XmlPullParser.END_TAG -> {
            if (parser.name == "Representation" && insideRep) {
              val isAudio =
                currentContentType.equals("audio", true) ||
                  currentMime?.startsWith("audio/", true) == true
              val resolvedUrl =
                when {
                  !currentBaseUrl.isNullOrBlank() -> resolveRelativeUrl(mpdUrl, currentBaseUrl)
                  !mpdBaseUrl.isNullOrBlank() -> resolveRelativeUrl(mpdUrl, mpdBaseUrl)
                  else -> mpdUrl
                }
              val estBytes =
                if (durationMs > 0L && currentBandwidth > 0L) {
                  ((currentBandwidth / 8.0) * (durationMs / 1000.0)).toLong()
                } else {
                  -1L
                }
              val label =
                if (isAudio) {
                  val kbps = if (currentBandwidth > 0) "${currentBandwidth / 1000} kbps" else "Audio"
                  "Audio ($kbps)"
                } else {
                  mapResolutionLabel(currentHeight, currentWidth, isAudioOnly = false)
                }
              val container =
                when {
                  currentMime?.contains("webm", true) == true -> "WebM / DASH"
                  else -> "MP4 / DASH"
                }
              formats.add(
                MediaFormatOption(
                  id = "dash_${currentRepId ?: formats.size}",
                  resolutionLabel = label,
                  heightPx = currentHeight,
                  widthPx = currentWidth,
                  formatContainer = container,
                  videoCodec = if (isAudio) null else currentCodecs,
                  audioAvailable = isAudio,
                  isAudioOnly = isAudio,
                  downloadType = DownloadType.DASH,
                  estimatedBytes = estBytes,
                  streamUrl = resolvedUrl,
                  mimeType = currentMime ?: if (isAudio) "audio/mp4" else "video/mp4",
                  bitrateBps = currentBandwidth,
                )
              )
              insideRep = false
            } else if (parser.name == "AdaptationSet") {
              currentMime = null
              currentContentType = null
              currentCodecs = null
            }
          }
        }
        eventType = parser.next()
      }
    } catch (e: Exception) {
      AppLogger.e("DashParser", "Failed parsing MPD", e)
    }

    if (hasDrm) {
      return MediaProbeResult(
        sourceUrl = mpdUrl,
        title = baseTitle,
        durationMs = durationMs,
        adapterName = name,
        isSupported = false,
        isDrmProtected = true,
        unsupportedReason = "This DASH stream uses DRM (<ContentProtection>) and cannot be downloaded.",
      )
    }

    val sorted = formats.sortedByDescending { it.heightPx }
    return MediaProbeResult(
      sourceUrl = mpdUrl,
      title = baseTitle,
      durationMs = durationMs,
      adapterName = name,
      isSupported = sorted.isNotEmpty(),
      unsupportedReason = if (sorted.isEmpty()) "No unencrypted downloadable representations found in DASH MPD." else null,
      formats = sorted,
    )
  }

  private fun parseIsoDurationMs(iso: String?): Long {
    if (iso.isNullOrBlank()) return 0L
    val regex = Regex("PT(?:(\\d+)H)?(?:(\\d+)M)?(?:([\\d.]+)S)?")
    val match = regex.find(iso) ?: return 0L
    val h = match.groupValues[1].toDoubleOrNull() ?: 0.0
    val m = match.groupValues[2].toDoubleOrNull() ?: 0.0
    val s = match.groupValues[3].toDoubleOrNull() ?: 0.0
    return ((h * 3600.0 + m * 60.0 + s) * 1000.0).toLong()
  }

  private fun parseResolution(res: String?): Pair<Int, Int> {
    if (res.isNullOrBlank() || !res.contains("x")) return 0 to 0
    val parts = res.split("x")
    val w = parts.getOrNull(0)?.toIntOrNull() ?: 0
    val h = parts.getOrNull(1)?.toIntOrNull() ?: 0
    return w to h
  }

  private fun extractAttr(attrs: String, key: String): String? {
    val regex = Regex("""$key=([^,\s"]+)""")
    return regex.find(attrs)?.groupValues?.getOrNull(1)
  }

  private fun extractQuotedOrPlainAttr(attrs: String, key: String): String? {
    val quoted = Regex("""$key="([^"]+)"""").find(attrs)?.groupValues?.getOrNull(1)
    if (quoted != null) return quoted
    return extractAttr(attrs, key)
  }

  companion object {
    fun resolveRelativeUrl(baseUrl: String, candidate: String): String {
      return runCatching {
        if (candidate.startsWith("http://", true) || candidate.startsWith("https://", true)) {
          candidate
        } else {
          URL(URL(baseUrl), candidate).toString()
        }
      }.getOrDefault(candidate)
    }

    fun mapResolutionLabel(heightPx: Int, widthPx: Int, isAudioOnly: Boolean): String {
      if (isAudioOnly) return "Audio"
      val h = if (heightPx > 0) heightPx else widthPx * 9 / 16
      return when {
        h <= 0 -> "Original"
        h <= 160 -> "144p"
        h <= 260 -> "240p"
        h <= 380 -> "360p"
        h <= 520 -> "480p"
        h <= 760 -> "720p HD"
        h <= 1120 -> "1080p Full HD"
        h <= 1500 -> "1440p 2K"
        h >= 1900 -> "2160p 4K"
        else -> "${h}p"
      }
    }
  }
}
