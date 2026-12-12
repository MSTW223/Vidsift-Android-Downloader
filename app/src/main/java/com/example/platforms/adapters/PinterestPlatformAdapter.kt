package com.example.platforms.adapters

import android.net.Uri
import com.example.data.DownloadType
import com.example.data.MediaFormatOption
import com.example.network.HlsDashManifestAdapter
import com.example.network.HtmlMediaExtractor
import com.example.network.NetworkClient
import com.example.platforms.PlatformAuthenticationManager
import com.example.platforms.PlatformDescriptor
import com.example.platforms.PlatformDetector
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.PlatformMetadata
import com.example.platforms.PlatformResolver
import com.example.platforms.SocialPlatformId
import com.example.utils.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.Locale

class PinterestPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.PINTEREST)

  override fun canHandle(url: String): Boolean {
    val host = Uri.parse(url).host?.lowercase(Locale.US) ?: return false
    return host == "pin.it" ||
      host == "pinterest.com" ||
      host.endsWith(".pinterest.com") ||
      host.startsWith("pinterest.")
  }

  override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata =
    withContext(Dispatchers.IO) {
      val page = SharedPlatformHttp.fetchPage(client, url)
      if (page.error != null) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Could not connect to Pinterest: ${page.error.message ?: page.error.javaClass.simpleName}",
          requiresBrowserFallback = true,
        )
      }

      if (page.statusCode == 404 || page.statusCode == 410) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Pinterest Pin not found or was removed (HTTP ${page.statusCode}).",
        )
      }

      if (page.statusCode == 401 || page.statusCode == 403 || page.finalUrl.contains("/login")) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.AuthenticationRequired,
          reason = "This Pinterest Pin is on a private board or requires sign-in.",
          requiresBrowserFallback = true,
        )
      }

      val title = HtmlMediaExtractor.extractTitle(page.body, "Pinterest Video Pin")
      val thumb = HtmlMediaExtractor.extractThumbnail(page.body)

      val pinVideoUrls = mutableListOf<Pair<String, String>>() // url -> label
      val pwsVideoRegex =
        Regex(""""(V_720P|V_1080P|V_480P|V_HLSV4|V_HLSV3_MOBILE)"\s*:\s*\{[^}]*?"url"\s*:\s*"(https?:[^"]+)"""")
      pwsVideoRegex.findAll(page.body).forEach { match ->
        val tag = match.groupValues[1]
        val resolved = HtmlMediaExtractor.unescapeUrl(match.groupValues[2])
        if (FormatUtils.isValidHttpUrl(resolved)) {
          val label =
            when {
              tag.contains("1080") -> "1080p Full HD"
              tag.contains("720") -> "720p HD"
              tag.contains("480") -> "480p"
              tag.contains("HLS") -> "HLS Adaptive"
              else -> "Original"
            }
          pinVideoUrls.add(resolved to label)
        }
      }

      val genericFormats =
        SharedPlatformHttp.extractPublicVideoFormats(
          client = client,
          html = page.body,
          pageUrl = page.finalUrl,
          idPrefix = "pin",
        )

      val combinedFormats = mutableListOf<MediaFormatOption>()
      pinVideoUrls.distinctBy { it.first }.forEachIndexed { idx, (streamUrl, label) ->
        val isHls = streamUrl.contains(".m3u8", ignoreCase = true)
        val (bytes, _) =
          if (!isHls) HtmlMediaExtractor.probeDirectMetadata(client, streamUrl, referer = page.finalUrl)
          else -1L to false
        val height =
          when {
            label.startsWith("1080") -> 1080
            label.startsWith("720") -> 720
            label.startsWith("480") -> 480
            else -> 720
          }
        combinedFormats.add(
          MediaFormatOption(
            id = "pin_v_${idx}_$height",
            resolutionLabel = label,
            heightPx = height,
            widthPx = if (height >= 1080) 1920 else 1280,
            formatContainer = if (isHls) "TS / HLS" else "MP4",
            videoCodec = "H.264",
            audioAvailable = true,
            isAudioOnly = false,
            downloadType = if (isHls) DownloadType.HLS else DownloadType.DIRECT,
            estimatedBytes = bytes,
            streamUrl = streamUrl,
            mimeType = if (isHls) "video/mp2t" else "video/mp4",
          )
        )
      }

      val existingUrls = combinedFormats.map { it.streamUrl }.toSet()
      genericFormats.filterNot { it.streamUrl in existingUrls }.forEach { combinedFormats.add(it) }

      val sortedFormats = combinedFormats.sortedByDescending { it.heightPx }
      if (sortedFormats.isNotEmpty()) {
        return@withContext PlatformMetadata(
          platform = descriptor.id,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          title = title,
          thumbnailUrl = thumb,
          capability = PlatformDownloadCapability.Supported,
          statusMessage = "Public Pinterest video Pin resolved (${sortedFormats.size} format).",
          supportsRange = sortedFormats.any { it.downloadType == DownloadType.DIRECT },
          formats = sortedFormats,
          headers = mapOf("Referer" to page.finalUrl),
          adapterName = "${descriptor.displayName} Adapter",
        )
      }

      if (!thumb.isNullOrBlank()) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.MetadataOnly,
          reason = "This Pinterest Pin appears to be an image Pin or does not expose a downloadable video stream.",
          title = title,
          thumbnailUrl = thumb,
          requiresBrowserFallback = true,
        )
      }

      SharedPlatformHttp.buildFailureMetadata(
        descriptor = descriptor,
        sourceUrl = url,
        resolvedUrl = page.finalUrl,
        capability = PlatformDownloadCapability.Unsupported,
        reason = "No public video stream found in this Pinterest link.",
        requiresBrowserFallback = true,
      )
    }
}
