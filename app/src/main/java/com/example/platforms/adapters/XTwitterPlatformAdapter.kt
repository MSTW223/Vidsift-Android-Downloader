package com.example.platforms.adapters

import com.example.network.NetworkClient
import com.example.network.UrlNormalizer
import com.example.network.WebViewCookieJar
import com.example.network.XTwitterSourceAdapter
import com.example.platforms.PlatformAuthenticationManager
import com.example.platforms.PlatformDescriptor
import com.example.platforms.PlatformDetector
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.PlatformMetadata
import com.example.platforms.PlatformResolver
import com.example.platforms.SocialPlatformId
import com.example.utils.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

class XTwitterPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val cookieJar: WebViewCookieJar = NetworkClient.cookieJar,
  private val syndicationEndpointBase: String = "https://cdn.syndication.twimg.com/tweet-result",
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.X_TWITTER)

  private val delegate by lazy {
    XTwitterSourceAdapter(
      client = client,
      cookieJar = cookieJar,
      syndicationEndpointBase = syndicationEndpointBase,
    )
  }

  override fun canHandle(url: String): Boolean = delegate.canHandle(url)

  override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata =
    withContext(Dispatchers.IO) {
      try {
        val probe = delegate.probe(url)
        val capability =
          when {
            probe.isSupported && probe.formats.isNotEmpty() -> PlatformDownloadCapability.Supported
            probe.failureKind == com.example.data.ProbeFailureKind.LOGIN_REQUIRED -> PlatformDownloadCapability.AuthenticationRequired
            probe.failureKind == com.example.data.ProbeFailureKind.NETWORK_ERROR ||
              probe.failureKind == com.example.data.ProbeFailureKind.UNAVAILABLE -> PlatformDownloadCapability.TemporarilyUnavailable
            probe.failureKind == com.example.data.ProbeFailureKind.DRM_OR_POLICY -> PlatformDownloadCapability.DRMProtected
            !probe.thumbnailUrl.isNullOrBlank() -> PlatformDownloadCapability.MetadataOnly
            else -> PlatformDownloadCapability.Unsupported
          }
        PlatformMetadata(
          platform = descriptor.id,
          sourceUrl = probe.sourceUrl,
          resolvedUrl = probe.resolvedUrl ?: probe.sourceUrl,
          title = probe.title,
          author = probe.author,
          thumbnailUrl = probe.thumbnailUrl,
          capability = capability,
          statusMessage = probe.unsupportedReason ?: "Public X (Twitter) video variants resolved.",
          isDrmProtected = probe.isDrmProtected,
          supportsRange = probe.supportsRange,
          formats = probe.formats,
          headers = probe.headers,
          adapterName = probe.adapterName,
          requiresBrowserFallback = probe.requiresBrowserFallback || capability != PlatformDownloadCapability.Supported,
          canOpenOriginalPlatform = true,
        )
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        AppLogger.e("XAdapter", "Failed resolving ${UrlNormalizer.redactUrlForLog(url)}", e)
        SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = url,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Could not inspect X (Twitter) link: ${e.message ?: e.javaClass.simpleName}",
          requiresBrowserFallback = true,
        )
      }
    }
}
