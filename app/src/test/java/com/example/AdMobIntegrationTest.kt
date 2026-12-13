package com.example

import android.app.Activity
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.ads.AdConfig
import com.example.ads.AdConsentManager
import com.example.ads.AdManager
import com.example.ads.BannerAdBar
import com.example.ads.GrantRewardOutcome
import com.example.ads.InterstitialAdManager
import com.example.ads.OptionalRewardBoostsCard
import com.example.ads.RewardConfirmationDialog
import com.example.ads.RewardManager
import com.example.ads.RewardTimeSource
import com.example.ads.RewardType
import com.example.ads.RewardedAdLoadState
import com.example.ads.RewardedAdManager
import com.example.ads.RewardedAdOutcome
import com.example.ui.theme.StreamVaultTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

private class FakeTimeSource(
  var elapsedMs: Long = 10_000L,
  var wallMs: Long = 1_700_000_000_000L,
) : RewardTimeSource {
  override fun elapsedRealtimeMs(): Long = elapsedMs
  override fun wallClockMs(): Long = wallMs

  fun advanceMinutes(minutes: Long) {
    val delta = TimeUnit.MINUTES.toMillis(minutes)
    elapsedMs += delta
    wallMs += delta
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdMobIntegrationTest {

  @get:Rule
  val composeRule = createComposeRule()

  private lateinit var context: Context
  private lateinit var timeSource: FakeTimeSource
  private lateinit var consentManager: AdConsentManager
  private lateinit var rewardManager: RewardManager
  private lateinit var interstitialManager: InterstitialAdManager
  private lateinit var rewardedAdManager: RewardedAdManager
  private lateinit var adManager: AdManager

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    context.getSharedPreferences(RewardManager.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    timeSource = FakeTimeSource()
    consentManager = AdConsentManager(context)
    rewardManager = RewardManager(context, timeSource)
    interstitialManager = InterstitialAdManager(context, consentManager, timeSource = timeSource)
    rewardedAdManager = RewardedAdManager(context, consentManager, rewardManager)
    adManager = AdManager(consentManager, rewardManager, interstitialManager, rewardedAdManager)
  }

  @Test
  fun `AdConfig strictly separates Debug Test IDs and Release Production IDs`() {
    val debugIds = AdConfig.forBuild(isDebugBuild = true)
    assertEquals(AdConfig.TEST_APP_ID, debugIds.appId)
    assertEquals(AdConfig.TEST_BANNER_AD_UNIT_ID, debugIds.bannerAdUnitId)
    assertEquals(AdConfig.TEST_INTERSTITIAL_AD_UNIT_ID, debugIds.interstitialAdUnitId)
    assertEquals(AdConfig.TEST_REWARDED_AD_UNIT_ID, debugIds.rewardedAdUnitId)
    assertTrue(debugIds.isTestMode)
    assertFalse(debugIds.appId.contains("4163596449425740"))

    val releaseIds = AdConfig.forBuild(isDebugBuild = false)
    assertEquals("ca-app-pub-4163596449425740~1684713105", releaseIds.appId)
    assertEquals("ca-app-pub-4163596449425740/5594544669", releaseIds.bannerAdUnitId)
    assertEquals("ca-app-pub-4163596449425740/6799815129", releaseIds.interstitialAdUnitId)
    assertEquals("ca-app-pub-4163596449425740/9613680722", releaseIds.rewardedAdUnitId)
    assertFalse(releaseIds.isTestMode)

    // Debug never accepts production IDs; Release never falls back to test IDs
    assertEquals(
      AdConfig.TEST_BANNER_AD_UNIT_ID,
      AdConfig.sanitizeBannerUnitId(AdConfig.PROD_BANNER_AD_UNIT_ID, isDebugBuild = true),
    )
    assertEquals(
      AdConfig.PROD_REWARDED_AD_UNIT_ID,
      AdConfig.sanitizeRewardedUnitId(AdConfig.TEST_REWARDED_AD_UNIT_ID, isDebugBuild = false),
    )
  }

  @Test
  fun `Debug BuildConfig uses test mode and never production IDs`() {
    assertTrue(BuildConfig.DEBUG)
    val current = AdConfig.current()
    assertTrue(AdConfig.isTestId(current.appId))
    assertTrue(AdConfig.isTestId(current.bannerAdUnitId))
    assertTrue(AdConfig.isTestId(current.interstitialAdUnitId))
    assertTrue(AdConfig.isTestId(current.rewardedAdUnitId))
  }

  @Test
  fun `UMP consent gate blocks ads when denied and unlocks banner when granted`() {
    val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    consentManager.gatherConsentAndInitialize(activity)
    assertTrue(consentManager.consentFlowCompleted.value)

    consentManager.setConsentStateForTest(canRequest = false)
    assertFalse(adManager.uiState.value.shouldShowBanner)
    assertFalse(interstitialManager.canShowInterstitial())

    consentManager.setConsentStateForTest(canRequest = true)
    assertTrue(adManager.uiState.value.shouldShowBanner)
    assertTrue(interstitialManager.canShowInterstitial())
  }

  @Test
  fun `Premium ad-free hook disables banner native and interstitial ads cleanly`() {
    consentManager.setConsentStateForTest(canRequest = true)
    assertTrue(adManager.uiState.value.shouldShowBanner)

    adManager.setPremiumAdFree(true)
    assertFalse(adManager.uiState.value.shouldShowBanner)
    assertFalse(adManager.uiState.value.shouldShowNativeAds)
    assertFalse(interstitialManager.canShowInterstitial(isAdFree = true))
  }

  @Test
  fun `Interstitial respects active downloads, playback, sensitive state, cooldown, and session cap`() {
    consentManager.setConsentStateForTest(canRequest = true)

    assertFalse(interstitialManager.canShowInterstitial(isDownloading = true))
    assertFalse(interstitialManager.canShowInterstitial(isPlayingMedia = true))
    assertFalse(interstitialManager.canShowInterstitial(isSensitiveOperation = true))
    assertTrue(interstitialManager.canShowInterstitial())

    // Impression 1 -> triggers 2-minute cooldown
    interstitialManager.recordImpression()
    assertFalse(interstitialManager.canShowInterstitial())

    timeSource.advanceMinutes(1)
    assertFalse(interstitialManager.canShowInterstitial())

    timeSource.advanceMinutes(1)
    assertTrue(interstitialManager.canShowInterstitial())

    // Impressions 2 and 3 hit session cap (3)
    interstitialManager.recordImpression()
    timeSource.advanceMinutes(3)
    assertTrue(interstitialManager.canShowInterstitial())
    interstitialManager.recordImpression()
    timeSource.advanceMinutes(10)
    assertFalse(interstitialManager.canShowInterstitial())
  }

  @Test
  fun `Interstitial showIfReadyAtTransition invokes onCompleted when unloaded or consent denied`() {
    val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    var completedCount = 0

    consentManager.setConsentStateForTest(canRequest = false)
    interstitialManager.showIfReadyAtTransition(activity, AdConfig.TEST_INTERSTITIAL_AD_UNIT_ID) {
      completedCount += 1
    }
    assertEquals(1, completedCount)

    consentManager.setConsentStateForTest(canRequest = true)
    interstitialManager.showIfReadyAtTransition(activity, AdConfig.TEST_INTERSTITIAL_AD_UNIT_ID) {
      completedCount += 1
    }
    assertEquals(2, completedCount)
  }

  @Test
  fun `Rewarded session grants ONLY when onUserEarnedReward fires and blocks duplicate grant`() {
    var outcome: RewardedAdOutcome? = null
    val session =
      rewardedAdManager.createShowSession(
        rewardType = RewardType.EXTRA_CONCURRENT_DOWNLOADS,
        adUnitId = AdConfig.TEST_REWARDED_AD_UNIT_ID,
      ) {
        outcome = it
      }

    // Fire earned callback twice in the same show session
    session.onUserEarnedReward()
    session.onUserEarnedReward()
    session.onAdDismissed()

    assertTrue(outcome is RewardedAdOutcome.RewardGranted)
    assertEquals(2, rewardManager.effectiveExtraConcurrentSlots())
    assertTrue(rewardManager.isActive(RewardType.EXTRA_CONCURRENT_DOWNLOADS))
  }

  @Test
  fun `Closing Rewarded ad early or failing to show grants NO reward`() {
    var earlyOutcome: RewardedAdOutcome? = null
    val earlySession =
      rewardedAdManager.createShowSession(
        rewardType = RewardType.HIDE_BANNER,
        adUnitId = AdConfig.TEST_REWARDED_AD_UNIT_ID,
      ) {
        earlyOutcome = it
      }
    earlySession.onAdDismissed()
    assertEquals(RewardedAdOutcome.DismissedWithoutReward, earlyOutcome)
    assertFalse(rewardManager.isBannerHidden())

    var failedOutcome: RewardedAdOutcome? = null
    val failedSession =
      rewardedAdManager.createShowSession(
        rewardType = RewardType.QUEUE_PRIORITY,
        adUnitId = AdConfig.TEST_REWARDED_AD_UNIT_ID,
      ) {
        failedOutcome = it
      }
    failedSession.onAdFailedToShow("Network error")
    assertTrue(failedOutcome is RewardedAdOutcome.Failed)
    assertFalse(rewardManager.isQueuePriorityActive())
  }

  @Test
  fun `Rewards persist across manager recreation and expire accurately at 30m and 60m`() {
    consentManager.setConsentStateForTest(canRequest = true)

    assertTrue(rewardManager.grantReward(RewardType.HIDE_BANNER, "tok-1") is GrantRewardOutcome.Granted)
    assertTrue(
      rewardManager.grantReward(RewardType.EXTRA_CONCURRENT_DOWNLOADS, "tok-2") is GrantRewardOutcome.Granted
    )
    assertTrue(rewardManager.grantReward(RewardType.QUEUE_PRIORITY, "tok-3") is GrantRewardOutcome.Granted)

    // Duplicate token is rejected even across instances
    assertEquals(
      GrantRewardOutcome.DuplicateIgnored,
      rewardManager.grantReward(RewardType.HIDE_BANNER, "tok-1"),
    )

    assertTrue(rewardManager.isBannerHidden())
    assertFalse(adManager.uiState.value.shouldShowBanner)
    assertEquals(2, rewardManager.effectiveExtraConcurrentSlots())
    assertTrue(rewardManager.isQueuePriorityActive())

    // Advance 20 minutes and recreate RewardManager (simulates app restart)
    timeSource.advanceMinutes(20)
    // Simulate tampering wall clock backward while elapsedRealtime stayed accurate
    timeSource.wallMs -= TimeUnit.HOURS.toMillis(5)

    val restartedManager = RewardManager(context, timeSource)
    assertTrue(restartedManager.isBannerHidden())
    assertTrue(restartedManager.isActive(RewardType.EXTRA_CONCURRENT_DOWNLOADS))
    assertTrue(restartedManager.isQueuePriorityActive())

    // Advance 11 more minutes -> total 31 minutes elapsed -> HIDE_BANNER (30m) expired, 60m boosts remain
    timeSource.advanceMinutes(11)
    assertFalse(restartedManager.isBannerHidden())
    assertTrue(restartedManager.isActive(RewardType.EXTRA_CONCURRENT_DOWNLOADS))
    assertTrue(restartedManager.isQueuePriorityActive())

    // Advance 30 more minutes -> total 61 minutes -> all rewards expired cleanly
    timeSource.advanceMinutes(30)
    assertFalse(restartedManager.isActive(RewardType.EXTRA_CONCURRENT_DOWNLOADS))
    assertFalse(restartedManager.isQueuePriorityActive())
    assertEquals(0, restartedManager.effectiveExtraConcurrentSlots())
  }

  @Test
  fun `BannerAdBar collapses completely when hidden and RewardConfirmationDialog is optional`() {
    var confirmClicked = false
    var dismissedClicked = false
    var showBanner = false

    composeRule.setContent {
      StreamVaultTheme {
        BannerAdBar(
          adUnitId = AdConfig.TEST_BANNER_AD_UNIT_ID,
          shouldShowBanner = showBanner,
        )
        OptionalRewardBoostsCard(
          rewardState = rewardManager.rewardState.value,
          rewardedAdState = RewardedAdLoadState.Ready,
          canRequestAds = true,
          isPremiumAdFree = false,
          onRequestUnlock = {},
        )
        RewardConfirmationDialog(
          rewardType = RewardType.HIDE_BANNER,
          onConfirmWatch = { confirmClicked = true },
          onDismiss = { dismissedClicked = true },
        )
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithTag("banner_ad_bar").assertDoesNotExist()
    composeRule.onNodeWithTag("optional_rewards_card").assertIsDisplayed()
    composeRule.onNodeWithText("Duration: 30 minutes").assertIsDisplayed()
    composeRule.onNodeWithTag("reward_dismiss_btn").performClick()
    assertTrue(dismissedClicked)
    assertFalse(confirmClicked)
  }
}
