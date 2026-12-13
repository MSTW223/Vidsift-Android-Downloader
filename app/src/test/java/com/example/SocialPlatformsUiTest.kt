package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.MediaPlatform
import com.example.data.ProbeFailureKind
import com.example.platforms.PlatformAccountState
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.SocialPlatformId
import com.example.ui.ProbeUiState
import com.example.ui.screens.ConnectedAccountsScreen
import com.example.ui.screens.SocialPlatformsScreen
import com.example.ui.theme.StreamVaultTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SocialPlatformsUiTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun `SocialPlatformsScreen renders Arabic RTL detects platform shows DRM fallback actions and platform tiles`() {
    val authErrorState =
      ProbeUiState.Error(
        url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        message = "YouTube prohibits downloading under ToS.",
        failureKind = ProbeFailureKind.DRM_OR_POLICY,
        title = "Official Music Video",
        author = "Creator Channel",
        resolvedUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        requiresBrowserFallback = true,
        platform = MediaPlatform.YOUTUBE,
        socialPlatformId = SocialPlatformId.YOUTUBE,
        capability = PlatformDownloadCapability.DRMProtected,
        canOpenOriginalPlatform = true,
      )

    composeRule.setContent {
      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        StreamVaultTheme(isArabic = true) {
          SocialPlatformsScreen(
            initialUrl = null,
            probeState = authErrorState,
            duplicatePrompt = null,
            platformAccounts =
              mapOf(
                SocialPlatformId.VIMEO to
                  PlatformAccountState(
                    platform = SocialPlatformId.VIMEO,
                    connectionStatus = com.example.platforms.ConnectionStatus.CONNECTED,
                    displayName = "Vimeo OAuth",
                  ),
              ),
            downloads = emptyList(),
            onProbeUrl = {},
            onStartDownload = { _, _, _ -> },
            onConfirmDuplicate = {},
            onDismissDuplicate = {},
            onNavigateToDownloads = {},
            onOpenInBrowser = {},
            onOpenConnectedAccounts = {},
            onOpenHistory = {},
            onOpenMedia = {},
          )
        }
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithTag("social_url_input").assertIsDisplayed().performTextInput("https://pin.it/abc123")
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("social_detected_chip").assertIsDisplayed()
    composeRule.onNodeWithTag("social_lazy_list").performScrollToNode(hasTestTag("social_result_error_card"))
    composeRule.onNodeWithTag("social_result_error_card").assertIsDisplayed()
    composeRule.onNodeWithTag("social_open_browser_btn").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("social_open_original_btn").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun `ConnectedAccountsScreen renders real platform auth states and dispatches connect and disconnect`() {
    var disconnectedPlatform: SocialPlatformId? = null
    var connectedPlatform: SocialPlatformId? = null
    composeRule.setContent {
      StreamVaultTheme {
        ConnectedAccountsScreen(
          platformAccounts =
            mapOf(
              SocialPlatformId.FACEBOOK to
                PlatformAccountState(
                  platform = SocialPlatformId.FACEBOOK,
                  providerName = "Facebook Login",
                  authSupportLevel = com.example.platforms.AuthSupportLevel.NATIVE_OAUTH2_PKCE,
                  connectionStatus = com.example.platforms.ConnectionStatus.CONNECTED,
                  accountId = "fb_1001",
                  displayName = "Alex Rivera",
                ),
              SocialPlatformId.REDDIT to
                PlatformAccountState(
                  platform = SocialPlatformId.REDDIT,
                  providerName = "Reddit Installed OAuth",
                  authSupportLevel = com.example.platforms.AuthSupportLevel.NATIVE_OAUTH2_PKCE,
                  connectionStatus = com.example.platforms.ConnectionStatus.DISCONNECTED,
                ),
            ),
          onStartLogin = { platform ->
            connectedPlatform = platform
            com.example.platforms.OAuthLaunchResult.Unsupported("test")
          },
          onDisconnect = { platform -> disconnectedPlatform = platform },
          onShowMessage = {},
        )
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithTag("accounts_lazy_list").performScrollToNode(hasTestTag("account_card_facebook"))
    composeRule.onNodeWithTag("account_profile_facebook").assertIsDisplayed()
    composeRule.onNodeWithTag("account_disconnect_facebook").performClick()
    composeRule.waitForIdle()
    assertEquals(SocialPlatformId.FACEBOOK, disconnectedPlatform)

    composeRule.onNodeWithTag("accounts_lazy_list").performScrollToNode(hasTestTag("account_connect_reddit"))
    composeRule.onNodeWithTag("account_connect_reddit").performClick()
    composeRule.waitForIdle()
    assertEquals(SocialPlatformId.REDDIT, connectedPlatform)
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SocialNavigationCujTest {

  @get:Rule
  val activityRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun `Home navigates to SocialPlatforms and ConnectedAccounts cleanly`() {
    activityRule.waitForIdle()
    activityRule.onNodeWithTag("home_social_platforms_btn").assertIsDisplayed().performClick()
    activityRule.waitForIdle()
    activityRule.onNodeWithTag("social_url_input").assertIsDisplayed()
    activityRule.onNodeWithTag("social_accounts_btn").performClick()
    activityRule.waitForIdle()
    activityRule.onNodeWithTag("account_card_facebook").assertIsDisplayed()
  }
}
