package com.example.ads

import android.app.Activity
import android.content.Context
import com.example.utils.AppLogger
import com.google.android.gms.ads.MobileAds
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

class AdConsentManager(private val appContext: Context) {

  private val consentInformation: ConsentInformation =
    UserMessagingPlatform.getConsentInformation(appContext)

  private val isMobileAdsInitialized = AtomicBoolean(false)

  private val _canRequestAds = MutableStateFlow(false)
  val canRequestAds: StateFlow<Boolean> = _canRequestAds.asStateFlow()

  private val _isPrivacyOptionsRequired = MutableStateFlow(false)
  val isPrivacyOptionsRequired: StateFlow<Boolean> = _isPrivacyOptionsRequired.asStateFlow()

  fun gatherConsentAndInitialize(activity: Activity) {
    val params =
      ConsentRequestParameters.Builder()
        .setTagForUnderAgeOfConsent(false)
        .build()

    consentInformation.requestConsentInfoUpdate(
      activity,
      params,
      {
        UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { loadAndShowError ->
          if (loadAndShowError != null) {
            AppLogger.w("AdConsent", "Consent form warning: ${loadAndShowError.message}")
          }
          refreshStateAndInitAds()
        }
      },
      { requestConsentError ->
        AppLogger.w("AdConsent", "Consent info update unavailable: ${requestConsentError.message}")
        refreshStateAndInitAds()
      },
    )
    // Also check cached consent from previous session
    refreshStateAndInitAds()
  }

  fun showPrivacyOptionsForm(activity: Activity, onDismissed: () -> Unit = {}) {
    UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError ->
      if (formError != null) {
        AppLogger.w("AdConsent", "Privacy options error: ${formError.message}")
      }
      refreshStateAndInitAds()
      onDismissed()
    }
  }

  private fun refreshStateAndInitAds() {
    val allowed = consentInformation.canRequestAds()
    _canRequestAds.value = allowed
    _isPrivacyOptionsRequired.value =
      consentInformation.privacyOptionsRequirementStatus ==
        ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    if (allowed && !isMobileAdsInitialized.getAndSet(true)) {
      MobileAds.initialize(appContext) {
        AppLogger.d("AdMob", "Google Mobile Ads SDK initialized")
      }
    }
  }
}
