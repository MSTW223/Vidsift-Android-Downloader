package com.example.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ads.AdConfig
import com.example.data.AppLanguage
import com.example.data.AppSettings
import com.example.data.AppThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "streamvault_settings")

class SettingsRepository(private val context: Context) {

  private object Keys {
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val LANGUAGE = stringPreferencesKey("language")
    val MAX_CONCURRENT = intPreferencesKey("max_concurrent")
    val WIFI_ONLY = booleanPreferencesKey("wifi_only")
    val SAF_FOLDER_URI = stringPreferencesKey("saf_folder_uri")
    val SAF_FOLDER_NAME = stringPreferencesKey("saf_folder_name")
    val USE_SYSTEM_DM = booleanPreferencesKey("use_system_dm")
    val BROWSER_AUTO_DETECT = booleanPreferencesKey("browser_auto_detect")
    val BANNER_AD_UNIT = stringPreferencesKey("banner_ad_unit")
    val INTERSTITIAL_AD_UNIT = stringPreferencesKey("interstitial_ad_unit")
    val REWARDED_AD_UNIT = stringPreferencesKey("rewarded_ad_unit")
    val NATIVE_AD_UNIT = stringPreferencesKey("native_ad_unit")
  }

  val settings: Flow<AppSettings> =
    context.settingsDataStore.data.map { prefs ->
      AppSettings(
        themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
          ?: AppThemeMode.DARK,
        language = prefs[Keys.LANGUAGE]?.let { runCatching { AppLanguage.valueOf(it) }.getOrNull() }
          ?: AppLanguage.SYSTEM,
        maxSimultaneousDownloads = (prefs[Keys.MAX_CONCURRENT] ?: 2).coerceIn(1, 5),
        wifiOnlyDownloads = prefs[Keys.WIFI_ONLY] ?: false,
        safFolderUri = prefs[Keys.SAF_FOLDER_URI],
        safFolderDisplayName = prefs[Keys.SAF_FOLDER_NAME],
        useSystemDownloadManager = prefs[Keys.USE_SYSTEM_DM] ?: false,
        browserAutoDetectMedia = prefs[Keys.BROWSER_AUTO_DETECT] ?: true,
        bannerAdUnitId = AdConfig.sanitizeBannerUnitId(prefs[Keys.BANNER_AD_UNIT]),
        interstitialAdUnitId = AdConfig.sanitizeInterstitialUnitId(prefs[Keys.INTERSTITIAL_AD_UNIT]),
        rewardedAdUnitId = AdConfig.sanitizeRewardedUnitId(prefs[Keys.REWARDED_AD_UNIT]),
        nativeAdUnitId = AdConfig.sanitizeNativeUnitId(prefs[Keys.NATIVE_AD_UNIT]),
      )
    }

  suspend fun setThemeMode(mode: AppThemeMode) {
    context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
  }

  suspend fun setLanguage(language: AppLanguage) {
    context.settingsDataStore.edit { it[Keys.LANGUAGE] = language.name }
  }

  suspend fun setMaxSimultaneousDownloads(max: Int) {
    context.settingsDataStore.edit { it[Keys.MAX_CONCURRENT] = max.coerceIn(1, 5) }
  }

  suspend fun setWifiOnlyDownloads(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.WIFI_ONLY] = enabled }
  }

  suspend fun setSafFolder(uri: String?, displayName: String?) {
    context.settingsDataStore.edit {
      if (uri == null) {
        it.remove(Keys.SAF_FOLDER_URI)
        it.remove(Keys.SAF_FOLDER_NAME)
      } else {
        it[Keys.SAF_FOLDER_URI] = uri
        if (displayName != null) it[Keys.SAF_FOLDER_NAME] = displayName
      }
    }
  }

  suspend fun setUseSystemDownloadManager(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.USE_SYSTEM_DM] = enabled }
  }

  suspend fun setBrowserAutoDetectMedia(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.BROWSER_AUTO_DETECT] = enabled }
  }

  suspend fun setCustomAdUnits(
    banner: String,
    interstitial: String,
    nativeUnit: String,
    rewarded: String = "",
  ) {
    context.settingsDataStore.edit {
      if (banner.isNotBlank()) it[Keys.BANNER_AD_UNIT] = banner.trim()
      if (interstitial.isNotBlank()) it[Keys.INTERSTITIAL_AD_UNIT] = interstitial.trim()
      if (rewarded.isNotBlank()) it[Keys.REWARDED_AD_UNIT] = rewarded.trim()
      if (nativeUnit.isNotBlank()) it[Keys.NATIVE_AD_UNIT] = nativeUnit.trim()
    }
  }
}
