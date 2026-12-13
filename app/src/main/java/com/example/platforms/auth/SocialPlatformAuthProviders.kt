package com.example.platforms.auth

import android.net.Uri
import com.example.platforms.AuthSupportLevel
import com.example.platforms.RevocationOutcome
import com.example.platforms.SocialPlatformId
import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Google / YouTube Data API v3 OAuth 2.0 + PKCE + RFC 7009 Revocation.
 */
class YouTubeAuthProvider(
  private val authorizeBaseUrl: String = "https://accounts.google.com/o/oauth2/v2/auth",
  private val tokenEndpointUrl: String = "https://oauth2.googleapis.com/token",
  private val userInfoEndpointUrl: String = "https://www.googleapis.com/oauth2/v3/userinfo",
  private val revokeEndpointUrl: String = "https://oauth2.googleapis.com/revoke",
) : PlatformAuthProvider {

  override val platformId: SocialPlatformId = SocialPlatformId.YOUTUBE
  override val providerName: String = "Google / YouTube OAuth"
  override val supportLevel: AuthSupportLevel = AuthSupportLevel.NATIVE_OAUTH2_PKCE
  override val supportsExternalRevocation: Boolean = true

  override val requirementsSummaryEn: String =
    "Uses Google OAuth 2.0 PKCE + OpenID UserInfo / YouTube read-only scope. Requires a Google Cloud Android/Web Client ID (YOUTUBE_OAUTH_CLIENT_ID)."

  override val requirementsSummaryAr: String =
    "يستخدم Google OAuth 2.0 PKCE مع صلاحية قراءة YouTube وبيانات OpenID. يتطلب معرّف عميل Google Cloud مسجلاً (YOUTUBE_OAUTH_CLIENT_ID)."

  override fun isConfigured(config: OAuthAppConfig): Boolean =
    config.clientIdFor(platformId).isNotEmpty()

  override fun unconfiguredReason(config: OAuthAppConfig): String =
    "Google / YouTube OAuth is not configured (YOUTUBE_OAUTH_CLIENT_ID is empty)."

  override fun buildAuthorizeUrl(
    config: OAuthAppConfig,
    state: String,
    codeChallenge: String,
    redirectUri: String,
  ): String {
    return Uri.parse(authorizeBaseUrl).buildUpon()
      .appendQueryParameter("client_id", config.clientIdFor(platformId))
      .appendQueryParameter("redirect_uri", redirectUri)
      .appendQueryParameter("response_type", "code")
      .appendQueryParameter("scope", "openid profile https://www.googleapis.com/auth/youtube.readonly")
      .appendQueryParameter("access_type", "offline")
      .appendQueryParameter("prompt", "consent")
      .appendQueryParameter("state", state)
      .appendQueryParameter("code_challenge", codeChallenge)
      .appendQueryParameter("code_challenge_method", "S256")
      .build()
      .toString()
  }

  override suspend fun exchangeCode(
    client: OkHttpClient,
    config: OAuthAppConfig,
    code: String,
    codeVerifier: String,
    redirectUri: String,
  ): OAuthTokenExchangeOutcome {
    val clientId = config.clientIdFor(platformId)
    if (clientId.isEmpty()) return OAuthTokenExchangeOutcome.Failure(unconfiguredReason(config))
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = tokenEndpointUrl,
      formParams =
        mapOf(
          "grant_type" to "authorization_code",
          "client_id" to clientId,
          "redirect_uri" to redirectUri,
          "code" to code,
          "code_verifier" to codeVerifier,
        ),
    )
  }

  override suspend fun fetchUserProfile(client: OkHttpClient, accessToken: String): OAuthProfileOutcome {
    return try {
      val (code, json) = OAuthHttpSupport.executeAuthorizedJsonGet(client, userInfoEndpointUrl, accessToken)
      if (code == 401 || code == 403) {
        return OAuthProfileOutcome.Failure("Google token rejected or revoked (HTTP $code).", isUnauthorized = true)
      }
      if (code !in 200..299 || json == null) {
        return OAuthProfileOutcome.Failure("Google profile verification failed (HTTP $code).")
      }
      val sub = json.optString("sub").trim()
      val name = json.optString("name").trim().ifBlank { json.optString("email").trim() }
      if (sub.isEmpty() || name.isEmpty()) {
        return OAuthProfileOutcome.Failure("Google UserInfo did not return verified user ID and name.")
      }
      OAuthProfileOutcome.Verified(
        accountId = sub,
        displayName = name,
        accountHandle = json.optString("email").takeIf { it.isNotBlank() },
        avatarUrl = json.optString("picture").takeIf { it.startsWith("http") },
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      OAuthProfileOutcome.Failure("Network error verifying Google profile: ${e.message ?: e.javaClass.simpleName}")
    }
  }

  override suspend fun refreshAccessToken(
    client: OkHttpClient,
    config: OAuthAppConfig,
    refreshToken: String,
  ): OAuthTokenExchangeOutcome {
    val clientId = config.clientIdFor(platformId)
    if (clientId.isEmpty()) return OAuthTokenExchangeOutcome.Failure(unconfiguredReason(config), requiresReconnect = true)
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = tokenEndpointUrl,
      formParams =
        mapOf(
          "grant_type" to "refresh_token",
          "client_id" to clientId,
          "refresh_token" to refreshToken,
        ),
    )
  }

  override suspend fun revokeToken(
    client: OkHttpClient,
    config: OAuthAppConfig,
    accessToken: String,
    refreshToken: String,
  ): PlatformRevocationOutcome {
    val tokenToRevoke = refreshToken.ifBlank { accessToken }
    if (tokenToRevoke.isBlank()) {
      return PlatformRevocationOutcome(RevocationOutcome.LOCAL_CLEARED_PLATFORM_UNSUPPORTED, "Local session cleared.")
    }
    return OAuthHttpSupport.executeFormRevoke(
      client = client,
      providerName = providerName,
      revokeUrl = revokeEndpointUrl,
      formParams = mapOf("token" to tokenToRevoke),
    )
  }
}

/**
 * X (Twitter) OAuth 2.0 PKCE + Users Me + RFC 7009 Revocation.
 */
class XTwitterAuthProvider(
  private val authorizeBaseUrl: String = "https://x.com/i/oauth2/authorize",
  private val tokenEndpointUrl: String = "https://api.x.com/2/oauth2/token",
  private val profileEndpointUrl: String = "https://api.x.com/2/users/me?user.fields=profile_image_url,username,name",
  private val revokeEndpointUrl: String = "https://api.x.com/2/oauth2/revoke",
) : PlatformAuthProvider {

  override val platformId: SocialPlatformId = SocialPlatformId.X_TWITTER
  override val providerName: String = "X OAuth 2.0"
  override val supportLevel: AuthSupportLevel = AuthSupportLevel.NATIVE_OAUTH2_PKCE
  override val supportsExternalRevocation: Boolean = true

  override val requirementsSummaryEn: String =
    "Uses X API v2 OAuth 2.0 PKCE (public native client). Requires X_OAUTH_CLIENT_ID configured with redirect URI streamvault://oauth/callback."

  override val requirementsSummaryAr: String =
    "يستخدم X API v2 OAuth 2.0 PKCE للتطبيقات الأصلية. يتطلب إعداد X_OAUTH_CLIENT_ID مع رابط التوجيه streamvault://oauth/callback."

  override fun isConfigured(config: OAuthAppConfig): Boolean = config.clientIdFor(platformId).isNotEmpty()
  override fun unconfiguredReason(config: OAuthAppConfig): String =
    "X (Twitter) OAuth 2.0 Client ID (X_OAUTH_CLIENT_ID) is not configured in this build."

  override fun buildAuthorizeUrl(config: OAuthAppConfig, state: String, codeChallenge: String, redirectUri: String): String {
    return Uri.parse(authorizeBaseUrl).buildUpon()
      .appendQueryParameter("response_type", "code")
      .appendQueryParameter("client_id", config.clientIdFor(platformId))
      .appendQueryParameter("redirect_uri", redirectUri)
      .appendQueryParameter("scope", "tweet.read users.read offline.access")
      .appendQueryParameter("state", state)
      .appendQueryParameter("code_challenge", codeChallenge)
      .appendQueryParameter("code_challenge_method", "S256")
      .build()
      .toString()
  }

  override suspend fun exchangeCode(
    client: OkHttpClient,
    config: OAuthAppConfig,
    code: String,
    codeVerifier: String,
    redirectUri: String,
  ): OAuthTokenExchangeOutcome {
    val clientId = config.clientIdFor(platformId)
    if (clientId.isEmpty()) return OAuthTokenExchangeOutcome.Failure(unconfiguredReason(config))
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = tokenEndpointUrl,
      formParams =
        mapOf(
          "grant_type" to "authorization_code",
          "client_id" to clientId,
          "redirect_uri" to redirectUri,
          "code" to code,
          "code_verifier" to codeVerifier,
        ),
    )
  }

  override suspend fun fetchUserProfile(client: OkHttpClient, accessToken: String): OAuthProfileOutcome {
    return try {
      val (code, json) = OAuthHttpSupport.executeAuthorizedJsonGet(client, profileEndpointUrl, accessToken)
      if (code == 401 || code == 403) {
        return OAuthProfileOutcome.Failure("X token rejected or revoked (HTTP $code).", isUnauthorized = true)
      }
      val data = json?.optJSONObject("data")
      if (code !in 200..299 || data == null) {
        return OAuthProfileOutcome.Failure("X profile verification failed (HTTP $code).")
      }
      val id = data.optString("id").trim()
      val username = data.optString("username").trim()
      val name = data.optString("name").trim().ifBlank { username }
      if (id.isEmpty() || name.isEmpty()) {
        return OAuthProfileOutcome.Failure("X /2/users/me returned incomplete profile data.")
      }
      OAuthProfileOutcome.Verified(
        accountId = id,
        displayName = name,
        accountHandle = if (username.isNotEmpty()) "@$username" else null,
        avatarUrl = data.optString("profile_image_url").takeIf { it.startsWith("http") },
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      OAuthProfileOutcome.Failure("Network error verifying X profile: ${e.message ?: e.javaClass.simpleName}")
    }
  }

  override suspend fun refreshAccessToken(client: OkHttpClient, config: OAuthAppConfig, refreshToken: String): OAuthTokenExchangeOutcome {
    val clientId = config.clientIdFor(platformId)
    if (clientId.isEmpty()) return OAuthTokenExchangeOutcome.Failure(unconfiguredReason(config), requiresReconnect = true)
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = tokenEndpointUrl,
      formParams =
        mapOf(
          "grant_type" to "refresh_token",
          "client_id" to clientId,
          "refresh_token" to refreshToken,
        ),
    )
  }

  override suspend fun revokeToken(
    client: OkHttpClient,
    config: OAuthAppConfig,
    accessToken: String,
    refreshToken: String,
  ): PlatformRevocationOutcome {
    val clientId = config.clientIdFor(platformId)
    val tok = refreshToken.ifBlank { accessToken }
    if (tok.isBlank()) return PlatformRevocationOutcome(RevocationOutcome.LOCAL_CLEARED_PLATFORM_UNSUPPORTED, "Local session cleared.")
    val params = linkedMapOf("token" to tok, "token_type_hint" to if (refreshToken.isNotBlank()) "refresh_token" else "access_token")
    if (clientId.isNotEmpty()) params["client_id"] = clientId
    return OAuthHttpSupport.executeFormRevoke(client, providerName, revokeEndpointUrl, params)
  }
}

/**
 * Reddit Installed-App OAuth 2.0 + Basic(client_id:) + /api/v1/me + /api/v1/revoke_token.
 */
class RedditAuthProvider(
  private val authorizeBaseUrl: String = "https://www.reddit.com/api/v1/authorize.compact",
  private val tokenEndpointUrl: String = "https://www.reddit.com/api/v1/access_token",
  private val profileEndpointUrl: String = "https://oauth.reddit.com/api/v1/me",
  private val revokeEndpointUrl: String = "https://www.reddit.com/api/v1/revoke_token",
) : PlatformAuthProvider {

  override val platformId: SocialPlatformId = SocialPlatformId.REDDIT
  override val providerName: String = "Reddit Installed OAuth"
  override val supportLevel: AuthSupportLevel = AuthSupportLevel.NATIVE_OAUTH2_PKCE
  override val supportsExternalRevocation: Boolean = true

  override val requirementsSummaryEn: String =
    "Uses official Reddit Installed App OAuth 2.0 flow (/api/v1/authorize.compact, Basic client_id auth, /api/v1/me, /api/v1/revoke_token). Requires REDDIT_OAUTH_CLIENT_ID."

  override val requirementsSummaryAr: String =
    "يستخدم تدفق Reddit الرسمي للتطبيقات المثبتة مع التحقق عبر /api/v1/me وإلغاء الصلاحية عبر /api/v1/revoke_token. يتطلب REDDIT_OAUTH_CLIENT_ID."

  override fun isConfigured(config: OAuthAppConfig): Boolean = config.clientIdFor(platformId).isNotEmpty()
  override fun unconfiguredReason(config: OAuthAppConfig): String =
    "Reddit Installed App Client ID (REDDIT_OAUTH_CLIENT_ID) is not configured in this build."

  override fun buildAuthorizeUrl(config: OAuthAppConfig, state: String, codeChallenge: String, redirectUri: String): String {
    return Uri.parse(authorizeBaseUrl).buildUpon()
      .appendQueryParameter("client_id", config.clientIdFor(platformId))
      .appendQueryParameter("response_type", "code")
      .appendQueryParameter("state", state)
      .appendQueryParameter("redirect_uri", redirectUri)
      .appendQueryParameter("duration", "permanent")
      .appendQueryParameter("scope", "identity read")
      .build()
      .toString()
  }

  override suspend fun exchangeCode(
    client: OkHttpClient,
    config: OAuthAppConfig,
    code: String,
    codeVerifier: String,
    redirectUri: String,
  ): OAuthTokenExchangeOutcome {
    val clientId = config.clientIdFor(platformId)
    if (clientId.isEmpty()) return OAuthTokenExchangeOutcome.Failure(unconfiguredReason(config))
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = tokenEndpointUrl,
      formParams =
        mapOf(
          "grant_type" to "authorization_code",
          "code" to code,
          "redirect_uri" to redirectUri,
        ),
      basicAuthClientId = clientId,
    )
  }

  override suspend fun fetchUserProfile(client: OkHttpClient, accessToken: String): OAuthProfileOutcome {
    return try {
      val (code, json) = OAuthHttpSupport.executeAuthorizedJsonGet(client, profileEndpointUrl, accessToken)
      if (code == 401 || code == 403) {
        return OAuthProfileOutcome.Failure("Reddit token rejected or revoked (HTTP $code).", isUnauthorized = true)
      }
      if (code !in 200..299 || json == null) {
        return OAuthProfileOutcome.Failure("Reddit /api/v1/me failed (HTTP $code).")
      }
      val id = json.optString("id").trim()
      val name = json.optString("name").trim()
      if (id.isEmpty() || name.isEmpty()) {
        return OAuthProfileOutcome.Failure("Reddit /api/v1/me returned incomplete user data.")
      }
      val avatar = json.optString("icon_img").substringBefore('?').takeIf { it.startsWith("http") }
      OAuthProfileOutcome.Verified(
        accountId = id,
        displayName = name,
        accountHandle = "u/$name",
        avatarUrl = avatar,
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      OAuthProfileOutcome.Failure("Network error verifying Reddit profile: ${e.message ?: e.javaClass.simpleName}")
    }
  }

  override suspend fun refreshAccessToken(client: OkHttpClient, config: OAuthAppConfig, refreshToken: String): OAuthTokenExchangeOutcome {
    val clientId = config.clientIdFor(platformId)
    if (clientId.isEmpty()) return OAuthTokenExchangeOutcome.Failure(unconfiguredReason(config), requiresReconnect = true)
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = tokenEndpointUrl,
      formParams =
        mapOf(
          "grant_type" to "refresh_token",
          "refresh_token" to refreshToken,
        ),
      basicAuthClientId = clientId,
    )
  }

  override suspend fun revokeToken(
    client: OkHttpClient,
    config: OAuthAppConfig,
    accessToken: String,
    refreshToken: String,
  ): PlatformRevocationOutcome {
    val clientId = config.clientIdFor(platformId)
    val tok = refreshToken.ifBlank { accessToken }
    if (tok.isBlank() || clientId.isBlank()) {
      return PlatformRevocationOutcome(RevocationOutcome.LOCAL_CLEARED_PLATFORM_UNSUPPORTED, "Local Reddit session cleared.")
    }
    return OAuthHttpSupport.executeFormRevoke(
      client = client,
      providerName = providerName,
      revokeUrl = revokeEndpointUrl,
      formParams =
        mapOf(
          "token" to tok,
          "token_type_hint" to if (refreshToken.isNotBlank()) "refresh_token" else "access_token",
        ),
      basicAuthClientId = clientId,
    )
  }
}

/**
 * Snapchat Login Kit OAuth 2.0 PKCE.
 */
class SnapchatAuthProvider(
  private val authorizeBaseUrl: String = "https://accounts.snapchat.com/accounts/oauth2/auth",
  private val tokenEndpointUrl: String = "https://accounts.snapchat.com/accounts/oauth2/token",
  private val profileEndpointUrl: String = "https://kit.snapchat.com/v1/me",
  private val revokeEndpointUrl: String = "https://accounts.snapchat.com/accounts/oauth2/revoke",
) : PlatformAuthProvider {

  override val platformId: SocialPlatformId = SocialPlatformId.SNAPCHAT
  override val providerName: String = "Snapchat Login Kit"
  override val supportLevel: AuthSupportLevel = AuthSupportLevel.NATIVE_OAUTH2_PKCE
  override val supportsExternalRevocation: Boolean = true

  override val requirementsSummaryEn: String =
    "Uses Snapchat Login Kit OAuth 2.0 PKCE. Requires SNAPCHAT_OAUTH_CLIENT_ID registered in Snap Kit."
  override val requirementsSummaryAr: String =
    "يستخدم Snapchat Login Kit OAuth 2.0 PKCE. يتطلب معرّف SNAPCHAT_OAUTH_CLIENT_ID مسجلاً في Snap Kit."

  override fun isConfigured(config: OAuthAppConfig): Boolean = config.clientIdFor(platformId).isNotEmpty()
  override fun unconfiguredReason(config: OAuthAppConfig): String =
    "Snapchat Login Kit Client ID (SNAPCHAT_OAUTH_CLIENT_ID) is not configured in this build."

  override fun buildAuthorizeUrl(config: OAuthAppConfig, state: String, codeChallenge: String, redirectUri: String): String {
    return Uri.parse(authorizeBaseUrl).buildUpon()
      .appendQueryParameter("response_type", "code")
      .appendQueryParameter("client_id", config.clientIdFor(platformId))
      .appendQueryParameter("redirect_uri", redirectUri)
      .appendQueryParameter("scope", "https://auth.snapchat.com/oauth2/api/user.display_name https://auth.snapchat.com/oauth2/api/user.external_id")
      .appendQueryParameter("state", state)
      .appendQueryParameter("code_challenge", codeChallenge)
      .appendQueryParameter("code_challenge_method", "S256")
      .build()
      .toString()
  }

  override suspend fun exchangeCode(
    client: OkHttpClient,
    config: OAuthAppConfig,
    code: String,
    codeVerifier: String,
    redirectUri: String,
  ): OAuthTokenExchangeOutcome {
    val clientId = config.clientIdFor(platformId)
    if (clientId.isEmpty()) return OAuthTokenExchangeOutcome.Failure(unconfiguredReason(config))
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = tokenEndpointUrl,
      formParams =
        mapOf(
          "grant_type" to "authorization_code",
          "client_id" to clientId,
          "redirect_uri" to redirectUri,
          "code" to code,
          "code_verifier" to codeVerifier,
        ),
    )
  }

  override suspend fun fetchUserProfile(client: OkHttpClient, accessToken: String): OAuthProfileOutcome {
    return try {
      val body = """{"query":"{me{displayName externalId bitmoji{avatar}}}"}"""
        .toRequestBody("application/json; charset=utf-8".toMediaType())
      val req =
        Request.Builder()
          .url(profileEndpointUrl)
          .header("Authorization", "Bearer $accessToken")
          .post(body)
          .build()
      client.newCall(req).execute().use { resp ->
        if (resp.code == 401 || resp.code == 403) {
          return OAuthProfileOutcome.Failure("Snapchat token rejected (HTTP ${resp.code}).", isUnauthorized = true)
        }
        val json = runCatching { JSONObject(resp.body?.string().orEmpty()) }.getOrNull()
        val me = json?.optJSONObject("data")?.optJSONObject("me")
        if (!resp.isSuccessful || me == null) {
          return OAuthProfileOutcome.Failure("Snapchat profile verification failed (HTTP ${resp.code}).")
        }
        val id = me.optString("externalId").trim()
        val name = me.optString("displayName").trim()
        if (id.isEmpty() || name.isEmpty()) {
          return OAuthProfileOutcome.Failure("Snapchat /v1/me returned incomplete identity.")
        }
        val avatar = me.optJSONObject("bitmoji")?.optString("avatar")?.takeIf { it.startsWith("http") }
        OAuthProfileOutcome.Verified(accountId = id, displayName = name, avatarUrl = avatar)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      OAuthProfileOutcome.Failure("Network error verifying Snapchat profile: ${e.message ?: e.javaClass.simpleName}")
    }
  }

  override suspend fun refreshAccessToken(client: OkHttpClient, config: OAuthAppConfig, refreshToken: String): OAuthTokenExchangeOutcome {
    val clientId = config.clientIdFor(platformId)
    if (clientId.isEmpty()) return OAuthTokenExchangeOutcome.Failure(unconfiguredReason(config), requiresReconnect = true)
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = tokenEndpointUrl,
      formParams = mapOf("grant_type" to "refresh_token", "client_id" to clientId, "refresh_token" to refreshToken),
    )
  }

  override suspend fun revokeToken(
    client: OkHttpClient,
    config: OAuthAppConfig,
    accessToken: String,
    refreshToken: String,
  ): PlatformRevocationOutcome {
    val tok = refreshToken.ifBlank { accessToken }
    if (tok.isBlank()) return PlatformRevocationOutcome(RevocationOutcome.LOCAL_CLEARED_PLATFORM_UNSUPPORTED, "Local session cleared.")
    return OAuthHttpSupport.executeFormRevoke(client, providerName, revokeEndpointUrl, mapOf("token" to tok))
  }
}

/**
 * Independent provider template for OAuth 2.0 platforms whose official REST token endpoint requires
 * a confidential client_secret (TikTok, Twitch, Pinterest, Threads, Vimeo, Dailymotion).
 * Never embeds client_secret in the APK; requires OAUTH_TOKEN_PROXY_URL + registered Client ID.
 */
class ConfidentialProxyOAuthProvider(
  override val platformId: SocialPlatformId,
  override val providerName: String,
  private val proxySlug: String,
  private val authorizeBaseUrl: String,
  private val scopes: String,
  private val clientIdParamName: String = "client_id",
  private val profileEndpointUrl: String,
  private val externalRevokeEndpointUrl: String? = null,
  private val profileParser: (Int, JSONObject?) -> OAuthProfileOutcome,
) : PlatformAuthProvider {

  override val supportLevel: AuthSupportLevel = AuthSupportLevel.CONFIDENTIAL_BACKEND_REQUIRED
  override val supportsExternalRevocation: Boolean = externalRevokeEndpointUrl != null

  override val requirementsSummaryEn: String =
    "$providerName token exchange officially requires a confidential client_secret on a backend proxy (OAUTH_TOKEN_PROXY_URL) plus a registered Client ID."
  override val requirementsSummaryAr: String =
    "تبادل رمز $providerName يتطلب رسمياً client_secret على خادم وسيط (OAUTH_TOKEN_PROXY_URL) مع معرّف تطبيق مسجل، ولا يُخزّن السر داخل التطبيق."

  override fun isConfigured(config: OAuthAppConfig): Boolean =
    config.clientIdFor(platformId).isNotEmpty() && config.hasTokenProxy()

  override fun unconfiguredReason(config: OAuthAppConfig): String =
    "$providerName requires a registered Client ID and secure backend token-exchange proxy (OAUTH_TOKEN_PROXY_URL). Confidential secrets are never packaged in StreamVault."

  override fun buildAuthorizeUrl(config: OAuthAppConfig, state: String, codeChallenge: String, redirectUri: String): String {
    return Uri.parse(authorizeBaseUrl).buildUpon()
      .appendQueryParameter("response_type", "code")
      .appendQueryParameter(clientIdParamName, config.clientIdFor(platformId))
      .appendQueryParameter("redirect_uri", redirectUri)
      .appendQueryParameter("scope", scopes)
      .appendQueryParameter("state", state)
      .appendQueryParameter("code_challenge", codeChallenge)
      .appendQueryParameter("code_challenge_method", "S256")
      .build()
      .toString()
  }

  override suspend fun exchangeCode(
    client: OkHttpClient,
    config: OAuthAppConfig,
    code: String,
    codeVerifier: String,
    redirectUri: String,
  ): OAuthTokenExchangeOutcome {
    if (!isConfigured(config)) return OAuthTokenExchangeOutcome.Failure(unconfiguredReason(config))
    val tokenProxyUrl = "${config.tokenProxyBaseUrl.trimEnd('/')}/$proxySlug/token"
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = tokenProxyUrl,
      formParams =
        mapOf(
          "grant_type" to "authorization_code",
          clientIdParamName to config.clientIdFor(platformId),
          "redirect_uri" to redirectUri,
          "code" to code,
          "code_verifier" to codeVerifier,
        ),
    )
  }

  override suspend fun fetchUserProfile(client: OkHttpClient, accessToken: String): OAuthProfileOutcome {
    return try {
      val (code, json) = OAuthHttpSupport.executeAuthorizedJsonGet(client, profileEndpointUrl, accessToken)
      profileParser(code, json)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      OAuthProfileOutcome.Failure("Network error verifying $providerName profile: ${e.message ?: e.javaClass.simpleName}")
    }
  }

  override suspend fun refreshAccessToken(client: OkHttpClient, config: OAuthAppConfig, refreshToken: String): OAuthTokenExchangeOutcome {
    if (!config.hasTokenProxy()) {
      return OAuthTokenExchangeOutcome.Failure("$providerName refresh requires backend proxy.", requiresReconnect = true)
    }
    val refreshUrl = "${config.tokenProxyBaseUrl.trimEnd('/')}/$proxySlug/refresh"
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = refreshUrl,
      formParams = mapOf("grant_type" to "refresh_token", "refresh_token" to refreshToken),
    )
  }

  override suspend fun revokeToken(
    client: OkHttpClient,
    config: OAuthAppConfig,
    accessToken: String,
    refreshToken: String,
  ): PlatformRevocationOutcome {
    val revokeUrl = externalRevokeEndpointUrl
    val clientId = config.clientIdFor(platformId)
    if (revokeUrl != null && accessToken.isNotBlank()) {
      val params = linkedMapOf("token" to accessToken)
      if (clientId.isNotEmpty()) params[clientIdParamName] = clientId
      return OAuthHttpSupport.executeFormRevoke(client, providerName, revokeUrl, params)
    }
    if (config.hasTokenProxy() && accessToken.isNotBlank()) {
      val proxyRevoke = "${config.tokenProxyBaseUrl.trimEnd('/')}/$proxySlug/revoke"
      return OAuthHttpSupport.executeFormRevoke(client, providerName, proxyRevoke, mapOf("token" to accessToken))
    }
    return PlatformRevocationOutcome(
      outcome = RevocationOutcome.LOCAL_CLEARED_PLATFORM_UNSUPPORTED,
      detailMessage = "Cleared local $providerName session and cookies. Remote revocation requires backend or platform settings.",
    )
  }
}

/**
 * Platforms with no official third-party public OAuth / OIDC login API (e.g., Likee, Kwai).
 */
class NoPublicOAuthProvider(
  override val platformId: SocialPlatformId,
  override val providerName: String,
) : PlatformAuthProvider {
  override val supportLevel: AuthSupportLevel = AuthSupportLevel.NO_PUBLIC_OAUTH
  override val supportsExternalRevocation: Boolean = false
  override val requirementsSummaryEn: String =
    "$providerName does not provide a public third-party OAuth 2.0 / OpenID login API for Android apps."
  override val requirementsSummaryAr: String =
    "لا توفّر منصة $providerName واجهة OAuth 2.0 أو OpenID رسمية متاحة لتطبيقات الطرف الثالث."

  override fun isConfigured(config: OAuthAppConfig): Boolean = false
  override fun unconfiguredReason(config: OAuthAppConfig): String = requirementsSummaryEn
  override fun buildAuthorizeUrl(config: OAuthAppConfig, state: String, codeChallenge: String, redirectUri: String): String = ""
  override suspend fun exchangeCode(client: OkHttpClient, config: OAuthAppConfig, code: String, codeVerifier: String, redirectUri: String) =
    OAuthTokenExchangeOutcome.Failure(requirementsSummaryEn)
  override suspend fun fetchUserProfile(client: OkHttpClient, accessToken: String) =
    OAuthProfileOutcome.Failure(requirementsSummaryEn)
  override suspend fun refreshAccessToken(client: OkHttpClient, config: OAuthAppConfig, refreshToken: String) =
    OAuthTokenExchangeOutcome.Failure(requirementsSummaryEn, requiresReconnect = true)
  override suspend fun revokeToken(client: OkHttpClient, config: OAuthAppConfig, accessToken: String, refreshToken: String) =
    PlatformRevocationOutcome(RevocationOutcome.LOCAL_CLEARED_PLATFORM_UNSUPPORTED, "Cleared local state.")
}
