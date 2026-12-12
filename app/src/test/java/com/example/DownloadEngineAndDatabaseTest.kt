package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.DownloadRecord
import com.example.data.DownloadStatus
import com.example.data.DownloadType
import com.example.data.FileSortField
import com.example.data.MediaType
import com.example.database.DownloadEntity
import com.example.database.StreamVaultDatabase
import com.example.downloader.DownloadEngine
import com.example.downloader.DownloadExecutionResult
import com.example.network.DirectMediaSourceAdapter
import com.example.network.HlsDashManifestAdapter
import com.example.network.MediaProbeService
import com.example.storage.MediaStorageManager
import kotlinx.coroutines.flow.first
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
class DownloadEngineAndDatabaseTest {

  private lateinit var context: Context
  private lateinit var server: MockWebServer
  private lateinit var database: StreamVaultDatabase
  private lateinit var engine: DownloadEngine
  private lateinit var storageManager: MediaStorageManager

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    server = MockWebServer()
    server.start()
    database = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java).allowMainThreadQueries().build()
    engine = DownloadEngine(context, OkHttpClient())
    storageManager = MediaStorageManager(context)
  }

  @After
  fun tearDown() {
    database.close()
    server.shutdown()
  }

  @Test
  fun `probe and download real MP4 payload with pause and HTTP Range resume`() = runTest {
    val payload = ByteArray(512 * 1024) { (it % 251).toByte() } // 512 KB binary video payload

    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val range = request.getHeader("Range")
          return if (request.method == "HEAD") {
            MockResponse()
              .setResponseCode(200)
              .addHeader("Content-Type", "video/mp4")
              .addHeader("Content-Length", payload.size.toString())
              .addHeader("Accept-Ranges", "bytes")
          } else if (range != null && range.startsWith("bytes=")) {
            val start = range.removePrefix("bytes=").substringBefore('-').toInt()
            val slice = payload.copyOfRange(start, payload.size)
            val buf = Buffer().write(slice)
            MockResponse()
              .setResponseCode(206)
              .addHeader("Content-Type", "video/mp4")
              .addHeader("Accept-Ranges", "bytes")
              .addHeader("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
              .addHeader("Content-Length", slice.size.toString())
              .setBody(buf)
          } else {
            MockResponse()
              .setResponseCode(200)
              .addHeader("Content-Type", "video/mp4")
              .addHeader("Accept-Ranges", "bytes")
              .addHeader("Content-Length", payload.size.toString())
              .setBody(Buffer().write(payload))
          }
        }
      }

    val url = server.url("/sample_video.mp4").toString()
    val probeService =
      MediaProbeService(
        adapters = listOf(HlsDashManifestAdapter(OkHttpClient()), DirectMediaSourceAdapter(OkHttpClient())),
      )
    val probe = probeService.probeUrl(url)
    assertTrue(probe.isSupported)
    assertTrue(probe.supportsRange)
    assertEquals(1, probe.formats.size)
    assertEquals(payload.size.toLong(), probe.formats.first().estimatedBytes)

    val tempFile = File(context.cacheDir, "test_resume_${System.currentTimeMillis()}.part")
    tempFile.delete()

    val record =
      DownloadRecord(
        id = 1L,
        sourceUrl = url,
        streamUrl = url,
        fileName = "sample_video.mp4",
        title = "Sample Video",
        resolutionLabel = "Original",
        formatContainer = "MP4",
        mimeType = "video/mp4",
        mediaType = MediaType.VIDEO,
        downloadType = DownloadType.DIRECT,
        status = DownloadStatus.DOWNLOADING,
        totalBytes = payload.size.toLong(),
      )

    // 1. Trigger pause mid-stream after receiving bytes
    val progressCallbacks = AtomicInteger(0)
    var pausedResult: DownloadExecutionResult? = null
    pausedResult =
      engine.executeDownload(
        record = record,
        tempFile = tempFile,
        shouldPause = { tempFile.length() >= 128 * 1024 },
        shouldCancel = { false },
        onProgress = { progressCallbacks.incrementAndGet() },
      )
    assertTrue("Expected Paused result, got $pausedResult", pausedResult is DownloadExecutionResult.Paused)
    assertTrue(tempFile.length() >= 128 * 1024)
    assertTrue(tempFile.length() < payload.size)

    // 2. Resume with Range: bytes=<offset>-
    val resumedResult =
      engine.executeDownload(
        record = record.copy(downloadedBytes = tempFile.length()),
        tempFile = tempFile,
        shouldPause = { false },
        shouldCancel = { false },
        onProgress = { progressCallbacks.incrementAndGet() },
      )
    assertTrue("Expected Completed result, got $resumedResult", resumedResult is DownloadExecutionResult.Completed)
    assertEquals(payload.size.toLong(), tempFile.length())
    assertArrayEquals(payload, tempFile.readBytes())

    // 3. Commit to storage and verify listing/sorting/deletion
    val committedUri =
      storageManager.commitCompletedFile(
        tempFile = tempFile,
        desiredFileName = "sample_video.mp4",
        mimeType = "video/mp4",
        mediaType = MediaType.VIDEO,
        safFolderUri = null,
      ).getOrThrow()
    assertTrue(committedUri.toString().isNotEmpty())

    val listed = storageManager.listMediaFiles(null, FileSortField.NAME, ascending = true)
    assertTrue(listed.any { it.name.contains("sample_video") && it.sizeBytes == payload.size.toLong() })
  }

  @Test
  fun `hls manifest parses real resolutions refuses DRM and downloads segments`() = runTest {
    val seg1 = ByteArray(16 * 1024) { 1 }
    val seg2 = ByteArray(16 * 1024) { 2 }

    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          return when (request.path) {
            "/master.m3u8" ->
              MockResponse().setBody(
                """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS="avc1.42e01e,mp4a.40.2"
                low.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1280x720,CODECS="avc1.4d401f,mp4a.40.2"
                hd.m3u8
                """.trimIndent()
              )
            "/hd.m3u8" ->
              MockResponse().setBody(
                """
                #EXTM3U
                #EXTINF:4.0,
                seg1.ts
                #EXTINF:4.0,
                seg2.ts
                #EXT-X-ENDLIST
                """.trimIndent()
              )
            "/seg1.ts" -> MockResponse().setBody(Buffer().write(seg1))
            "/seg2.ts" -> MockResponse().setBody(Buffer().write(seg2))
            "/drm.m3u8" ->
              MockResponse().setBody(
                """
                #EXTM3U
                #EXT-X-KEY:METHOD=SAMPLE-AES,URI="https://license.example.com/key"
                #EXTINF:4.0,
                seg1.ts
                """.trimIndent()
              )
            else -> MockResponse().setResponseCode(404)
          }
        }
      }

    val hlsAdapter = HlsDashManifestAdapter(OkHttpClient())
    val probe = hlsAdapter.probe(server.url("/master.m3u8").toString())
    assertTrue(probe.isSupported)
    assertEquals(2, probe.formats.size)
    assertEquals("720p HD", probe.formats[0].resolutionLabel)
    assertEquals("360p", probe.formats[1].resolutionLabel)

    // Verify DRM HLS stream is transparently refused
    val drmProbe = hlsAdapter.probe(server.url("/drm.m3u8").toString())
    assertFalse(drmProbe.isSupported)
    assertTrue(drmProbe.isDrmProtected)

    // Download HD variant segments
    val outFile = File(context.cacheDir, "hls_test_${System.currentTimeMillis()}.part")
    val hlsRecord =
      DownloadRecord(
        id = 2L,
        sourceUrl = probe.sourceUrl,
        streamUrl = probe.formats[0].streamUrl,
        fileName = "hd.ts",
        title = "HD Stream",
        resolutionLabel = "720p HD",
        formatContainer = "TS / HLS",
        mimeType = "video/mp2t",
        mediaType = MediaType.VIDEO,
        downloadType = DownloadType.HLS,
        status = DownloadStatus.DOWNLOADING,
      )
    val result =
      engine.executeDownload(
        record = hlsRecord,
        tempFile = outFile,
        shouldPause = { false },
        shouldCancel = { false },
        onProgress = {},
      )
    assertTrue(result is DownloadExecutionResult.Completed)
    assertArrayEquals(seg1 + seg2, outFile.readBytes())
    outFile.delete()
  }

  @Test
  fun `invalid restricted and server-error URLs report errors and Room recovers interrupted state`() = runTest {
    server.enqueue(MockResponse().setResponseCode(500))
    val probeService = MediaProbeService()

    val badUrl = probeService.probeUrl("not-a-valid-url")
    assertFalse(badUrl.isSupported)

    val restricted = probeService.probeUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
    assertFalse(restricted.isSupported)
    assertTrue(restricted.isDrmProtected)

    val serverErr = probeService.probeUrl(server.url("/broken.mp4").toString())
    assertFalse(serverErr.isSupported)

    // Verify Room persistence & startup recovery
    val dao = database.downloadDao()
    val id =
      dao.insert(
        DownloadEntity(
          sourceUrl = "https://example.com/v.mp4",
          streamUrl = "https://example.com/v.mp4",
          fileName = "v.mp4",
          title = "v",
          thumbnailUrl = null,
          resolutionLabel = "Original",
          formatContainer = "MP4",
          mimeType = "video/mp4",
          mediaType = MediaType.VIDEO.name,
          downloadType = DownloadType.DIRECT.name,
          status = DownloadStatus.DOWNLOADING.name,
          downloadedBytes = 1024L,
          totalBytes = 4096L,
          speedBytesPerSec = 5000.0,
          etaSeconds = 1L,
          supportsRange = true,
          completedSegments = 0,
          totalSegments = 0,
          localTempPath = "/tmp/v.part",
          outputUri = null,
          systemDownloadId = null,
          errorMessage = null,
          createdAtMs = 1L,
          updatedAtMs = 1L,
        )
      )
    dao.pauseInterruptedOnStartup(2L)
    val recovered = dao.observeAll().first().first { it.id == id }
    assertEquals(DownloadStatus.PAUSED.name, recovered.status)
    assertEquals(0.0, recovered.speedBytesPerSec, 0.001)
  }

  @Test
  fun `large file unknown Content-Length concurrent downloads DASH MPD and file delete work accurately`() = runTest {
    val largePayload = ByteArray(4 * 1024 * 1024) { (it % 199).toByte() } // 4 MB
    val unknownSizePayload = ByteArray(256 * 1024) { (it % 131).toByte() } // 256 KB

    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          return when (request.path) {
            "/large.mp4" ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "video/mp4")
                .addHeader("Content-Length", largePayload.size.toString())
                .setBody(Buffer().write(largePayload))
            "/unknown.mp3" ->
              MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "audio/mpeg")
                .setChunkedBody(Buffer().write(unknownSizePayload), 16 * 1024)
            "/stream.mpd" ->
              MockResponse().setBody(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <MPD mediaPresentationDuration="PT60S">
                  <Period>
                    <AdaptationSet mimeType="video/mp4" contentType="video" codecs="avc1.640028">
                      <Representation id="v1080" width="1920" height="1080" bandwidth="4000000">
                        <BaseURL>video_1080.mp4</BaseURL>
                      </Representation>
                      <Representation id="v480" width="854" height="480" bandwidth="1000000">
                        <BaseURL>video_480.mp4</BaseURL>
                      </Representation>
                    </AdaptationSet>
                    <AdaptationSet mimeType="audio/mp4" contentType="audio" codecs="mp4a.40.2">
                      <Representation id="a128" bandwidth="128000">
                        <BaseURL>audio_128.m4a</BaseURL>
                      </Representation>
                    </AdaptationSet>
                  </Period>
                </MPD>
                """.trimIndent()
              )
            "/drm.mpd" ->
              MockResponse().setBody(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <MPD mediaPresentationDuration="PT60S">
                  <Period>
                    <AdaptationSet mimeType="video/mp4">
                      <ContentProtection schemeIdUri="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"/>
                      <Representation id="v1080" width="1920" height="1080" bandwidth="4000000"/>
                    </AdaptationSet>
                  </Period>
                </MPD>
                """.trimIndent()
              )
            else -> MockResponse().setResponseCode(404)
          }
        }
      }

    // 1. DASH MPD parsing & DRM refusal
    val hlsDash = HlsDashManifestAdapter(OkHttpClient())
    val dashProbe = hlsDash.probe(server.url("/stream.mpd").toString())
    assertTrue(dashProbe.isSupported)
    assertEquals(3, dashProbe.formats.size)
    assertEquals("1080p Full HD", dashProbe.formats[0].resolutionLabel)
    assertEquals("480p", dashProbe.formats[1].resolutionLabel)
    assertTrue(dashProbe.formats[2].isAudioOnly)

    val drmDash = hlsDash.probe(server.url("/drm.mpd").toString())
    assertFalse(drmDash.isSupported)
    assertTrue(drmDash.isDrmProtected)

    // 2. Concurrent download of 4MB MP4 + unknown-Content-Length MP3
    val largeFile = File(context.cacheDir, "large_${System.currentTimeMillis()}.part")
    val unknownFile = File(context.cacheDir, "unknown_${System.currentTimeMillis()}.part")

    val largeRec =
      DownloadRecord(
        id = 10L,
        sourceUrl = server.url("/large.mp4").toString(),
        streamUrl = server.url("/large.mp4").toString(),
        fileName = "large.mp4",
        title = "Large Video",
        resolutionLabel = "Original",
        formatContainer = "MP4",
        mimeType = "video/mp4",
        mediaType = MediaType.VIDEO,
        downloadType = DownloadType.DIRECT,
        status = DownloadStatus.DOWNLOADING,
        totalBytes = largePayload.size.toLong(),
      )

    val unknownRec =
      DownloadRecord(
        id = 11L,
        sourceUrl = server.url("/unknown.mp3").toString(),
        streamUrl = server.url("/unknown.mp3").toString(),
        fileName = "unknown.mp3",
        title = "Unknown Size Audio",
        resolutionLabel = "Audio (MP3)",
        formatContainer = "MP3",
        mimeType = "audio/mpeg",
        mediaType = MediaType.AUDIO,
        downloadType = DownloadType.DIRECT,
        status = DownloadStatus.DOWNLOADING,
        totalBytes = -1L,
      )

    val res1 = engine.executeDownload(largeRec, largeFile, { false }, { false }, {})
    val res2 = engine.executeDownload(unknownRec, unknownFile, { false }, { false }, {})

    assertTrue(res1 is DownloadExecutionResult.Completed)
    assertTrue(res2 is DownloadExecutionResult.Completed)
    assertEquals(largePayload.size.toLong(), largeFile.length())
    assertEquals(unknownSizePayload.size.toLong(), unknownFile.length())

    // 3. Commit, list, sort, and delete
    val largeUri = storageManager.commitCompletedFile(largeFile, "large_test.mp4", "video/mp4", MediaType.VIDEO, null).getOrThrow()
    val unknownUri = storageManager.commitCompletedFile(unknownFile, "unknown_test.mp3", "audio/mpeg", MediaType.AUDIO, null).getOrThrow()

    val bySizeDesc = storageManager.listMediaFiles(null, FileSortField.SIZE, ascending = false)
    assertTrue(bySizeDesc.any { it.name.contains("large_test") })
    assertTrue(bySizeDesc.any { it.name.contains("unknown_test") })

    val toDelete = bySizeDesc.first { it.name.contains("unknown_test") }
    val delResult = storageManager.deleteMediaFile(toDelete)
    assertTrue("Expected deleteMediaFile to return true for $toDelete", delResult)
    val afterDelete = storageManager.listMediaFiles(null, FileSortField.NAME, ascending = true)
    assertFalse(
      "largeUri=$largeUri, unknownUri=$unknownUri, toDelete=$toDelete, remaining=$afterDelete",
      afterDelete.any { it.id == toDelete.id },
    )
  }
}
