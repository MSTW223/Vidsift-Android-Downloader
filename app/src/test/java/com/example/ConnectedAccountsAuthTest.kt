package com.example

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.network.WebViewCookieJar
import com.example.platforms.AuthSupportLevel
import com.example.platforms.ConnectionStatus
import com.example.platforms.EncryptedTokenVault
import com.example.platforms.OAuthCallbackResult
import com.example.platforms.OAuthLaunchResult
import com.example.platforms.PlatformAccountState
import com.example.platforms.PlatformAuthenticationManager
import com.example.platforms.RevocationOutcome
import com.example.platforms.SocialPlatformId
import com.example.platforms.auth.FacebookAuthProvider
import com.example.platforms.auth.InstagramAuthProvider
import com.example.platforms.auth.OAuthAppConfig
import com.example.platforms.auth.PlatformAuthRegistry
import com.example.platforms.auth.YouTubeAuthProvider
import com.example.ui.screens.ConnectedAccountsScreen
import com.example.ui.theme.StreamVaultTheme
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConnectedAccountsAuthTest {

  @get:Rule
  val composeRule = createComposeRule()

  private lateinit var context: Context
  private lateinit var server: MockWebServer
  private lateinit var cookieJar: WebViewCookieJar
  private lateinit var client: OkHttpClient
  private lateinit var vault: EncryptedTokenVault
  private val clockMs = AtomicLong(1_700_000_000_000L)

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    server = MockWebServer()
    server.start()
    cookieJar = WebViewCookieJar()
    client = OkHttpClient.Builder().cookieJar(cookieJar).build()
    vault = EncryptedTokenVault(context)
    SocialPlatformId.entries.forEach {
      vault.deleteAllForPlatform(it)
      vault.clearPendingTransactionsForPlatform(it)
    }
    clockMs.set(1_700_000_000_000L)
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  private fun createManager(
    enableFacebook: Boolean = true,
    enableInstagram: Boolean = true,
    enableYoutube: Boolean = true,
  ): PlatformAuthenticationManager {
    val ids = linkedMapOf<SocialPlatformId, String>()
    if (enableFacebook) ids[SocialPlatformId.FACEBOOK] = "fb_app_id_123"
    if (enableInstagram) ids[SocialPlatformId.INSTAGRAM] = "ig_app_id_456"
    if (enableYoutube) ids[SocialPlatformId.YOUTUBE] = "yt_client_id_789"

    val proxyUrl = if (enableInstagram) server.url("/proxy").toString().trimEnd('/') else ""
    val registry =
      PlatformAuthRegistry(
        PlatformAuthRegistry.defaultProviders().map { p ->
          when (p.platformId) {
            SocialPlatformId.FACEBOOK ->
              FacebookAuthProvider(
                authorizeBaseUrl = server.url("/fb/oauth").toString(),
                tokenEndpointUrl = server.url("/fb/token").toString(),
                profileEndpointUrl = server.url("/fb/me").toString(),
                revokePermissionsUrl = server.url("/fb/permissions").toString(),
              )
            SocialPlatformId.INSTAGRAM ->
              InstagramAuthProvider(
                authorizeBaseUrl = server.url("/ig/oauth").toString(),
                profileEndpointUrl = server.url("/ig/me").toString(),
              )
            SocialPlatformId.YOUTUBE ->
              YouTubeAuthProvider(
                authorizeBaseUrl = server.url("/yt/oauth").toString(),
                tokenEndpointUrl = server.url("/yt/token").toString(),
                userInfoEndpointUrl = server.url("/yt/userinfo").toString(),
                revokeEndpointUrl = server.url("/yt/revoke").toString(),
              )
            else -> p
          }
        }
      )

    return PlatformAuthenticationManager(
      appContext = context,
      vault = vault,
      client = client,
      cookieJar = cookieJar,
      appConfig = OAuthAppConfig(tokenProxyBaseUrl = proxyUrl, clientIds = ids),
      authRegistry = registry,
      timeProviderMs = { clockMs.get() },
    )
  }

  // 1. Successful connection with PKCE + state + token exchange + profile verification
  @Test
  fun `01 successful Facebook OAuth PKCE connection verifies Graph profile and never marks Instagram connected`() =
    runTest {
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            return when (request.path) {
              "/fb/token" -> {
                val body = request.body.readUtf8()
                assertTrue(body.contains("code=fb_auth_code_1"))
                assertTrue(body.contains("code_verifier="))
                MockResponse()
                  .setResponseCode(200)
                  .setBody("""{"access_token":"fb_live_token_abc","expires_in":3600,"token_type":"Bearer"}""")
              }
              "/fb/me" -> {
                assertEquals("Bearer fb_live_token_abc", request.getHeader("Authorization"))
                MockResponse()
                  .setResponseCode(200)
                  .setBody(
                    """
                    {
                      "id": "fb_user_9001",
                      "name": "Nadia Mansour",
                      "picture": { "data": { "url": "https://cdn.example/nadia.jpg" } }
                    }
                    """.trimIndent(),
                  )
              }
              else -> MockResponse().setResponseCode(404)
            }
          }
        }

      val manager = createManager()
      val launch = manager.startOfficialLogin(SocialPlatformId.FACEBOOK)
      assertTrue(launch is OAuthLaunchResult.LaunchCustomTab)
      val launched = launch as OAuthLaunchResult.LaunchCustomTab
      assertEquals(ConnectionStatus.CONNECTING, manager.getAccountState(SocialPlatformId.FACEBOOK).connectionStatus)

      val authUri = Uri.parse(launched.authorizeUrl)
      assertEquals("S256", authUri.getQueryParameter("code_challenge_method"))
      assertEquals(PlatformAuthenticationManager.OAUTH_REDIRECT_URI, authUri.getQueryParameter("redirect_uri"))

      val callbackRes =
        manager.handleOAuthCallback(
          Uri.parse("${PlatformAuthenticationManager.OAUTH_REDIRECT_URI}?code=fb_auth_code_1&state=${Uri.encode(launched.state)}"),
        )
      assertTrue(callbackRes is OAuthCallbackResult.Connected)
      val connected = callbackRes as OAuthCallbackResult.Connected
      assertEquals("fb_user_9001", connected.accountId)
      assertEquals("Nadia Mansour", connected.displayName)
      assertEquals("https://cdn.example/nadia.jpg", connected.avatarUrl)

      val fbState = manager.getAccountState(SocialPlatformId.FACEBOOK)
      assertEquals(ConnectionStatus.CONNECTED, fbState.connectionStatus)
      assertEquals("Nadia Mansour", fbState.displayName)
      assertEquals("fb_user_9001", fbState.accountId)
      assertEquals("https://cdn.example/nadia.jpg", fbState.avatarUrl)
      assertTrue(fbState.lastAuthenticatedAtMs > 0L)

      // Independence check: Instagram MUST remain completely unaffected and disconnected!
      val igState = manager.getAccountState(SocialPlatformId.INSTAGRAM)
      assertFalse(igState.isConnected)
      assertEquals(ConnectionStatus.DISCONNECTED, igState.connectionStatus)
      assertNull(igState.accountId)
    }

  // 2. User cancels / denies permission (access_denied)
  @Test
  fun `02 user denies OAuth consent transitions to ERROR and never stores token`() =
    runTest {
      val manager = createManager()
      val launched = manager.startOfficialLogin(SocialPlatformId.FACEBOOK) as OAuthLaunchResult.LaunchCustomTab
      val result =
        manager.handleOAuthCallback(
          Uri.parse("${PlatformAuthenticationManager.OAUTH_REDIRECT_URI}?error=access_denied&error_description=User+cancelled&state=${Uri.encode(launched.state)}"),
        )
      assertTrue(result is OAuthCallbackResult.Failed)
      val state = manager.getAccountState(SocialPlatformId.FACEBOOK)
      assertEquals(ConnectionStatus.ERROR, state.connectionStatus)
      assertFalse(state.isConnected)
      assertTrue(state.lastAuthError.orEmpty().contains("User cancelled"))
      assertNull(manager.getValidAccessToken(SocialPlatformId.FACEBOOK))
    }

  // 3. Auth window closed before completing login
  @Test
  fun `03 closing auth Custom Tab before completion clears CONNECTING state via cancelPendingAuthIfAborted`() =
    runTest {
      val manager = createManager()
      val launched = manager.startOfficialLogin(SocialPlatformId.YOUTUBE) as OAuthLaunchResult.LaunchCustomTab
      assertEquals(ConnectionStatus.CONNECTING, manager.getAccountState(SocialPlatformId.YOUTUBE).connectionStatus)

      // User presses Back/Close on Custom Tab -> Activity resumes without redirect URI
      val cancelled = manager.cancelPendingAuthIfAborted()
      assertEquals(SocialPlatformId.YOUTUBE, cancelled)

      val state = manager.getAccountState(SocialPlatformId.YOUTUBE)
      assertEquals(ConnectionStatus.ERROR, state.connectionStatus)
      assertFalse(state.isConnected)
      assertTrue(state.lastAuthError.orEmpty().contains("closed", ignoreCase = true))

      // Old state is now invalidated and cannot be replayed
      val lateCallback =
        manager.handleOAuthCallback(
          Uri.parse("${PlatformAuthenticationManager.OAUTH_REDIRECT_URI}?code=late_code&state=${Uri.encode(launched.state)}"),
        )
      assertTrue(lateCallback is OAuthCallbackResult.Failed)
    }

  // 4. Invalid or mismatched Redirect URI
  @Test
  fun `04 mismatched redirect URI is strictly rejected before exchanging code`() =
    runTest {
      val tokenRequests = AtomicInteger(0)
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            tokenRequests.incrementAndGet()
            return MockResponse().setResponseCode(200)
          }
        }
      val manager = createManager()
      val launched = manager.startOfficialLogin(SocialPlatformId.FACEBOOK) as OAuthLaunchResult.LaunchCustomTab

      val badUri = Uri.parse("https://evil.attacker.example/oauth/callback?code=stolen&state=${Uri.encode(launched.state)}")
      val res = manager.handleOAuthCallback(badUri)
      assertTrue(res is OAuthCallbackResult.Failed)
      assertEquals(0, tokenRequests.get())
      assertFalse(manager.getAccountState(SocialPlatformId.FACEBOOK).isConnected)
    }

  // 5. Invalid, missing, or replayed state parameter (CSRF check)
  @Test
  fun `05 missing forged or replayed state parameter is rejected by CSRF validation`() =
    runTest {
      val tokenRequests = AtomicInteger(0)
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            tokenRequests.incrementAndGet()
            return when (request.path) {
              "/fb/token" -> MockResponse().setResponseCode(200).setBody("""{"access_token":"tok","expires_in":3600}""")
              "/fb/me" -> MockResponse().setResponseCode(200).setBody("""{"id":"1","name":"Test"}""")
              else -> MockResponse().setResponseCode(404)
            }
          }
        }
      val manager = createManager()
      val launched = manager.startOfficialLogin(SocialPlatformId.FACEBOOK) as OAuthLaunchResult.LaunchCustomTab

      // Forged state
      val forged =
        manager.handleOAuthCallback(
          Uri.parse("${PlatformAuthenticationManager.OAUTH_REDIRECT_URI}?code=c1&state=FACEBOOK:forged_state"),
        )
      assertTrue(forged is OAuthCallbackResult.Failed)
      assertEquals(0, tokenRequests.get())

      // Valid callback succeeds once
      val ok =
        manager.handleOAuthCallback(
          Uri.parse("${PlatformAuthenticationManager.OAUTH_REDIRECT_URI}?code=c2&state=${Uri.encode(launched.state)}"),
        )
      assertTrue(ok is OAuthCallbackResult.Connected)

      // Replay of the same state MUST be rejected (single-use)
      val replay =
        manager.handleOAuthCallback(
          Uri.parse("${PlatformAuthenticationManager.OAUTH_REDIRECT_URI}?code=c2&state=${Uri.encode(launched.state)}"),
        )
      assertTrue(replay is OAuthCallbackResult.Failed)
    }

  // 6. Network failure during token exchange or profile verification
  @Test
  fun `06 network error during token exchange or profile verification marks ERROR and never fakes Connected`() =
    runTest {
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            return when (request.path) {
              "/fb/token" -> MockResponse().setResponseCode(200).setBody("""{"access_token":"tok_ok","expires_in":3600}""")
              // Profile verification drops connection!
              "/fb/me" -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
              else -> MockResponse().setResponseCode(404)
            }
          }
        }
      val manager = createManager()
      val launched = manager.startOfficialLogin(SocialPlatformId.FACEBOOK) as OAuthLaunchResult.LaunchCustomTab

      val res =
        manager.handleOAuthCallback(
          Uri.parse("${PlatformAuthenticationManager.OAUTH_REDIRECT_URI}?code=c_net&state=${Uri.encode(launched.state)}"),
        )
      assertTrue(res is OAuthCallbackResult.Failed)
      val state = manager.getAccountState(SocialPlatformId.FACEBOOK)
      assertEquals(ConnectionStatus.ERROR, state.connectionStatus)
      assertFalse(state.isConnected)
      assertNull(manager.getValidAccessToken(SocialPlatformId.FACEBOOK))
    }

  // 7. Expired token handling + successful refresh
  @Test
  fun `07 expired token triggers automatic refresh when refresh_token exists`() =
    runTest {
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            return when (request.path) {
              "/yt/token" -> {
                val body = request.body.readUtf8()
                if (body.contains("grant_type=refresh_token")) {
                  MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"access_token":"yt_fresh_tok_2","refresh_token":"yt_refresh_2","expires_in":3600}""")
                } else {
                  MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"access_token":"yt_old_tok_1","refresh_token":"yt_refresh_1","expires_in":120}""")
                }
              }
              "/yt/userinfo" ->
                MockResponse().setResponseCode(200).setBody("""{"sub":"yt_1","name":"Creator Channel"}""")
              else -> MockResponse().setResponseCode(404)
            }
          }
        }
      val manager = createManager()
      val launched = manager.startOfficialLogin(SocialPlatformId.YOUTUBE) as OAuthLaunchResult.LaunchCustomTab
      manager.handleOAuthCallback(
        Uri.parse("${PlatformAuthenticationManager.OAUTH_REDIRECT_URI}?code=yt_code&state=${Uri.encode(launched.state)}"),
      )

      // Advance clock past 120s expiry
      clockMs.addAndGet(150_000L)
      val refreshedToken = manager.getValidAccessToken(SocialPlatformId.YOUTUBE)
      assertEquals("yt_fresh_tok_2", refreshedToken)
      assertEquals(ConnectionStatus.CONNECTED, manager.getAccountState(SocialPlatformId.YOUTUBE).connectionStatus)
    }

  // 8. Token refresh failure -> RECONNECT_REQUIRED
  @Test
  fun `08 token refresh failure transitions account to RECONNECT_REQUIRED and clears stale access token`() =
    runTest {
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            return when (request.path) {
              "/yt/token" -> {
                val body = request.body.readUtf8()
                if (body.contains("grant_type=refresh_token")) {
                  MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant","error_description":"Token expired or revoked"}""")
                } else {
                  MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"access_token":"yt_old_tok","refresh_token":"yt_bad_refresh","expires_in":120}""")
                }
              }
              "/yt/userinfo" ->
                MockResponse().setResponseCode(200).setBody("""{"sub":"yt_1","name":"Creator Channel"}""")
              else -> MockResponse().setResponseCode(404)
            }
          }
        }
      val manager = createManager()
      val launched = manager.startOfficialLogin(SocialPlatformId.YOUTUBE) as OAuthLaunchResult.LaunchCustomTab
      manager.handleOAuthCallback(
        Uri.parse("${PlatformAuthenticationManager.OAUTH_REDIRECT_URI}?code=yt_code&state=${Uri.encode(launched.state)}"),
      )

      clockMs.addAndGet(200_000L)
      val token = manager.getValidAccessToken(SocialPlatformId.YOUTUBE)
      assertNull(token)
      val state = manager.getAccountState(SocialPlatformId.YOUTUBE)
      assertEquals(ConnectionStatus.RECONNECT_REQUIRED, state.connectionStatus)
      assertFalse(state.isConnected)
      assertTrue(state.isExpired)
      assertTrue(state.lastAuthError.orEmpty().contains("revoked", ignoreCase = true))
    }

  // 9. Local disconnect clears encrypted vault, cookies, and profile metadata cleanly
  @Test
  fun `09 disconnect clears Facebook and Instagram cookies and vault independently`() =
    runTest {
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            return when (request.path) {
              "/fb/permissions" -> MockResponse().setResponseCode(200).setBody("""{"success":true}""")
              else -> MockResponse().setResponseCode(404)
            }
          }
        }
      val manager = createManager()
      // Seed verified tokens + browser cookies for BOTH Facebook and Instagram
      manager.storeAuthorizedToken(
        platform = SocialPlatformId.FACEBOOK,
        accessToken = "fb_tok",
        accountId = "fb_1",
        displayName = "FB User",
      )
      manager.storeAuthorizedToken(
        platform = SocialPlatformId.INSTAGRAM,
        accessToken = "ig_tok",
        accountId = "ig_1",
        displayName = "IG Pro User",
      )
      cookieJar.saveFromResponse(
        "https://www.facebook.com/".toHttpUrl(),
        listOf(Cookie.Builder().name("c_user").value("1001").domain("facebook.com").build()),
      )
      cookieJar.saveFromResponse(
        "https://www.instagram.com/".toHttpUrl(),
        listOf(Cookie.Builder().name("sessionid").value("ig_sess").domain("instagram.com").build()),
      )
      assertTrue(cookieJar.hasCookiesForUrl("https://www.facebook.com"))
      assertTrue(cookieJar.hasCookiesForUrl("https://www.instagram.com"))

      // Disconnect ONLY Facebook -> Facebook cookies & vault wiped, Instagram stays CONNECTED & intact!
      val fbDisconnect = manager.disconnect(SocialPlatformId.FACEBOOK)
      assertEquals(RevocationOutcome.LOCAL_AND_PLATFORM_REVOKED, fbDisconnect.revocationOutcome)
      assertFalse(cookieJar.hasCookiesForUrl("https://www.facebook.com"))
      assertEquals(ConnectionStatus.DISCONNECTED, manager.getAccountState(SocialPlatformId.FACEBOOK).connectionStatus)
      assertNull(manager.getAccountState(SocialPlatformId.FACEBOOK).displayName)
      assertNull(manager.getValidAccessToken(SocialPlatformId.FACEBOOK))

      assertTrue(manager.getAccountState(SocialPlatformId.INSTAGRAM).isConnected)
      assertTrue(cookieJar.hasCookiesForUrl("https://www.instagram.com"))

      // Now disconnect Instagram -> clears local cookies & vault without crashing even if backend proxy has no /revoke
      val igDisconnect = manager.disconnect(SocialPlatformId.INSTAGRAM)
      assertFalse(cookieJar.hasCookiesForUrl("https://www.instagram.com"))
      assertEquals(ConnectionStatus.DISCONNECTED, manager.getAccountState(SocialPlatformId.INSTAGRAM).connectionStatus)
      assertNull(manager.getValidAccessToken(SocialPlatformId.INSTAGRAM))
      assertTrue(
        igDisconnect.revocationOutcome == RevocationOutcome.LOCAL_CLEARED_PLATFORM_REVOCATION_FAILED ||
          igDisconnect.revocationOutcome == RevocationOutcome.LOCAL_CLEARED_PLATFORM_UNSUPPORTED,
      )
    }

  // 10. External revocation success vs failure distinction
  @Test
  fun `10 disconnect accurately distinguishes remote revocation failure from remote revocation success`() =
    runTest {
      val deleteCount = AtomicInteger(0)
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            return when (request.path) {
              "/fb/permissions" -> {
                assertEquals("DELETE", request.method)
                deleteCount.incrementAndGet()
                MockResponse().setResponseCode(500).setBody("""{"error":{"message":"Graph timeout"}}""")
              }
              else -> MockResponse().setResponseCode(404)
            }
          }
        }
      val manager = createManager()
      manager.storeAuthorizedToken(SocialPlatformId.FACEBOOK, accessToken = "fb_tok_err", accountId = "1", displayName = "FB User")

      val res = manager.disconnect(SocialPlatformId.FACEBOOK)
      assertEquals(1, deleteCount.get())
      // Local credentials MUST still be wiped even when platform remote revocation fails!
      assertEquals(RevocationOutcome.LOCAL_CLEARED_PLATFORM_REVOCATION_FAILED, res.revocationOutcome)
      assertFalse(manager.getAccountState(SocialPlatformId.FACEBOOK).isConnected)
      assertNull(manager.getValidAccessToken(SocialPlatformId.FACEBOOK))
      assertEquals(RevocationOutcome.LOCAL_CLEARED_PLATFORM_REVOCATION_FAILED, manager.getAccountState(SocialPlatformId.FACEBOOK).revocationOutcome)
    }

  // 11. App restart / new manager instance persistence check
  @Test
  fun `11 verified account state name avatar and expiry survive creating a fresh manager instance`() =
    runTest {
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            return when (request.path) {
              "/proxy/instagram/token" ->
                MockResponse()
                  .setResponseCode(200)
                  .setBody("""{"access_token":"ig_persisted_tok","expires_in":7200}""")
              "/ig/me" ->
                MockResponse()
                  .setResponseCode(200)
                  .setBody(
                    """
                    {
                      "user_id": "17841400099",
                      "username": "studio_pro_creator",
                      "name": "Studio Pro",
                      "account_type": "BUSINESS",
                      "profile_picture_url": "https://cdn.example/ig_pro.jpg"
                    }
                    """.trimIndent(),
                  )
              else -> MockResponse().setResponseCode(404)
            }
          }
        }

      val firstManager = createManager()
      val launched = firstManager.startOfficialLogin(SocialPlatformId.INSTAGRAM) as OAuthLaunchResult.LaunchCustomTab
      val connected =
        firstManager.handleOAuthCallback(
          Uri.parse("${PlatformAuthenticationManager.OAUTH_REDIRECT_URI}?code=ig_code_1&state=${Uri.encode(launched.state)}"),
        )
      assertTrue(connected is OAuthCallbackResult.Connected)

      // Simulate cold restart by instantiating a brand new PlatformAuthenticationManager with the same Context
      val restartedManager = createManager()
      val restored = restartedManager.getAccountState(SocialPlatformId.INSTAGRAM)
      assertEquals(ConnectionStatus.CONNECTED, restored.connectionStatus)
      assertEquals("17841400099", restored.accountId)
      assertEquals("Studio Pro", restored.displayName)
      assertEquals("@studio_pro_creator", restored.accountHandle)
      assertEquals("https://cdn.example/ig_pro.jpg", restored.avatarUrl)
      assertTrue(restored.tokenExpiresAtMs > clockMs.get())
      assertEquals("ig_persisted_tok", restartedManager.getValidAccessToken(SocialPlatformId.INSTAGRAM))
      // Facebook remains disconnected after restart
      assertFalse(restartedManager.getAccountState(SocialPlatformId.FACEBOOK).isConnected)
    }

  // 12. Rapid repeated clicks on Connect and Disconnect are safely idempotent
  @Test
  fun `12 rapid repeated clicks on Connect and Disconnect are guarded against duplicate operations`() =
    runTest {
      val revokeHits = AtomicInteger(0)
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            return when (request.path) {
              "/fb/permissions" -> {
                revokeHits.incrementAndGet()
                Thread.sleep(150)
                MockResponse().setResponseCode(200).setBody("""{"success":true}""")
              }
              else -> MockResponse().setResponseCode(404)
            }
          }
        }
      val manager = createManager()

      // Rapid Connect taps while already CONNECTING
      val firstConnect = manager.startOfficialLogin(SocialPlatformId.FACEBOOK)
      val secondConnect = manager.startOfficialLogin(SocialPlatformId.FACEBOOK)
      assertTrue(firstConnect is OAuthLaunchResult.LaunchCustomTab)
      assertTrue(secondConnect is OAuthLaunchResult.AlreadyInProgress)

      // Complete state cleanup, store token, then fire concurrent Disconnect calls
      manager.storeAuthorizedToken(SocialPlatformId.FACEBOOK, accessToken = "tok_race", accountId = "1", displayName = "User")
      val results =
        listOf(
          async { manager.disconnect(SocialPlatformId.FACEBOOK) },
          async { manager.disconnect(SocialPlatformId.FACEBOOK) },
          async { manager.disconnect(SocialPlatformId.FACEBOOK) },
        ).awaitAll()

      assertEquals(1, revokeHits.get())
      assertEquals(1, results.count { !it.skippedBecauseInProgress })
      assertEquals(2, results.count { it.skippedBecauseInProgress })
      assertFalse(manager.getAccountState(SocialPlatformId.FACEBOOK).isConnected)
    }

  // 13. Honest Unsupported checks when developer Client ID / Backend Proxy is absent (Instagram, TikTok, Likee, Kwai)
  @Test
  fun `13 platforms without public mobile OAuth or backend proxy honestly report Unsupported without fake login`() =
    runTest {
      val unconfiguredManager = createManager(enableFacebook = false, enableInstagram = false, enableYoutube = false)
      assertTrue(unconfiguredManager.startOfficialLogin(SocialPlatformId.INSTAGRAM) is OAuthLaunchResult.Unsupported)
      assertTrue(unconfiguredManager.startOfficialLogin(SocialPlatformId.LIKEE) is OAuthLaunchResult.Unsupported)
      assertTrue(unconfiguredManager.startOfficialLogin(SocialPlatformId.KWAI) is OAuthLaunchResult.Unsupported)

      // Even if someone visited Facebook or Instagram in WebView, cookies alone NEVER mark account Connected!
      cookieJar.saveFromResponse(
        "https://www.facebook.com/".toHttpUrl(),
        listOf(Cookie.Builder().name("datr").value("anon_tracking").domain("facebook.com").build()),
      )
      cookieJar.saveFromResponse(
        "https://www.instagram.com/".toHttpUrl(),
        listOf(Cookie.Builder().name("csrftoken").value("anon_csrf").domain("instagram.com").build()),
      )
      unconfiguredManager.refreshAccountStates()

      assertFalse(unconfiguredManager.getAccountState(SocialPlatformId.FACEBOOK).isConnected)
      assertFalse(unconfiguredManager.getAccountState(SocialPlatformId.INSTAGRAM).isConnected)
      assertEquals(ConnectionStatus.UNSUPPORTED, unconfiguredManager.getAccountState(SocialPlatformId.LIKEE).connectionStatus)
      assertEquals(ConnectionStatus.UNSUPPORTED, unconfiguredManager.getAccountState(SocialPlatformId.KWAI).connectionStatus)
    }

  // 14. UI state rendering test across all 7 states
  @Test
  fun `14 ConnectedAccountsScreen renders Connected Connecting Disconnecting Reconnect Error and Unsupported states cleanly`() {
    composeRule.setContent {
      StreamVaultTheme {
        ConnectedAccountsScreen(
          platformAccounts =
            mapOf(
              SocialPlatformId.FACEBOOK to
                PlatformAccountState(
                  platform = SocialPlatformId.FACEBOOK,
                  providerName = "Facebook Login",
                  authSupportLevel = AuthSupportLevel.NATIVE_OAUTH2_PKCE,
                  connectionStatus = ConnectionStatus.CONNECTED,
                  accountId = "101",
                  displayName = "Sara Ahmed",
                ),
              SocialPlatformId.INSTAGRAM to
                PlatformAccountState(
                  platform = SocialPlatformId.INSTAGRAM,
                  providerName = "Instagram Login (Professional)",
                  authSupportLevel = AuthSupportLevel.CONFIDENTIAL_BACKEND_REQUIRED,
                  connectionStatus = ConnectionStatus.DISCONNECTING,
                ),
              SocialPlatformId.YOUTUBE to
                PlatformAccountState(
                  platform = SocialPlatformId.YOUTUBE,
                  providerName = "Google / YouTube OAuth",
                  authSupportLevel = AuthSupportLevel.NATIVE_OAUTH2_PKCE,
                  connectionStatus = ConnectionStatus.CONNECTING,
                ),
              SocialPlatformId.X_TWITTER to
                PlatformAccountState(
                  platform = SocialPlatformId.X_TWITTER,
                  providerName = "X OAuth 2.0",
                  authSupportLevel = AuthSupportLevel.NATIVE_OAUTH2_PKCE,
                  connectionStatus = ConnectionStatus.RECONNECT_REQUIRED,
                  lastAuthError = "Refresh token expired",
                ),
              SocialPlatformId.REDDIT to
                PlatformAccountState(
                  platform = SocialPlatformId.REDDIT,
                  providerName = "Reddit Installed OAuth",
                  authSupportLevel = AuthSupportLevel.NATIVE_OAUTH2_PKCE,
                  connectionStatus = ConnectionStatus.ERROR,
                  lastAuthError = "Authorization cancelled",
                ),
              SocialPlatformId.LIKEE to
                PlatformAccountState(
                  platform = SocialPlatformId.LIKEE,
                  providerName = "Likee",
                  authSupportLevel = AuthSupportLevel.NO_PUBLIC_OAUTH,
                  connectionStatus = ConnectionStatus.UNSUPPORTED,
                  statusMessage = "No public third-party OAuth API",
                ),
            ),
          onStartLogin = { OAuthLaunchResult.Unsupported("test") },
          onDisconnect = {},
          onShowMessage = {},
        )
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithTag("accounts_lazy_list").performScrollToNode(hasTestTag("account_card_facebook"))
    composeRule.onNodeWithText("Sara Ahmed").assertIsDisplayed()
    composeRule.onNodeWithTag("account_disconnect_facebook").assertIsDisplayed()

    composeRule.onNodeWithTag("accounts_lazy_list").performScrollToNode(hasTestTag("account_card_instagram"))
    composeRule.onNodeWithTag("account_disconnect_instagram").assertIsNotEnabled()

    composeRule.onNodeWithTag("accounts_lazy_list").performScrollToNode(hasTestTag("account_card_youtube"))
    composeRule.onNodeWithTag("account_connect_youtube").assertIsNotEnabled()

    composeRule.onNodeWithTag("accounts_lazy_list").performScrollToNode(hasTestTag("account_card_x_twitter"))
    composeRule.onNodeWithTag("account_detail_x_twitter").assertIsDisplayed()

    composeRule.onNodeWithTag("accounts_lazy_list").performScrollToNode(hasTestTag("account_card_reddit"))
    composeRule.onNodeWithTag("account_detail_reddit").assertIsDisplayed()

    composeRule.onNodeWithTag("accounts_lazy_list").performScrollToNode(hasTestTag("account_card_likee"))
    composeRule.onNodeWithTag("account_unsupported_likee").assertIsNotEnabled()
  }
}
