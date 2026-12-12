package com.example.platforms

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import com.example.network.NetworkClient
import com.example.network.WebViewCookieJar
import com.example.utils.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

sealed class OAuthLaunchResult {
  data class LaunchBrowser(val intent: Intent, val authorizeUrl: String) : OAuthLaunchResult()
  data class UseIntegratedBrowserSession(val url: String) : OAuthLaunchResult()
  data class ClientIdRequired(val platform: SocialPlatformId, val reason: String) : OAuthLaunchResult()
  data class Unsupported(val reason: String) : OAuthLaunchResult()
}

sealed class OAuthCallbackResult {
  data class Connected(val platform: SocialPlatformId, val accountLabel: String) : OAuthCallbackResult()
  data class Failed(val reason: String) : OAuthCallbackResult()
}

private data class PendingPkceSession(
  val platform: SocialPlatformId,
  val state: String,
  val codeVerifier: String,
  val clientId: String,
)

class PlatformAuthenticationManager(
  private val appContext: Context,
  private val vault: EncryptedTokenVault = EncryptedTokenVault(appContext),
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val cookieJar: WebViewCookieJar = NetworkClient.cookieJar,
) {

  private val pendingPkce = ConcurrentHashMap<String, PendingPkceSession>()

  private val _accountStates = MutableStateFlow<Map<SocialPlatformId, PlatformAccountState>>(emptyMap())
  val accountStates: StateFlow<Map<SocialPlatformId, PlatformAccountState>> = _accountStates.asStateFlow()

  init {
    refreshAccountStates()
  }

  fun refreshAccountStates() {
    val map = linkedMapOf<SocialPlatformId, PlatformAccountState>()
    for (desc in PlatformDetector.descriptors) {
      val creds = vault.loadCredentials(desc.id)
      val hasBrowserCookies =
        desc.authType == PlatformAuthType.OFFICIAL_BROWSER_SESSION &&
          cookieJar.hasCookiesForUrl(desc.officialBaseUrl)
      val hasToken = !creds?.accessToken.isNullOrBlank()
      val isConnected = hasToken || hasBrowserCookies
      val label =
        when {
          !creds?.accountLabel.isNullOrBlank() -> creds!!.accountLabel
          hasToken -> "${desc.displayName} OAuth"
          hasBrowserCookies -> "Browser Session"
          else -> null
        }
      map[desc.id] =
        PlatformAccountState(
          platform = desc.id,
          isConnected = isConnected,
          accountLabel = label,
          expiresAtMs = creds?.expiresAtMs ?: 0L,
          hasRefreshToken = !creds?.refreshToken.isNullOrBlank(),
          customClientId = creds?.customClientId.orEmpty(),
        )
    }
    _accountStates.value = map
  }

  fun getAccountState(platform: SocialPlatformId): PlatformAccountState {
    return _accountStates.value[platform] ?: PlatformAccountState(platform = platform)
  }

  fun setCustomClientId(platform: SocialPlatformId, clientId: String) {
    val existing = vault.loadCredentials(platform) ?: StoredOAuthCredentials(platform = platform)
    vault.saveCredentials(existing.copy(customClientId = clientId.trim()))
    refreshAccountStates()
  }

  fun startOfficialLogin(platform: SocialPlatformId): OAuthLaunchResult {
    val desc = PlatformDetector.getDescriptor(platform)
    return when (desc.authType) {
      PlatformAuthType.NONE -> {
        OAuthLaunchResult.Unsupported("${desc.displayName} does not require account sign-in.")
      }
      PlatformAuthType.OFFICIAL_BROWSER_SESSION -> {
        OAuthLaunchResult.UseIntegratedBrowserSession(desc.officialBaseUrl)
      }
      PlatformAuthType.OAUTH2_PKCE -> {
        val creds = vault.loadCredentials(platform)
        val clientId = creds?.customClientId?.trim().orEmpty()
        if (clientId.isEmpty()) {
          return OAuthLaunchResult.ClientIdRequired(
            platform = platform,
            reason =
              "${desc.displayName} official OAuth 2.0 requires your registered Client ID (StreamVault never ships hardcoded third-party secrets or collects passwords). You can configure a Client ID in Connected Accounts or browse publicly via the integrated Browser.",
          )
        }
        val authUrl = buildAuthorizationUrl(desc, clientId)
        val intent =
          Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
        OAuthLaunchResult.LaunchBrowser(intent = intent, authorizeUrl = authUrl)
      }
    }
  }

  fun buildAuthorizationUrl(descriptor: PlatformDescriptor, clientId: String): String {
    val verifier = generateCodeVerifier()
    val challenge = generateCodeChallenge(verifier)
    val state = "${descriptor.id.name}:${generateRandomState()}"

    pendingPkce[state] =
      PendingPkceSession(
        platform = descriptor.id,
        state = state,
        codeVerifier = verifier,
        clientId = clientId,
      )

    val builder = Uri.parse(descriptor.oauthAuthorizeUrl).buildUpon()
    builder.appendQueryParameter("response_type", "code")
    if (descriptor.id == SocialPlatformId.TIKTOK) {
      builder.appendQueryParameter("client_key", clientId)
    } else {
      builder.appendQueryParameter("client_id", clientId)
    }
    builder.appendQueryParameter("redirect_uri", OAUTH_REDIRECT_URI)
    if (!descriptor.oauthScopes.isNullOrBlank()) {
      builder.appendQueryParameter("scope", descriptor.oauthScopes)
    }
    builder.appendQueryParameter("state", state)
    builder.appendQueryParameter("code_challenge", challenge)
    builder.appendQueryParameter("code_challenge_method", "S256")
    if (descriptor.id == SocialPlatformId.REDDIT) {
      builder.appendQueryParameter("duration", "permanent")
    }
    return builder.build().toString()
  }

  suspend fun handleOAuthCallback(callbackUri: Uri): OAuthCallbackResult = withContext(Dispatchers.IO) {
    val error = callbackUri.getQueryParameter("error")
    if (!error.isNullOrBlank()) {
      val errorDesc = callbackUri.getQueryParameter("error_description") ?: error
      return@withContext OAuthCallbackResult.Failed("Authorization declined or failed: $errorDesc")
    }

    val state = callbackUri.getQueryParameter("state").orEmpty()
    val code = callbackUri.getQueryParameter("code").orEmpty()
    val session = pendingPkce.remove(state)
    if (session == null || code.isBlank()) {
      return@withContext OAuthCallbackResult.Failed("Invalid or expired OAuth state/code.")
    }

    val descriptor = PlatformDetector.getDescriptor(session.platform)
    val tokenUrl = descriptor.oauthTokenUrl
      ?: return@withContext OAuthCallbackResult.Failed("No official OAuth token endpoint configured for ${descriptor.displayName}.")

    val formBuilder =
      FormBody.Builder()
        .add("grant_type", "authorization_code")
        .add("code", code)
        .add("redirect_uri", OAUTH_REDIRECT_URI)
        .add("code_verifier", session.codeVerifier)

    if (descriptor.id == SocialPlatformId.TIKTOK) {
      formBuilder.add("client_key", session.clientId)
    } else {
      formBuilder.add("client_id", session.clientId)
    }

    val req =
      Request.Builder()
        .url(tokenUrl)
        .header("Accept", "application/json")
        .post(formBuilder.build())
        .build()

    runCatching {
      client.newCall(req).execute().use { resp ->
        val bodyStr = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          return@withContext OAuthCallbackResult.Failed(
            "${descriptor.displayName} OAuth token exchange failed (HTTP ${resp.code}).",
          )
        }
        val json = JSONObject(bodyStr)
        val accessToken = json.optString("access_token")
        if (accessToken.isBlank()) {
          return@withContext OAuthCallbackResult.Failed("${descriptor.displayName} did not return an access token.")
        }
        val refreshToken = json.optString("refresh_token")
        val expiresInSec = json.optLong("expires_in", 3600L)
        val expiresAt = System.currentTimeMillis() + (expiresInSec.coerceAtLeast(60L) * 1000L)
        val label = "${descriptor.displayName} OAuth"

        vault.saveCredentials(
          StoredOAuthCredentials(
            platform = session.platform,
            accessToken = accessToken,
            refreshToken = refreshToken,
            tokenType = json.optString("token_type", "Bearer"),
            expiresAtMs = expiresAt,
            accountLabel = label,
            customClientId = session.clientId,
          )
        )
        refreshAccountStates()
        AppLogger.d("PlatformAuth", "Connected ${descriptor.displayName} via OAuth 2.0 PKCE")
        OAuthCallbackResult.Connected(session.platform, label)
      }
    }.getOrElse { err ->
      AppLogger.e("PlatformAuth", "OAuth exchange error for ${descriptor.displayName}", err)
      OAuthCallbackResult.Failed("Network error completing OAuth for ${descriptor.displayName}: ${err.message}")
    }
  }

  /**
   * Stores an authorized OAuth token directly (used by official flows and deterministic testing).
   */
  fun storeAuthorizedToken(
    platform: SocialPlatformId,
    accessToken: String,
    refreshToken: String = "",
    expiresInSeconds: Long = 3600L,
    accountLabel: String? = null,
  ) {
    val existing = vault.loadCredentials(platform) ?: StoredOAuthCredentials(platform = platform)
    val expiresAt =
      if (expiresInSeconds > 0L) System.currentTimeMillis() + expiresInSeconds * 1000L else 0L
    vault.saveCredentials(
      existing.copy(
        accessToken = accessToken,
        refreshToken = refreshToken.ifBlank { existing.refreshToken },
        expiresAtMs = expiresAt,
        accountLabel = accountLabel ?: "${PlatformDetector.getDescriptor(platform).displayName} OAuth",
      )
    )
    refreshAccountStates()
  }

  suspend fun getValidAccessToken(platform: SocialPlatformId): String? {
    val creds = vault.loadCredentials(platform) ?: return null
    if (creds.accessToken.isBlank()) return null

    // Renew shortly before expiration (60s skew) if refresh token exists
    if (creds.expiresAtMs > 0L && System.currentTimeMillis() >= (creds.expiresAtMs - 60_000L)) {
      if (creds.refreshToken.isNotBlank() && creds.customClientId.isNotBlank()) {
        val renewed = refreshToken(platform)
        if (renewed) {
          return vault.loadCredentials(platform)?.accessToken?.takeIf { it.isNotBlank() }
        }
      }
      // Expired and cannot be refreshed
      return null
    }
    return creds.accessToken
  }

  suspend fun refreshToken(platform: SocialPlatformId): Boolean = withContext(Dispatchers.IO) {
    val creds = vault.loadCredentials(platform) ?: return@withContext false
    if (creds.refreshToken.isBlank()) return@withContext false
    val desc = PlatformDetector.getDescriptor(platform)
    val tokenUrl = desc.oauthTokenUrl ?: return@withContext false

    val formBuilder =
      FormBody.Builder()
        .add("grant_type", "refresh_token")
        .add("refresh_token", creds.refreshToken)

    if (creds.customClientId.isNotBlank()) {
      if (platform == SocialPlatformId.TIKTOK) {
        formBuilder.add("client_key", creds.customClientId)
      } else {
        formBuilder.add("client_id", creds.customClientId)
      }
    }

    val req =
      Request.Builder()
        .url(tokenUrl)
        .header("Accept", "application/json")
        .post(formBuilder.build())
        .build()

    runCatching {
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@withContext false
        val json = JSONObject(resp.body?.string().orEmpty())
        val newAccess = json.optString("access_token")
        if (newAccess.isBlank()) return@withContext false
        val newRefresh = json.optString("refresh_token").ifBlank { creds.refreshToken }
        val expiresIn = json.optLong("expires_in", 3600L)
        vault.saveCredentials(
          creds.copy(
            accessToken = newAccess,
            refreshToken = newRefresh,
            expiresAtMs = System.currentTimeMillis() + expiresIn.coerceAtLeast(60L) * 1000L,
          )
        )
        refreshAccountStates()
        true
      }
    }.getOrDefault(false)
  }

  fun hasBrowserSession(platform: SocialPlatformId): Boolean {
    val desc = PlatformDetector.getDescriptor(platform)
    return cookieJar.hasCookiesForUrl(desc.officialBaseUrl)
  }

  fun disconnect(platform: SocialPlatformId) {
    vault.clearTokenKeepClientId(platform)
    val desc = PlatformDetector.getDescriptor(platform)
    runCatching {
      val cm = android.webkit.CookieManager.getInstance()
      desc.supportedDomains.forEach { domain ->
        cm.setCookie("https://$domain", "")
      }
      cm.flush()
    }
    refreshAccountStates()
    AppLogger.d("PlatformAuth", "Disconnected ${desc.displayName}")
  }

  private fun generateCodeVerifier(): String {
    val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
    return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
  }

  private fun generateCodeChallenge(verifier: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII))
    return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
  }

  private fun generateRandomState(): String {
    val bytes = ByteArray(12).also { SecureRandom().nextBytes(it) }
    return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
  }

  companion object {
    const val OAUTH_REDIRECT_URI = "streamvault://oauth/callback"
  }
}
