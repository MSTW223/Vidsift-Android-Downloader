package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.DownloadRecord
import com.example.data.DownloadStatus
import com.example.data.DownloadType
import com.example.data.MediaType
import com.example.ui.screens.DownloadManagerScreen
import com.example.ui.theme.StreamVaultTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StreamVaultMainActivityTest {

  @get:Rule
  val composeRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun `navigate across tabs and switch to Arabic RTL in Settings`() {
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("home_url_input").assertIsDisplayed()
    composeRule.onNodeWithTag("nav_downloads").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("dm_tab_downloading").assertIsDisplayed()
    composeRule.onNodeWithTag("nav_files").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("files_choose_folder_btn").assertIsDisplayed()
    composeRule.onNodeWithTag("nav_home").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("home_settings_btn").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("lang_chip_arabic").assertIsDisplayed().performClick()
    composeRule.waitForIdle()
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DownloadManagerRtlTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun `download manager renders active and paused items in Arabic RTL`() {
    val items =
      listOf(
        DownloadRecord(
          id = 101L,
          sourceUrl = "https://example.com/a.mp4",
          streamUrl = "https://example.com/a.mp4",
          fileName = "alpha_video.mp4",
          title = "Alpha",
          resolutionLabel = "720p HD",
          formatContainer = "MP4",
          mimeType = "video/mp4",
          mediaType = MediaType.VIDEO,
          downloadType = DownloadType.DIRECT,
          status = DownloadStatus.DOWNLOADING,
          downloadedBytes = 500_000L,
          totalBytes = 1_000_000L,
          speedBytesPerSec = 2_000_000.0,
        ),
        DownloadRecord(
          id = 102L,
          sourceUrl = "https://example.com/b.mp3",
          streamUrl = "https://example.com/b.mp3",
          fileName = "beta_audio.mp3",
          title = "Beta",
          resolutionLabel = "Audio (MP3)",
          formatContainer = "MP3",
          mimeType = "audio/mpeg",
          mediaType = MediaType.AUDIO,
          downloadType = DownloadType.DIRECT,
          status = DownloadStatus.PAUSED,
          downloadedBytes = 250_000L,
          totalBytes = 1_000_000L,
        ),
      )

    composeRule.setContent {
      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        StreamVaultTheme(isArabic = true) {
          DownloadManagerScreen(
            downloads = items,
            onPause = {},
            onResume = {},
            onCancel = {},
            onRetry = {},
            onDelete = {},
            onOpen = {},
          )
        }
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithTag("download_card_101").assertIsDisplayed()
    composeRule.onNodeWithTag("dm_pause_101").assertIsDisplayed()
    composeRule.onNodeWithTag("dm_tab_paused").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("download_card_102").assertIsDisplayed()
    composeRule.onNodeWithTag("dm_resume_102").assertIsDisplayed()
  }
}
