package com.example.analytics

import android.content.Context
import android.os.Bundle
import com.example.ads.isRobolectricRuntime
import com.example.data.DownloadType
import com.example.data.MediaPlatform
import com.example.data.MediaProbeResult
import com.example.data.MediaType
import com.example.utils.AppLogger
import com.google.firebase.analytics.FirebaseAnalytics
import java.util.EnumMap

enum class AnalyticsConsentLevel {
  GRANTED,
  DENIED,
}

data class AnalyticsConsentState(
  val analyticsStorage: AnalyticsConsentLevel,
  val adStorage: AnalyticsConsentLevel,
  val adUserData: AnalyticsConsentLevel,
  val adPersonalization: AnalyticsConsentLevel,
)

interface AnalyticsBackend {
  fun logEvent(name: String, params: Map<String, String>)
  fun setConsent(consentState: AnalyticsConsentState)
}

class FirebaseAnalyticsBackend(private val appContext: Context) : AnalyticsBackend {

  private val firebaseAnalytics: FirebaseAnalytics? by lazy {
    if (isRobolectricRuntime()) {
      null
    } else {
      runCatching { FirebaseAnalytics.getInstance(appContext) }
        .onFailure { AppLogger.w("Analytics", "FirebaseAnalytics init skipped: ${it.message}") }
        .getOrNull()
    }
  }

  override fun logEvent(name: String, params: Map<String, String>) {
    if (isRobolectricRuntime()) return
    val analytics = firebaseAnalytics ?: return
    val bundle =
      Bundle().apply {
        params.forEach { (key, value) -> putString(key, value) }
      }
    runCatching { analytics.logEvent(name, bundle) }
      .onFailure { AppLogger.w("Analytics", "Failed to log event $name: ${it.message}") }
  }

  override fun setConsent(consentState: AnalyticsConsentState) {
    if (isRobolectricRuntime()) return
    val analytics = firebaseAnalytics ?: return
    val consentMap =
      EnumMap<FirebaseAnalytics.ConsentType, FirebaseAnalytics.ConsentStatus>(
        FirebaseAnalytics.ConsentType::class.java
      ).apply {
        put(FirebaseAnalytics.ConsentType.ANALYTICS_STORAGE, consentState.analyticsStorage.toFirebase())
        put(FirebaseAnalytics.ConsentType.AD_STORAGE, consentState.adStorage.toFirebase())
        put(FirebaseAnalytics.ConsentType.AD_USER_DATA, consentState.adUserData.toFirebase())
        put(FirebaseAnalytics.ConsentType.AD_PERSONALIZATION, consentState.adPersonalization.toFirebase())
      }
    runCatching { analytics.setConsent(consentMap) }
      .onFailure { AppLogger.w("Analytics", "Failed to update Firebase consent: ${it.message}") }
  }

  private fun AnalyticsConsentLevel.toFirebase(): FirebaseAnalytics.ConsentStatus =
    when (this) {
      AnalyticsConsentLevel.GRANTED -> FirebaseAnalytics.ConsentStatus.GRANTED
      AnalyticsConsentLevel.DENIED -> FirebaseAnalytics.ConsentStatus.DENIED
    }
}

/**
 * Privacy-first Firebase Analytics coordinator for StreamVault.
 *
 * - Relies on Firebase automatic events (`first_open`, `session_start`, `user_engagement`, `app_update`).
 * - Logs sanitized download lifecycle events (`download_started`, `download_completed`, `download_failed`)
 *   using strict categorical parameters only (never URLs, filenames, passwords, or PII).
 * - Syncs consent status respectfully with Google UMP (`AdConsentManager`).
 */
class AnalyticsManager(
  private val backend: AnalyticsBackend,
) {
  constructor(context: Context) : this(FirebaseAnalyticsBackend(context.applicationContext))

  fun syncUmpConsent(canRequestAds: Boolean, isPrivacyOptionsRequired: Boolean) {
    val adConsent = if (canRequestAds) AnalyticsConsentLevel.GRANTED else AnalyticsConsentLevel.DENIED
    val analyticsConsent =
      if (canRequestAds || !isPrivacyOptionsRequired) {
        AnalyticsConsentLevel.GRANTED
      } else {
        AnalyticsConsentLevel.DENIED
      }
    backend.setConsent(
      AnalyticsConsentState(
        analyticsStorage = analyticsConsent,
        adStorage = adConsent,
        adUserData = adConsent,
        adPersonalization = adConsent,
      )
    )
  }

  fun logDownloadStarted(
    mediaType: MediaType,
    downloadType: DownloadType,
    probe: MediaProbeResult,
  ) {
    val sourceCategory = classifySourceCategory(probe)
    backend.logEvent(
      EVENT_DOWNLOAD_STARTED,
      mapOf(
        PARAM_MEDIA_TYPE to mediaType.name.lowercase(),
        PARAM_DOWNLOAD_TYPE to downloadType.name.lowercase(),
        PARAM_SOURCE_CATEGORY to sourceCategory,
      ),
    )
  }

  fun logDownloadCompleted(
    mediaType: MediaType,
    downloadType: DownloadType,
    finalBytes: Long,
  ) {
    backend.logEvent(
      EVENT_DOWNLOAD_COMPLETED,
      mapOf(
        PARAM_MEDIA_TYPE to mediaType.name.lowercase(),
        PARAM_DOWNLOAD_TYPE to downloadType.name.lowercase(),
        PARAM_SIZE_BUCKET to classifySizeBucket(finalBytes),
      ),
    )
  }

  fun logDownloadFailed(
    mediaType: MediaType,
    downloadType: DownloadType,
    rawReason: String?,
  ) {
    backend.logEvent(
      EVENT_DOWNLOAD_FAILED,
      mapOf(
        PARAM_MEDIA_TYPE to mediaType.name.lowercase(),
        PARAM_DOWNLOAD_TYPE to downloadType.name.lowercase(),
        PARAM_ERROR_CATEGORY to classifyErrorCategory(rawReason),
      ),
    )
  }

  companion object {
    const val EVENT_DOWNLOAD_STARTED = "download_started"
    const val EVENT_DOWNLOAD_COMPLETED = "download_completed"
    const val EVENT_DOWNLOAD_FAILED = "download_failed"

    const val PARAM_MEDIA_TYPE = "media_type"
    const val PARAM_DOWNLOAD_TYPE = "download_type"
    const val PARAM_SOURCE_CATEGORY = "source_category"
    const val PARAM_SIZE_BUCKET = "size_bucket"
    const val PARAM_ERROR_CATEGORY = "error_category"

    internal fun classifySourceCategory(probe: MediaProbeResult): String =
      when {
        probe.socialPlatformId != null -> "social_${probe.socialPlatformId.name.lowercase()}"
        probe.platform == MediaPlatform.INTERNET_ARCHIVE -> "internet_archive"
        probe.platform == MediaPlatform.HLS_DASH -> "hls_dash"
        probe.platform == MediaPlatform.OPEN_WEB -> "open_web"
        else -> "direct"
      }

    internal fun classifySizeBucket(bytes: Long): String =
      when {
        bytes <= 0L -> "unknown"
        bytes < 10L * 1024L * 1024L -> "under_10mb"
        bytes < 100L * 1024L * 1024L -> "10_to_100mb"
        else -> "over_100mb"
      }

    internal fun classifyErrorCategory(rawReason: String?): String {
      val msg = rawReason?.lowercase().orEmpty()
      return when {
        msg.isBlank() -> "unknown"
        "storage" in msg || "space" in msg || "permission" in msg || "mediastore" in msg || "saving" in msg -> "storage"
        "http" in msg || "status" in msg || "403" in msg || "404" in msg || "500" in msg -> "http_error"
        "timeout" in msg || "connect" in msg || "network" in msg || "dns" in msg || "ssl" in msg || "socket" in msg -> "network"
        "drm" in msg || "unsupported" in msg || "login" in msg -> "unsupported"
        "worker" in msg -> "worker_error"
        else -> "transfer_error"
      }
    }
  }
}
