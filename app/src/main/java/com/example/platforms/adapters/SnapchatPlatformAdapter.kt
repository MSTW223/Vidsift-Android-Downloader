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

class SnapchatPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.SNAPCHAT)

  override fun canHandle(url: String): Boolean {
    val host = Uri.parse(url).host?.lowercase(Locale.US) ?: return false
    return host == "snapchat.com" || host.endsWith(".snapchat.com")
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
          reason = "Could not connect to Snapchat: ${page.error.message ?: page.error.javaClass.simpleName}",
          requiresBrowserFallback = true,
        )
      }

      if (page.statusCode == 404 || page.statusCode == 410) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "This Snap or Spotlight video has expired or is no longer available (HTTP ${page.statusCode}).",
        )
      }

      if (page.statusCode == 401 || page.statusCode == 403 || page.finalUrl.contains("accounts.snapchat.com")) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.AuthenticationRequired,
          reason = "This Snapchat content is private or requires sign-in.",
          requiresBrowserFallback = true,
        )
      }

      val title = HtmlMediaExtractor.extractTitle(page.body, "Snapchat Spotlight")
      val thumb = HtmlMediaExtractor.extractThumbnail(page.body)
      val nextDataUrls =
        Regex(""""videoUrl"\s*:\s*"(https?:[^"]+)"""")
          .findAll(page.body)
          .map { HtmlMediaExtractor.unescapeUrl(it.groupValues[1]) }
          .filter { FormatUtils.isValidHttpUrl(it) }
          .toList()

      val formats =
        SharedPlatformHttp.extractPublicVideoFormats(
          client = client,
          html = page.body,
          pageUrl = page.finalUrl,
          idPrefix = "sc",
          extraMediaUrls = nextDataUrls,
        )

      if (formats.isNotEmpty()) {
        return@withContext PlatformMetadata(
          platform = descriptor.id,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          title = title,
          thumbnailUrl = thumb,
          capability = PlatformDownloadCapability.Supported,
          statusMessage = "Public Snapchat Spotlight/Story video resolved (${formats.size} format).",
          supportsRange = formats.any { it.downloadType == com.example.data.DownloadType.DIRECT },
          formats = formats,
          headers = mapOf("Referer" to page.finalUrl),
          adapterName = "${descriptor.displayName} Adapter",
        )
      }

      if (!thumb.isNullOrBlank() || title != "Snapchat Spotlight") {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.MetadataOnly,
          reason = "Snapchat provided public preview info only without an accessible video stream.",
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
        reason = "No downloadable public Spotlight video found in this Snapchat link.",
        requiresBrowserFallback = true,
      )
    }
}
