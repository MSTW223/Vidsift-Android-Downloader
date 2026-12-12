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
import okhttp3.OkHttpClient
import java.util.Locale

class TikTokPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val oEmbedEndpointBase: String = "https://www.tiktok.com/oembed",
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.TIKTOK)

  override fun canHandle(url: String): Boolean {
    val host = Uri.parse(url).host?.lowercase(Locale.US) ?: return false
    return host == "tiktok.com" || host.endsWith(".tiktok.com")
  }

  override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata {
    // 1. Query official TikTok oEmbed API first (returns official title, author, thumbnail for public videos)
    val oembed = SharedPlatformHttp.fetchOEmbed(client, oEmbedEndpointBase, url)

    // 2. Fetch public page metadata & redirects (e.g. vm.tiktok.com shortlinks)
    val page = SharedPlatformHttp.fetchPage(client, url)
    if (page.error != null && oembed.title == null && oembed.thumbnailUrl == null) {
      return SharedPlatformHttp.buildFailureMetadata(
        descriptor = descriptor,
        sourceUrl = url,
        resolvedUrl = page.finalUrl,
        capability = PlatformDownloadCapability.TemporarilyUnavailable,
        reason = "Network error inspecting TikTok URL: ${page.error.message ?: page.error.javaClass.simpleName}",
        requiresBrowserFallback = true,
      )
    }

    if (page.statusCode == 404 || page.statusCode == 410 || oembed.httpStatus == 404) {
      return SharedPlatformHttp.buildFailureMetadata(
        descriptor = descriptor,
        sourceUrl = url,
        resolvedUrl = page.finalUrl,
        capability = PlatformDownloadCapability.TemporarilyUnavailable,
        reason = "TikTok video is unavailable, private, or was removed.",
      )
    }

    val title = oembed.title ?: HtmlMediaExtractor.extractTitle(page.body, "TikTok Video")
    val thumb = oembed.thumbnailUrl ?: HtmlMediaExtractor.extractThumbnail(page.body)

    if (page.statusCode == 401 || page.statusCode == 403 || page.finalUrl.contains("/login")) {
      return SharedPlatformHttp.buildFailureMetadata(
        descriptor = descriptor,
        sourceUrl = url,
        resolvedUrl = page.finalUrl,
        capability = PlatformDownloadCapability.AuthenticationRequired,
        reason = "TikTok requires login or restricted verification for this link.",
        title = title,
        author = oembed.author,
        thumbnailUrl = thumb,
        requiresBrowserFallback = true,
      )
    }

    if (SharedPlatformHttp.hasDrmIndicators(page.body)) {
      return SharedPlatformHttp.buildFailureMetadata(
        descriptor = descriptor,
        sourceUrl = url,
        resolvedUrl = page.finalUrl,
        capability = PlatformDownloadCapability.DRMProtected,
        reason = "This TikTok stream uses DRM or protected playback.",
        title = title,
        author = oembed.author,
        thumbnailUrl = thumb,
        requiresBrowserFallback = true,
      )
    }

    // Only accept clean OpenGraph / <video> tags if the source itself explicitly serves them
    val formats =
      if (page.body.isNotEmpty()) {
        SharedPlatformHttp.extractPublicVideoFormats(
          client = client,
          html = page.body,
          pageUrl = page.finalUrl,
          idPrefix = "tt",
        )
      } else {
        emptyList()
      }

    if (formats.isNotEmpty()) {
      return PlatformMetadata(
        platform = descriptor.id,
        sourceUrl = url,
        resolvedUrl = page.finalUrl,
        title = title,
        author = oembed.author,
        thumbnailUrl = thumb,
        capability = PlatformDownloadCapability.Supported,
        statusMessage = "Public TikTok media stream resolved.",
        supportsRange = formats.any { it.downloadType == com.example.data.DownloadType.DIRECT },
        formats = formats,
        headers = mapOf("Referer" to page.finalUrl),
        adapterName = "${descriptor.displayName} Adapter",
      )
    }

    if (oembed.title != null || !thumb.isNullOrBlank()) {
      return SharedPlatformHttp.buildFailureMetadata(
        descriptor = descriptor,
        sourceUrl = url,
        resolvedUrl = page.finalUrl,
        capability = PlatformDownloadCapability.MetadataOnly,
        reason =
          "Official TikTok oEmbed preview loaded. TikTok's official API does not authorize direct video file downloads; open the post on TikTok or in the Browser.",
        title = title,
        author = oembed.author,
        thumbnailUrl = thumb,
        requiresBrowserFallback = true,
      )
    }

    return SharedPlatformHttp.buildFailureMetadata(
      descriptor = descriptor,
      sourceUrl = url,
      resolvedUrl = page.finalUrl,
      capability = PlatformDownloadCapability.Unsupported,
      reason = "TikTok did not expose an authorized downloadable video stream for this link.",
      requiresBrowserFallback = true,
    )
  }
}
