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
  CONFIDENTIAL_BACKEND_OAUTH,
}

enum class AuthSupportLevel {
  NATIVE_OAUTH2_PKCE,
  CONFIDENTIAL_BACKEND_REQUIRED,
  NO_PUBLIC_OAUTH,
}

enum class ConnectionStatus {
  DISCONNECTED,
  CONNECTING,
  CONNECTED,
  RECONNECT_REQUIRED,
  DISCONNECTING,
  ERROR,
  UNSUPPORTED,
}

enum class RevocationOutcome {
  NONE,
  LOCAL_AND_PLATFORM_REVOKED,
  LOCAL_CLEARED_PLATFORM_UNSUPPORTED,
  LOCAL_CLEARED_PLATFORM_REVOCATION_FAILED,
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
  val providerName: String = platform.name,
  val authSupportLevel: AuthSupportLevel = AuthSupportLevel.NO_PUBLIC_OAUTH,
  val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
  val accountId: String? = null,
  val displayName: String? = null,
  val accountHandle: String? = null,
  val avatarUrl: String? = null,
  val tokenExpiresAtMs: Long = 0L,
  val lastAuthenticatedAtMs: Long = 0L,
  val hasRefreshToken: Boolean = false,
  val revocationOutcome: RevocationOutcome = RevocationOutcome.NONE,
  val statusMessage: String? = null,
  val lastAuthError: String? = null,
) {
  val isConnected: Boolean
    get() = connectionStatus == ConnectionStatus.CONNECTED

  val isExpired: Boolean
    get() =
      connectionStatus == ConnectionStatus.RECONNECT_REQUIRED ||
        (connectionStatus == ConnectionStatus.CONNECTED &&
          tokenExpiresAtMs > 0L &&
          System.currentTimeMillis() >= tokenExpiresAtMs)

  val isInProgress: Boolean
    get() = connectionStatus == ConnectionStatus.CONNECTING || connectionStatus == ConnectionStatus.DISCONNECTING

  val accountLabel: String?
    get() =
      when {
        !displayName.isNullOrBlank() && !accountHandle.isNullOrBlank() && displayName != accountHandle ->
          "$displayName ($accountHandle)"
        !displayName.isNullOrBlank() -> displayName
        !accountHandle.isNullOrBlank() -> accountHandle
        !accountId.isNullOrBlank() -> accountId
        else -> null
      }
}

interface PlatformResolver {
  val descriptor: PlatformDescriptor
  fun canHandle(url: String): Boolean
  suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata
}
