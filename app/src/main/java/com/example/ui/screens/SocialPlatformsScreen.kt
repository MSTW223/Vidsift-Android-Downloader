package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.DownloadRecord
import com.example.data.DownloadStatus
import com.example.data.MediaFormatOption
import com.example.data.MediaProbeResult
import com.example.platforms.PlatformAccountState
import com.example.platforms.PlatformDescriptor
import com.example.platforms.PlatformDetector
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.SocialPlatformId
import com.example.ui.ProbeUiState
import com.example.utils.FormatUtils

@Composable
fun SocialPlatformsScreen(
  initialUrl: String?,
  probeState: ProbeUiState,
  duplicatePrompt: Pair<MediaProbeResult, MediaFormatOption>?,
  platformAccounts: Map<SocialPlatformId, PlatformAccountState>,
  downloads: List<DownloadRecord>,
  onProbeUrl: (String) -> Unit,
  onStartDownload: (MediaProbeResult, MediaFormatOption, String?) -> Unit,
  onConfirmDuplicate: () -> Unit,
  onDismissDuplicate: () -> Unit,
  onNavigateToDownloads: () -> Unit,
  onOpenInBrowser: (String) -> Unit,
  onOpenConnectedAccounts: () -> Unit,
  onOpenHistory: () -> Unit,
  onOpenMedia: (DownloadRecord) -> Unit,
) {
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

  var urlInput by rememberSaveable { mutableStateOf(initialUrl.orEmpty()) }
  var selectedFormatId by remember { mutableStateOf<String?>(null) }
  var customFilename by remember { mutableStateOf("") }
  var selectedPlatformInfo by remember { mutableStateOf<PlatformDescriptor?>(null) }

  val liveDetection = remember(urlInput) {
    if (urlInput.isBlank()) null else PlatformDetector.normalizeAndDetect(urlInput)
  }

  LaunchedEffect(initialUrl) {
    if (!initialUrl.isNullOrBlank()) {
      urlInput = initialUrl
      onProbeUrl(initialUrl)
    }
  }

  LaunchedEffect(probeState) {
    if (probeState is ProbeUiState.Success) {
      val preferred = probeState.result.formats.firstOrNull { !it.isAudioOnly } ?: probeState.result.formats.firstOrNull()
      selectedFormatId = preferred?.id
      customFilename = probeState.result.title
    }
  }

  if (duplicatePrompt != null) {
    AlertDialog(
      onDismissRequest = onDismissDuplicate,
      title = { Text(stringResource(R.string.downloader_duplicate_title)) },
      text = { Text(stringResource(R.string.downloader_duplicate_msg)) },
      confirmButton = {
        Button(onClick = onConfirmDuplicate) {
          Text(stringResource(R.string.downloader_download_again))
        }
      },
      dismissButton = {
        Row {
          TextButton(onClick = {
            onDismissDuplicate()
            onNavigateToDownloads()
          }) {
            Text(stringResource(R.string.downloader_open_existing))
          }
          TextButton(onClick = onDismissDuplicate) {
            Text(stringResource(R.string.common_cancel))
          }
        }
      },
    )
  }

  selectedPlatformInfo?.let { desc ->
    val accountState = platformAccounts[desc.id]
    AlertDialog(
      onDismissRequest = { selectedPlatformInfo = null },
      title = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          PlatformBadge(descriptor = desc, size = 34)
          Text(desc.displayName)
        }
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = if (isRtl) desc.policySummaryAr else desc.policySummaryEn,
            style = MaterialTheme.typography.bodyMedium,
          )
          Text(
            text =
              if (accountState?.isConnected == true) {
                "${stringResource(R.string.accounts_connected)}: ${accountState.accountLabel.orEmpty()}"
              } else {
                stringResource(R.string.accounts_not_connected)
              },
            style = MaterialTheme.typography.labelLarge,
            color =
              if (accountState?.isConnected == true) MaterialTheme.colorScheme.secondary
              else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            selectedPlatformInfo = null
            onOpenInBrowser(desc.officialBaseUrl)
          },
        ) {
          Text(stringResource(R.string.downloader_open_in_browser))
        }
      },
      dismissButton = {
        Row {
          TextButton(
            onClick = {
              selectedPlatformInfo = null
              onOpenConnectedAccounts()
            },
          ) {
            Text(stringResource(R.string.social_manage_accounts))
          }
          TextButton(onClick = { selectedPlatformInfo = null }) {
            Text(stringResource(R.string.common_close))
          }
        }
      },
    )
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize().testTag("social_lazy_list"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // Header Banner + Accounts Action
    item {
      Surface(
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Box(
          modifier =
            Modifier
              .fillMaxWidth()
              .background(
                Brush.linearGradient(
                  colors =
                    listOf(
                      MaterialTheme.colorScheme.primaryContainer,
                      MaterialTheme.colorScheme.secondaryContainer,
                    ),
                ),
              )
              .padding(16.dp),
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
              ) {
                Icon(
                  imageVector = Icons.Filled.Public,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                  text = stringResource(R.string.social_title),
                  style = MaterialTheme.typography.headlineSmall,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
              }
              FilledTonalButton(
                onClick = onOpenConnectedAccounts,
                modifier = Modifier.testTag("social_accounts_btn"),
              ) {
                Icon(Icons.Filled.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.social_manage_accounts))
              }
            }
            Text(
              text = stringResource(R.string.social_subtitle),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
            )
          }
        }
      }
    }

    // Paste Link & Auto-Detect Card
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(18.dp),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            placeholder = { Text(stringResource(R.string.social_url_hint)) },
            singleLine = true,
            trailingIcon = {
              Row {
                if (urlInput.isNotEmpty()) {
                  IconButton(onClick = { urlInput = "" }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.common_close))
                  }
                }
                IconButton(
                  onClick = { clipboard.getText()?.text?.let { urlInput = it.trim() } },
                  modifier = Modifier.testTag("social_paste_btn"),
                ) {
                  Icon(Icons.Filled.ContentPaste, contentDescription = stringResource(R.string.home_paste_btn))
                }
              }
            },
            modifier = Modifier.fillMaxWidth().testTag("social_url_input"),
            shape = RoundedCornerShape(14.dp),
          )

          // Live Platform Detection Indicator
          liveDetection?.descriptor?.let { detected ->
            val connected = platformAccounts[detected.id]?.isConnected == true
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier = Modifier.fillMaxWidth().testTag("social_detected_chip"),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                PlatformBadge(descriptor = detected, size = 28)
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = "${stringResource(R.string.social_detected_prefix)} ${detected.displayName}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                  )
                  Text(
                    text =
                      if (connected) stringResource(R.string.accounts_connected)
                      else if (detected.supportsAuthorizedPublicMediaDownload) {
                        stringResource(R.string.social_status_public_media)
                      } else {
                        stringResource(R.string.social_status_metadata_only)
                      },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }

          Button(
            onClick = { onProbeUrl(urlInput) },
            enabled = urlInput.isNotBlank() && probeState !is ProbeUiState.Loading,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("social_analyze_btn"),
          ) {
            Text(stringResource(R.string.social_analyze_btn))
          }
        }
      }
    }

    // Probe Result Preview, Format Selection, or Explicit Capability Error
    when (probeState) {
      ProbeUiState.Idle -> Unit
      is ProbeUiState.Loading -> {
        item {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(16.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
              Text(stringResource(R.string.downloader_probing), style = MaterialTheme.typography.bodyLarge)
            }
          }
        }
      }
      is ProbeUiState.Error -> {
        item {
          val capTextRes = capabilityLabelRes(probeState.capability)
          val detectedDesc = probeState.socialPlatformId?.let { PlatformDetector.getDescriptor(it) }
          val isWarningTone =
            probeState.capability == PlatformDownloadCapability.MetadataOnly ||
              probeState.capability == PlatformDownloadCapability.AuthenticationRequired
          val containerColor =
            if (isWarningTone) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.errorContainer
          val contentColor =
            if (isWarningTone) MaterialTheme.colorScheme.onSecondaryContainer
            else MaterialTheme.colorScheme.onErrorContainer

          Card(
            colors = CardDefaults.cardColors(containerColor = containerColor),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().testTag("social_result_error_card"),
          ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  modifier = Modifier.weight(1f),
                ) {
                  if (detectedDesc != null) {
                    PlatformBadge(descriptor = detectedDesc, size = 28)
                  } else {
                    Icon(
                      imageVector =
                        if (probeState.capability == PlatformDownloadCapability.DRMProtected) Icons.Filled.Lock
                        else Icons.Filled.ErrorOutline,
                      contentDescription = null,
                      tint = contentColor,
                    )
                  }
                  Text(
                    text = stringResource(capTextRes),
                    style = MaterialTheme.typography.titleMedium,
                    color = contentColor,
                  )
                }
              }

              if (!probeState.title.isNullOrBlank() || !probeState.thumbnailUrl.isNullOrBlank()) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  if (!probeState.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                      model = probeState.thumbnailUrl,
                      contentDescription = probeState.title,
                      contentScale = ContentScale.Crop,
                      modifier = Modifier.size(width = 96.dp, height = 60.dp).clip(RoundedCornerShape(10.dp)),
                    )
                  }
                  Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (!probeState.title.isNullOrBlank()) {
                      Text(
                        text = probeState.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = contentColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                    if (!probeState.author.isNullOrBlank()) {
                      Text(
                        text = probeState.author,
                        style = MaterialTheme.typography.labelMedium,
                        color = contentColor.copy(alpha = 0.8f),
                      )
                    }
                  }
                }
              }

              Text(
                text = probeState.message,
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
              )

              val targetOpenUrl = probeState.resolvedUrl ?: probeState.url
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                if (probeState.requiresBrowserFallback && FormatUtils.isValidHttpUrl(targetOpenUrl)) {
                  OutlinedButton(
                    onClick = { onOpenInBrowser(targetOpenUrl) },
                    modifier = Modifier.weight(1f).testTag("social_open_browser_btn"),
                  ) {
                    Icon(Icons.Filled.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.downloader_open_in_browser), maxLines = 1, overflow = TextOverflow.Ellipsis)
                  }
                }
                if (FormatUtils.isValidHttpUrl(targetOpenUrl)) {
                  OutlinedButton(
                    onClick = {
                      runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetOpenUrl)))
                      }
                    },
                    modifier = Modifier.weight(1f).testTag("social_open_original_btn"),
                  ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.social_open_original), maxLines = 1, overflow = TextOverflow.Ellipsis)
                  }
                }
              }

              if (probeState.capability == PlatformDownloadCapability.AuthenticationRequired ||
                probeState.capability == PlatformDownloadCapability.PermissionRequired
              ) {
                Button(
                  onClick = onOpenConnectedAccounts,
                  modifier = Modifier.fillMaxWidth().testTag("social_connect_prompt_btn"),
                ) {
                  Icon(Icons.Filled.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(stringResource(R.string.social_connect_account))
                }
              }
            }
          }
        }
      }
      is ProbeUiState.Success -> {
        val probe = probeState.result
        val detectedDesc = probe.socialPlatformId?.let { PlatformDetector.getDescriptor(it) }
        item {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().testTag("social_result_success_card"),
          ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                if (!probe.thumbnailUrl.isNullOrBlank()) {
                  AsyncImage(
                    model = probe.thumbnailUrl,
                    contentDescription = probe.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(width = 104.dp, height = 64.dp).clip(RoundedCornerShape(10.dp)),
                  )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (detectedDesc != null) {
                      PlatformBadge(descriptor = detectedDesc, size = 22)
                    }
                    Surface(
                      shape = RoundedCornerShape(6.dp),
                      color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                      Text(
                        text = stringResource(R.string.cap_supported),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                      )
                    }
                  }
                  Text(probe.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                  if (!probe.author.isNullOrBlank()) {
                    Text(probe.author, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
              }

              OutlinedTextField(
                value = customFilename,
                onValueChange = { customFilename = it },
                label = { Text(stringResource(R.string.downloader_filename_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )

              Text(stringResource(R.string.downloader_available_formats), style = MaterialTheme.typography.titleSmall)

              probe.formats.forEach { format ->
                val isSelected = format.id == selectedFormatId
                Surface(
                  modifier = Modifier.fillMaxWidth().clickable { selectedFormatId = format.id },
                  shape = RoundedCornerShape(12.dp),
                  border =
                    BorderStroke(
                      width = if (isSelected) 2.dp else 1.dp,
                      color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                    ),
                  color =
                    if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                  Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                  ) {
                    Column(modifier = Modifier.weight(1f)) {
                      Text(
                        text = "${format.resolutionLabel} • ${format.formatContainer}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                      )
                      Text(
                        text =
                          buildString {
                            append(
                              if (format.estimatedBytes > 0L) FormatUtils.formatBytes(format.estimatedBytes)
                              else stringResource(R.string.downloader_unknown_size),
                            )
                            append(" • ")
                            append(format.downloadType.name)
                          },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                    if (isSelected) {
                      Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                  }
                }
              }

              val chosen = probe.formats.firstOrNull { it.id == selectedFormatId } ?: probe.formats.firstOrNull()
              if (chosen != null) {
                Button(
                  onClick = { onStartDownload(probe, chosen, customFilename.ifBlank { null }) },
                  modifier = Modifier.fillMaxWidth().height(50.dp).testTag("social_start_download_btn"),
                ) {
                  Icon(Icons.Filled.Download, contentDescription = null)
                  Spacer(Modifier.width(8.dp))
                  Text("${stringResource(R.string.downloader_start_download)} • ${chosen.resolutionLabel}")
                }
              }
            }
          }
        }
      }
    }

    // All 14 Social Platforms Matrix
    item {
      Text(
        text = stringResource(R.string.social_all_platforms),
        style = MaterialTheme.typography.titleLarge,
      )
      Spacer(Modifier.height(8.dp))
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PlatformDetector.descriptors.chunked(2).forEach { pair ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            pair.forEach { desc ->
              val account = platformAccounts[desc.id]
              PlatformStatusTile(
                descriptor = desc,
                accountState = account,
                onClick = { selectedPlatformInfo = desc },
                modifier = Modifier.weight(1f),
              )
            }
          }
        }
      }
    }

    // Integrated Download History Section
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(stringResource(R.string.social_recent_downloads), style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = onOpenHistory) {
          Text(stringResource(R.string.home_view_all))
        }
      }
    }

    if (downloads.isEmpty()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = stringResource(R.string.social_empty_history),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
          )
        }
      }
    } else {
      items(downloads.take(5), key = { it.id }) { item ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                  text = "${item.resolutionLabel} • ${item.status.name}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              if (item.status == DownloadStatus.COMPLETED) {
                IconButton(onClick = { onOpenMedia(item) }) {
                  Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.dm_action_open))
                }
              }
            }
            if (item.status == DownloadStatus.DOWNLOADING) {
              LinearProgressIndicator(progress = { item.progressFraction }, modifier = Modifier.fillMaxWidth())
            }
          }
        }
      }
    }
  }
}

@Composable
fun PlatformBadge(
  descriptor: PlatformDescriptor,
  size: Int = 36,
) {
  val bg = Color(descriptor.accentColorHex)
  val luminance = (0.299f * bg.red + 0.587f * bg.green + 0.114f * bg.blue)
  val fg = if (luminance > 0.65f) Color.Black else Color.White
  Box(
    modifier =
      Modifier
        .size(size.dp)
        .clip(CircleShape)
        .background(bg),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = descriptor.shortBadge,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.Bold,
      color = fg,
    )
  }
}

@Composable
private fun PlatformStatusTile(
  descriptor: PlatformDescriptor,
  accountState: PlatformAccountState?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val connected = accountState?.isConnected == true
  Surface(
    modifier = modifier.clickable(onClick = onClick).testTag("platform_tile_${descriptor.id.name.lowercase()}"),
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation = 1.dp,
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        PlatformBadge(descriptor = descriptor, size = 34)
        Surface(
          shape = RoundedCornerShape(50),
          color =
            if (connected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
          Text(
            text =
              if (connected) stringResource(R.string.accounts_connected)
              else stringResource(R.string.accounts_not_connected),
            style = MaterialTheme.typography.labelSmall,
            color =
              if (connected) MaterialTheme.colorScheme.onSecondaryContainer
              else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1,
          )
        }
      }
      Text(
        text = descriptor.displayName,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text =
          if (descriptor.supportsAuthorizedPublicMediaDownload) {
            stringResource(R.string.social_status_public_media)
          } else {
            stringResource(R.string.social_status_metadata_only)
          },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
      )
    }
  }
}

internal fun capabilityLabelRes(capability: PlatformDownloadCapability?): Int {
  return when (capability) {
    PlatformDownloadCapability.Supported -> R.string.cap_supported
    PlatformDownloadCapability.MetadataOnly -> R.string.cap_metadata_only
    PlatformDownloadCapability.AuthenticationRequired -> R.string.cap_auth_required
    PlatformDownloadCapability.PermissionRequired -> R.string.cap_permission_required
    PlatformDownloadCapability.Unsupported -> R.string.cap_unsupported
    PlatformDownloadCapability.DRMProtected -> R.string.cap_drm_protected
    PlatformDownloadCapability.TemporarilyUnavailable -> R.string.cap_unavailable
    null -> R.string.downloader_unsupported_title
  }
}
