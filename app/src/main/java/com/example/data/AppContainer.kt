package com.example.data

import android.content.Context
import com.example.ads.AdConsentManager
import com.example.ads.AdManager
import com.example.ads.InterstitialAdManager
import com.example.ads.RewardManager
import com.example.ads.RewardedAdManager
import com.example.analytics.AnalyticsManager
import com.example.database.StreamVaultDatabase
import com.example.downloader.DownloadEngine
import com.example.downloader.DownloadNotificationManager
import com.example.downloader.SystemDownloadManagerHelper
import com.example.network.MediaProbeService
import com.example.settings.SettingsRepository
import com.example.storage.MediaStorageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(private val appContext: Context) {

  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  val database: StreamVaultDatabase by lazy { StreamVaultDatabase.build(appContext) }
  val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }
  val storageManager: MediaStorageManager by lazy { MediaStorageManager(appContext) }
  val notificationManager: DownloadNotificationManager by lazy { DownloadNotificationManager(appContext) }
  val systemDownloadManagerHelper: SystemDownloadManagerHelper by lazy { SystemDownloadManagerHelper(appContext) }
  val encryptedTokenVault: com.example.platforms.EncryptedTokenVault by lazy {
    com.example.platforms.EncryptedTokenVault(appContext)
  }
  val platformAuthManager: com.example.platforms.PlatformAuthenticationManager by lazy {
    com.example.platforms.PlatformAuthenticationManager(appContext, encryptedTokenVault)
  }
  val socialPlatformRegistry: com.example.platforms.SocialPlatformRegistry by lazy {
    com.example.platforms.SocialPlatformRegistry(platformAuthManager)
  }
  val probeService: MediaProbeService by lazy { MediaProbeService(socialRegistry = socialPlatformRegistry) }
  val downloadEngine: DownloadEngine by lazy { DownloadEngine(appContext) }

  val analyticsManager: AnalyticsManager by lazy { AnalyticsManager(appContext) }
  val rewardManager: RewardManager by lazy { RewardManager(appContext) }

  val downloadRepository: DownloadRepository by lazy {
    DownloadRepository(
      context = appContext,
      downloadDao = database.downloadDao(),
      storageManager = storageManager,
      settingsRepository = settingsRepository,
      systemDownloadManagerHelper = systemDownloadManagerHelper,
      rewardManager = rewardManager,
      analyticsManager = analyticsManager,
    )
  }

  val bookmarkRepository: BookmarkRepository by lazy {
    BookmarkRepository(database.bookmarkDao())
  }

  val adConsentManager: AdConsentManager by lazy {
    AdConsentManager(appContext) { canRequestAds, privacyRequired ->
      analyticsManager.syncUmpConsent(canRequestAds, privacyRequired)
    }
  }
  val interstitialAdManager: InterstitialAdManager by lazy { InterstitialAdManager(appContext, adConsentManager) }
  val rewardedAdManager: RewardedAdManager by lazy {
    RewardedAdManager(appContext, adConsentManager, rewardManager)
  }
  val adManager: AdManager by lazy {
    AdManager(
      consentManager = adConsentManager,
      rewardManager = rewardManager,
      interstitialAdManager = interstitialAdManager,
      rewardedAdManager = rewardedAdManager,
    )
  }

  fun initializeOnAppStart() {
    notificationManager.ensureChannels()
    appScope.launch {
      downloadRepository.recoverInterruptedDownloads()
      bookmarkRepository.ensureDefaultBookmarks()
    }
  }
}
