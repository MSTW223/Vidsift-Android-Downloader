package com.example.ads

import android.app.Activity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn

data class AdUiState(
  val canRequestAds: Boolean = false,
  val isPrivacyOptionsRequired: Boolean = false,
  val isPremiumAdFree: Boolean = false,
  val rewardState: RewardState = RewardState(),
  val rewardedAdState: RewardedAdLoadState = RewardedAdLoadState.Idle,
) {
  val isBannerHiddenByReward: Boolean
    get() = rewardState.isBannerHidden

  val shouldShowBanner: Boolean
    get() = canRequestAds && !isPremiumAdFree && !isBannerHiddenByReward

  val shouldShowNativeAds: Boolean
    get() = canRequestAds && !isPremiumAdFree && !isBannerHiddenByReward
}

/**
 * Unified coordinator for all AdMob formats, UMP consent, optional rewarded boosts,
 * and a clean ad-free readiness hook for future Premium tiers (app remains 100% free).
 */
class AdManager(
  val consentManager: AdConsentManager,
  val rewardManager: RewardManager,
  val interstitialAdManager: InterstitialAdManager,
  val rewardedAdManager: RewardedAdManager,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

  // Clean architectural hook for future Premium / Ad-Free entitlement (no billing UI in this version)
  private val _isPremiumAdFree = MutableStateFlow(false)
  val isPremiumAdFree: StateFlow<Boolean> = _isPremiumAdFree.asStateFlow()

  val uiState: StateFlow<AdUiState> =
    combine(
      consentManager.canRequestAds,
      consentManager.isPrivacyOptionsRequired,
      _isPremiumAdFree,
      rewardManager.rewardState,
      rewardedAdManager.loadState,
    ) { canRequest, privacyRequired, premiumAdFree, rewards, rewardedLoad ->
      AdUiState(
        canRequestAds = canRequest,
        isPrivacyOptionsRequired = privacyRequired,
        isPremiumAdFree = premiumAdFree,
        rewardState = rewards,
        rewardedAdState = rewardedLoad,
      )
    }.stateIn(
      scope = scope,
      started = SharingStarted.Eagerly,
      initialValue = AdUiState(rewardState = rewardManager.rewardState.value),
    )

  fun setPremiumAdFree(enabled: Boolean) {
    _isPremiumAdFree.value = enabled
  }

  fun preloadAds(interstitialUnitId: String, rewardedUnitId: String) {
    val state = uiState.value
    if (!state.canRequestAds) return
    if (!state.isPremiumAdFree) {
      interstitialAdManager.preload(interstitialUnitId, isAdFree = false)
    }
    rewardedAdManager.preload(rewardedUnitId)
  }

  fun showInterstitialAtTransition(
    activity: Activity,
    interstitialUnitId: String,
    isDownloading: Boolean,
    isPlayingMedia: Boolean = false,
    isSensitiveOperation: Boolean = false,
    onCompleted: () -> Unit,
  ) {
    interstitialAdManager.showIfReadyAtTransition(
      activity = activity,
      adUnitId = interstitialUnitId,
      isDownloading = isDownloading,
      isPlayingMedia = isPlayingMedia,
      isSensitiveOperation = isSensitiveOperation,
      isAdFree = _isPremiumAdFree.value,
      onCompleted = onCompleted,
    )
  }

  fun showRewardedBoostAd(
    activity: Activity,
    rewardType: RewardType,
    rewardedUnitId: String,
    onOutcome: (RewardedAdOutcome) -> Unit,
  ) {
    rewardedAdManager.showRewardedAd(
      activity = activity,
      rewardType = rewardType,
      adUnitId = rewardedUnitId,
      onOutcome = onOutcome,
    )
  }

  fun refreshRewardExpirations() {
    rewardManager.refreshExpirations()
  }
}
