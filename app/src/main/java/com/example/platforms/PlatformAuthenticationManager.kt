package com.example.platforms

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import com.example.network.NetworkClient
import com.example.network.WebViewCookieJar
import com.example.platforms.auth.OAuthAppConfig
import com.example.platforms.auth.OAuthProfileOutcome
import com.example.platforms.auth.OAuthTokenExchangeOutcome
import com.example.platforms.auth.PlatformAuthProvider
import com.example.platforms.auth.PlatformAuthRegistry
import com.example.platforms.auth.PlatformRevocationOutcome
import com.example.utils.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

sealed class OAuthLaunchResult {
  data class LaunchCustomTab(
    val intent: Intent,
    val authorizeUrl: String,
    val state: String,
  ) : OAuthLaunchResult()

  data class AlreadyInProgress(val platform: SocialPlatformId) : OAuthLaunchResult()
  data class Unsupported(val reason: String) : OAuthLaunchResult()
}

sealed class OAuthCallbackResult {
  data class Connected(
    val platform: SocialPlatformId,
    val accountId: String,
    val displayName: String,
    val avatarUrl: String?,
  ) : OAuthCallbackResult()

  data class Failed(
    val platform: SocialPlatformId?,
    val reason: String,
  ) : OAuthCallbackResult()
}

data class DisconnectResult(
  val platform: SocialPlatformId,
  val revocationOutcome: RevocationOutcome,
  val message: String,
  val skippedBecauseInProgress: Boolean = false,
)

class PlatformAuthenticationManager(
  private val appContext: Context,
  private val vault: EncryptedTokenVault = EncryptedTokenVault(appContext),
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val cookieJar: WebViewCookieJar = NetworkClient.cookieJar,
  private val appConfig: OAuthAppConfig = OAuthAppConfig.fromBuildConfig(),
  private val authRegistry: PlatformAuthRegistry = PlatformAuthRegistry(),
  private val timeProviderMs: () -> Long = { System.currentTimeMillis() },
) {

  private val platformMutexes = ConcurrentHashMap<SocialPlatformId, Mutex>()
  private val transientStates = ConcurrentHashMap<SocialPlatformId, TransientPlatformUiState>()
  private val activeCallbacks = AtomicInteger(0)

  private data class TransientPlatformUiState(
    val status: ConnectionStatus,
    val message: String? = null,
    val error: String? = null,
    val revocationOutcome: RevocationOutcome = RevocationOutcome.NONE,
  )

  private val _accountStates = MutableStateFlow<Map<SocialPlatformId, PlatformAccountState>>(emptyMap())
  val accountStates: StateFlow<Map<SocialPlatformId, PlatformAccountState>> = _accountStates.asStateFlow()

  init {
    refreshAccountStates()
  }

  private fun mutexFor(platform: SocialPlatformId): Mutex =
    platformMutexes.getOrPut(platform) { Mutex() }

  fun refreshAccountStates() {
    val now = timeProviderMs()
    val map = linkedMapOf<SocialPlatformId, PlatformAccountState>()
    for (desc in PlatformDetector.descriptors) {
      val provider = authRegistry.providerFor(desc.id)
      val creds = vault.loadCredentials(desc.id)
      val transient = transientStates[desc.id]
      val configured = provider.isConfigured(appConfig)
      val hasToken = creds != null && creds.accessToken.isNotBlank()
      val isExpiredToken = hasToken && creds.expiresAtMs > 0L && now >= creds.expiresAtMs

      val status =
        when {
          transient != null &&
            (transient.status == ConnectionStatus.CONNECTING || transient.status == ConnectionStatus.DISCONNECTING) ->
            transient.status
          creds?.reconnectRequired == true -> ConnectionStatus.RECONNECT_REQUIRED
          hasToken && isExpiredToken -> ConnectionStatus.RECONNECT_REQUIRED
          hasToken -> ConnectionStatus.CONNECTED
          transient != null -> transient.status
          !creds?.lastErrorMessage.isNullOrBlank() -> ConnectionStatus.ERROR
          provider.supportLevel == AuthSupportLevel.NO_PUBLIC_OAUTH || !configured -> ConnectionStatus.UNSUPPORTED
          else -> ConnectionStatus.DISCONNECTED
        }

      val statusMsg =
        when {
          transient?.message != null -> transient.message
          status == ConnectionStatus.UNSUPPORTED -> provider.unconfiguredReason(appConfig)
          status == ConnectionStatus.RECONNECT_REQUIRED ->
            creds?.lastErrorMessage?.takeIf { it.isNotBlank() }
              ?: "Session expired. Please reconnect ${desc.displayName}."
          else -> null
        }

      val errorMsg =
        transient?.error
          ?: creds?.lastErrorMessage?.takeIf { it.isNotBlank() && (status == ConnectionStatus.ERROR || status == ConnectionStatus.RECONNECT_REQUIRED) }

      val revOutcome = transient?.revocationOutcome ?: RevocationOutcome.NONE

      map[desc.id] =
        PlatformAccountState(
          platform = desc.id,
          providerName = provider.providerName,
          authSupportLevel = provider.supportLevel,
          connectionStatus = status,
          accountId = creds?.accountId?.takeIf { it.isNotBlank() },
          displayName = creds?.displayName?.takeIf { it.isNotBlank() },
          accountHandle = creds?.accountHandle?.takeIf { it.isNotBlank() },
          avatarUrl = creds?.avatarUrl?.takeIf { it.isNotBlank() },
          tokenExpiresAtMs = creds?.expiresAtMs ?: 0L,
          lastAuthenticatedAtMs = creds?.lastAuthenticatedAtMs ?: 0L,
          hasRefreshToken = !creds?.refreshToken.isNullOrBlank(),
          revocationOutcome = revOutcome,
          statusMessage = statusMsg,
          lastAuthError = errorMsg,
        )
    }
    _accountStates.value = map
  }

  fun getAccountState(platform: SocialPlatformId): PlatformAccountState {
    return _accountStates.value[platform] ?: PlatformAccountState(platform = platform)
  }

  fun startOfficialLogin(platform: SocialPlatformId): OAuthLaunchResult {
    val currentTransient = transientStates[platform]?.status
    if (currentTransient == ConnectionStatus.CONNECTING || currentTransient == ConnectionStatus.DISCONNECTING) {
      return OAuthLaunchResult.AlreadyInProgress(platform)
    }

    val provider = authRegistry.providerFor(platform)
    if (provider.supportLevel == AuthSupportLevel.NO_PUBLIC_OAUTH || !provider.isConfigured(appConfig)) {
      val reason = provider.unconfiguredReason(appConfig)
      transientStates[platform] =
        TransientPlatformUiState(
          status = ConnectionStatus.UNSUPPORTED,
          message = reason,
        )
      refreshAccountStates()
      return OAuthLaunchResult.Unsupported(reason)
    }

    // Clear any stale pending transaction for this platform and open a single-use PKCE session
    vault.clearPendingTransactionsForPlatform(platform)
    val verifier = generateCodeVerifier()
    val challenge = generateCodeChallenge(verifier)
    val state = "${platform.name}:${generateRandomState()}"

    vault.savePendingTransaction(
      PendingOAuthTransaction(
        platform = platform,
        state = state,
        codeVerifier = verifier,
        redirectUri = appConfig.redirectUri,
        createdAtMs = timeProviderMs(),
      )
    )

    val authUrl = provider.buildAuthorizeUrl(appConfig, state, challenge, appConfig.redirectUri)
    if (!authUrl.startsWith("https://") && !authUrl.startsWith("http://")) {
      vault.clearPendingTransactionsForPlatform(platform)
      val err = "Invalid authorization endpoint generated for ${provider.providerName}."
      transientStates[platform] = TransientPlatformUiState(status = ConnectionStatus.ERROR, error = err, message = err)
      refreshAccountStates()
      return OAuthLaunchResult.Unsupported(err)
    }

    transientStates[platform] =
      TransientPlatformUiState(
        status = ConnectionStatus.CONNECTING,
        message = "Waiting for ${provider.providerName} authorization…",
      )
    refreshAccountStates()

    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        putExtra("android.support.customtabs.extra.SESSION", Bundle())
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }

    AppLogger.d("PlatformAuth", "Starting ${provider.providerName} OAuth flow")
    return OAuthLaunchResult.LaunchCustomTab(
      intent = intent,
      authorizeUrl = authUrl,
      state = state,
    )
  }

  /**
   * Called when the app returns to foreground without receiving an OAuth callback redirect
   * (e.g., user tapped X or Back to close the Custom Tab / browser window mid-login).
   */
  fun cancelPendingAuthIfAborted(): SocialPlatformId? {
    if (activeCallbacks.get() > 0) return null
    val pendingPlatform =
      transientStates.entries.firstOrNull { it.value.status == ConnectionStatus.CONNECTING }?.key
        ?: return null
    val pendingTxs = vault.listPendingTransactions().filter { it.platform == pendingPlatform }
    if (pendingTxs.isEmpty()) return null

    vault.clearPendingTransactionsForPlatform(pendingPlatform)
    val desc = PlatformDetector.getDescriptor(pendingPlatform)
    val cancelMsg = "${desc.displayName} sign-in window was closed before authentication completed."
    transientStates[pendingPlatform] =
      TransientPlatformUiState(
        status = ConnectionStatus.ERROR,
        error = cancelMsg,
        message = cancelMsg,
      )
    refreshAccountStates()
    AppLogger.w("PlatformAuth", cancelMsg)
    return pendingPlatform
  }

  suspend fun handleOAuthCallback(callbackUri: Uri): OAuthCallbackResult = withContext(Dispatchers.IO) {
    activeCallbacks.incrementAndGet()
    try {
      // 1. Validate exact Redirect URI (scheme + host + path)
      val expectedRedirect = Uri.parse(appConfig.redirectUri)
      val schemeMatch = callbackUri.scheme.equals(expectedRedirect.scheme, ignoreCase = true)
      val hostMatch = callbackUri.host.equals(expectedRedirect.host, ignoreCase = true)
      val pathMatch = callbackUri.path.orEmpty().trimEnd('/') == expectedRedirect.path.orEmpty().trimEnd('/')
      if (!schemeMatch || !hostMatch || !pathMatch) {
        val reason = "Invalid OAuth redirect URI: ${callbackUri.scheme}://${callbackUri.host}${callbackUri.path.orEmpty()}"
        AppLogger.w("PlatformAuth", reason)
        return@withContext OAuthCallbackResult.Failed(platform = null, reason = reason)
      }

      // 2. Validate CSRF state strictly (must match an active, single-use, non-expired transaction)
      val state = callbackUri.getQueryParameter("state").orEmpty().trim()
      val tx = vault.consumePendingTransaction(state)
      if (tx == null) {
        val hintPlatform = state.substringBefore(':').let { prefix ->
          runCatching { SocialPlatformId.valueOf(prefix) }.getOrNull()
        }
        val reason = "Invalid, missing, or already-used OAuth state parameter (CSRF check failed)."
        if (hintPlatform != null && transientStates[hintPlatform]?.status == ConnectionStatus.CONNECTING) {
          transientStates[hintPlatform] =
            TransientPlatformUiState(status = ConnectionStatus.ERROR, error = reason, message = reason)
          refreshAccountStates()
        }
        return@withContext OAuthCallbackResult.Failed(platform = hintPlatform, reason = reason)
      }

      if (tx.isExpired(timeProviderMs())) {
        val reason = "OAuth transaction expired before callback arrived. Please retry."
        transientStates[tx.platform] =
          TransientPlatformUiState(status = ConnectionStatus.ERROR, error = reason, message = reason)
        refreshAccountStates()
        return@withContext OAuthCallbackResult.Failed(platform = tx.platform, reason = reason)
      }

      return@withContext mutexFor(tx.platform).withLock {
        val provider = authRegistry.providerFor(tx.platform)

        // 3. Check user denial or provider error
        val error = callbackUri.getQueryParameter("error")?.trim()
        if (!error.isNullOrBlank()) {
          val errorDesc = callbackUri.getQueryParameter("error_description")?.trim()?.takeIf { it.isNotEmpty() } ?: error
          val reason = "${provider.providerName} authorization declined or failed: $errorDesc"
          transientStates[tx.platform] =
            TransientPlatformUiState(status = ConnectionStatus.ERROR, error = reason, message = reason)
          refreshAccountStates()
          return@withLock OAuthCallbackResult.Failed(platform = tx.platform, reason = reason)
        }

        val code = callbackUri.getQueryParameter("code").orEmpty().trim()
        if (code.isEmpty()) {
          val reason = "${provider.providerName} callback did not include an authorization code."
          transientStates[tx.platform] =
            TransientPlatformUiState(status = ConnectionStatus.ERROR, error = reason, message = reason)
          refreshAccountStates()
          return@withLock OAuthCallbackResult.Failed(platform = tx.platform, reason = reason)
        }

        // 4. Exchange authorization code + PKCE verifier for token
        val tokenOutcome =
          provider.exchangeCode(
            client = client,
            config = appConfig,
            code = code,
            codeVerifier = tx.codeVerifier,
            redirectUri = tx.redirectUri,
          )

        if (tokenOutcome is OAuthTokenExchangeOutcome.Failure) {
          transientStates[tx.platform] =
            TransientPlatformUiState(
              status = ConnectionStatus.ERROR,
              error = tokenOutcome.reason,
              message = tokenOutcome.reason,
            )
          refreshAccountStates()
          return@withLock OAuthCallbackResult.Failed(platform = tx.platform, reason = tokenOutcome.reason)
        }

        val token = tokenOutcome as OAuthTokenExchangeOutcome.Success

        // 5. Mandatory real profile verification before persisting Connected state
        val profileOutcome = provider.fetchUserProfile(client, token.accessToken)
        if (profileOutcome is OAuthProfileOutcome.Failure) {
          transientStates[tx.platform] =
            TransientPlatformUiState(
              status = ConnectionStatus.ERROR,
              error = profileOutcome.reason,
              message = profileOutcome.reason,
            )
          refreshAccountStates()
          return@withLock OAuthCallbackResult.Failed(platform = tx.platform, reason = profileOutcome.reason)
        }

        val profile = profileOutcome as OAuthProfileOutcome.Verified
        val now = timeProviderMs()
        val expiresAt = now + (token.expiresInSeconds * 1000L)

        vault.saveCredentials(
          StoredOAuthCredentials(
            platform = tx.platform,
            accessToken = token.accessToken,
            refreshToken = token.refreshToken,
            tokenType = token.tokenType,
            expiresAtMs = expiresAt,
            lastAuthenticatedAtMs = now,
            accountId = profile.accountId,
            displayName = profile.displayName,
            accountHandle = profile.accountHandle.orEmpty(),
            avatarUrl = profile.avatarUrl.orEmpty(),
            scope = token.scope,
            reconnectRequired = false,
            lastErrorMessage = "",
          )
        )
        transientStates.remove(tx.platform)
        refreshAccountStates()
        AppLogger.d("PlatformAuth", "Verified and connected ${provider.providerName} for ${profile.accountId}")
        OAuthCallbackResult.Connected(
          platform = tx.platform,
          accountId = profile.accountId,
          displayName = profile.displayName,
          avatarUrl = profile.avatarUrl,
        )
      }
    } finally {
      activeCallbacks.decrementAndGet()
    }
  }

  /**
   * Stores a pre-verified OAuth token (used in controlled test/verification fixtures).
   */
  fun storeAuthorizedToken(
    platform: SocialPlatformId,
    accessToken: String,
    refreshToken: String = "",
    expiresInSeconds: Long = 3600L,
    accountId: String = "verified_id",
    displayName: String? = null,
    accountHandle: String? = null,
    avatarUrl: String? = null,
  ) {
    val now = timeProviderMs()
    val expiresAt = if (expiresInSeconds > 0L) now + expiresInSeconds * 1000L else 0L
    val desc = PlatformDetector.getDescriptor(platform)
    vault.saveCredentials(
      StoredOAuthCredentials(
        platform = platform,
        accessToken = accessToken,
        refreshToken = refreshToken,
        expiresAtMs = expiresAt,
        lastAuthenticatedAtMs = now,
        accountId = accountId,
        displayName = displayName ?: "${desc.displayName} User",
        accountHandle = accountHandle.orEmpty(),
        avatarUrl = avatarUrl.orEmpty(),
        reconnectRequired = false,
        lastErrorMessage = "",
      )
    )
    transientStates.remove(platform)
    refreshAccountStates()
  }

  suspend fun getValidAccessToken(platform: SocialPlatformId): String? = withContext(Dispatchers.IO) {
    mutexFor(platform).withLock {
      val creds = vault.loadCredentials(platform) ?: return@withLock null
      if (creds.reconnectRequired || creds.accessToken.isBlank()) return@withLock null

      val now = timeProviderMs()
      if (creds.expiresAtMs > 0L && now >= (creds.expiresAtMs - 60_000L)) {
        if (creds.refreshToken.isNotBlank()) {
          val refreshed = refreshAccessTokenLocked(platform, creds)
          if (refreshed) {
            return@withLock vault.loadCredentials(platform)?.accessToken?.takeIf { it.isNotBlank() }
          }
          // refreshAccessTokenLocked already recorded reconnectRequired and provider error reason
          return@withLock null
        }
        val msg = "${PlatformDetector.getDescriptor(platform).displayName} session expired and requires reconnection."
        vault.saveCredentials(
          creds.copy(
            accessToken = "",
            reconnectRequired = true,
            lastErrorMessage = msg,
          )
        )
        transientStates.remove(platform)
        refreshAccountStates()
        return@withLock null
      }
      creds.accessToken
    }
  }

  suspend fun refreshToken(platform: SocialPlatformId): Boolean = withContext(Dispatchers.IO) {
    mutexFor(platform).withLock {
      val creds = vault.loadCredentials(platform) ?: return@withLock false
      refreshAccessTokenLocked(platform, creds)
    }
  }

  private suspend fun refreshAccessTokenLocked(
    platform: SocialPlatformId,
    creds: StoredOAuthCredentials,
  ): Boolean {
    if (creds.refreshToken.isBlank()) return false
    val provider = authRegistry.providerFor(platform)
    return when (val outcome = provider.refreshAccessToken(client, appConfig, creds.refreshToken)) {
      is OAuthTokenExchangeOutcome.Success -> {
        val now = timeProviderMs()
        vault.saveCredentials(
          creds.copy(
            accessToken = outcome.accessToken,
            refreshToken = outcome.refreshToken.ifBlank { creds.refreshToken },
            expiresAtMs = now + outcome.expiresInSeconds * 1000L,
            lastAuthenticatedAtMs = now,
            reconnectRequired = false,
            lastErrorMessage = "",
          )
        )
        transientStates.remove(platform)
        refreshAccountStates()
        true
      }
      is OAuthTokenExchangeOutcome.Failure -> {
        vault.saveCredentials(
          creds.copy(
            accessToken = "",
            reconnectRequired = true,
            lastErrorMessage = outcome.reason,
          )
        )
        transientStates.remove(platform)
        refreshAccountStates()
        false
      }
    }
  }

  /**
   * Actively verifies the currently stored token against the platform's profile endpoint
   * to detect external revocation / invalidation.
   */
  suspend fun verifyAccountSession(platform: SocialPlatformId): Boolean = withContext(Dispatchers.IO) {
    mutexFor(platform).withLock {
      val creds = vault.loadCredentials(platform) ?: return@withLock false
      if (creds.accessToken.isBlank()) return@withLock false
      val provider = authRegistry.providerFor(platform)
      when (val profile = provider.fetchUserProfile(client, creds.accessToken)) {
        is OAuthProfileOutcome.Verified -> {
          vault.saveCredentials(
            creds.copy(
              accountId = profile.accountId,
              displayName = profile.displayName,
              accountHandle = profile.accountHandle.orEmpty(),
              avatarUrl = profile.avatarUrl.orEmpty(),
              reconnectRequired = false,
              lastErrorMessage = "",
            )
          )
          transientStates.remove(platform)
          refreshAccountStates()
          true
        }
        is OAuthProfileOutcome.Failure -> {
          if (profile.isUnauthorized) {
            vault.saveCredentials(
              creds.copy(
                accessToken = "",
                reconnectRequired = true,
                lastErrorMessage = profile.reason,
              )
            )
            transientStates.remove(platform)
            refreshAccountStates()
          }
          false
        }
      }
    }
  }

  /**
   * Disconnects an account asynchronously:
   * 1. Guards against rapid double-clicks via per-platform Mutex + in-flight status.
   * 2. Moves UI state to DISCONNECTING immediately.
   * 3. Calls official platform revocation endpoint if supported.
   * 4. Always clears local encrypted tokens, pending transactions, and WebView/OkHttp cookies.
   * 5. Returns a distinct RevocationOutcome so UI & tests never conflate local clear vs remote revocation.
   */
  suspend fun disconnect(platform: SocialPlatformId): DisconnectResult = withContext(Dispatchers.IO) {
    val mutex = mutexFor(platform)
    if (!mutex.tryLock()) {
      return@withContext DisconnectResult(
        platform = platform,
        revocationOutcome = RevocationOutcome.NONE,
        message = "Disconnect already in progress.",
        skippedBecauseInProgress = true,
      )
    }
    try {
      val desc = PlatformDetector.getDescriptor(platform)
      val provider = authRegistry.providerFor(platform)
      val existingCreds = vault.loadCredentials(platform)

      transientStates[platform] =
        TransientPlatformUiState(
          status = ConnectionStatus.DISCONNECTING,
          message = "Disconnecting ${desc.displayName}…",
        )
      refreshAccountStates()

      val revocation: PlatformRevocationOutcome =
        try {
          provider.revokeToken(
            client = client,
            config = appConfig,
            accessToken = existingCreds?.accessToken.orEmpty(),
            refreshToken = existingCreds?.refreshToken.orEmpty(),
          )
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          PlatformRevocationOutcome(
            outcome = RevocationOutcome.LOCAL_CLEARED_PLATFORM_REVOCATION_FAILED,
            detailMessage = "Cleared local session, but remote revocation failed: ${e.message ?: e.javaClass.simpleName}",
          )
        }

      // Always clear local credentials, pending transactions, and WebView + OkHttp cookies
      vault.deleteAllForPlatform(platform)
      vault.clearPendingTransactionsForPlatform(platform)
      cookieJar.clearDomains(desc.supportedDomains)

      val targetStatus =
        if (provider.supportLevel == AuthSupportLevel.NO_PUBLIC_OAUTH || !provider.isConfigured(appConfig)) {
          ConnectionStatus.UNSUPPORTED
        } else {
          ConnectionStatus.DISCONNECTED
        }

      transientStates[platform] =
        TransientPlatformUiState(
          status = targetStatus,
          message = revocation.detailMessage,
          revocationOutcome = revocation.outcome,
        )
      refreshAccountStates()

      AppLogger.d("PlatformAuth", "Disconnected ${desc.displayName} (${revocation.outcome}): ${revocation.detailMessage}")
      DisconnectResult(
        platform = platform,
        revocationOutcome = revocation.outcome,
        message = revocation.detailMessage,
      )
    } finally {
      mutex.unlock()
    }
  }

  /**
   * Used solely by media source adapters to check whether WebView cookies exist for HTTP requests.
   * Never determines Connected Account login state.
   */
  fun hasBrowserSession(platform: SocialPlatformId): Boolean {
    val desc = PlatformDetector.getDescriptor(platform)
    return cookieJar.hasCookiesForUrl(desc.officialBaseUrl)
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
    val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
    return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
  }

  companion object {
    const val OAUTH_REDIRECT_URI = OAuthAppConfig.DEFAULT_REDIRECT_URI
  }
}
