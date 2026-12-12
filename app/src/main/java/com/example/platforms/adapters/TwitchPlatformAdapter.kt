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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.Locale

class TwitchPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.TWITCH)

  override fun canHandle(url: String): Boolean {
    val host = Uri.parse(url).host?.lowercase(Locale.US) ?: return false
    return host == "twitch.tv" || host.endsWith(".twitch.tv")
  }

  override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata =
    withContext(Dispatchers.IO) {
      val bearer = authManager.getValidAccessToken(descriptor.id)
      val page = SharedPlatformHttp.fetchPage(client, url, bearerToken = bearer)
      if (page.error != null) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Could not connect to Twitch: ${page.error.message ?: page.error.javaClass.simpleName}",
          requiresBrowserFallback = true,
        )
      }

      if (page.statusCode == 404 || page.statusCode == 410) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Twitch stream, clip, or VOD was not found (HTTP ${page.statusCode}).",
        )
      }

      val title = HtmlMediaExtractor.extractTitle(page.body, "Twitch Broadcast")
      val thumb = HtmlMediaExtractor.extractThumbnail(page.body)

      if (page.statusCode == 401 || page.statusCode == 403) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.PermissionRequired,
          reason = "Subscriber-only or restricted Twitch content requires authorized Twitch access.",
          title = title,
          thumbnailUrl = thumb,
          requiresBrowserFallback = true,
        )
      }

      if (SharedPlatformHttp.hasDrmIndicators(page.body)) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.DRMProtected,
          reason = "This Twitch stream uses protected playback and cannot be downloaded.",
          title = title,
          thumbnailUrl = thumb,
          requiresBrowserFallback = true,
        )
      }

      val lowerUrl = page.finalUrl.lowercase(Locale.US)
      val isClipOrPublicMedia = lowerUrl.contains("/clip/") || lowerUrl.contains("clips.twitch.tv")
      val formats =
        if (isClipOrPublicMedia) {
          SharedPlatformHttp.extractPublicVideoFormats(
            client = client,
            html = page.body,
            pageUrl = page.finalUrl,
            idPrefix = "twitch",
          )
        } else {
          emptyList()
        }

      if (formats.isNotEmpty()) {
        return@withContext PlatformMetadata(
          platform = descriptor.id,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          title = title,
          thumbnailUrl = thumb,
          capability = PlatformDownloadCapability.Supported,
          statusMessage = "Public Twitch clip stream resolved.",
          supportsRange = formats.any { it.downloadType == com.example.data.DownloadType.DIRECT },
          formats = formats,
          headers = mapOf("Referer" to page.finalUrl),
          adapterName = "${descriptor.displayName} Adapter",
        )
      }

      if (!thumb.isNullOrBlank() || title != "Twitch Broadcast") {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.MetadataOnly,
          reason =
            "Twitch live broadcasts and protected VODs do not provide an authorized direct download endpoint. Watch in the Twitch app or integrated Browser.",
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
        reason = "No authorized downloadable stream found for this Twitch URL.",
        requiresBrowserFallback = true,
      )
    }
}
