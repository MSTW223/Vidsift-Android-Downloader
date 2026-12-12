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
) {
  private var interstitialAd: InterstitialAd? = null
  private var isLoading = false
  private var lastShownTimestampMs = 0L
  private val minCooldownMs = 120_000L // Never spam ads or block downloads

  fun preload(adUnitId: String) {
    if (!consentManager.canRequestAds.value || isLoading || interstitialAd != null) return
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

  fun showIfReadyAtTransition(activity: Activity, adUnitId: String, onCompleted: () -> Unit) {
    val now = System.currentTimeMillis()
    val ad = interstitialAd
    if (ad == null || !consentManager.canRequestAds.value || (now - lastShownTimestampMs) < minCooldownMs) {
      preload(adUnitId)
      onCompleted()
      return
    }

    ad.fullScreenContentCallback =
      object : FullScreenContentCallback() {
        override fun onAdDismissedFullScreenContent() {
          interstitialAd = null
          lastShownTimestampMs = System.currentTimeMillis()
          preload(adUnitId)
          onCompleted()
        }

        override fun onAdFailedToShowFullScreenContent(error: AdError) {
          interstitialAd = null
          onCompleted()
        }
      }
    ad.show(activity)
  }
}
