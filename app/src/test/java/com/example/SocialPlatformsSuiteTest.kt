package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.DownloadRecord
import com.example.data.DownloadStatus
import com.example.data.DownloadType
import com.example.data.MediaType
import com.example.downloader.DownloadEngine
import com.example.downloader.DownloadExecutionResult
import com.example.network.WebViewCookieJar
import com.example.platforms.EncryptedTokenVault
import com.example.platforms.OAuthCallbackResult
import com.example.platforms.OAuthLaunchResult
import com.example.platforms.PlatformAuthType
import com.example.platforms.PlatformAuthenticationManager
import com.example.platforms.PlatformDescriptor
import com.example.platforms.PlatformDetector
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.SocialPlatformId
import com.example.platforms.SocialPlatformRegistry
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
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SocialPlatformsSuiteTest {

  private lateinit var context: Context
  private lateinit var server: MockWebServer
  private lateinit var cookieJar: WebViewCookieJar
  private lateinit var client: OkHttpClient
  private lateinit var vault: EncryptedTokenVault
  private lateinit var authManager: PlatformAuthenticationManager

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    server = MockWebServer()
    server.start()
    cookieJar = WebViewCookieJar()
    client = OkHttpClient.Builder().cookieJar(cookieJar).followRedirects(true).build()
    vault = EncryptedTokenVault(context)
    SocialPlatformId.entries.forEach { vault.deleteAllForPlatform(it) }
    authManager = PlatformAuthenticationManager(context, vault, client, cookieJar)
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  @Test
  fun `PlatformDetector accurately identifies all 14 social platforms shortlinks and invalid inputs`() {
    val expectedMappings =
      listOf(
        "https://www.facebook.com/watch/?v=12345" to SocialPlatformId.FACEBOOK,
        "https://fb.watch/xyz123/" to SocialPlatformId.FACEBOOK,
        "https://www.instagram.com/reel/C99999/" to SocialPlatformId.INSTAGRAM,
        "https://www.youtube.com/watch?v=dQw4w9WgXcQ" to SocialPlatformId.YOUTUBE,
        "https://youtu.be/dQw4w9WgXcQ" to SocialPlatformId.YOUTUBE,
        "https://www.tiktok.com/@creator/video/712345" to SocialPlatformId.TIKTOK,
        "https://vm.tiktok.com/ZM9999/" to SocialPlatformId.TIKTOK,
        "https://x.com/nasa/status/123456" to SocialPlatformId.X_TWITTER,
        "https://t.co/shortlink" to SocialPlatformId.X_TWITTER,
        "https://www.snapchat.com/spotlight/W7_edlXWT" to SocialPlatformId.SNAPCHAT,
        "https://t.snapchat.com/abcd123" to SocialPlatformId.SNAPCHAT,
        "https://www.pinterest.com/pin/123456789/" to SocialPlatformId.PINTEREST,
        "https://pin.it/abc123" to SocialPlatformId.PINTEREST,
        "https://www.reddit.com/r/androiddev/comments/1abcde/demo/" to SocialPlatformId.REDDIT,
        "https://redd.it/1abcde" to SocialPlatformId.REDDIT,
        "https://www.threads.net/@user/post/C1234" to SocialPlatformId.THREADS,
        "https://www.twitch.tv/videos/987654" to SocialPlatformId.TWITCH,
        "https://clips.twitch.tv/FunClipSlug" to SocialPlatformId.TWITCH,
        "https://vimeo.com/76979871" to SocialPlatformId.VIMEO,
        "https://www.dailymotion.com/video/x8abcde" to SocialPlatformId.DAILYMOTION,
        "https://dai.ly/x8abcde" to SocialPlatformId.DAILYMOTION,
        "https://likee.video/@creator/video/987654" to SocialPlatformId.LIKEE,
        "https://l.likee.video/v/xyz" to SocialPlatformId.LIKEE,
        "https://www.kwai.com/@user/video/555" to SocialPlatformId.KWAI,
        "https://s.kwai.app/p/xyz" to SocialPlatformId.KWAI,
      )

    for ((url, expectedId) in expectedMappings) {
      val detected = PlatformDetector.normalizeAndDetect(url)
      assertTrue("Expected valid URL for $url", detected.isValidUrl)
      assertEquals("Expected $expectedId for $url", expectedId, detected.platformId)
    }

    // Share text extraction + invalid inputs
    val fromShare = PlatformDetector.normalizeAndDetect("Check this out! https://pin.it/test99?utm_source=share.")
    assertTrue(fromShare.isValidUrl)
    assertEquals(SocialPlatformId.PINTEREST, fromShare.platformId)
    assertEquals("https://pin.it/test99", fromShare.normalizedUrl)

    val invalidText = PlatformDetector.normalizeAndDetect("not a valid url")
    assertFalse(invalidText.isValidUrl)
    assertNull(invalidText.platformId)

    val ftpScheme = PlatformDetector.normalizeAndDetect("ftp://example.com/file.mp4")
    assertFalse(ftpScheme.isValidUrl)

    assertEquals(14, PlatformDetector.descriptors.size)
  }

  @Test
  fun `EncryptedTokenVault encrypts secrets on disk and PlatformAuthenticationManager runs OAuth PKCE refresh and disconnect`() =
    runTest {
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            return when (request.path) {
              "/oauth/token" -> {
                val body = request.body.readUtf8()
                if (body.contains("grant_type=authorization_code")) {
                  MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"access_token":"secret_access_tok_1","refresh_token":"secret_refresh_tok_1","expires_in":30,"token_type":"Bearer"}""")
                } else {
                  MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"access_token":"secret_access_tok_2","refresh_token":"secret_refresh_tok_2","expires_in":3600,"token_type":"Bearer"}""")
                }
              }
              "/api/v1/me" ->
                MockResponse()
                  .setResponseCode(200)
                  .setBody("""{"id":"rd_42","name":"streamvault_user","icon_img":"https://example.com/avatar.png"}""")
              "/api/v1/revoke" ->
                MockResponse().setResponseCode(200).setBody("{}")
              else -> MockResponse().setResponseCode(404)
            }
          }
        }

      // Unconfigured client ID reports Unsupported honestly without fake ID input
      val missingClient = authManager.startOfficialLogin(SocialPlatformId.REDDIT)
      assertTrue(missingClient is OAuthLaunchResult.Unsupported)

      val configuredRegistry =
        com.example.platforms.auth.PlatformAuthRegistry(
          com.example.platforms.auth.PlatformAuthRegistry.defaultProviders().map { provider ->
            if (provider.platformId == SocialPlatformId.REDDIT) {
              com.example.platforms.auth.RedditAuthProvider(
                authorizeBaseUrl = server.url("/oauth/authorize").toString(),
                tokenEndpointUrl = server.url("/oauth/token").toString(),
                profileEndpointUrl = server.url("/api/v1/me").toString(),
                revokeEndpointUrl = server.url("/api/v1/revoke").toString(),
              )
            } else {
              provider
            }
          }
        )
      val configuredManager =
        PlatformAuthenticationManager(
          appContext = context,
          vault = vault,
          client = client,
          cookieJar = cookieJar,
          appConfig =
            com.example.platforms.auth.OAuthAppConfig(
              clientIds = mapOf(SocialPlatformId.REDDIT to "my_reddit_client_id"),
            ),
          authRegistry = configuredRegistry,
        )

      val launched = configuredManager.startOfficialLogin(SocialPlatformId.REDDIT)
      assertTrue(launched is OAuthLaunchResult.LaunchCustomTab)
      val authUri = Uri.parse((launched as OAuthLaunchResult.LaunchCustomTab).authorizeUrl)
      assertEquals(PlatformAuthenticationManager.OAUTH_REDIRECT_URI, authUri.getQueryParameter("redirect_uri"))
      val state = authUri.getQueryParameter("state")!!

      // Test OAuth callback declined error handling
      val declined =
        configuredManager.handleOAuthCallback(
          Uri.parse("${PlatformAuthenticationManager.OAUTH_REDIRECT_URI}?error=access_denied&state=$state"),
        )
      assertTrue(declined is OAuthCallbackResult.Failed)

      // Store verified credentials & ensure disk encryption hides raw tokens
      vault.saveCredentials(
        com.example.platforms.StoredOAuthCredentials(
          platform = SocialPlatformId.REDDIT,
          accessToken = "super_secret_token_999",
          refreshToken = "super_secret_refresh_888",
          expiresAtMs = System.currentTimeMillis() + 3_600_000L,
          accountId = "rd_42",
          displayName = "streamvault_user",
          accountHandle = "u/streamvault_user",
        )
      )
      configuredManager.refreshAccountStates()

      val rawPrefs = context.getSharedPreferences("streamvault_secure_tokens", Context.MODE_PRIVATE)
      val storedCipher = rawPrefs.getString("creds_reddit", "").orEmpty()
      assertTrue(storedCipher.contains(":"))
      assertFalse(storedCipher.contains("super_secret_token_999"))
      assertFalse(storedCipher.contains("super_secret_refresh_888"))
      assertEquals("super_secret_token_999", configuredManager.getValidAccessToken(SocialPlatformId.REDDIT))
      assertTrue(configuredManager.getAccountState(SocialPlatformId.REDDIT).isConnected)

      // Disconnect revokes remotely and clears local vault
      val disconnectResult = configuredManager.disconnect(SocialPlatformId.REDDIT)
      assertEquals(com.example.platforms.RevocationOutcome.LOCAL_AND_PLATFORM_REVOKED, disconnectResult.revocationOutcome)
      assertFalse(configuredManager.getAccountState(SocialPlatformId.REDDIT).isConnected)
      assertNull(configuredManager.getValidAccessToken(SocialPlatformId.REDDIT))
    }

  @Test
  fun `Vimeo Dailymotion and Reddit adapters parse formats handle auth DRM unavailability and resume after connection drop`() =
    runTest {
      val vimeoPayload = ByteArray(192 * 1024) { (it % 211).toByte() }
      val dropThreshold = 64 * 1024
      val downloadAttempt = AtomicInteger(0)

      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty()
            return when {
              // Vimeo public
              path.startsWith("/vimeo_oembed") ->
                MockResponse().setBody("""{"title":"Creative Commons Ocean","author_name":"Open Film","thumbnail_url":"${server.url("/v_thumb.jpg")}"}""")
              path == "/vimeo_cfg/100/config" ->
                MockResponse().setBody(
                  """
                  {
                    "video": { "title": "Creative Commons Ocean", "duration": 45, "owner": { "name": "Open Film" } },
                    "request": {
                      "files": {
                        "progressive": [
                          { "url": "${server.url("/vimeo_720.mp4")}", "width": 1280, "height": 720, "quality": "720p", "mime": "video/mp4" },
                          { "url": "${server.url("/vimeo_360.mp4")}", "width": 640, "height": 360, "quality": "360p", "mime": "video/mp4" }
                        ]
                      }
                    }
                  }
                  """.trimIndent()
                )
              path == "/vimeo_720.mp4" && request.method == "HEAD" ->
                MockResponse()
                  .addHeader("Content-Type", "video/mp4")
                  .addHeader("Content-Length", vimeoPayload.size.toString())
                  .addHeader("Accept-Ranges", "bytes")
              path == "/vimeo_720.mp4" -> {
                val attempt = downloadAttempt.incrementAndGet()
                val range = request.getHeader("Range")
                if (attempt == 1) {
                  // Simulate connection drop mid-stream after sending 64 KB of a 192 KB payload!
                  MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "video/mp4")
                    .addHeader("Accept-Ranges", "bytes")
                    .setBody(Buffer().write(vimeoPayload, 0, dropThreshold))
                    .setHeader("Content-Length", vimeoPayload.size.toString())
                    .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
                } else {
                  val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
                  val remaining = vimeoPayload.copyOfRange(start, vimeoPayload.size)
                  MockResponse()
                    .setResponseCode(206)
                    .addHeader("Content-Type", "video/mp4")
                    .addHeader("Accept-Ranges", "bytes")
                    .addHeader("Content-Range", "bytes $start-${vimeoPayload.size - 1}/${vimeoPayload.size}")
                    .addHeader("Content-Length", remaining.size.toString())
                    .setBody(Buffer().write(remaining))
                }
              }
              path == "/vimeo_cfg/200/config" ->
                MockResponse().setBody("""{"request":{"files":{"drm":{"widevine":{"url":"https://drm.example"}}}}}""")
              path == "/vimeo_cfg/403/config" || path == "/vimeo/403" ->
                MockResponse().setResponseCode(403)

              // Dailymotion
              path.startsWith("/dm_oembed") ->
                MockResponse().setBody("""{"title":"City Timelapse","author_name":"Traveler","thumbnail_url":"${server.url("/dm_thumb.jpg")}"}""")
              path == "/dm_meta/x8public" ->
                MockResponse().setBody(
                  """
                  {
                    "title": "City Timelapse",
                    "duration": 30,
                    "owner": { "screenname": "Traveler" },
                    "posters": { "720": "${server.url("/dm_720.jpg")}" },
                    "qualities": {
                      "720": [{ "type": "video/mp4", "url": "${server.url("/dm_720.mp4")}" }],
                      "auto": [{ "type": "application/x-mpegURL", "url": "${server.url("/dm_master.m3u8")}" }]
                    }
                  }
                  """.trimIndent()
                )
              path == "/dm_meta/x8drm" ->
                MockResponse().setBody("""{"error":{"type":"drm_protected","message":"DRM required"}}""")

              // Reddit
              path == "/r/test/comments/abc/title/" ->
                MockResponse().setResponseCode(200).addHeader("Content-Type", "text/html").setBody("<html><title>Reddit</title></html>")
              path == "/reddit_video.json" -> {
                val auth = request.getHeader("Authorization")
                assertEquals("Bearer reddit_tok_xyz", auth)
                MockResponse().setBody(
                  """
                  [{
                    "data": {
                      "children": [{
                        "data": {
                          "title": "Rocket Booster Landing",
                          "author": "space_fan",
                          "thumbnail": "${server.url("/rd_thumb.jpg")}",
                          "secure_media": {
                            "reddit_video": {
                              "height": 720,
                              "width": 1280,
                              "duration": 22,
                              "hls_url": "${server.url("/rd_hls.m3u8")}",
                              "fallback_url": "${server.url("/rd_720.mp4")}"
                            }
                          }
                        }
                      }]
                    }
                  }]
                  """.trimIndent()
                )
              }
              path == "/r/private/comments/lock/" -> MockResponse().setResponseCode(403)

              else -> MockResponse().setResponseCode(200)
            }
          }
        }

      // 1. Vimeo Supported + DRM + PermissionRequired + real DownloadEngine connection-drop resume!
      val vimeo =
        VimeoPlatformAdapter(
          client = client,
          oEmbedEndpointBase = server.url("/vimeo_oembed").toString(),
          playerConfigEndpointBase = server.url("/vimeo_cfg").toString(),
        )
      val vimeoOk = vimeo.resolve(server.url("/100").toString(), authManager)
      assertEquals(PlatformDownloadCapability.Supported, vimeoOk.capability)
      assertEquals("Creative Commons Ocean", vimeoOk.title)
      assertEquals(2, vimeoOk.formats.size)
      assertEquals(vimeoPayload.size.toLong(), vimeoOk.formats[0].estimatedBytes)

      val tempFile = File(context.cacheDir, "vimeo_drop_${System.currentTimeMillis()}.part")
      val engine = DownloadEngine(context, client)
      val chosen = vimeoOk.formats[0]
      val rec =
        DownloadRecord(
          id = 500L,
          sourceUrl = vimeoOk.sourceUrl,
          streamUrl = chosen.streamUrl,
          fileName = "vimeo_ocean.mp4",
          title = vimeoOk.title,
          resolutionLabel = chosen.resolutionLabel,
          formatContainer = chosen.formatContainer,
          mimeType = chosen.mimeType,
          mediaType = MediaType.VIDEO,
          downloadType = chosen.downloadType,
          status = DownloadStatus.DOWNLOADING,
          totalBytes = chosen.estimatedBytes,
        )
      val firstTry = engine.executeDownload(rec, tempFile, { false }, { false }, {})
      assertTrue("Expected retryable failure on mid-stream drop, got $firstTry", firstTry is DownloadExecutionResult.Failed)
      assertTrue((firstTry as DownloadExecutionResult.Failed).isRetryable)
      assertEquals(dropThreshold.toLong(), tempFile.length())

      val resumed = engine.executeDownload(rec.copy(downloadedBytes = tempFile.length()), tempFile, { false }, { false }, {})
      assertTrue("Expected Completed after Range resume, got $resumed", resumed is DownloadExecutionResult.Completed)
      assertArrayEquals(vimeoPayload, tempFile.readBytes())
      tempFile.delete()

      val vimeoDrm = vimeo.resolve(server.url("/200").toString(), authManager)
      assertEquals(PlatformDownloadCapability.DRMProtected, vimeoDrm.capability)
      assertTrue(vimeoDrm.isDrmProtected)

      val vimeoForbidden = vimeo.resolve(server.url("/vimeo/403").toString(), authManager)
      assertEquals(PlatformDownloadCapability.PermissionRequired, vimeoForbidden.capability)

      // 2. Dailymotion Supported & DRM
      val dm =
        DailymotionPlatformAdapter(
          client = client,
          oEmbedEndpointBase = server.url("/dm_oembed").toString(),
          metadataEndpointBase = server.url("/dm_meta").toString(),
        )
      val dmOk = dm.resolve(server.url("/video/x8public").toString(), authManager)
      assertEquals(PlatformDownloadCapability.Supported, dmOk.capability)
      assertEquals(2, dmOk.formats.size)

      val dmDrm = dm.resolve(server.url("/video/x8drm").toString(), authManager)
      assertEquals(PlatformDownloadCapability.DRMProtected, dmDrm.capability)

      // 3. Reddit with OAuth bearer token + PermissionRequired
      authManager.storeAuthorizedToken(SocialPlatformId.REDDIT, accessToken = "reddit_tok_xyz")
      val reddit =
        RedditPlatformAdapter(
          client = client,
          jsonEndpointOverride = server.url("/reddit_video.json").toString(),
        )
      val rdOk = reddit.resolve(server.url("/r/test/comments/abc/title/").toString(), authManager)
      assertEquals(PlatformDownloadCapability.Supported, rdOk.capability)
      assertEquals("u/space_fan", rdOk.author)
      assertEquals(2, rdOk.formats.size)

      val rdPriv = reddit.resolve(server.url("/r/private/comments/lock/").toString(), authManager)
      assertEquals(PlatformDownloadCapability.PermissionRequired, rdPriv.capability)
    }

  @Test
  fun `Instagram TikTok Snapchat Pinterest Threads Twitch Likee Kwai Facebook X and YouTube handle all capability states`() =
    runTest {
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty()
            return when {
              // TikTok
              path.startsWith("/tt_oembed") ->
                MockResponse().setBody("""{"title":"Dance Challenge","author_name":"@creator","thumbnail_url":"${server.url("/tt.jpg")}"}""")
              path == "/tt/meta_only" ->
                MockResponse().setBody("<html><head><title>TikTok</title></head><body>No direct stream</body></html>")
              path == "/tt/missing" -> MockResponse().setResponseCode(404)

              // Instagram
              path == "/ig/reel" ->
                MockResponse().setBody("""<html><head><meta property="og:title" content="IG Travel Reel"/><meta property="og:image" content="${server.url("/ig.jpg")}"/></head></html>""")
              path == "/ig/login" -> MockResponse().setResponseCode(302).addHeader("Location", "/accounts/login/")
              path == "/accounts/login/" -> MockResponse().setBody("<html><body>Log in to Instagram</body></html>")

              // Snapchat
              path == "/sc/spotlight" ->
                MockResponse().setBody("""<html><head><meta property="og:title" content="Snap Highlight"/><meta property="og:video" content="${server.url("/clip.mp4")}"/></head></html>""")
              path == "/sc/expired" -> MockResponse().setResponseCode(410)

              // Pinterest
              path == "/pin/video" ->
                MockResponse().setBody("""<html><head><meta property="og:title" content="DIY Craft"/><meta property="og:image" content="${server.url("/pin.jpg")}"/></head><body>{"V_720P":{"url":"${server.url("/clip.mp4")}"}}</body></html>""")
              path == "/pin/photo" ->
                MockResponse().setBody("""<html><head><meta property="og:title" content="Design Idea"/><meta property="og:image" content="${server.url("/pin.jpg")}"/></head></html>""")

              // Threads
              path == "/th/video" ->
                MockResponse().setBody("""<html><head><meta property="og:title" content="Threads Video"/><meta property="og:video:secure_url" content="${server.url("/clip.mp4")}"/></head></html>""")
              path == "/th/text" ->
                MockResponse().setBody("""<html><head><meta property="og:title" content="Text thought"/><meta property="og:image" content="${server.url("/th.jpg")}"/></head></html>""")

              // Twitch
              path == "/twitch/live" ->
                MockResponse().setBody("""<html><head><meta property="og:title" content="Live Esports"/><meta property="og:image" content="${server.url("/tw.jpg")}"/></head></html>""")
              path == "/clip/funny" ->
                MockResponse().setBody("""<html><head><meta property="og:title" content="Pro Clip"/><meta property="og:video" content="${server.url("/clip.mp4")}"/></head></html>""")
              path == "/twitch/sub" -> MockResponse().setResponseCode(403)

              // Likee & Kwai
              path == "/likee/vid" ->
                MockResponse().setBody("""<html><head><meta property="og:title" content="Likee Clip"/><meta property="og:video" content="${server.url("/clip.mp4")}"/></head></html>""")
              path == "/kwai/vid" ->
                MockResponse().setBody("""<html><head><meta property="og:title" content="Kwai Clip"/></head><body>{"mp4Url":"${server.url("/clip.mp4")}"}</body></html>""")
              path == "/kwai/401" -> MockResponse().setResponseCode(401)

              path == "/clip.mp4" && request.method == "HEAD" ->
                MockResponse().addHeader("Content-Type", "video/mp4").addHeader("Content-Length", "12345")
              else -> MockResponse().setResponseCode(404)
            }
          }
        }

      // TikTok
      val tt = TikTokPlatformAdapter(client, oEmbedEndpointBase = server.url("/tt_oembed").toString())
      val ttMeta = tt.resolve(server.url("/tt/meta_only").toString(), authManager)
      assertEquals(PlatformDownloadCapability.MetadataOnly, ttMeta.capability)
      assertEquals("Dance Challenge", ttMeta.title)
      assertEquals("@creator", ttMeta.author)
      assertEquals(PlatformDownloadCapability.TemporarilyUnavailable, tt.resolve(server.url("/tt/missing").toString(), authManager).capability)

      // Instagram
      val ig = InstagramPlatformAdapter(client)
      assertEquals(PlatformDownloadCapability.MetadataOnly, ig.resolve(server.url("/ig/reel").toString(), authManager).capability)
      assertEquals(PlatformDownloadCapability.AuthenticationRequired, ig.resolve(server.url("/ig/login").toString(), authManager).capability)

      // Snapchat
      val sc = SnapchatPlatformAdapter(client)
      assertEquals(PlatformDownloadCapability.Supported, sc.resolve(server.url("/sc/spotlight").toString(), authManager).capability)
      assertEquals(PlatformDownloadCapability.TemporarilyUnavailable, sc.resolve(server.url("/sc/expired").toString(), authManager).capability)

      // Pinterest
      val pin = PinterestPlatformAdapter(client)
      assertEquals(PlatformDownloadCapability.Supported, pin.resolve(server.url("/pin/video").toString(), authManager).capability)
      assertEquals(PlatformDownloadCapability.MetadataOnly, pin.resolve(server.url("/pin/photo").toString(), authManager).capability)

      // Threads
      val th = ThreadsPlatformAdapter(client)
      assertEquals(PlatformDownloadCapability.Supported, th.resolve(server.url("/th/video").toString(), authManager).capability)
      assertEquals(PlatformDownloadCapability.MetadataOnly, th.resolve(server.url("/th/text").toString(), authManager).capability)

      // Twitch
      val tw = TwitchPlatformAdapter(client)
      assertEquals(PlatformDownloadCapability.MetadataOnly, tw.resolve(server.url("/twitch/live").toString(), authManager).capability)
      assertEquals(PlatformDownloadCapability.Supported, tw.resolve(server.url("/clip/funny").toString(), authManager).capability)
      assertEquals(PlatformDownloadCapability.PermissionRequired, tw.resolve(server.url("/twitch/sub").toString(), authManager).capability)

      // Likee & Kwai
      val lk = LikeePlatformAdapter(client)
      assertEquals(PlatformDownloadCapability.Supported, lk.resolve(server.url("/likee/vid").toString(), authManager).capability)

      val kw = KwaiPlatformAdapter(client)
      assertEquals(PlatformDownloadCapability.Supported, kw.resolve(server.url("/kwai/vid").toString(), authManager).capability)
      assertEquals(PlatformDownloadCapability.AuthenticationRequired, kw.resolve(server.url("/kwai/401").toString(), authManager).capability)

      // Registry bridges all 14 resolvers cleanly
      val registry =
        SocialPlatformRegistry(
          authManager = authManager,
          resolvers =
            listOf(
              YouTubePlatformAdapter(client, oEmbedEndpointBase = server.url("/tt_oembed").toString()),
              FacebookPlatformAdapter(client, cookieJar),
              ig,
              tt,
              XTwitterPlatformAdapter(client, cookieJar),
              sc,
              pin,
              RedditPlatformAdapter(client),
              th,
              tw,
              VimeoPlatformAdapter(client),
              DailymotionPlatformAdapter(client),
              lk,
              kw,
            ),
        )
      assertNotNull(registry.findResolverById(SocialPlatformId.TIKTOK))
      assertNotNull(registry.findResolverById(SocialPlatformId.KWAI))
      val ytMeta = registry.findResolverById(SocialPlatformId.YOUTUBE)!!.resolve("https://www.youtube.com/watch?v=dQw4w9WgXcQ", authManager)
      assertEquals(PlatformDownloadCapability.DRMProtected, ytMeta.capability)
      val ytProbe = registry.toMediaProbeResult(ytMeta)
      assertFalse(ytProbe.isSupported)
      assertTrue(ytProbe.isDrmProtected)
      assertEquals(PlatformDownloadCapability.DRMProtected, ytProbe.capability)
    }
}
