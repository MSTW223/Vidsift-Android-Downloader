package com.example

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import com.example.data.DownloadType
import com.example.data.EnqueueOutcome
import com.example.data.MediaFormatOption
import com.example.data.MediaPlatform
import com.example.data.MediaProbeResult
import com.example.data.ProbeFailureKind
import com.example.data.DownloadRepository
import com.example.database.StreamVaultDatabase
import com.example.downloader.SystemDownloadManagerHelper
import com.example.network.MediaProbeService
import com.example.network.UrlNormalizer
import com.example.network.WebViewCookieJar
import com.example.network.XTwitterSourceAdapter
import com.example.platforms.EncryptedTokenVault
import com.example.platforms.PlatformAuthenticationManager
import com.example.platforms.PlatformDescriptor
import com.example.platforms.PlatformDetector
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.PlatformMetadata
import com.example.platforms.PlatformResolver
import com.example.platforms.SocialPlatformId
import com.example.platforms.SocialPlatformRegistry
import com.example.platforms.adapters.TikTokPlatformAdapter
import com.example.platforms.adapters.XTwitterPlatformAdapter
import com.example.settings.SettingsRepository
import com.example.storage.MediaStorageManager
import com.example.ui.MainViewModel
import com.example.ui.ProbeUiState
import com.example.utils.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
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
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TikTokAndXCrashFixTest {

  private lateinit var context: Context
  private lateinit var server: MockWebServer
  private lateinit var cookieJar: WebViewCookieJar
  private lateinit var client: OkHttpClient
  private lateinit var vault: EncryptedTokenVault
  private lateinit var authManager: PlatformAuthenticationManager
  private lateinit var database: StreamVaultDatabase
  private lateinit var downloadRepository: DownloadRepository

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    server = MockWebServer()
    server.start()
    cookieJar = WebViewCookieJar()
    client =
      OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .followRedirects(true)
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build()
    vault = EncryptedTokenVault(context)
    SocialPlatformId.entries.forEach { vault.deleteAllForPlatform(it) }
    authManager = PlatformAuthenticationManager(context, vault, client, cookieJar)
    database = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java).allowMainThreadQueries().build()
    downloadRepository =
      DownloadRepository(
        context = context,
        downloadDao = database.downloadDao(),
        storageManager = MediaStorageManager(context),
        settingsRepository = SettingsRepository(context),
        systemDownloadManagerHelper = SystemDownloadManagerHelper(context),
      )
  }

  @After
  fun tearDown() {
    database.close()
    server.shutdown()
  }

  @Test
  fun `1 valid TikTok share text dispatches network off main thread and never throws NetworkOnMainThreadException`() {
    val simulatedMainExecutor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "simulated-main-thread") }
    val mainDispatcher = simulatedMainExecutor.asCoroutineDispatcher()
    val networkThreadName = AtomicReference<String>("")

    val threadCheckingClient =
      client.newBuilder()
        .addInterceptor(
          Interceptor { chain ->
            networkThreadName.set(Thread.currentThread().name)
            chain.proceed(chain.request())
          },
        )
        .build()

    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val path = request.path.orEmpty()
          return when {
            path.startsWith("/oembed") ->
              MockResponse()
                .setResponseCode(200)
                .setBody("""{"title":"Street Dance Clip","author_name":"@dancer","thumbnail_url":"https://img.example/tt.jpg"}""")
            else ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html")
                .setBody("<html><head><title>TikTok</title></head><body>No raw video tag</body></html>")
          }
        }
      }

    try {
      // Verify share-text extraction + TikTok host detection
      val realTikTokShare = "Check this TikTok video! https://www.tiktok.com/@dancer/video/732100001?is_from_webapp=1&sender_device=pc"
      val detection = PlatformDetector.normalizeAndDetect(realTikTokShare)
      assertEquals(SocialPlatformId.TIKTOK, detection.platformId)
      assertEquals("https://www.tiktok.com/@dancer/video/732100001", detection.normalizedUrl)

      val mockTikTokUrl = server.url("/@dancer/video/732100001").toString()
      val baseAdapter =
        TikTokPlatformAdapter(
          client = threadCheckingClient,
          oEmbedEndpointBase = server.url("/oembed").toString(),
        )
      // Wrap resolver to match MockWebServer localhost while executing TikTokPlatformAdapter.resolve directly
      val localHostTikTokResolver =
        object : PlatformResolver {
          override val descriptor: PlatformDescriptor = baseAdapter.descriptor
          override fun canHandle(url: String): Boolean = url.contains("localhost") || baseAdapter.canHandle(url)
          override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata =
            baseAdapter.resolve(url, authManager)
        }
      val registry = SocialPlatformRegistry(authManager, resolvers = listOf(localHostTikTokResolver))
      val probeService = MediaProbeService(socialRegistry = registry)

      val meta = runBlocking(mainDispatcher) {
        val resolverResult = baseAdapter.resolve(mockTikTokUrl, authManager)
        assertEquals(PlatformDownloadCapability.MetadataOnly, resolverResult.capability)
        assertEquals("Street Dance Clip", resolverResult.title)
        resolverResult
      }

      assertTrue("Network call must execute on IO dispatcher, not simulated main thread", networkThreadName.get() != "simulated-main-thread")
      assertFalse(meta.isDownloadable)
      assertTrue(meta.requiresBrowserFallback)

      // Also verify via MediaProbeService called directly on simulated main dispatcher
      val probed = runBlocking(mainDispatcher) {
        probeService.probeUrl(mockTikTokUrl)
      }
      assertFalse(probed.isSupported)
      assertEquals(PlatformDownloadCapability.MetadataOnly, probed.capability)
    } finally {
      simulatedMainExecutor.shutdownNow()
    }
  }

  @Test
  fun `2 short TikTok link follows redirect and retries oEmbed on canonical URL safely`() = runTest {
    val canonicalUrl = server.url("/@creator/video/987654321").toString()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val path = request.path.orEmpty()
          return when {
            path.startsWith("/vm_short") ->
              MockResponse()
                .setResponseCode(302)
                .addHeader("Location", canonicalUrl)
            path.startsWith("/oembed") && path.contains("987654321") ->
              MockResponse()
                .setResponseCode(200)
                .setBody("""{"title":"Shortlink Resolved Clip","author_name":"@creator","thumbnail_url":"https://img.example/short.jpg"}""")
            path.startsWith("/oembed") ->
              MockResponse().setResponseCode(404)
            path.contains("/@creator/video/987654321") ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html")
                .setBody("<html><body>Public TikTok page</body></html>")
            else -> MockResponse().setResponseCode(404)
          }
        }
      }

    val adapter =
      TikTokPlatformAdapter(
        client = client,
        oEmbedEndpointBase = server.url("/oembed").toString(),
      )
    val shortUrl = server.url("/vm_short").toString()
    val meta = adapter.resolve(shortUrl, authManager)

    assertEquals(canonicalUrl, meta.resolvedUrl)
    assertEquals("Shortlink Resolved Clip", meta.title)
    assertEquals("@creator", meta.author)
    assertEquals(PlatformDownloadCapability.MetadataOnly, meta.capability)
  }

  @Test
  fun `3 valid X link resolves syndication MP4 variants and rejects fake HTML variant`() = runTest {
    val validMp4 = server.url("/media/x_720.mp4").toString()
    val fakeHtmlMp4 = server.url("/media/fake_mp4_page.mp4").toString()

    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val path = request.path.orEmpty()
          return when {
            path.startsWith("/nasa/status/1800001") ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html")
                .setBody("<html><head><title>X</title></head><body><div id='root'></div></body></html>")
            path.startsWith("/tweet-result") ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody(
                  """
                  {
                    "text": "Rocket ignition sequence",
                    "user": {"name": "Space Feed"},
                    "video": {
                      "poster": "https://pbs.twimg.com/poster.jpg",
                      "variants": [
                        {"type": "video/mp4", "src": "$validMp4", "bitrate": 2176000},
                        {"type": "video/mp4", "src": "$fakeHtmlMp4", "bitrate": 832000}
                      ]
                    }
                  }
                  """.trimIndent(),
                )
            path == "/media/x_720.mp4" ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "video/mp4")
                .addHeader("Content-Length", "1048576")
                .addHeader("Accept-Ranges", "bytes")
            path == "/media/fake_mp4_page.mp4" ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html; charset=utf-8")
            else -> MockResponse().setResponseCode(404)
          }
        }
      }

    val xAdapter =
      XTwitterPlatformAdapter(
        client = client,
        cookieJar = cookieJar,
        syndicationEndpointBase = server.url("/tweet-result").toString(),
      )
    val postUrl = server.url("/nasa/status/1800001").toString()
    val meta = xAdapter.resolve(postUrl, authManager)

    assertEquals(PlatformDownloadCapability.Supported, meta.capability)
    assertTrue(meta.isDownloadable)
    assertEquals(1, meta.formats.size)
    assertEquals(validMp4, meta.formats.first().streamUrl)
    assertEquals("Space Feed: Rocket ignition sequence", meta.title)
  }

  @Test
  fun `4 legacy twitter and mobile twitter links normalize and resolve without crashing`() = runTest {
    val normLegacy = UrlNormalizer.extractAndNormalize("See this post: https://mobile.twitter.com/nasa/status/555123?s=20&t=abc")
    assertTrue(normLegacy.isValid)
    assertEquals(MediaPlatform.X_TWITTER, normLegacy.platform)
    assertEquals("https://mobile.twitter.com/nasa/status/555123", normLegacy.normalizedUrl)

    val normClassic = PlatformDetector.normalizeAndDetect("https://twitter.com/nasa/status/555123?ref_src=twsrc")
    assertEquals(SocialPlatformId.X_TWITTER, normClassic.platformId)
    assertEquals("https://twitter.com/nasa/status/555123", normClassic.normalizedUrl)
    assertTrue(XTwitterSourceAdapter().canHandle(normClassic.normalizedUrl!!))
    assertTrue(XTwitterSourceAdapter().canHandle(normLegacy.normalizedUrl!!))
  }

  @Test
  fun `5 invalid or malformed URLs return safe error states with zero exceptions`() = runTest {
    val badInputs = listOf(
      "",
      "   ",
      "not a valid url",
      "https://bad",
      "https://www.tiktok.com:99999/video/1",
      "https://[::1/bad",
      "javascript:alert(1)",
      "ftp://tiktok.com/video/123",
    )

    val probeService = MediaProbeService(socialRegistry = SocialPlatformRegistry(authManager))
    for (bad in badInputs) {
      assertFalse("Expected invalid URL check for '$bad'", FormatUtils.isValidHttpUrl(bad))
      val res = probeService.probeUrl(bad)
      assertFalse("Expected unsupported probe for '$bad'", res.isSupported)
      assertEquals("Expected INVALID_URL for '$bad'", ProbeFailureKind.INVALID_URL, res.failureKind)
    }
  }

  @Test
  fun `6 URL with no downloadable video returns error and DownloadRepository refuses to enqueue`() = runTest {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val path = request.path.orEmpty()
          return when {
            path.startsWith("/tweet-result") ->
              MockResponse()
                .setResponseCode(200)
                .setBody("""{"text":"Text only status update","user":{"name":"Writer"}}""")
            else ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html")
                .setBody("<html><head><title>Text only post</title></head><body>Hello world</body></html>")
          }
        }
      }

    val xAdapter =
      XTwitterSourceAdapter(
        client = client,
        cookieJar = cookieJar,
        syndicationEndpointBase = server.url("/tweet-result").toString(),
      )
    val probeService = MediaProbeService(adapters = listOf(xAdapter))
    val postUrl = server.url("/writer/status/9911").toString()
    val probe = probeService.probeUrl(postUrl)

    assertFalse(probe.isSupported)
    assertEquals(ProbeFailureKind.NO_MEDIA_FOUND, probe.failureKind)
    assertTrue(probe.formats.isEmpty())

    // Attempt to force-enqueue an invalid/HTML or unsupported probe into DownloadRepository
    val fakeFormat =
      MediaFormatOption(
        id = "bad_html",
        resolutionLabel = "Original",
        heightPx = 720,
        widthPx = 1280,
        formatContainer = "HTML",
        videoCodec = null,
        audioAvailable = false,
        isAudioOnly = false,
        downloadType = DownloadType.DIRECT,
        estimatedBytes = -1L,
        streamUrl = postUrl,
        mimeType = "text/html",
      )

    val outcome1 = downloadRepository.enqueueDownload(probe, fakeFormat)
    assertTrue(outcome1 is EnqueueOutcome.Error)

    val fakeSupportedHtmlProbe =
      MediaProbeResult(
        sourceUrl = postUrl,
        title = "Spoofed HTML",
        adapterName = "Test",
        isSupported = true,
        formats = listOf(fakeFormat),
        socialPlatformId = SocialPlatformId.TIKTOK,
        capability = PlatformDownloadCapability.Supported,
      )
    val outcome2 = downloadRepository.enqueueDownload(fakeSupportedHtmlProbe, fakeFormat)
    assertTrue(outcome2 is EnqueueOutcome.Error)

    val rows = database.downloadDao().observeAll().first()
    assertTrue("No DownloadEntity rows should exist for rejected downloads", rows.isEmpty())
  }

  @Test
  fun `7 connection failure and socket timeout return TemporarilyUnavailable without crashing`() = runTest {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          return MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
        }
      }

    val tikTokAdapter =
      TikTokPlatformAdapter(
        client = client,
        oEmbedEndpointBase = server.url("/oembed").toString(),
      )
    val ttMeta = tikTokAdapter.resolve(server.url("/@user/video/1122").toString(), authManager)
    assertFalse(ttMeta.isDownloadable)
    assertEquals(PlatformDownloadCapability.TemporarilyUnavailable, ttMeta.capability)

    val xAdapter =
      XTwitterPlatformAdapter(
        client = client,
        cookieJar = cookieJar,
        syndicationEndpointBase = server.url("/tweet-result").toString(),
      )
    val xMeta = xAdapter.resolve(server.url("/user/status/1122").toString(), authManager)
    assertFalse(xMeta.isDownloadable)
    assertEquals(PlatformDownloadCapability.TemporarilyUnavailable, xMeta.capability)
  }

  @Test
  fun `8 unexpected HTTP 500 and 429 responses are handled gracefully without throwing`() = runTest {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val path = request.path.orEmpty()
          return if (path.contains("rate_limit")) {
            MockResponse().setResponseCode(429).setBody("Too Many Requests")
          } else {
            MockResponse().setResponseCode(500).setBody("Internal Server Error")
          }
        }
      }

    val tikTokAdapter = TikTokPlatformAdapter(client = client, oEmbedEndpointBase = server.url("/oembed").toString())
    val tt429 = tikTokAdapter.resolve(server.url("/@user/rate_limit").toString(), authManager)
    assertFalse(tt429.isDownloadable)
    assertEquals(PlatformDownloadCapability.TemporarilyUnavailable, tt429.capability)

    val xAdapter = XTwitterPlatformAdapter(client = client, cookieJar = cookieJar, syndicationEndpointBase = server.url("/tweet-result").toString())
    val x500 = xAdapter.resolve(server.url("/user/status/500").toString(), authManager)
    assertFalse(x500.isDownloadable)
    assertEquals(PlatformDownloadCapability.TemporarilyUnavailable, x500.capability)
  }

  @Test
  fun `9 incomplete metadata and corrupt JSON do not trigger NullPointerException or JSON crashes`() = runTest {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val path = request.path.orEmpty()
          return when {
            path.startsWith("/oembed") ->
              MockResponse().setResponseCode(200).setBody("{corrupt_json_without_title")
            path.startsWith("/tweet-result") ->
              MockResponse().setResponseCode(200).setBody("""{"video":{"variants":[{"type":"video/mp4","src":"not a url"}]}}""")
            else ->
              MockResponse().setResponseCode(200).setBody("<html></html>")
          }
        }
      }

    val tikTokAdapter = TikTokPlatformAdapter(client = client, oEmbedEndpointBase = server.url("/oembed").toString())
    val ttMeta = tikTokAdapter.resolve(server.url("/@user/video/999").toString(), authManager)
    assertFalse(ttMeta.isDownloadable)
    assertEquals("TikTok Video", ttMeta.title)

    val xAdapter = XTwitterPlatformAdapter(client = client, cookieJar = cookieJar, syndicationEndpointBase = server.url("/tweet-result").toString())
    val xMeta = xAdapter.resolve(server.url("/user/status/999").toString(), authManager)
    assertFalse(xMeta.isDownloadable)
    assertTrue(xMeta.formats.isEmpty())
  }

  @Test
  fun `10 failing resolver throwing RuntimeException is caught by MediaProbeService and MainViewModel`() = runTest {
    val crashingResolver =
      object : PlatformResolver {
        override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.TIKTOK)
        override fun canHandle(url: String): Boolean = url.contains("tiktok.com", ignoreCase = true)
        override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata {
          throw IllegalStateException("Simulated unexpected resolver crash")
        }
      }

    val registry = SocialPlatformRegistry(authManager, resolvers = listOf(crashingResolver))
    val meta = registry.resolveSocialUrl("https://www.tiktok.com/@user/video/777")
    assertNotNull(meta)
    assertEquals(PlatformDownloadCapability.TemporarilyUnavailable, meta!!.capability)

    val probeService = MediaProbeService(socialRegistry = registry)
    val probe = probeService.probeUrl("https://www.tiktok.com/@user/video/777")
    assertFalse(probe.isSupported)
    assertEquals(ProbeFailureKind.UNAVAILABLE, probe.failureKind)

    // Verify MainViewModel.probeUrl handles invalid links safely and transitions to ProbeUiState.Error
    val app = context as StreamVaultApplication
    val viewModel = MainViewModel(app)
    viewModel.probeUrl("https://www.tiktok.com:99999/video/bad")
    val deadline = System.currentTimeMillis() + 3_000L
    while (viewModel.probeState.value is ProbeUiState.Loading && System.currentTimeMillis() < deadline) {
      Shadows.shadowOf(Looper.getMainLooper()).idle()
      Thread.sleep(25)
    }
    Shadows.shadowOf(Looper.getMainLooper()).idle()
    assertTrue(viewModel.probeState.value is ProbeUiState.Error)
    assertNull(viewModel.duplicatePrompt.value)
  }

  @Test
  fun `regression direct MP4 link probing and enqueueing continue working`() = runTest {
    val payloadSize = 64 * 1024L
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          return if (request.method == "HEAD") {
            MockResponse()
              .setResponseCode(200)
              .addHeader("Content-Type", "video/mp4")
              .addHeader("Content-Length", payloadSize.toString())
              .addHeader("Accept-Ranges", "bytes")
          } else {
            MockResponse().setResponseCode(200)
          }
        }
      }

    val mp4Url = server.url("/clip/sample_direct.mp4").toString()
    val probeService = MediaProbeService(socialRegistry = SocialPlatformRegistry(authManager))
    val probe = probeService.probeUrl(mp4Url)

    assertTrue(probe.isSupported)
    assertEquals(MediaPlatform.DIRECT, probe.platform)
    assertEquals(1, probe.formats.size)

    val outcome = downloadRepository.enqueueDownload(probe, probe.formats.first(), customFileName = "direct_ok")
    assertTrue(outcome is EnqueueOutcome.Enqueued)
  }
}
