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
import kotlinx.coroutines.CancellationException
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
    if (!FormatUtils.isValidHttpUrl(url)) {
      return PageFetchOutcome(
        statusCode = 0,
        statusMessage = "Invalid URL",
        finalUrl = url,
        contentType = "",
        body = "",
        error = IOException("Invalid HTTP URL"),
      )
    }
    return try {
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
      tunedClient.newCall(reqBuilder.build()).execute().use { resp ->
        PageFetchOutcome(
          statusCode = resp.code,
          statusMessage = resp.message,
          finalUrl = resp.request.url.toString(),
          contentType = resp.header("Content-Type")?.lowercase(Locale.US).orEmpty(),
          body = HtmlMediaExtractor.readBoundedText(resp.body, 1_500_000),
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: IOException) {
      PageFetchOutcome(
        statusCode = 0,
        statusMessage = e.message.orEmpty(),
        finalUrl = url,
        contentType = "",
        body = "",
        error = e,
      )
    } catch (e: Exception) {
      PageFetchOutcome(
        statusCode = 0,
        statusMessage = e.message ?: e.javaClass.simpleName,
        finalUrl = url,
        contentType = "",
        body = "",
        error = IOException(e.message ?: e.javaClass.simpleName, e),
      )
    }
  }

  fun fetchOEmbed(
    client: OkHttpClient,
    oEmbedEndpointBase: String,
    targetUrl: String,
    timeoutSeconds: Long = 5L,
  ): OEmbedInfo {
    if (!FormatUtils.isValidHttpUrl(oEmbedEndpointBase)) {
      return OEmbedInfo()
    }
    return try {
      val tuned =
        client.newBuilder()
          .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
          .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
          .build()
      val sep = if (oEmbedEndpointBase.contains('?')) '&' else '?'
      val fullUrl = "$oEmbedEndpointBase${sep}url=${Uri.encode(targetUrl)}&format=json"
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
          val raw = HtmlMediaExtractor.readBoundedText(resp.body, 250_000)
          if (!raw.trimStart().startsWith("{")) {
            OEmbedInfo(httpStatus = resp.code)
          } else {
            val json = JSONObject(raw)
            OEmbedInfo(
              title = json.optString("title").takeIf { it.isNotBlank() },
              author = json.optString("author_name").takeIf { it.isNotBlank() },
              thumbnailUrl = json.optString("thumbnail_url").takeIf { it.isNotBlank() },
              httpStatus = resp.code,
            )
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (it: Exception) {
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
    if (html.isBlank()) return emptyList()
    val combinedUrls =
      (HtmlMediaExtractor.extractOgVideoUrls(html, pageUrl) +
        HtmlMediaExtractor.extractJsonLdVideoUrls(html, pageUrl) +
        HtmlMediaExtractor.extractHtmlVideoAudioTags(html, pageUrl) +
        extraMediaUrls)
        .map { HlsDashManifestAdapter.resolveRelativeUrl(pageUrl, HtmlMediaExtractor.unescapeUrl(it)) }
        .filter { FormatUtils.isValidHttpUrl(it) && !it.equals(pageUrl, ignoreCase = true) }
        .distinct()
        .take(6)

    return combinedUrls.mapIndexedNotNull { idx, mediaUrl ->
      val isHls = mediaUrl.contains(".m3u8", ignoreCase = true)
      val isDash = mediaUrl.contains(".mpd", ignoreCase = true)
      val fileName = FormatUtils.guessFileNameFromUrl(mediaUrl, null, null)
      val isAudio = FormatUtils.isAudioFile(null, fileName)
      val metaProbe =
        if (!isHls && !isDash && idx < 3) {
          HtmlMediaExtractor.probeDirectMetadataWithType(client, mediaUrl, referer = pageUrl)
        } else {
          null
        }
      if (metaProbe != null && metaProbe.contentType.contains("html", ignoreCase = true)) {
        return@mapIndexedNotNull null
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
        estimatedBytes = metaProbe?.contentLength ?: -1L,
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
