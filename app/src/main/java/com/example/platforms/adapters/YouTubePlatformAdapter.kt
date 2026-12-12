package com.example.platforms.adapters

import com.example.network.NetworkClient
import com.example.network.YouTubeOfficialAdapter
import com.example.platforms.PlatformAuthenticationManager
import com.example.platforms.PlatformDescriptor
import com.example.platforms.PlatformDetector
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.PlatformMetadata
import com.example.platforms.PlatformResolver
import com.example.platforms.SocialPlatformId
import okhttp3.OkHttpClient

class YouTubePlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val oEmbedEndpointBase: String = "https://www.youtube.com/oembed",
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.YOUTUBE)

  private val delegate by lazy {
    YouTubeOfficialAdapter(client = client, oEmbedEndpointBase = oEmbedEndpointBase)
  }

  override fun canHandle(url: String): Boolean = delegate.canHandle(url)

  override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata {
    val probe = delegate.probe(url)
    return PlatformMetadata(
      platform = descriptor.id,
      sourceUrl = probe.sourceUrl,
      resolvedUrl = probe.resolvedUrl ?: probe.sourceUrl,
      title = probe.title,
      author = probe.author,
      thumbnailUrl = probe.thumbnailUrl,
      capability = PlatformDownloadCapability.DRMProtected,
      statusMessage = probe.unsupportedReason ?: descriptor.policySummaryEn,
      isDrmProtected = true,
      adapterName = probe.adapterName,
      requiresBrowserFallback = true,
      canOpenOriginalPlatform = true,
    )
  }
}
