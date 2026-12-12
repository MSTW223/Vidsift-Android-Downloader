package com.example.platforms.adapters

import android.net.Uri
import com.example.data.DownloadType
import com.example.data.MediaFormatOption
import com.example.network.HlsDashManifestAdapter
import com.example.network.HtmlMediaExtractor
import com.example.network.NetworkClient
import com.example.platforms.PlatformDescriptor
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.PlatformMetadata
import com.example.utils.AppLogger
import com.example.utils.FormatUtils
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class PageFetchOutcome(
  val statusCode: Int,
  val statusMessage: String,
  val finalUrl: String,
  val contentType: String,
  val body: String,
  val error: IOException? = null,
)

internal data class OEmbedInfo(
  val title: String? = null,
  val author: String? = null,
  val thumbnailUrl: String? = null,
  val httpStatus: Int = 0,
)

internal object SharedPlatformHttp {

  fun fetchPage(
    client: OkHttpClient,
    url: String,
    bearerToken: String? = null,
    acceptHeader: String = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    timeoutSeconds: Long = 15L,
  ): PageFetchOutcome {
    val tunedClient =
      client.newBuilder()
        .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .build()
    val reqBuilder =
      Request.Builder()
        .url(url)
        .header("User-Agent", NetworkClient.DESKTOP_USER_AGENT)
        .header("Accept", acceptHeader)
    if (!bearerToken.isNullOrBlank()) {
      reqBuilder.header("Authorization", "Bearer $bearerToken")
    }
    return try {
      tunedClient.newCall(reqBuilder.build()).execute().use { resp ->
        PageFetchOutcome(
          statusCode = resp.code,
          statusMessage = resp.message,
          finalUrl = resp.request.url.toString(),
          contentType = resp.header("Content-Type")?.lowercase(Locale.US).orEmpty(),
          body = resp.body?.string().orEmpty().take(1_500_000),
        )
      }
    } catch (e: IOException) {
      PageFetchOutcome(
        statusCode = 0,
        statusMessage = e.message.orEmpty(),
        finalUrl = url,
        contentType = "",
        body = "",
        error = e,
      )
    }
  }

  fun fetchOEmbed(
    client: OkHttpClient,
    oEmbedEndpointBase: String,
    targetUrl: String,
    timeoutSeconds: Long = 5L,
  ): OEmbedInfo {
    val tuned =
      client.newBuilder()
        .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .build()
    val sep = if (oEmbedEndpointBase.contains('?')) '&' else '?'
    val fullUrl = "$oEmbedEndpointBase${sep}url=${Uri.encode(targetUrl)}&format=json"
    return runCatching {
      val req =
        Request.Builder()
          .url(fullUrl)
          .header("User-Agent", NetworkClient.DESKTOP_USER_AGENT)
          .header("Accept", "application/json")
          .get()
          .build()
      tuned.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          OEmbedInfo(httpStatus = resp.code)
        } else {
          val json = JSONObject(resp.body?.string().orEmpty())
          OEmbedInfo(
            title = json.optString("title").takeIf { it.isNotBlank() },
            author = json.optString("author_name").takeIf { it.isNotBlank() },
            thumbnailUrl = json.optString("thumbnail_url").takeIf { it.isNotBlank() },
            httpStatus = resp.code,
          )
        }
      }
    }.getOrElse {
      AppLogger.w("OEmbed", "oEmbed lookup unavailable for $oEmbedEndpointBase: ${it.javaClass.simpleName}")
      OEmbedInfo()
    }
  }

  fun extractPublicVideoFormats(
    client: OkHttpClient,
    html: String,
    pageUrl: String,
    idPrefix: String,
    extraMediaUrls: List<String> = emptyList(),
  ): List<MediaFormatOption> {
    val combinedUrls =
      (HtmlMediaExtractor.extractOgVideoUrls(html, pageUrl) +
        HtmlMediaExtractor.extractJsonLdVideoUrls(html, pageUrl) +
        HtmlMediaExtractor.extractHtmlVideoAudioTags(html, pageUrl) +
        extraMediaUrls)
        .map { HlsDashManifestAdapter.resolveRelativeUrl(pageUrl, HtmlMediaExtractor.unescapeUrl(it)) }
        .filter { FormatUtils.isValidHttpUrl(it) }
        .distinct()
        .take(6)

    return combinedUrls.mapIndexed { idx, mediaUrl ->
      val isHls = mediaUrl.contains(".m3u8", ignoreCase = true)
      val isDash = mediaUrl.contains(".mpd", ignoreCase = true)
      val fileName = FormatUtils.guessFileNameFromUrl(mediaUrl, null, null)
      val isAudio = FormatUtils.isAudioFile(null, fileName)
      val (bytes, _) =
        if (!isHls && !isDash && idx < 3) {
          HtmlMediaExtractor.probeDirectMetadata(client, mediaUrl, referer = pageUrl)
        } else {
          -1L to false
        }
      MediaFormatOption(
        id = "${idPrefix}_$idx",
        resolutionLabel =
          when {
            isAudio -> "Audio (${fileName.substringAfterLast('.', "MP3").uppercase(Locale.US)})"
            isHls -> "HLS Adaptive"
            isDash -> "DASH Stream"
            else -> "Original"
          },
        heightPx = if (isAudio) 0 else 720,
        widthPx = if (isAudio) 0 else 1280,
        formatContainer =
          when {
            isHls -> "TS / HLS"
            isDash -> "MPD / DASH"
            isAudio -> fileName.substringAfterLast('.', "MP3").uppercase(Locale.US)
            else -> "MP4"
          },
        videoCodec = if (isAudio) null else "H.264",
        audioAvailable = true,
        isAudioOnly = isAudio,
        downloadType =
          when {
            isHls -> DownloadType.HLS
            isDash -> DownloadType.DASH
            else -> DownloadType.DIRECT
          },
        estimatedBytes = bytes,
        streamUrl = mediaUrl,
        mimeType =
          when {
            isHls -> "video/mp2t"
            isAudio -> FormatUtils.guessMimeFromExtension(fileName)
            else -> "video/mp4"
          },
      )
    }
  }

  fun buildFailureMetadata(
    descriptor: PlatformDescriptor,
    sourceUrl: String,
    resolvedUrl: String,
    capability: PlatformDownloadCapability,
    reason: String,
    title: String? = null,
    author: String? = null,
    thumbnailUrl: String? = null,
    requiresBrowserFallback: Boolean = false,
  ): PlatformMetadata {
    return PlatformMetadata(
      platform = descriptor.id,
      sourceUrl = sourceUrl,
      resolvedUrl = resolvedUrl,
      title = title?.takeIf { it.isNotBlank() } ?: "${descriptor.displayName} Post",
      author = author,
      thumbnailUrl = thumbnailUrl,
      capability = capability,
      statusMessage = reason,
      isDrmProtected = capability == PlatformDownloadCapability.DRMProtected,
      adapterName = "${descriptor.displayName} Adapter",
      requiresBrowserFallback = requiresBrowserFallback,
      canOpenOriginalPlatform = true,
    )
  }

  fun hasDrmIndicators(text: String): Boolean {
    val lower = text.lowercase(Locale.US)
    return lower.contains("widevine") ||
      lower.contains("fairplay") ||
      lower.contains("playready") ||
      lower.contains("\"is_drm\":true") ||
      lower.contains("\"drm\":true")
  }
}
