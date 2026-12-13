package com.example.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.StreamVaultApplication
import com.example.ads.AdUiState
import com.example.ads.RewardType
import com.example.ads.RewardedAdOutcome
import com.example.data.AppLanguage
import com.example.data.AppSettings
import com.example.data.AppThemeMode
import com.example.data.BookmarkRecord
import com.example.data.DownloadRecord
import com.example.data.EnqueueOutcome
import com.example.data.FileSortField
import com.example.data.LocalMediaFile
import com.example.data.MediaFormatOption
import com.example.data.MediaPlatform
import com.example.data.MediaProbeResult
import com.example.data.ProbeFailureKind
import com.example.network.UrlNormalizer
import com.example.platforms.OAuthCallbackResult
import com.example.platforms.OAuthLaunchResult
import com.example.platforms.PlatformAccountState
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.SocialPlatformId
import com.example.utils.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ProbeUiState {
  data object Idle : ProbeUiState
  data class Loading(val url: String) : ProbeUiState
  data class Success(val result: MediaProbeResult) : ProbeUiState
  data class Error(
    val url: String,
    val message: String,
    val failureKind: ProbeFailureKind? = null,
    val title: String? = null,
    val thumbnailUrl: String? = null,
    val resolvedUrl: String? = null,
    val requiresBrowserFallback: Boolean = false,
    val platform: MediaPlatform? = null,
    val socialPlatformId: SocialPlatformId? = null,
    val capability: PlatformDownloadCapability? = null,
    val author: String? = null,
    val canOpenOriginalPlatform: Boolean = false,
  ) : ProbeUiState
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
  private val container = (application as StreamVaultApplication).container
  val adConsentManager = container.adConsentManager
  val interstitialAdManager = container.interstitialAdManager
  val rewardManager = container.rewardManager
  val adManager = container.adManager
  val storageManager = container.storageManager

  val adUiState: StateFlow<AdUiState> = adManager.uiState

  val settings: StateFlow<AppSettings> =
    container.settingsRepository.settings.stateIn(
      scope = viewModelScope,
      started = SharingStarted.Eagerly,
      initialValue = AppSettings(),
    )

  val downloads: StateFlow<List<DownloadRecord>> =
    container.downloadRepository.downloads.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList(),
    )

  val bookmarks: StateFlow<List<BookmarkRecord>> =
    container.bookmarkRepository.bookmarks.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList(),
    )

  val platformAccounts: StateFlow<Map<SocialPlatformId, PlatformAccountState>> =
    container.platformAuthManager.accountStates

  private val _probeState = MutableStateFlow<ProbeUiState>(ProbeUiState.Idle)
  val probeState: StateFlow<ProbeUiState> = _probeState.asStateFlow()

  private val _localFiles = MutableStateFlow<List<LocalMediaFile>>(emptyList())
  val localFiles: StateFlow<List<LocalMediaFile>> = _localFiles.asStateFlow()

  private val _fileSortField = MutableStateFlow(FileSortField.DATE)
  val fileSortField: StateFlow<FileSortField> = _fileSortField.asStateFlow()

  private val _fileSortAsc = MutableStateFlow(false)
  val fileSortAsc: StateFlow<Boolean> = _fileSortAsc.asStateFlow()

  private val _duplicatePrompt = MutableStateFlow<Pair<MediaProbeResult, MediaFormatOption>?>(null)
  val duplicatePrompt: StateFlow<Pair<MediaProbeResult, MediaFormatOption>?> = _duplicatePrompt.asStateFlow()

  private val _pendingCustomFilename = MutableStateFlow<String?>(null)

  private val _snackMessage = MutableStateFlow<String?>(null)
  val snackMessage: StateFlow<String?> = _snackMessage.asStateFlow()

  init {
    refreshLocalFiles()
    runCatching { container.platformAuthManager.refreshAccountStates() }
    adManager.refreshRewardExpirations()
    viewModelScope.launch {
      adManager.uiState
        .map { it.rewardState.activeRewards.isNotEmpty() }
        .distinctUntilChanged()
        .collectLatest { hasActive ->
          while (hasActive) {
            kotlinx.coroutines.delay(30_000L)
            adManager.refreshRewardExpirations()
          }
        }
    }
  }

  fun showRewardedBoost(activity: Activity, rewardType: RewardType) {
    adManager.showRewardedBoostAd(
      activity = activity,
      rewardType = rewardType,
      rewardedUnitId = settings.value.rewardedAdUnitId,
    ) { outcome ->
      val app = getApplication<Application>()
      when (outcome) {
        is RewardedAdOutcome.RewardGranted -> {
          if (rewardType == RewardType.EXTRA_CONCURRENT_DOWNLOADS || rewardType == RewardType.QUEUE_PRIORITY) {
            viewModelScope.launch { container.downloadRepository.promoteQueuedDownloads() }
          }
          _snackMessage.value = app.getString(R.string.reward_unlocked_toast)
        }
        RewardedAdOutcome.DismissedWithoutReward -> {
          _snackMessage.value = app.getString(R.string.reward_not_earned_toast)
        }
        is RewardedAdOutcome.Failed -> {
          _snackMessage.value = app.getString(R.string.reward_unavailable_toast)
        }
      }
    }
  }

  fun refreshRewards() {
    adManager.refreshRewardExpirations()
  }

  fun clearSnack() {
    _snackMessage.value = null
  }

  fun showMessage(msg: String) {
    _snackMessage.value = msg
  }

  fun probeUrl(url: String) {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return
    viewModelScope.launch {
      _probeState.value = ProbeUiState.Loading(trimmed)
      try {
        val result = container.probeService.probeUrl(trimmed)
        _probeState.value =
          if (result.isSupported && result.formats.isNotEmpty() && !result.isDrmProtected) {
            ProbeUiState.Success(result)
          } else {
            ProbeUiState.Error(
              url = result.sourceUrl.ifBlank { trimmed },
              message = result.unsupportedReason ?: "Unsupported media source",
              failureKind = result.failureKind,
              title = result.title.takeIf { it.isNotBlank() && it != result.sourceUrl },
              thumbnailUrl = result.thumbnailUrl,
              resolvedUrl = result.resolvedUrl,
              requiresBrowserFallback = result.requiresBrowserFallback,
              platform = result.platform,
              socialPlatformId = result.socialPlatformId,
              capability = result.capability,
              author = result.author,
              canOpenOriginalPlatform = result.canOpenOriginalPlatform,
            )
          }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        AppLogger.e("MainViewModel", "probeUrl failed for ${UrlNormalizer.redactUrlForLog(trimmed)}", e)
        _probeState.value =
          ProbeUiState.Error(
            url = trimmed,
            message = "Could not inspect link safely: ${e.message ?: e.javaClass.simpleName}",
            failureKind = ProbeFailureKind.UNAVAILABLE,
            resolvedUrl = trimmed,
            requiresBrowserFallback = true,
            capability = PlatformDownloadCapability.TemporarilyUnavailable,
            canOpenOriginalPlatform = true,
          )
      }
    }
  }

  fun resetProbe() {
    _probeState.value = ProbeUiState.Idle
  }

  fun startPlatformLogin(platform: SocialPlatformId): OAuthLaunchResult {
    return container.platformAuthManager.startOfficialLogin(platform)
  }

  fun handleOAuthCallback(uri: Uri) {
    viewModelScope.launch {
      try {
        when (val res = container.platformAuthManager.handleOAuthCallback(uri)) {
          is OAuthCallbackResult.Connected -> {
            _snackMessage.value = "Connected: ${res.displayName}"
          }
          is OAuthCallbackResult.Failed -> {
            _snackMessage.value = res.reason
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        AppLogger.e("MainViewModel", "OAuth callback failed", e)
        _snackMessage.value = "Sign-in callback error: ${e.message ?: e.javaClass.simpleName}"
      }
    }
  }

  fun onAuthBrowserReturned() {
    viewModelScope.launch {
      delay(300L)
      val abortedPlatform = container.platformAuthManager.cancelPendingAuthIfAborted()
      if (abortedPlatform != null) {
        _snackMessage.value = "${abortedPlatform.name} sign-in cancelled before completion."
      }
    }
  }

  fun disconnectPlatform(platform: SocialPlatformId) {
    viewModelScope.launch {
      try {
        val result = container.platformAuthManager.disconnect(platform)
        if (!result.skippedBecauseInProgress) {
          _snackMessage.value = result.message
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        AppLogger.e("MainViewModel", "Disconnect failed", e)
        _snackMessage.value = "Disconnect failed: ${e.message ?: e.javaClass.simpleName}"
      }
    }
  }

  fun refreshPlatformAccounts() {
    container.platformAuthManager.refreshAccountStates()
  }

  fun startDownload(
    probe: MediaProbeResult,
    format: MediaFormatOption,
    customFilename: String? = null,
    allowDuplicate: Boolean = false,
    onEnqueued: (Long) -> Unit = {},
  ) {
    if (!probe.isSupported ||
      probe.isDrmProtected ||
      (probe.capability != null && probe.capability != PlatformDownloadCapability.Supported) ||
      probe.formats.isEmpty()
    ) {
      _snackMessage.value = probe.unsupportedReason ?: "This link does not have an authorized downloadable stream"
      return
    }
    viewModelScope.launch {
      try {
        _pendingCustomFilename.value = customFilename
        when (
          val outcome =
            container.downloadRepository.enqueueDownload(
              probe = probe,
              format = format,
              customFileName = customFilename,
              allowDuplicate = allowDuplicate,
            )
        ) {
          is EnqueueOutcome.Enqueued -> {
            _duplicatePrompt.value = null
            _snackMessage.value = "Queued: ${format.resolutionLabel}"
            onEnqueued(outcome.downloadId)
          }
          is EnqueueOutcome.DuplicateFound -> {
            _duplicatePrompt.value = probe to format
          }
          is EnqueueOutcome.Error -> {
            _snackMessage.value = outcome.message
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        AppLogger.e("MainViewModel", "startDownload failed", e)
        _snackMessage.value = "Could not start download: ${e.message ?: e.javaClass.simpleName}"
      }
    }
  }

  fun dismissDuplicatePrompt() {
    _duplicatePrompt.value = null
  }

  fun confirmDuplicateDownload(onEnqueued: (Long) -> Unit = {}) {
    val pair = _duplicatePrompt.value ?: return
    startDownload(
      probe = pair.first,
      format = pair.second,
      customFilename = _pendingCustomFilename.value,
      allowDuplicate = true,
      onEnqueued = onEnqueued,
    )
  }

  fun pauseDownload(id: Long) {
    viewModelScope.launch {
      runCatching { container.downloadRepository.pauseDownload(id) }
        .onFailure { AppLogger.w("MainViewModel", "pauseDownload failed: ${it.message}") }
    }
  }

  fun resumeDownload(id: Long) {
    viewModelScope.launch {
      runCatching { container.downloadRepository.resumeDownload(id) }
        .onFailure { AppLogger.w("MainViewModel", "resumeDownload failed: ${it.message}") }
    }
  }

  fun retryDownload(id: Long) {
    viewModelScope.launch {
      runCatching { container.downloadRepository.retryDownload(id) }
        .onFailure { AppLogger.w("MainViewModel", "retryDownload failed: ${it.message}") }
    }
  }

  fun cancelDownload(id: Long) {
    viewModelScope.launch {
      runCatching { container.downloadRepository.cancelDownload(id) }
        .onFailure { AppLogger.w("MainViewModel", "cancelDownload failed: ${it.message}") }
    }
  }

  fun deleteDownloadRecord(id: Long, deleteOutputFile: Boolean = false) {
    viewModelScope.launch {
      runCatching { container.downloadRepository.deleteDownloadRecord(id, deleteOutputFile) }
        .onFailure { AppLogger.w("MainViewModel", "deleteDownloadRecord failed: ${it.message}") }
      refreshLocalFiles()
    }
  }

  fun clearHistory() {
    viewModelScope.launch {
      runCatching { container.downloadRepository.clearHistory() }
    }
  }

  fun refreshLocalFiles(
    sortField: FileSortField = _fileSortField.value,
    ascending: Boolean = _fileSortAsc.value,
  ) {
    _fileSortField.value = sortField
    _fileSortAsc.value = ascending
    viewModelScope.launch {
      runCatching {
        storageManager.listMediaFiles(
          safFolderUri = settings.value.safFolderUri,
          sortField = sortField,
          ascending = ascending,
        )
      }.onSuccess { files ->
        _localFiles.value = files
      }.onFailure { err ->
        if (err is CancellationException) throw err
        AppLogger.w("MainViewModel", "refreshLocalFiles failed: ${err.message}")
      }
    }
  }

  fun deleteLocalFile(file: LocalMediaFile) {
    viewModelScope.launch {
      runCatching { storageManager.deleteMediaFile(file) }
      refreshLocalFiles()
    }
  }

  fun openExternalIntent(uriString: String, mimeType: String): Intent =
    storageManager.createOpenExternalIntent(uriString, mimeType)

  fun shareMediaIntent(uriString: String, mimeType: String, title: String): Intent =
    storageManager.createShareIntent(uriString, mimeType, title)

  fun addBookmark(title: String, url: String) {
    viewModelScope.launch { runCatching { container.bookmarkRepository.addBookmark(title, url) } }
  }

  fun removeBookmark(id: Long) {
    viewModelScope.launch { runCatching { container.bookmarkRepository.removeBookmark(id) } }
  }

  fun setThemeMode(mode: AppThemeMode) {
    viewModelScope.launch { container.settingsRepository.setThemeMode(mode) }
  }

  fun setLanguage(language: AppLanguage) {
    viewModelScope.launch { container.settingsRepository.setLanguage(language) }
  }

  fun setMaxSimultaneousDownloads(max: Int) {
    viewModelScope.launch { container.settingsRepository.setMaxSimultaneousDownloads(max) }
  }

  fun setWifiOnlyDownloads(enabled: Boolean) {
    viewModelScope.launch { container.settingsRepository.setWifiOnlyDownloads(enabled) }
  }

  fun setSafFolder(uri: String?, displayName: String?) {
    viewModelScope.launch {
      container.settingsRepository.setSafFolder(uri, displayName)
      refreshLocalFiles()
    }
  }

  fun setUseSystemDownloadManager(enabled: Boolean) {
    viewModelScope.launch { container.settingsRepository.setUseSystemDownloadManager(enabled) }
  }

  fun setBrowserAutoDetectMedia(enabled: Boolean) {
    viewModelScope.launch { container.settingsRepository.setBrowserAutoDetectMedia(enabled) }
  }

  fun setCustomAdUnits(banner: String, interstitial: String, nativeUnit: String, rewarded: String = "") {
    viewModelScope.launch {
      container.settingsRepository.setCustomAdUnits(banner, interstitial, nativeUnit, rewarded)
      _snackMessage.value = "AdMob Unit IDs updated"
    }
  }
}
