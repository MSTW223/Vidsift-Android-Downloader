package com.example.ads

import android.os.Build
import com.example.BuildConfig

internal fun isRobolectricRuntime(): Boolean =
  Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

data class AdUnitIds(
  val appId: String,
  val bannerAdUnitId: String,
  val interstitialAdUnitId: String,
  val rewardedAdUnitId: String,
  val nativeAdUnitId: String,
  val isTestMode: Boolean,
)

/**
 * Single centralized configuration for all Google AdMob identifiers.
 *
 * - Debug and unit tests strictly resolve to Google's official test IDs.
 * - Release builds strictly resolve to StreamVault's official production IDs.
 */
object AdConfig {

  // Official Google Mobile Ads Test IDs (Debug & automated verification ONLY)
  const val TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"
  const val TEST_BANNER_AD_UNIT_ID = "ca-app-pub-3940256099942544/6300978111"
  const val TEST_INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-3940256099942544/1033173712"
  const val TEST_REWARDED_AD_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"
  const val TEST_NATIVE_AD_UNIT_ID = "ca-app-pub-3940256099942544/2247696110"

  // Official StreamVault Production AdMob IDs (Release builds ONLY)
  const val PROD_APP_ID = "ca-app-pub-4163596449425740~1684713105"
  const val PROD_BANNER_AD_UNIT_ID = "ca-app-pub-4163596449425740/5594544669"
  const val PROD_INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-4163596449425740/6799815129"
  const val PROD_REWARDED_AD_UNIT_ID = "ca-app-pub-4163596449425740/9613680722"
  const val PROD_NATIVE_AD_UNIT_ID = ""

  private const val GOOGLE_TEST_PUBLISHER_PREFIX = "ca-app-pub-3940256099942544"

  fun current(): AdUnitIds = forBuild(BuildConfig.DEBUG)

  fun forBuild(isDebugBuild: Boolean): AdUnitIds =
    if (isDebugBuild) {
      AdUnitIds(
        appId = TEST_APP_ID,
        bannerAdUnitId = TEST_BANNER_AD_UNIT_ID,
        interstitialAdUnitId = TEST_INTERSTITIAL_AD_UNIT_ID,
        rewardedAdUnitId = TEST_REWARDED_AD_UNIT_ID,
        nativeAdUnitId = TEST_NATIVE_AD_UNIT_ID,
        isTestMode = true,
      )
    } else {
      AdUnitIds(
        appId = PROD_APP_ID,
        bannerAdUnitId = PROD_BANNER_AD_UNIT_ID,
        interstitialAdUnitId = PROD_INTERSTITIAL_AD_UNIT_ID,
        rewardedAdUnitId = PROD_REWARDED_AD_UNIT_ID,
        nativeAdUnitId = PROD_NATIVE_AD_UNIT_ID,
        isTestMode = false,
      )
    }

  fun isTestId(adUnitOrAppId: String?): Boolean {
    val trimmed = adUnitOrAppId?.trim().orEmpty()
    return trimmed.startsWith(GOOGLE_TEST_PUBLISHER_PREFIX)
  }

  /**
   * Resolves the effective unit ID while guaranteeing:
   * - Debug never loads production unit IDs even if overridden.
   * - Release never loads Google test unit IDs even if stale values exist in preferences.
   */
  fun sanitizeBannerUnitId(candidate: String?, isDebugBuild: Boolean = BuildConfig.DEBUG): String {
    if (isDebugBuild) return TEST_BANNER_AD_UNIT_ID
    val clean = candidate?.trim().orEmpty()
    return if (clean.isBlank() || isTestId(clean)) PROD_BANNER_AD_UNIT_ID else clean
  }

  fun sanitizeInterstitialUnitId(candidate: String?, isDebugBuild: Boolean = BuildConfig.DEBUG): String {
    if (isDebugBuild) return TEST_INTERSTITIAL_AD_UNIT_ID
    val clean = candidate?.trim().orEmpty()
    return if (clean.isBlank() || isTestId(clean)) PROD_INTERSTITIAL_AD_UNIT_ID else clean
  }

  fun sanitizeRewardedUnitId(candidate: String?, isDebugBuild: Boolean = BuildConfig.DEBUG): String {
    if (isDebugBuild) return TEST_REWARDED_AD_UNIT_ID
    val clean = candidate?.trim().orEmpty()
    return if (clean.isBlank() || isTestId(clean)) PROD_REWARDED_AD_UNIT_ID else clean
  }

  fun sanitizeNativeUnitId(candidate: String?, isDebugBuild: Boolean = BuildConfig.DEBUG): String {
    if (isDebugBuild) return TEST_NATIVE_AD_UNIT_ID
    val clean = candidate?.trim().orEmpty()
    return if (isTestId(clean)) PROD_NATIVE_AD_UNIT_ID else clean
  }
}
