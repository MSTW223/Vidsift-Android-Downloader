package com.example.ads

import android.app.Activity
import android.content.Context
import com.example.utils.AppLogger
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

sealed interface RewardedAdLoadState {
  data object Idle : RewardedAdLoadState
  data object Loading : RewardedAdLoadState
  data object Ready : RewardedAdLoadState
  data object Showing : RewardedAdLoadState
  data class Unavailable(val reason: String) : RewardedAdLoadState
}

sealed interface RewardedAdOutcome {
  data class RewardGranted(val reward: ActiveReward) : RewardedAdOutcome
  data object DismissedWithoutReward : RewardedAdOutcome
  data class Failed(val reason: String) : RewardedAdOutcome
}

/**
 * Manages optional AdMob Rewarded Ads using the Google Mobile Ads Legacy SDK.
 *
 * Guarantees:
 * - Rewards are ONLY granted when AdMob invokes OnUserEarnedRewardListener.
 * - Closing an ad early without earning grants zero rewards.
 * - Ad load/show failure never grants a reward and never blocks core functionality.
 */
class RewardedAdManager(
  private val context: Context,
  private val consentManager: AdConsentManager,
  private val rewardManager: RewardManager,
  private val tokenGenerator: () -> String = { UUID.randomUUID().toString() },
) {
  private var rewardedAd: RewardedAd? = null

  private val _loadState = MutableStateFlow<RewardedAdLoadState>(RewardedAdLoadState.Idle)
  val loadState: StateFlow<RewardedAdLoadState> = _loadState.asStateFlow()

  fun isReady(): Boolean = rewardedAd != null && consentManager.canRequestAds.value

  fun preload(adUnitId: String) {
    if (isRobolectricRuntime()) return
    if (!consentManager.canRequestAds.value || adUnitId.isBlank()) return
    if (_loadState.value is RewardedAdLoadState.Loading || _loadState.value is RewardedAdLoadState.Showing) return
    if (rewardedAd != null) {
      _loadState.value = RewardedAdLoadState.Ready
      return
    }

    _loadState.value = RewardedAdLoadState.Loading
    RewardedAd.load(
      context,
      adUnitId,
      AdRequest.Builder().build(),
      object : RewardedAdLoadCallback() {
        override fun onAdLoaded(ad: RewardedAd) {
          rewardedAd = ad
          _loadState.value = RewardedAdLoadState.Ready
          AppLogger.d("AdMob", "Rewarded ad preloaded")
        }

        override fun onAdFailedToLoad(error: LoadAdError) {
          rewardedAd = null
          _loadState.value = RewardedAdLoadState.Unavailable(error.message)
          AppLogger.w("AdMob", "Rewarded ad load failed: ${error.message}")
        }
      },
    )
  }

  fun showRewardedAd(
    activity: Activity,
    rewardType: RewardType,
    adUnitId: String,
    onOutcome: (RewardedAdOutcome) -> Unit,
  ) {
    if (!consentManager.canRequestAds.value || adUnitId.isBlank()) {
      onOutcome(RewardedAdOutcome.Failed("Ads consent not granted or ad unit unavailable"))
      return
    }

    val ad = rewardedAd
    if (ad == null) {
      preload(adUnitId)
      onOutcome(RewardedAdOutcome.Failed("Rewarded ad is still loading. Please try again shortly."))
      return
    }

    val session = createShowSession(rewardType, adUnitId, onOutcome)
    _loadState.value = RewardedAdLoadState.Showing

    ad.fullScreenContentCallback =
      object : FullScreenContentCallback() {
        override fun onAdDismissedFullScreenContent() {
          rewardedAd = null
          _loadState.value = RewardedAdLoadState.Idle
          session.onAdDismissed()
          preload(adUnitId)
        }

        override fun onAdFailedToShowFullScreenContent(error: AdError) {
          rewardedAd = null
          _loadState.value = RewardedAdLoadState.Unavailable(error.message)
          session.onAdFailedToShow(error.message)
          preload(adUnitId)
        }
      }

    ad.show(activity) {
      session.onUserEarnedReward()
    }
  }

  internal fun createShowSession(
    rewardType: RewardType,
    adUnitId: String,
    onOutcome: (RewardedAdOutcome) -> Unit,
  ): RewardedShowSession =
    RewardedShowSession(
      rewardType = rewardType,
      eventToken = tokenGenerator(),
      rewardManager = rewardManager,
      onOutcome = onOutcome,
    )

  internal class RewardedShowSession(
    private val rewardType: RewardType,
    private val eventToken: String,
    private val rewardManager: RewardManager,
    private val onOutcome: (RewardedAdOutcome) -> Unit,
  ) {
    private var earnedReward: ActiveReward? = null
    private var completed = false

    fun onUserEarnedReward() {
      when (val grant = rewardManager.grantReward(rewardType, eventToken)) {
        is GrantRewardOutcome.Granted -> {
          earnedReward = grant.reward
          AppLogger.d("AdMob", "Reward earned: ${rewardType.name}")
        }
        GrantRewardOutcome.DuplicateIgnored -> {
          AppLogger.w("AdMob", "Duplicate reward callback ignored for token=$eventToken")
        }
        GrantRewardOutcome.InvalidToken -> {
          AppLogger.w("AdMob", "Invalid reward token ignored")
        }
      }
    }

    fun onAdDismissed() {
      if (completed) return
      completed = true
      val granted = earnedReward
      if (granted != null) {
        onOutcome(RewardedAdOutcome.RewardGranted(granted))
      } else {
        onOutcome(RewardedAdOutcome.DismissedWithoutReward)
      }
    }

    fun onAdFailedToShow(reason: String) {
      if (completed) return
      completed = true
      onOutcome(RewardedAdOutcome.Failed(reason))
    }
  }
}
