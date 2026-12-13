package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ads.AdConsentManager
import com.example.analytics.AnalyticsBackend
import com.example.analytics.AnalyticsConsentLevel
import com.example.analytics.AnalyticsConsentState
import com.example.analytics.AnalyticsManager
import com.example.data.DownloadType
import com.example.data.MediaFormatOption
import com.example.data.MediaPlatform
import com.example.data.MediaProbeResult
import com.example.data.MediaType
import com.example.platforms.SocialPlatformId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class FakeAnalyticsBackend : AnalyticsBackend {
  val events = mutableListOf<Pair<String, Map<String, String>>>()
  val consentUpdates = mutableListOf<AnalyticsConsentState>()

  override fun logEvent(name: String, params: Map<String, String>) {
    events += name to params
  }

  override fun setConsent(consentState: AnalyticsConsentState) {
    consentUpdates += consentState
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FirebaseAnalyticsIntegrationTest {

  @Test
  fun `google-services plugin generates valid Firebase Analytics resources matching package`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val resIdAppId = context.resources.getIdentifier("google_app_id", "string", context.packageName)
    val resIdProjectId = context.resources.getIdentifier("project_id", "string", context.packageName)
    assumeTrue(
      "Skipping google-services generated resource check because app/google-services.json is missing in this checkout",
      resIdAppId != 0 && resIdProjectId != 0,
    )
    assertEquals("1:180204575216:android:0f5e3f092e4e493d1c2535", context.getString(resIdAppId))
    assertEquals("streamvault-analytics", context.getString(resIdProjectId))
    assertEquals("com.aistudio.streamvault.qtxmwp", context.packageName)
  }

  @Test
  fun `AnalyticsManager syncs consent respectfully with UMP AdConsentManager`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val fakeBackend = FakeAnalyticsBackend()
    val analyticsManager = AnalyticsManager(fakeBackend)
    val consentManager =
      AdConsentManager(context) { canRequest, privacyRequired ->
        analyticsManager.syncUmpConsent(canRequest, privacyRequired)
      }

    // EEA user has not consented yet -> analytics and ad storage denied
    consentManager.setConsentStateForTest(canRequest = false, privacyOptionsRequired = true)
    val denied = fakeBackend.consentUpdates.lastOrNull()
    assertNotNull(denied)
    assertEquals(AnalyticsConsentLevel.DENIED, denied!!.analyticsStorage)
    assertEquals(AnalyticsConsentLevel.DENIED, denied.adStorage)
    assertEquals(AnalyticsConsentLevel.DENIED, denied.adUserData)
    assertEquals(AnalyticsConsentLevel.DENIED, denied.adPersonalization)

    // User grants consent -> granted
    consentManager.setConsentStateForTest(canRequest = true, privacyOptionsRequired = true)
    val granted = fakeBackend.consentUpdates.lastOrNull()
    assertNotNull(granted)
    assertEquals(AnalyticsConsentLevel.GRANTED, granted!!.analyticsStorage)
    assertEquals(AnalyticsConsentLevel.GRANTED, granted.adStorage)
    assertEquals(AnalyticsConsentLevel.GRANTED, granted.adUserData)
    assertEquals(AnalyticsConsentLevel.GRANTED, granted.adPersonalization)
  }

  @Test
  fun `Download analytics events never include URLs filenames passwords or PII`() {
    val fakeBackend = FakeAnalyticsBackend()
    val analyticsManager = AnalyticsManager(fakeBackend)

    val sensitiveProbe =
      MediaProbeResult(
        sourceUrl = "https://user:secretPass123@example.com/private/my_secret_video.mp4?token=abc",
        title = "Private Birthday Video John Doe",
        adapterName = "DirectMedia",
        isSupported = true,
        platform = MediaPlatform.DIRECT,
        socialPlatformId = SocialPlatformId.VIMEO,
        formats =
          listOf(
            MediaFormatOption(
              id = "720p",
              resolutionLabel = "720p HD",
              heightPx = 720,
              widthPx = 1280,
              formatContainer = "MP4",
              videoCodec = "h264",
              audioAvailable = true,
              isAudioOnly = false,
              downloadType = DownloadType.DIRECT,
              estimatedBytes = 15_000_000L,
              streamUrl = "https://cdn.example.com/secret_file_name.mp4?sig=xyz",
              mimeType = "video/mp4",
            )
          ),
      )

    analyticsManager.logDownloadStarted(MediaType.VIDEO, DownloadType.DIRECT, sensitiveProbe)
    analyticsManager.logDownloadCompleted(MediaType.VIDEO, DownloadType.DIRECT, 15L * 1024L * 1024L)
    analyticsManager.logDownloadFailed(
      MediaType.AUDIO,
      DownloadType.HLS,
      "HTTP 403 failed for https://example.com/secret_file.m3u8 password=123",
    )

    assertEquals(3, fakeBackend.events.size)

    val (startedName, startedParams) = fakeBackend.events[0]
    assertEquals(AnalyticsManager.EVENT_DOWNLOAD_STARTED, startedName)
    assertEquals("video", startedParams[AnalyticsManager.PARAM_MEDIA_TYPE])
    assertEquals("direct", startedParams[AnalyticsManager.PARAM_DOWNLOAD_TYPE])
    assertEquals("social_vimeo", startedParams[AnalyticsManager.PARAM_SOURCE_CATEGORY])

    val (completedName, completedParams) = fakeBackend.events[1]
    assertEquals(AnalyticsManager.EVENT_DOWNLOAD_COMPLETED, completedName)
    assertEquals("10_to_100mb", completedParams[AnalyticsManager.PARAM_SIZE_BUCKET])

    val (failedName, failedParams) = fakeBackend.events[2]
    assertEquals(AnalyticsManager.EVENT_DOWNLOAD_FAILED, failedName)
    assertEquals("http_error", failedParams[AnalyticsManager.PARAM_ERROR_CATEGORY])

    // Strict PII / URL / filename leak assertion across every recorded parameter
    val forbiddenTokens = listOf("http://", "https://", "example.com", "secret", "password", "token", "john", ".mp4", ".m3u8")
    fakeBackend.events.forEach { (_, params) ->
      params.values.forEach { value ->
        val lower = value.lowercase()
        forbiddenTokens.forEach { forbidden ->
          assertFalse("Unexpected sensitive token '$forbidden' in analytics param value '$value'", forbidden in lower)
        }
      }
    }
  }
}
