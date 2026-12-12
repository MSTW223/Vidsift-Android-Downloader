package com.example.platforms

import com.example.data.MediaFormatOption

enum class SocialPlatformId {
  FACEBOOK,
  INSTAGRAM,
  YOUTUBE,
  TIKTOK,
  X_TWITTER,
  SNAPCHAT,
  PINTEREST,
  REDDIT,
  THREADS,
  TWITCH,
  VIMEO,
  DAILYMOTION,
  LIKEE,
  KWAI,
}

enum class PlatformDownloadCapability {
  Supported,
  MetadataOnly,
  AuthenticationRequired,
  PermissionRequired,
  Unsupported,
  DRMProtected,
  TemporarilyUnavailable,
}

enum class PlatformAuthType {
  NONE,
  OAUTH2_PKCE,
  OFFICIAL_BROWSER_SESSION,
}

data class PlatformDescriptor(
  val id: SocialPlatformId,
  val displayName: String,
  val shortBadge: String,
  val accentColorHex: Long,
  val supportedDomains: List<String>,
  val officialBaseUrl: String,
  val authType: PlatformAuthType,
  val oauthAuthorizeUrl: String? = null,
  val oauthTokenUrl: String? = null,
  val oauthScopes: String? = null,
  val requiresDeveloperClientId: Boolean = false,
  val supportsAuthorizedPublicMediaDownload: Boolean,
  val policySummaryEn: String,
  val policySummaryAr: String,
)

data class PlatformMetadata(
  val platform: SocialPlatformId,
  val sourceUrl: String,
  val resolvedUrl: String = sourceUrl,
  val title: String,
  val author: String? = null,
  val thumbnailUrl: String? = null,
  val durationMs: Long = 0L,
  val capability: PlatformDownloadCapability,
  val statusMessage: String,
  val isDrmProtected: Boolean = false,
  val supportsRange: Boolean = false,
  val formats: List<MediaFormatOption> = emptyList(),
  val headers: Map<String, String> = emptyMap(),
  val adapterName: String,
  val requiresBrowserFallback: Boolean = false,
  val canOpenOriginalPlatform: Boolean = true,
) {
  val isDownloadable: Boolean
    get() = capability == PlatformDownloadCapability.Supported && formats.isNotEmpty()
}

data class PlatformAccountState(
  val platform: SocialPlatformId,
  val isConnected: Boolean = false,
  val accountLabel: String? = null,
  val expiresAtMs: Long = 0L,
  val hasRefreshToken: Boolean = false,
  val customClientId: String = "",
  val lastAuthError: String? = null,
) {
  val isExpired: Boolean
    get() = isConnected && expiresAtMs > 0L && System.currentTimeMillis() >= expiresAtMs
}

interface PlatformResolver {
  val descriptor: PlatformDescriptor
  fun canHandle(url: String): Boolean
  suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata
}
