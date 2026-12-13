package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.ads.AdUiState
import com.example.ads.OptionalRewardBoostsCard
import com.example.ads.RewardConfirmationDialog
import com.example.ads.RewardType
import com.example.data.AppLanguage
import com.example.data.AppSettings
import com.example.data.AppThemeMode
import com.example.utils.AppLogger
import com.example.utils.FormatUtils
import com.example.utils.StorageSpaceUtils
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
  settings: AppSettings,
  isPrivacyOptionsRequired: Boolean,
  onSetThemeMode: (AppThemeMode) -> Unit,
  onSetLanguage: (AppLanguage) -> Unit,
  onSetMaxSimultaneous: (Int) -> Unit,
  onSetWifiOnly: (Boolean) -> Unit,
  onSetUseSystemDm: (Boolean) -> Unit,
  onSetBrowserAutoDetect: (Boolean) -> Unit,
  onSetSafFolder: (String?, String?) -> Unit,
  onSetCustomAdUnits: (String, String, String, String) -> Unit,
  onOpenPrivacyOptions: (Activity) -> Unit,
  onOpenConnectedAccounts: () -> Unit = {},
  adUiState: AdUiState = AdUiState(),
  onRequestReward: (RewardType) -> Unit = {},
) {
  val context = LocalContext.current
  val activity = context as? Activity
  val logs by AppLogger.logs.collectAsStateWithLifecycle()

  var bannerUnit by remember(settings.bannerAdUnitId) { mutableStateOf(settings.bannerAdUnitId) }
  var interstitialUnit by remember(settings.interstitialAdUnitId) { mutableStateOf(settings.interstitialAdUnitId) }
  var rewardedUnit by remember(settings.rewardedAdUnitId) { mutableStateOf(settings.rewardedAdUnitId) }
  var nativeUnit by remember(settings.nativeAdUnitId) { mutableStateOf(settings.nativeAdUnitId) }
  var pendingConfirmReward by remember { mutableStateOf<RewardType?>(null) }

  var hasNotifPerm by remember {
    mutableStateOf(
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      } else {
        true
      }
    )
  }

  val notifLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasNotifPerm = granted
    }

  val safLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
      if (uri != null) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        val name = DocumentFile.fromTreeUri(context, uri)?.name ?: uri.lastPathSegment
        onSetSafFolder(uri.toString(), name)
      }
    }

  val freeSpaceText = remember { FormatUtils.formatBytes(StorageSpaceUtils.getAvailableBytes(context)) }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineSmall)
    }

    // Appearance & Language (with Full Arabic RTL support)
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(stringResource(R.string.settings_appearance), style = MaterialTheme.typography.titleMedium)

          Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.labelLarge)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
              AppThemeMode.SYSTEM to R.string.settings_theme_system,
              AppThemeMode.DARK to R.string.settings_theme_dark,
              AppThemeMode.LIGHT to R.string.settings_theme_light,
            ).forEach { (mode, labelId) ->
              FilterChip(
                selected = settings.themeMode == mode,
                onClick = { onSetThemeMode(mode) },
                label = { Text(stringResource(labelId)) },
                modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}"),
              )
            }
          }

          Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.labelLarge)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
              AppLanguage.SYSTEM to R.string.settings_lang_system,
              AppLanguage.ENGLISH to R.string.settings_lang_en,
              AppLanguage.ARABIC to R.string.settings_lang_ar,
            ).forEach { (lang, labelId) ->
              FilterChip(
                selected = settings.language == lang,
                onClick = { onSetLanguage(lang) },
                label = { Text(stringResource(labelId)) },
                modifier = Modifier.testTag("lang_chip_${lang.name.lowercase()}"),
              )
            }
          }
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(stringResource(R.string.nav_connected_accounts), style = MaterialTheme.typography.titleMedium)
          Text(
            text = stringResource(R.string.accounts_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedButton(
            onClick = onOpenConnectedAccounts,
            modifier = Modifier.fillMaxWidth().testTag("settings_connected_accounts_btn"),
          ) {
            Text(stringResource(R.string.nav_connected_accounts))
          }
        }
      }
    }

    // Download Engine & Storage
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(stringResource(R.string.settings_downloads), style = MaterialTheme.typography.titleMedium)
          Text(
            text = stringResource(R.string.settings_storage_free, freeSpaceText),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
          )

          Text(
            text = stringResource(R.string.settings_max_concurrent, settings.maxSimultaneousDownloads),
            style = MaterialTheme.typography.bodyLarge,
          )
          Slider(
            value = settings.maxSimultaneousDownloads.toFloat(),
            onValueChange = { onSetMaxSimultaneous(it.roundToInt().coerceIn(1, 5)) },
            valueRange = 1f..5f,
            steps = 3,
          )

          SettingToggleRow(
            title = stringResource(R.string.settings_wifi_only),
            subtitle = stringResource(R.string.settings_wifi_only_sub),
            checked = settings.wifiOnlyDownloads,
            onCheckedChange = onSetWifiOnly,
          )

          SettingToggleRow(
            title = stringResource(R.string.settings_system_dm),
            subtitle = stringResource(R.string.settings_system_dm_sub),
            checked = settings.useSystemDownloadManager,
            onCheckedChange = onSetUseSystemDm,
          )

          SettingToggleRow(
            title = stringResource(R.string.settings_browser_detect),
            subtitle = null,
            checked = settings.browserAutoDetectMedia,
            onCheckedChange = onSetBrowserAutoDetect,
          )

          Text(stringResource(R.string.settings_storage_folder), style = MaterialTheme.typography.labelLarge)
          Text(
            text = settings.safFolderDisplayName ?: stringResource(R.string.files_folder_default),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { safLauncher.launch(null) }) {
              Text(stringResource(R.string.files_change_folder))
            }
            if (settings.safFolderUri != null) {
              TextButton(onClick = { onSetSafFolder(null, null) }) {
                Text(stringResource(R.string.settings_reset_folder))
              }
            }
          }

          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPerm) {
            Button(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
              Text(stringResource(R.string.settings_notif_grant))
            }
          }
        }
      }
    }

    // Optional Rewarded Boosts
    item {
      OptionalRewardBoostsCard(
        rewardState = adUiState.rewardState,
        rewardedAdState = adUiState.rewardedAdState,
        canRequestAds = adUiState.canRequestAds,
        isPremiumAdFree = adUiState.isPremiumAdFree,
        onRequestUnlock = { rewardType -> pendingConfirmReward = rewardType },
      )
    }

    // AdMob & Privacy Consent (UMP)
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(stringResource(R.string.settings_ads_privacy), style = MaterialTheme.typography.titleMedium)

          Text(
            text =
              if (BuildConfig.DEBUG) stringResource(R.string.settings_ad_mode_test)
              else stringResource(R.string.settings_ad_mode_prod),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("settings_ad_mode_label"),
          )

          Text(
            text =
              if (adUiState.canRequestAds) stringResource(R.string.settings_privacy_status_ready)
              else stringResource(R.string.settings_privacy_status_restricted),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          if (isPrivacyOptionsRequired && activity != null) {
            OutlinedButton(
              onClick = { onOpenPrivacyOptions(activity) },
              modifier = Modifier.testTag("settings_privacy_options_btn"),
            ) {
              Text(stringResource(R.string.settings_privacy_options))
            }
          }

          if (BuildConfig.DEBUG) {
            Text(
              text = stringResource(R.string.settings_ad_units_debug_note),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          OutlinedTextField(
            value = bannerUnit,
            onValueChange = { if (!BuildConfig.DEBUG) bannerUnit = it },
            readOnly = BuildConfig.DEBUG,
            label = { Text("Banner Ad Unit ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = interstitialUnit,
            onValueChange = { if (!BuildConfig.DEBUG) interstitialUnit = it },
            readOnly = BuildConfig.DEBUG,
            label = { Text("Interstitial Ad Unit ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = rewardedUnit,
            onValueChange = { if (!BuildConfig.DEBUG) rewardedUnit = it },
            readOnly = BuildConfig.DEBUG,
            label = { Text(stringResource(R.string.settings_rewarded_unit_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = nativeUnit,
            onValueChange = { if (!BuildConfig.DEBUG) nativeUnit = it },
            readOnly = BuildConfig.DEBUG,
            label = { Text("Native Ad Unit ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          if (!BuildConfig.DEBUG) {
            Button(onClick = { onSetCustomAdUnits(bannerUnit, interstitialUnit, nativeUnit, rewardedUnit) }) {
              Text(stringResource(R.string.settings_save_ad_units))
            }
          }
        }
      }
    }

    // Legal & Supported Sources
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(stringResource(R.string.settings_legal_title), style = MaterialTheme.typography.titleMedium)
          Text(
            text = stringResource(R.string.settings_legal_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    // Engine Diagnostics Logs
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(stringResource(R.string.settings_diagnostics), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { AppLogger.clear() }) { Text(stringResource(R.string.history_clear_all)) }
          }
          val recent = logs.takeLast(8).reversed()
          if (recent.isEmpty()) {
            Text("—", style = MaterialTheme.typography.labelSmall)
          } else {
            recent.forEach { entry ->
              Text(
                text = "[${entry.formattedTime()}] ${entry.level}/${entry.tag}: ${entry.message}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }

  pendingConfirmReward?.let { rewardType ->
    RewardConfirmationDialog(
      rewardType = rewardType,
      onConfirmWatch = {
        pendingConfirmReward = null
        onRequestReward(rewardType)
      },
      onDismiss = { pendingConfirmReward = null },
    )
  }
}

@Composable
private fun SettingToggleRow(
  title: String,
  subtitle: String?,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      if (!subtitle.isNullOrBlank()) {
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}
