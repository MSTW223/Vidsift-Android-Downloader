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
import com.example.utils.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

  fun findResolver(url: String): PlatformResolver? =
    resolvers.firstOrNull { runCatching { it.canHandle(url) }.getOrDefault(false) }

  fun findResolverById(id: SocialPlatformId): PlatformResolver? =
    resolvers.firstOrNull { it.descriptor.id == id }

  suspend fun resolveSocialUrl(rawInput: String): PlatformMetadata? = withContext(Dispatchers.IO) {
    val detection = PlatformDetector.normalizeAndDetect(rawInput)
    val cleanUrl = detection.normalizedUrl ?: return@withContext null
    val resolver =
      findResolver(cleanUrl)
        ?: detection.platformId?.let { findResolverById(it) }
        ?: return@withContext null
    try {
      resolver.resolve(cleanUrl, authManager)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppLogger.e("SocialRegistry", "Resolver ${resolver.descriptor.displayName} failed for ${UrlNormalizer.redactUrlForLog(cleanUrl)}", e)
      PlatformMetadata(
        platform = resolver.descriptor.id,
        sourceUrl = cleanUrl,
        resolvedUrl = cleanUrl,
        title = "${resolver.descriptor.displayName} Post",
        capability = PlatformDownloadCapability.TemporarilyUnavailable,
        statusMessage = "Unable to inspect ${resolver.descriptor.displayName} link: ${e.message ?: e.javaClass.simpleName}",
        adapterName = "${resolver.descriptor.displayName} Adapter",
        requiresBrowserFallback = true,
        canOpenOriginalPlatform = true,
      )
    }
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
