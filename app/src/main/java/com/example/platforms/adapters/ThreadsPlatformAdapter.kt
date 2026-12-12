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

class ThreadsPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.THREADS)

  override fun canHandle(url: String): Boolean {
    val host = Uri.parse(url).host?.lowercase(Locale.US) ?: return false
    return host == "threads.net" || host.endsWith(".threads.net") ||
      host == "threads.com" || host.endsWith(".threads.com")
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
          reason = "Could not connect to Threads: ${page.error.message ?: page.error.javaClass.simpleName}",
          requiresBrowserFallback = true,
        )
      }

      if (page.statusCode == 404 || page.statusCode == 410) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Threads post not found or unavailable (HTTP ${page.statusCode}).",
        )
      }

      val title = HtmlMediaExtractor.extractTitle(page.body, "Threads Post")
      val thumb = HtmlMediaExtractor.extractThumbnail(page.body)

      if (page.statusCode == 401 || page.statusCode == 403 || page.finalUrl.contains("/login")) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.AuthenticationRequired,
          reason = "Threads requires authentication to view this post.",
          title = title,
          thumbnailUrl = thumb,
          requiresBrowserFallback = true,
        )
      }

      val formats =
        SharedPlatformHttp.extractPublicVideoFormats(
          client = client,
          html = page.body,
          pageUrl = page.finalUrl,
          idPrefix = "threads",
        )

      if (formats.isNotEmpty()) {
        return@withContext PlatformMetadata(
          platform = descriptor.id,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          title = title,
          thumbnailUrl = thumb,
          capability = PlatformDownloadCapability.Supported,
          statusMessage = "Public Threads video stream resolved (${formats.size} format).",
          supportsRange = formats.any { it.downloadType == com.example.data.DownloadType.DIRECT },
          formats = formats,
          headers = mapOf("Referer" to page.finalUrl),
          adapterName = "${descriptor.displayName} Adapter",
        )
      }

      if (!thumb.isNullOrBlank() || title != "Threads Post") {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.MetadataOnly,
          reason = "This Threads post is text/image-only or does not expose a direct video download stream.",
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
        reason = "No downloadable video was found in this Threads link.",
        requiresBrowserFallback = true,
      )
    }
}
