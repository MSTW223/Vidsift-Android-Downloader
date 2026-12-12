package com.example.platforms.adapters

import android.net.Uri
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

class KwaiPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.KWAI)

  override fun canHandle(url: String): Boolean {
    val host = Uri.parse(url).host?.lowercase(Locale.US) ?: return false
    return host == "kwai.com" || host.endsWith(".kwai.com") ||
      host == "s.kwai.app" || host == "kwai-video.com"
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
          reason = "Could not connect to Kwai: ${page.error.message ?: page.error.javaClass.simpleName}",
          requiresBrowserFallback = true,
        )
      }

      if (page.statusCode == 404 || page.statusCode == 410) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Kwai video not found or was removed (HTTP ${page.statusCode}).",
        )
      }

      if (page.statusCode == 401 || page.statusCode == 403) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.AuthenticationRequired,
          reason = "Kwai restricts access or requires verification for this link.",
          requiresBrowserFallback = true,
        )
      }

      val title = HtmlMediaExtractor.extractTitle(page.body, "Kwai Video")
      val thumb = HtmlMediaExtractor.extractThumbnail(page.body)
      val inlineUrls =
        Regex(""""(?:mp4Url|mainMvUrls|photoUrl)"\s*:\s*"(https?:[^"]+)"""")
          .findAll(page.body)
          .map { HtmlMediaExtractor.unescapeUrl(it.groupValues[1]) }
          .filter { FormatUtils.isValidHttpUrl(it) }
          .toList()

      val formats =
        SharedPlatformHttp.extractPublicVideoFormats(
          client = client,
          html = page.body,
          pageUrl = page.finalUrl,
          idPrefix = "kwai",
          extraMediaUrls = inlineUrls,
        )

      if (formats.isNotEmpty()) {
        return@withContext PlatformMetadata(
          platform = descriptor.id,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          title = title,
          thumbnailUrl = thumb,
          capability = PlatformDownloadCapability.Supported,
          statusMessage = "Public Kwai video stream resolved (${formats.size} format).",
          supportsRange = formats.any { it.downloadType == com.example.data.DownloadType.DIRECT },
          formats = formats,
          headers = mapOf("Referer" to page.finalUrl),
          adapterName = "${descriptor.displayName} Adapter",
        )
      }

      if (!thumb.isNullOrBlank() || title != "Kwai Video") {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.MetadataOnly,
          reason = "Kwai preview metadata loaded, but no direct downloadable video URL was exposed.",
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
        reason = "No downloadable public video stream was found in this Kwai link.",
        requiresBrowserFallback = true,
      )
    }
}
