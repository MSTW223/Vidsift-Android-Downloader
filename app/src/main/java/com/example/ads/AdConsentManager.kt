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

class AdConsentManager(
  private val appContext: Context,
  private val onConsentUpdated: ((canRequestAds: Boolean, privacyOptionsRequired: Boolean) -> Unit)? = null,
) {

  private val consentInformation: ConsentInformation? by lazy {
    if (isRobolectricRuntime()) null else UserMessagingPlatform.getConsentInformation(appContext)
  }

  private val isMobileAdsInitialized = AtomicBoolean(false)

  private val _canRequestAds = MutableStateFlow(false)
  val canRequestAds: StateFlow<Boolean> = _canRequestAds.asStateFlow()

  private val _isPrivacyOptionsRequired = MutableStateFlow(false)
  val isPrivacyOptionsRequired: StateFlow<Boolean> = _isPrivacyOptionsRequired.asStateFlow()

  private val _consentFlowCompleted = MutableStateFlow(false)
  val consentFlowCompleted: StateFlow<Boolean> = _consentFlowCompleted.asStateFlow()

  fun gatherConsentAndInitialize(activity: Activity) {
    if (isRobolectricRuntime()) {
      _consentFlowCompleted.value = true
      return
    }
    val info = consentInformation ?: return

    val params =
      ConsentRequestParameters.Builder()
        .setTagForUnderAgeOfConsent(false)
        .build()

    info.requestConsentInfoUpdate(
      activity,
      params,
      {
        UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { loadAndShowError ->
          if (loadAndShowError != null) {
            AppLogger.w("AdConsent", "Consent form warning: ${loadAndShowError.message}")
          }
          _consentFlowCompleted.value = true
          refreshStateAndInitAds()
        }
      },
      { requestConsentError ->
        AppLogger.w("AdConsent", "Consent info update unavailable: ${requestConsentError.message}")
        _consentFlowCompleted.value = true
        refreshStateAndInitAds()
      },
    )

    // Respect cached consent state from previous sessions without overriding denied consent
    refreshStateAndInitAds()
  }

  fun showPrivacyOptionsForm(activity: Activity, onDismissed: () -> Unit = {}) {
    if (isRobolectricRuntime()) {
      onDismissed()
      return
    }
    UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError ->
      if (formError != null) {
        AppLogger.w("AdConsent", "Privacy options error: ${formError.message}")
      }
      refreshStateAndInitAds()
      onDismissed()
    }
  }

  internal fun setConsentStateForTest(canRequest: Boolean, privacyOptionsRequired: Boolean = false) {
    _canRequestAds.value = canRequest
    _isPrivacyOptionsRequired.value = privacyOptionsRequired
    _consentFlowCompleted.value = true
    onConsentUpdated?.invoke(canRequest, privacyOptionsRequired)
  }

  private fun refreshStateAndInitAds() {
    val info = consentInformation ?: return
    val allowed = info.canRequestAds()
    val privacyRequired =
      info.privacyOptionsRequirementStatus ==
        ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
    _canRequestAds.value = allowed
    _isPrivacyOptionsRequired.value = privacyRequired
    onConsentUpdated?.invoke(allowed, privacyRequired)

    if (allowed && !isRobolectricRuntime() && !isMobileAdsInitialized.getAndSet(true)) {
      MobileAds.initialize(appContext) {
        AppLogger.d("AdMob", "Google Mobile Ads SDK initialized")
      }
    }
  }
}
