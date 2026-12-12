package com.example.platforms

import com.example.data.MediaPlatform
import com.example.data.MediaProbeResult
import com.example.data.ProbeFailureKind
import com.example.network.UrlNormalizer
import com.example.platforms.adapters.DailymotionPlatformAdapter
import com.example.platforms.adapters.FacebookPlatformAdapter
import com.example.platforms.adapters.InstagramPlatformAdapter
import com.example.platforms.adapters.KwaiPlatformAdapter
import com.example.platforms.adapters.LikeePlatformAdapter
import com.example.platforms.adapters.PinterestPlatformAdapter
import com.example.platforms.adapters.RedditPlatformAdapter
import com.example.platforms.adapters.SnapchatPlatformAdapter
import com.example.platforms.adapters.ThreadsPlatformAdapter
import com.example.platforms.adapters.TikTokPlatformAdapter
import com.example.platforms.adapters.TwitchPlatformAdapter
import com.example.platforms.adapters.VimeoPlatformAdapter
import com.example.platforms.adapters.XTwitterPlatformAdapter
import com.example.platforms.adapters.YouTubePlatformAdapter

class SocialPlatformRegistry(
  internal val authManager: PlatformAuthenticationManager,
  private val resolvers: List<PlatformResolver> =
    listOf(
      YouTubePlatformAdapter(),
      FacebookPlatformAdapter(),
      InstagramPlatformAdapter(),
      TikTokPlatformAdapter(),
      XTwitterPlatformAdapter(),
      SnapchatPlatformAdapter(),
      PinterestPlatformAdapter(),
      RedditPlatformAdapter(),
      ThreadsPlatformAdapter(),
      TwitchPlatformAdapter(),
      VimeoPlatformAdapter(),
      DailymotionPlatformAdapter(),
      LikeePlatformAdapter(),
      KwaiPlatformAdapter(),
    ),
) {

  fun findResolver(url: String): PlatformResolver? = resolvers.firstOrNull { it.canHandle(url) }

  fun findResolverById(id: SocialPlatformId): PlatformResolver? = resolvers.firstOrNull { it.descriptor.id == id }

  suspend fun resolveSocialUrl(rawInput: String): PlatformMetadata? {
    val detection = PlatformDetector.normalizeAndDetect(rawInput)
    val cleanUrl = detection.normalizedUrl ?: return null
    val resolver =
      findResolver(cleanUrl)
        ?: detection.platformId?.let { findResolverById(it) }
        ?: return null
    return resolver.resolve(cleanUrl, authManager)
  }

  fun toMediaProbeResult(meta: PlatformMetadata): MediaProbeResult {
    val isSupported = meta.isDownloadable
    val failureKind =
      if (isSupported) {
        null
      } else {
        when (meta.capability) {
          PlatformDownloadCapability.DRMProtected -> ProbeFailureKind.DRM_OR_POLICY
          PlatformDownloadCapability.AuthenticationRequired,
          PlatformDownloadCapability.PermissionRequired -> ProbeFailureKind.LOGIN_REQUIRED
          PlatformDownloadCapability.TemporarilyUnavailable -> ProbeFailureKind.UNAVAILABLE
          PlatformDownloadCapability.MetadataOnly,
          PlatformDownloadCapability.Unsupported -> ProbeFailureKind.NO_MEDIA_FOUND
          PlatformDownloadCapability.Supported -> null
        }
      }
    val legacyPlatform =
      when (meta.platform) {
        SocialPlatformId.FACEBOOK -> MediaPlatform.FACEBOOK
        SocialPlatformId.X_TWITTER -> MediaPlatform.X_TWITTER
        SocialPlatformId.YOUTUBE -> MediaPlatform.YOUTUBE
        else -> UrlNormalizer.classifyPlatform("", "", meta.resolvedUrl)
      }
    return MediaProbeResult(
      sourceUrl = meta.sourceUrl,
      title = meta.title,
      thumbnailUrl = meta.thumbnailUrl,
      durationMs = meta.durationMs,
      adapterName = meta.adapterName,
      isSupported = isSupported,
      unsupportedReason = if (isSupported) null else meta.statusMessage,
      isDrmProtected = meta.isDrmProtected,
      supportsRange = meta.supportsRange,
      formats = meta.formats,
      headers = meta.headers,
      platform = legacyPlatform,
      failureKind = failureKind,
      resolvedUrl = meta.resolvedUrl,
      requiresBrowserFallback = meta.requiresBrowserFallback,
      socialPlatformId = meta.platform,
      capability = meta.capability,
      author = meta.author,
      canOpenOriginalPlatform = meta.canOpenOriginalPlatform,
    )
  }
}
