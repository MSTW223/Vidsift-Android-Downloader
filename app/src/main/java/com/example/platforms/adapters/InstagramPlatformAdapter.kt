package com.example.platforms.adapters

import android.net.Uri
import com.example.network.HtmlMediaExtractor
import com.example.network.NetworkClient
import com.example.network.UrlNormalizer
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

class InstagramPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.INSTAGRAM)

  override fun canHandle(url: String): Boolean {
    val host = Uri.parse(url).host?.lowercase(Locale.US) ?: return false
    return host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am"
  }

  override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata =
    withContext(Dispatchers.IO) {
      val hasSession = authManager.hasBrowserSession(descriptor.id)
      val fetch = SharedPlatformHttp.fetchPage(client, url)

      if (fetch.error != null) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = fetch.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Could not connect to Instagram: ${fetch.error.message ?: fetch.error.javaClass.simpleName}",
          requiresBrowserFallback = true,
        )
      }

      if (fetch.statusCode == 404 || fetch.statusCode == 410) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = fetch.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Instagram post or reel is unavailable or deleted (HTTP ${fetch.statusCode}).",
        )
      }

      val finalPath = Uri.parse(fetch.finalUrl).path?.lowercase(Locale.US).orEmpty()
      val isLoginWall =
        fetch.statusCode == 401 ||
          fetch.statusCode == 403 ||
          finalPath.contains("/accounts/login") ||
          fetch.body.contains("Log in to Instagram", ignoreCase = true)

      val title = HtmlMediaExtractor.extractTitle(fetch.body, "Instagram Media")
      val thumb = HtmlMediaExtractor.extractThumbnail(fetch.body)

      if (isLoginWall) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = fetch.finalUrl,
          capability = PlatformDownloadCapability.AuthenticationRequired,
          reason =
            if (hasSession) {
              "Instagram session expired or this post is restricted to approved followers. Open in the integrated Browser to inspect authorized playback."
            } else {
              "Instagram restricts unauthenticated access and requires signing in to view this post."
            },
          title = title,
          thumbnailUrl = thumb,
          requiresBrowserFallback = true,
        )
      }

      val extraVideoUrls =
        Regex(""""video_url"\s*:\s*"(https?:[^"]+)"""")
          .findAll(fetch.body)
          .map { HtmlMediaExtractor.unescapeUrl(it.groupValues[1]) }
          .filter { FormatUtils.isValidHttpUrl(it) }
          .toList()

      val formats =
        SharedPlatformHttp.extractPublicVideoFormats(
          client = client,
          html = fetch.body,
          pageUrl = fetch.finalUrl,
          idPrefix = "ig",
          extraMediaUrls = extraVideoUrls,
        )

      if (formats.isNotEmpty()) {
        return@withContext PlatformMetadata(
          platform = descriptor.id,
          sourceUrl = url,
          resolvedUrl = fetch.finalUrl,
          title = title,
          thumbnailUrl = thumb,
          capability = PlatformDownloadCapability.Supported,
          statusMessage = "Authorized public Instagram video stream detected (${formats.size} format).",
          supportsRange = formats.any { it.downloadType == com.example.data.DownloadType.DIRECT },
          formats = formats,
          headers = mapOf("Referer" to fetch.finalUrl),
          adapterName = "${descriptor.displayName} Adapter",
        )
      }

      // If preview metadata/thumbnail exists but Instagram did not expose a direct video stream
      if (!thumb.isNullOrBlank() || title != "Instagram Media") {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = fetch.finalUrl,
          capability = PlatformDownloadCapability.MetadataOnly,
          reason =
            "Instagram provided preview metadata only and does not expose a direct downloadable video stream without authorized playback.",
          title = title,
          thumbnailUrl = thumb,
          requiresBrowserFallback = true,
        )
      }

      SharedPlatformHttp.buildFailureMetadata(
        descriptor = descriptor,
        sourceUrl = url,
        resolvedUrl = fetch.finalUrl,
        capability = PlatformDownloadCapability.Unsupported,
        reason = "Instagram did not expose downloadable media for ${UrlNormalizer.redactUrlForLog(url)}.",
        requiresBrowserFallback = true,
      )
    }
}
