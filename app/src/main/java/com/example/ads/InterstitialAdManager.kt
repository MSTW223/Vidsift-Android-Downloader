package com.example.ads

import android.app.Activity
import android.content.Context
import com.example.utils.AppLogger
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback

class InterstitialAdManager(
  private val context: Context,
  private val consentManager: AdConsentManager,
  private val timeSource: RewardTimeSource = SystemRewardTimeSource,
  private val minCooldownMs: Long = DEFAULT_COOLDOWN_MS,
  private val maxSessionImpressions: Int = DEFAULT_MAX_SESSION_IMPRESSIONS,
) {
  private var interstitialAd: InterstitialAd? = null
  private var isLoading = false
  private var hasShownInSession = false
  private var lastShownElapsedMs = 0L
  private var sessionImpressions = 0

  fun isReady(): Boolean = interstitialAd != null

  fun sessionImpressionCount(): Int = sessionImpressions

  fun canShowInterstitial(
    isDownloading: Boolean = false,
    isPlayingMedia: Boolean = false,
    isSensitiveOperation: Boolean = false,
    isAdFree: Boolean = false,
  ): Boolean {
    if (!consentManager.canRequestAds.value) return false
    if (isAdFree) return false
    if (isDownloading || isPlayingMedia || isSensitiveOperation) return false
    if (sessionImpressions >= maxSessionImpressions) return false
    if (hasShownInSession) {
      val elapsed = timeSource.elapsedRealtimeMs() - lastShownElapsedMs
      if (elapsed < minCooldownMs) return false
    }
    return true
  }

  fun preload(adUnitId: String, isAdFree: Boolean = false) {
    if (isRobolectricRuntime()) return
    if (!consentManager.canRequestAds.value || isAdFree || adUnitId.isBlank()) return
    if (isLoading || interstitialAd != null) return

    isLoading = true
    InterstitialAd.load(
      context,
      adUnitId,
      AdRequest.Builder().build(),
      object : InterstitialAdLoadCallback() {
        override fun onAdLoaded(ad: InterstitialAd) {
          interstitialAd = ad
          isLoading = false
          AppLogger.d("AdMob", "Interstitial preloaded")
        }

        override fun onAdFailedToLoad(error: LoadAdError) {
          interstitialAd = null
          isLoading = false
          AppLogger.w("AdMob", "Interstitial load failed: ${error.message}")
        }
      },
    )
  }

  fun showIfReadyAtTransition(
    activity: Activity,
    adUnitId: String,
    isDownloading: Boolean = false,
    isPlayingMedia: Boolean = false,
    isSensitiveOperation: Boolean = false,
    isAdFree: Boolean = false,
    onCompleted: () -> Unit,
  ) {
    val allowed =
      canShowInterstitial(
        isDownloading = isDownloading,
        isPlayingMedia = isPlayingMedia,
        isSensitiveOperation = isSensitiveOperation,
        isAdFree = isAdFree,
      )
    val ad = interstitialAd
    if (!allowed || ad == null || adUnitId.isBlank()) {
      if (!isAdFree && consentManager.canRequestAds.value && ad == null) {
        preload(adUnitId, isAdFree = isAdFree)
      }
      onCompleted()
      return
    }

    var completed = false
    val finishOnce = {
      if (!completed) {
        completed = true
        onCompleted()
      }
    }

    ad.fullScreenContentCallback =
      object : FullScreenContentCallback() {
        override fun onAdDismissedFullScreenContent() {
          interstitialAd = null
          recordImpression()
          preload(adUnitId, isAdFree = isAdFree)
          finishOnce()
        }

        override fun onAdFailedToShowFullScreenContent(error: AdError) {
          interstitialAd = null
          AppLogger.w("AdMob", "Interstitial failed to show: ${error.message}")
          preload(adUnitId, isAdFree = isAdFree)
          finishOnce()
        }
      }

    try {
      ad.show(activity)
    } catch (e: Exception) {
      AppLogger.w("AdMob", "Interstitial show exception: ${e.message}")
      interstitialAd = null
      finishOnce()
    }
  }

  internal fun recordImpression() {
    hasShownInSession = true
    lastShownElapsedMs = timeSource.elapsedRealtimeMs()
    sessionImpressions += 1
  }

  companion object {
    const val DEFAULT_COOLDOWN_MS = 120_000L
    const val DEFAULT_MAX_SESSION_IMPRESSIONS = 3
  }
}
