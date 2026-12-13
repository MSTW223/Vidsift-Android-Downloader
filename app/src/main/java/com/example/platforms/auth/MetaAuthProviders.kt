package com.example.platforms.auth

import android.net.Uri
import com.example.platforms.AuthSupportLevel
import com.example.platforms.RevocationOutcome
import com.example.platforms.SocialPlatformId
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Independent Facebook Login OAuth 2.0 + PKCE provider.
 * Uses Facebook Graph API (separate from Instagram Login).
 */
class FacebookAuthProvider(
  private val authorizeBaseUrl: String = "https://www.facebook.com/v21.0/dialog/oauth",
  private val tokenEndpointUrl: String = "https://graph.facebook.com/v21.0/oauth/access_token",
  private val profileEndpointUrl: String = "https://graph.facebook.com/v21.0/me?fields=id,name,picture.type(large)",
  private val revokePermissionsUrl: String = "https://graph.facebook.com/v21.0/me/permissions",
) : PlatformAuthProvider {

  override val platformId: SocialPlatformId = SocialPlatformId.FACEBOOK
  override val providerName: String = "Facebook Login"
  override val supportLevel: AuthSupportLevel = AuthSupportLevel.NATIVE_OAUTH2_PKCE
  override val supportsExternalRevocation: Boolean = true

  override val requirementsSummaryEn: String =
    "Uses official Facebook Login (OAuth 2.0 PKCE + Graph API). Requires a registered Meta App ID with streamvault://oauth/callback and Live mode / App Review for external users."

  override val requirementsSummaryAr: String =
    "يستخدم تسجيل دخول فيسبوك الرسمي (OAuth 2.0 PKCE وGraph API). يتطلب معرّف تطبيق Meta مسجلاً مع رابط التوجيه streamvault://oauth/callback وتفعيل الوضع المباشر."

  override fun isConfigured(config: OAuthAppConfig): Boolean =
    config.clientIdFor(platformId).isNotEmpty()

  override fun unconfiguredReason(config: OAuthAppConfig): String =
    "Facebook Login is not configured in this build (FACEBOOK_OAUTH_CLIENT_ID is empty). Register a Meta App with redirect URI ${config.redirectUri}."

  override fun buildAuthorizeUrl(
    config: OAuthAppConfig,
    state: String,
    codeChallenge: String,
    redirectUri: String,
  ): String {
    val clientId = config.clientIdFor(platformId)
    return Uri.parse(authorizeBaseUrl).buildUpon()
      .appendQueryParameter("client_id", clientId)
      .appendQueryParameter("redirect_uri", redirectUri)
      .appendQueryParameter("state", state)
      .appendQueryParameter("response_type", "code")
      .appendQueryParameter("scope", "public_profile")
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
          "client_id" to clientId,
          "redirect_uri" to redirectUri,
          "code" to code,
          "code_verifier" to codeVerifier,
        ),
    )
  }

  override suspend fun fetchUserProfile(
    client: OkHttpClient,
    accessToken: String,
  ): OAuthProfileOutcome {
    return try {
      val (code, json) = OAuthHttpSupport.executeAuthorizedJsonGet(client, profileEndpointUrl, accessToken)
      if (code == 401 || code == 403) {
        return OAuthProfileOutcome.Failure("Facebook token was rejected or revoked (HTTP $code).", isUnauthorized = true)
      }
      if (code !in 200..299 || json == null) {
        return OAuthProfileOutcome.Failure("Facebook profile verification failed (HTTP $code).")
      }
      val id = json.optString("id").trim()
      val name = json.optString("name").trim()
      if (id.isEmpty() || name.isEmpty()) {
        return OAuthProfileOutcome.Failure("Facebook Graph /me did not return a verified account ID and name.")
      }
      val avatar =
        json.optJSONObject("picture")
          ?.optJSONObject("data")
          ?.optString("url")
          ?.takeIf { it.startsWith("http") }
      OAuthProfileOutcome.Verified(
        accountId = id,
        displayName = name,
        accountHandle = null,
        avatarUrl = avatar,
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      OAuthProfileOutcome.Failure("Network error verifying Facebook profile: ${e.message ?: e.javaClass.simpleName}")
    }
  }

  override suspend fun refreshAccessToken(
    client: OkHttpClient,
    config: OAuthAppConfig,
    refreshToken: String,
  ): OAuthTokenExchangeOutcome {
    // Facebook OAuth 2.0 user tokens do not use standard refresh_token rotation on mobile PKCE;
    // when expired, user must re-authenticate officially.
    return OAuthTokenExchangeOutcome.Failure(
      reason = "Facebook session expired. Please reconnect via official Facebook Login.",
      requiresReconnect = true,
    )
  }

  override suspend fun revokeToken(
    client: OkHttpClient,
    config: OAuthAppConfig,
    accessToken: String,
    refreshToken: String,
  ): PlatformRevocationOutcome {
    if (accessToken.isBlank()) {
      return PlatformRevocationOutcome(
        outcome = RevocationOutcome.LOCAL_CLEARED_PLATFORM_UNSUPPORTED,
        detailMessage = "Cleared local Facebook state (no active access token to revoke remotely).",
      )
    }
    return try {
      val req =
        Request.Builder()
          .url(revokePermissionsUrl)
          .header("Authorization", "Bearer $accessToken")
          .header("Accept", "application/json")
          .delete()
          .build()
      client.newCall(req).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        val json = runCatching { JSONObject(raw) }.getOrNull()
        val deletedOk = resp.isSuccessful && (json == null || json.optBoolean("success", true))
        if (deletedOk) {
          PlatformRevocationOutcome(
            outcome = RevocationOutcome.LOCAL_AND_PLATFORM_REVOKED,
            detailMessage = "Disconnected locally and revoked Facebook app permissions (DELETE /me/permissions).",
          )
        } else {
          PlatformRevocationOutcome(
            outcome = RevocationOutcome.LOCAL_CLEARED_PLATFORM_REVOCATION_FAILED,
            detailMessage = "Disconnected locally, but Facebook permission revocation returned HTTP ${resp.code}.",
          )
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      PlatformRevocationOutcome(
        outcome = RevocationOutcome.LOCAL_CLEARED_PLATFORM_REVOCATION_FAILED,
        detailMessage = "Disconnected locally, but Facebook remote revocation failed: ${e.message ?: e.javaClass.simpleName}",
      )
    }
  }
}

/**
 * Independent Instagram Login provider (completely separate from Facebook Login).
 *
 * Official Meta constraint:
 * - Instagram Basic Display API for personal accounts was deprecated Dec 4, 2024.
 * - Instagram API with Instagram Login supports Professional (Business / Creator) accounts only
 *   and its token endpoint (api.instagram.com/oauth/access_token) requires client_secret, which MUST
 *   reside on a backend token-exchange proxy (never embedded inside the Android APK).
 */
class InstagramAuthProvider(
  private val authorizeBaseUrl: String = "https://www.instagram.com/oauth/authorize",
  private val profileEndpointUrl: String =
    "https://graph.instagram.com/v21.0/me?fields=user_id,username,name,account_type,profile_picture_url",
) : PlatformAuthProvider {

  override val platformId: SocialPlatformId = SocialPlatformId.INSTAGRAM
  override val providerName: String = "Instagram Login (Professional)"
  override val supportLevel: AuthSupportLevel = AuthSupportLevel.CONFIDENTIAL_BACKEND_REQUIRED
  override val supportsExternalRevocation: Boolean = false

  override val requirementsSummaryEn: String =
    "Official Instagram Login supports Professional (Business/Creator) accounts only (personal Basic Display was deprecated by Meta) and requires an Instagram App ID + secure backend token-exchange proxy (client_secret never stored in APK)."

  override val requirementsSummaryAr: String =
    "تسجيل دخول إنستغرام الرسمي يدعم الحسابات الاحترافية (أعمال/منشئ محتوى) فقط بعد إيقاف Basic Display للحسابات الشخصية، ويتطلب Instagram App ID وخادماً وسيطاً لتبادل الرمز لأن client_secret لا يُضمّن داخل التطبيق."

  override fun isConfigured(config: OAuthAppConfig): Boolean =
    config.clientIdFor(platformId).isNotEmpty() && config.hasTokenProxy()

  override fun unconfiguredReason(config: OAuthAppConfig): String =
    when {
      config.clientIdFor(platformId).isEmpty() && !config.hasTokenProxy() ->
        "Instagram official login requires a registered Instagram App ID (Business/Creator only) and a backend token-exchange proxy (OAUTH_TOKEN_PROXY_URL). StreamVault never embeds client_secret in the APK."
      config.clientIdFor(platformId).isEmpty() ->
        "Instagram App ID (INSTAGRAM_OAUTH_CLIENT_ID) is not configured in this build."
      else ->
        "Instagram token exchange requires a confidential client_secret on a backend proxy (OAUTH_TOKEN_PROXY_URL is not configured)."
    }

  override fun buildAuthorizeUrl(
    config: OAuthAppConfig,
    state: String,
    codeChallenge: String,
    redirectUri: String,
  ): String {
    val clientId = config.clientIdFor(platformId)
    return Uri.parse(authorizeBaseUrl).buildUpon()
      .appendQueryParameter("client_id", clientId)
      .appendQueryParameter("redirect_uri", redirectUri)
      .appendQueryParameter("response_type", "code")
      .appendQueryParameter("scope", "instagram_business_basic")
      .appendQueryParameter("state", state)
      .appendQueryParameter("enable_fb_login", "0")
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
    val proxyTokenUrl = "${config.tokenProxyBaseUrl.trimEnd('/')}/instagram/token"
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = proxyTokenUrl,
      formParams =
        mapOf(
          "grant_type" to "authorization_code",
          "client_id" to config.clientIdFor(platformId),
          "redirect_uri" to redirectUri,
          "code" to code,
          "code_verifier" to codeVerifier,
        ),
    )
  }

  override suspend fun fetchUserProfile(
    client: OkHttpClient,
    accessToken: String,
  ): OAuthProfileOutcome {
    return try {
      val (code, json) = OAuthHttpSupport.executeAuthorizedJsonGet(client, profileEndpointUrl, accessToken)
      if (code == 401 || code == 403) {
        return OAuthProfileOutcome.Failure("Instagram token rejected or revoked (HTTP $code).", isUnauthorized = true)
      }
      if (code !in 200..299 || json == null) {
        return OAuthProfileOutcome.Failure("Instagram profile verification failed (HTTP $code).")
      }
      val userId = json.optString("user_id").ifBlank { json.optString("id") }.trim()
      val username = json.optString("username").trim()
      val name = json.optString("name").trim().ifBlank { username }
      if (userId.isEmpty() || (name.isEmpty() && username.isEmpty())) {
        return OAuthProfileOutcome.Failure("Instagram /me did not return verified account information.")
      }
      val avatar = json.optString("profile_picture_url").takeIf { it.startsWith("http") }
      OAuthProfileOutcome.Verified(
        accountId = userId,
        displayName = name,
        accountHandle = if (username.isNotEmpty()) "@$username" else null,
        avatarUrl = avatar,
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      OAuthProfileOutcome.Failure("Network error verifying Instagram profile: ${e.message ?: e.javaClass.simpleName}")
    }
  }

  override suspend fun refreshAccessToken(
    client: OkHttpClient,
    config: OAuthAppConfig,
    refreshToken: String,
  ): OAuthTokenExchangeOutcome {
    if (!config.hasTokenProxy()) {
      return OAuthTokenExchangeOutcome.Failure(
        reason = "Instagram token refresh requires backend proxy configuration.",
        requiresReconnect = true,
      )
    }
    val proxyRefreshUrl = "${config.tokenProxyBaseUrl.trimEnd('/')}/instagram/refresh"
    return OAuthHttpSupport.executeTokenPost(
      client = client,
      providerName = providerName,
      tokenUrl = proxyRefreshUrl,
      formParams =
        mapOf(
          "grant_type" to "ig_refresh_token",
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
    if (config.hasTokenProxy() && accessToken.isNotBlank()) {
      val revokeUrl = "${config.tokenProxyBaseUrl.trimEnd('/')}/instagram/revoke"
      return OAuthHttpSupport.executeFormRevoke(
        client = client,
        providerName = providerName,
        revokeUrl = revokeUrl,
        formParams = mapOf("token" to accessToken),
      )
    }
    return PlatformRevocationOutcome(
      outcome = RevocationOutcome.LOCAL_CLEARED_PLATFORM_UNSUPPORTED,
      detailMessage =
        "Instagram tokens and cookies were cleared locally on this device. Instagram Login does not expose a client-only remote revocation API; revoke app permissions inside Instagram Settings if desired.",
    )
  }
}
