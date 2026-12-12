package com.example.platforms.adapters

import com.example.network.FacebookSourceAdapter
import com.example.network.NetworkClient
import com.example.network.WebViewCookieJar
import com.example.platforms.PlatformAuthenticationManager
import com.example.platforms.PlatformDescriptor
import com.example.platforms.PlatformDetector
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.PlatformMetadata
import com.example.platforms.PlatformResolver
import com.example.platforms.SocialPlatformId
import okhttp3.OkHttpClient

class FacebookPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val cookieJar: WebViewCookieJar = NetworkClient.cookieJar,
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.FACEBOOK)

  private val delegate by lazy { FacebookSourceAdapter(client = client, cookieJar = cookieJar) }

  override fun canHandle(url: String): Boolean = delegate.canHandle(url)

  override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata {
    val probe = delegate.probe(url)
    val capability =
      when {
        probe.isSupported && probe.formats.isNotEmpty() -> PlatformDownloadCapability.Supported
        probe.failureKind == com.example.data.ProbeFailureKind.LOGIN_REQUIRED -> PlatformDownloadCapability.AuthenticationRequired
        probe.failureKind == com.example.data.ProbeFailureKind.NETWORK_ERROR ||
          probe.failureKind == com.example.data.ProbeFailureKind.UNAVAILABLE -> PlatformDownloadCapability.TemporarilyUnavailable
        probe.failureKind == com.example.data.ProbeFailureKind.DRM_OR_POLICY -> PlatformDownloadCapability.PermissionRequired
        !probe.thumbnailUrl.isNullOrBlank() -> PlatformDownloadCapability.MetadataOnly
        else -> PlatformDownloadCapability.Unsupported
      }
    return PlatformMetadata(
      platform = descriptor.id,
      sourceUrl = probe.sourceUrl,
      resolvedUrl = probe.resolvedUrl ?: probe.sourceUrl,
      title = probe.title,
      author = probe.author,
      thumbnailUrl = probe.thumbnailUrl,
      capability = capability,
      statusMessage = probe.unsupportedReason ?: "Public Facebook media resolved and ready to download.",
      isDrmProtected = probe.isDrmProtected,
      supportsRange = probe.supportsRange,
      formats = probe.formats,
      headers = probe.headers,
      adapterName = probe.adapterName,
      requiresBrowserFallback = probe.requiresBrowserFallback || capability != PlatformDownloadCapability.Supported,
      canOpenOriginalPlatform = true,
    )
  }
}
