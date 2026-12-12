package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.browser.WebMediaSniffer
import com.example.data.DownloadRecord
import com.example.data.DownloadStatus
import com.example.data.DownloadType
import com.example.data.MediaPlatform
import com.example.data.MediaType
import com.example.data.ProbeFailureKind
import com.example.downloader.DownloadEngine
import com.example.downloader.DownloadExecutionResult
import com.example.network.DirectMediaSourceAdapter
import com.example.network.FacebookSourceAdapter
import com.example.network.HlsDashManifestAdapter
import com.example.network.MediaProbeService
import com.example.network.UrlNormalizer
import com.example.network.WebViewCookieJar
import com.example.network.XTwitterSourceAdapter
import com.example.network.YouTubeOfficialAdapter
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExternalUrlResolverTest {

  private lateinit var context: Context
  private lateinit var server: MockWebServer
  private lateinit var cookieJar: WebViewCookieJar
  private lateinit var client: OkHttpClient

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    server = MockWebServer()
    server.start()
    cookieJar = WebViewCookieJar()
    client = OkHttpClient.Builder().cookieJar(cookieJar).followRedirects(true).build()
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  @Test
  fun `UrlNormalizer extracts URLs from share text unwraps shims strips trackers and redacts tokens`() {
    val fbShare = UrlNormalizer.extractAndNormalize("شاهد الفيديو الرائع https://fb.watch/abc123/?fbclid=IwAR999.")
    assertTrue(fbShare.isValid)
    assertEquals("https://fb.watch/abc123/", fbShare.normalizedUrl)
    assertEquals(MediaPlatform.FACEBOOK, fbShare.platform)
    assertTrue(fbShare.isShortLink)

    val xBare = UrlNormalizer.extractAndNormalize("x.com/nasa/status/18999?s=20&t=trackme")
    assertTrue(xBare.isValid)
    assertEquals("https://x.com/nasa/status/18999", xBare.normalizedUrl)
    assertEquals(MediaPlatform.X_TWITTER, xBare.platform)

    val fbShim =
      UrlNormalizer.extractAndNormalize("https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2Fclip.mp4&h=AT0secret")
    assertTrue(fbShim.isValid)
    assertEquals("https://example.com/clip.mp4", fbShim.normalizedUrl)
    assertEquals(MediaPlatform.DIRECT, fbShim.platform)

    val yt = UrlNormalizer.extractAndNormalize("https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=track123")
    assertTrue(yt.isValid)
    assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", yt.normalizedUrl)
    assertEquals(MediaPlatform.YOUTUBE, yt.platform)

    val invalid = UrlNormalizer.extractAndNormalize("just plain text without a domain")
    assertFalse(invalid.isValid)

    val redacted = UrlNormalizer.redactUrlForLog("https://cdn.example.com/video.mp4?token=superSecret123&oe=abc")
    assertFalse(redacted.contains("superSecret123"))
    assertTrue(redacted.contains("token=***"))
  }

  @Test
  fun `Facebook adapter resolves public OG and HD SD streams handles login wall and downloads video`() = runTest {
    val hdVideo = ByteArray(128 * 1024) { (it % 197).toByte() }
    val sdVideo = ByteArray(64 * 1024) { (it % 101).toByte() }

    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          return when {
            request.path == "/watch/?v=1001" ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html; charset=utf-8")
                .addHeader("Set-Cookie", "datr=public_session_1; Path=/")
                .setBody(
                  """
                  <html><head>
                    <meta property="og:title" content="Amazing Public Nature Clip" />
                    <meta property="og:image" content="${server.url("/thumb.jpg")}" />
                  </head><body>
                    <script>
                      {"browser_native_hd_url":"${server.url("/fb_hd.mp4")}","browser_native_sd_url":"${server.url("/fb_sd.mp4")}"}
                    </script>
                  </body></html>
                  """.trimIndent()
                )
            request.path == "/fb_hd.mp4" && request.method == "HEAD" ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "video/mp4")
                .addHeader("Content-Length", hdVideo.size.toString())
                .addHeader("Accept-Ranges", "bytes")
            request.path == "/fb_hd.mp4" ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "video/mp4")
                .addHeader("Content-Length", hdVideo.size.toString())
                .setBody(Buffer().write(hdVideo))
            request.path == "/fb_sd.mp4" && request.method == "HEAD" ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "video/mp4")
                .addHeader("Content-Length", sdVideo.size.toString())
            request.path == "/private_post" ->
              MockResponse().setResponseCode(302).addHeader("Location", "/login/?next=%2Fprivate_post")
            request.path?.startsWith("/login/") == true ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html")
                .setBody("""<html><body><form id="login_form">You must log in to continue</form></body></html>""")
            else -> MockResponse().setResponseCode(404)
          }
        }
      }

    val fbAdapter = FacebookSourceAdapter(client = client, cookieJar = cookieJar)
    val publicProbe = fbAdapter.probe(server.url("/watch/?v=1001").toString())
    assertTrue(publicProbe.isSupported)
    assertEquals("Amazing Public Nature Clip", publicProbe.title)
    assertEquals(server.url("/thumb.jpg").toString(), publicProbe.thumbnailUrl)
    assertEquals(2, publicProbe.formats.size)
    assertEquals("720p HD", publicProbe.formats[0].resolutionLabel)
    assertEquals(hdVideo.size.toLong(), publicProbe.formats[0].estimatedBytes)
    assertTrue(cookieJar.hasCookiesForUrl(server.url("/watch/?v=1001").toString()))

    // Download resolved HD format via real DownloadEngine
    val engine = DownloadEngine(context, client)
    val outFile = File(context.cacheDir, "fb_dl_${System.currentTimeMillis()}.part")
    val chosen = publicProbe.formats[0]
    val dlRes =
      engine.executeDownload(
        record =
          DownloadRecord(
            id = 101L,
            sourceUrl = publicProbe.sourceUrl,
            streamUrl = chosen.streamUrl,
            fileName = "fb_hd.mp4",
            title = publicProbe.title,
            resolutionLabel = chosen.resolutionLabel,
            formatContainer = chosen.formatContainer,
            mimeType = chosen.mimeType,
            mediaType = MediaType.VIDEO,
            downloadType = chosen.downloadType,
            status = DownloadStatus.DOWNLOADING,
            totalBytes = chosen.estimatedBytes,
          ),
        tempFile = outFile,
        shouldPause = { false },
        shouldCancel = { false },
        onProgress = {},
      )
    assertTrue(dlRes is DownloadExecutionResult.Completed)
    assertArrayEquals(hdVideo, outFile.readBytes())
    outFile.delete()

    // Login-walled Facebook link reports LOGIN_REQUIRED + Browser fallback
    val privateProbe = fbAdapter.probe(server.url("/private_post").toString())
    assertFalse(privateProbe.isSupported)
    assertEquals(ProbeFailureKind.LOGIN_REQUIRED, privateProbe.failureKind)
    assertTrue(privateProbe.requiresBrowserFallback)
  }

  @Test
  fun `X adapter parses public syndication variants detects login wall and YouTube adapter fetches oEmbed policy`() =
    runTest {
      val xVideo = ByteArray(48 * 1024) { (it % 173).toByte() }
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            return when {
              request.path == "/user/status/998877" ->
                MockResponse()
                  .setResponseCode(200)
                  .addHeader("Content-Type", "text/html")
                  .setBody("<html><body>Please enable JavaScript to view X.</body></html>")
              request.path?.startsWith("/tweet-result?id=998877") == true ->
                MockResponse()
                  .setResponseCode(200)
                  .addHeader("Content-Type", "application/json")
                  .setBody(
                    """
                    {
                      "text": "Orbital rocket launch highlight",
                      "user": { "name": "Space Feed" },
                      "video": {
                        "poster": "${server.url("/x_poster.jpg")}",
                        "variants": [
                          { "type": "video/mp4", "src": "${server.url("/vid/1280x720/launch.mp4")}", "bitrate": 2176000 },
                          { "type": "video/mp4", "src": "${server.url("/vid/640x360/launch.mp4")}", "bitrate": 632000 }
                        ]
                      }
                    }
                    """.trimIndent()
                  )
              request.path == "/vid/1280x720/launch.mp4" && request.method == "HEAD" ->
                MockResponse()
                  .setResponseCode(200)
                  .addHeader("Content-Type", "video/mp4")
                  .addHeader("Content-Length", xVideo.size.toString())
              request.path == "/vid/640x360/launch.mp4" && request.method == "HEAD" ->
                MockResponse()
                  .setResponseCode(200)
                  .addHeader("Content-Type", "video/mp4")
                  .addHeader("Content-Length", "16384")
              request.path == "/protected/status/555" ->
                MockResponse().setResponseCode(403)
              request.path?.startsWith("/tweet-result?id=555") == true ->
                MockResponse().setResponseCode(403)
              request.path?.startsWith("/oembed") == true ->
                MockResponse()
                  .setResponseCode(200)
                  .addHeader("Content-Type", "application/json")
                  .setBody(
                    """
                    {
                      "title": "Official Documentary Trailer",
                      "author_name": "Blender Studio",
                      "thumbnail_url": "${server.url("/yt_thumb.jpg")}"
                    }
                    """.trimIndent()
                  )
              else -> MockResponse().setResponseCode(404)
            }
          }
        }

      val xAdapter =
        XTwitterSourceAdapter(
          client = client,
          cookieJar = cookieJar,
          syndicationEndpointBase = server.url("/tweet-result").toString(),
        )
      val xProbe = xAdapter.probe(server.url("/user/status/998877").toString())
      assertTrue(xProbe.isSupported)
      assertTrue(xProbe.title.contains("Space Feed"))
      assertEquals(server.url("/x_poster.jpg").toString(), xProbe.thumbnailUrl)
      assertEquals(2, xProbe.formats.size)
      assertEquals("720p HD", xProbe.formats[0].resolutionLabel)
      assertEquals(xVideo.size.toLong(), xProbe.formats[0].estimatedBytes)

      val xRestricted = xAdapter.probe(server.url("/protected/status/555").toString())
      assertFalse(xRestricted.isSupported)
      assertEquals(ProbeFailureKind.LOGIN_REQUIRED, xRestricted.failureKind)
      assertTrue(xRestricted.requiresBrowserFallback)

      val ytAdapter =
        YouTubeOfficialAdapter(
          client = client,
          oEmbedEndpointBase = server.url("/oembed").toString(),
        )
      val ytProbe = ytAdapter.probe("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
      assertFalse(ytProbe.isSupported)
      assertTrue(ytProbe.isDrmProtected)
      assertEquals(ProbeFailureKind.DRM_OR_POLICY, ytProbe.failureKind)
      assertEquals("Official Documentary Trailer — Blender Studio", ytProbe.title)
      assertEquals(server.url("/yt_thumb.jpg").toString(), ytProbe.thumbnailUrl)
      assertTrue(ytProbe.requiresBrowserFallback)
    }

  @Test
  fun `redirects open-web OG video unauthorized and unavailable URLs and browser sniffer work cleanly`() =
    runTest {
      val payload = ByteArray(32 * 1024) { (it % 113).toByte() }
      server.dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse {
            return when {
              request.path == "/short" ->
                MockResponse().setResponseCode(302).addHeader("Location", "/final_clip.mp4")
              request.path == "/final_clip.mp4" && request.method == "HEAD" ->
                MockResponse()
                  .setResponseCode(200)
                  .addHeader("Content-Type", "video/mp4")
                  .addHeader("Content-Length", payload.size.toString())
                  .addHeader("Accept-Ranges", "bytes")
              request.path == "/open_page" && request.method == "HEAD" ->
                MockResponse()
                  .setResponseCode(200)
                  .addHeader("Content-Type", "text/html")
              request.path == "/open_page" ->
                MockResponse()
                  .setResponseCode(200)
                  .addHeader("Content-Type", "text/html")
                  .setBody(
                    """
                    <html><head>
                      <meta property="og:title" content="Open Web Lecture" />
                      <meta property="og:image" content="${server.url("/poster.jpg")}" />
                      <meta property="og:video:secure_url" content="${server.url("/final_clip.mp4")}" />
                    </head><body></body></html>
                    """.trimIndent()
                  )
              request.path == "/missing.mp4" -> MockResponse().setResponseCode(404)
              request.path == "/auth_only.mp4" -> MockResponse().setResponseCode(401)
              else -> MockResponse().setResponseCode(404)
            }
          }
        }

      val probeService =
        MediaProbeService(
          adapters = listOf(HlsDashManifestAdapter(client), DirectMediaSourceAdapter(client)),
        )

      val shortResult = probeService.probeUrl(server.url("/short").toString())
      assertTrue(shortResult.isSupported)
      assertEquals(server.url("/final_clip.mp4").toString(), shortResult.resolvedUrl)
      assertEquals(payload.size.toLong(), shortResult.formats.first().estimatedBytes)

      val ogPageResult = probeService.probeUrl(server.url("/open_page").toString())
      assertTrue(ogPageResult.isSupported)
      assertEquals("Open Web Lecture", ogPageResult.title)
      assertEquals(server.url("/poster.jpg").toString(), ogPageResult.thumbnailUrl)
      assertEquals(payload.size.toLong(), ogPageResult.formats.first().estimatedBytes)

      val missing = probeService.probeUrl(server.url("/missing.mp4").toString())
      assertFalse(missing.isSupported)
      assertEquals(ProbeFailureKind.UNAVAILABLE, missing.failureKind)

      val authOnly = probeService.probeUrl(server.url("/auth_only.mp4").toString())
      assertFalse(authOnly.isSupported)
      assertEquals(ProbeFailureKind.LOGIN_REQUIRED, authOnly.failureKind)
      assertTrue(authOnly.requiresBrowserFallback)

      // Integrated Browser Sniffer still detects direct media URLs cleanly
      assertTrue(WebMediaSniffer.isDirectMediaUrl("https://cdn.example.com/stream/video.mp4?token=123"))
      assertTrue(WebMediaSniffer.isDirectMediaUrl("https://cdn.example.com/live/master.m3u8"))
      assertFalse(WebMediaSniffer.isDirectMediaUrl("https://example.com/post/12345"))
      assertNotNull(WebMediaSniffer.DOM_INSPECT_JS)
    }
}
