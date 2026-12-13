package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.MediaFormatOption
import com.example.data.MediaProbeResult
import com.example.data.ProbeFailureKind
import com.example.data.SampleMediaCatalog
import com.example.platforms.PlatformDetector
import com.example.platforms.PlatformDownloadCapability
import com.example.ui.ProbeUiState
import com.example.utils.FormatUtils

@Composable
fun DownloaderScreen(
  audioFocusMode: Boolean,
  initialUrl: String?,
  probeState: ProbeUiState,
  duplicatePrompt: Pair<MediaProbeResult, MediaFormatOption>?,
  onProbeUrl: (String) -> Unit,
  onStartDownload: (MediaProbeResult, MediaFormatOption, String?) -> Unit,
  onConfirmDuplicate: () -> Unit,
  onDismissDuplicate: () -> Unit,
  onNavigateToDownloads: () -> Unit,
  onOpenInBrowser: (String) -> Unit = {},
) {
  var urlInput by rememberSaveable(audioFocusMode) { mutableStateOf(initialUrl.orEmpty()) }
  var selectedFormatId by remember { mutableStateOf<String?>(null) }
  var customFilename by remember { mutableStateOf("") }
  val clipboard = LocalClipboardManager.current
  val context = LocalContext.current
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
      val preferred =
        if (audioFocusMode) {
          probeState.result.formats.firstOrNull { it.isAudioOnly } ?: probeState.result.formats.firstOrNull()
        } else {
          probeState.result.formats.firstOrNull { !it.isAudioOnly } ?: probeState.result.formats.firstOrNull()
        }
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

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = if (audioFocusMode) Icons.Filled.GraphicEq else Icons.Filled.VideoFile,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(28.dp),
        )
        Text(
          text =
            stringResource(
              if (audioFocusMode) R.string.downloader_music_title else R.string.downloader_video_title,
            ),
          style = MaterialTheme.typography.headlineSmall,
        )
      }
    }

    item {
      OutlinedTextField(
        value = urlInput,
        onValueChange = { urlInput = it },
        label = { Text(stringResource(R.string.downloader_url_label)) },
        placeholder = { Text(stringResource(R.string.home_paste_hint)) },
        singleLine = true,
        trailingIcon = {
          IconButton(onClick = { clipboard.getText()?.text?.let { urlInput = it.trim() } }) {
            Icon(Icons.Filled.ContentPaste, contentDescription = stringResource(R.string.home_paste_btn))
          }
        },
        modifier = Modifier.fillMaxWidth().testTag("downloader_url_input"),
        shape = RoundedCornerShape(14.dp),
      )
      liveDetection?.descriptor?.let { detected ->
        Spacer(Modifier.height(8.dp))
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.fillMaxWidth().testTag("downloader_detected_chip"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            PlatformBadge(descriptor = detected, size = 26)
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "${stringResource(R.string.social_detected_prefix)} ${detected.displayName}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text =
                  if (detected.supportsAuthorizedPublicMediaDownload) {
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
      Spacer(Modifier.height(10.dp))
      Button(
        onClick = { onProbeUrl(urlInput) },
        enabled = urlInput.isNotBlank() && probeState !is ProbeUiState.Loading,
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("downloader_probe_btn"),
      ) {
        Text(stringResource(R.string.downloader_probe_action))
      }
    }

    // Quick test chips for the user
    item {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val sample =
          if (audioFocusMode) {
            SampleMediaCatalog.items.last()
          } else {
            SampleMediaCatalog.items.first()
          }
        OutlinedButton(
          onClick = {
            urlInput = sample.url
            onProbeUrl(sample.url)
          },
          modifier = Modifier.testTag("downloader_sample_btn"),
        ) {
          Text(sample.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }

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
          val errorTitleRes =
            when {
              probeState.capability != null -> capabilityLabelRes(probeState.capability)
              else ->
                when (probeState.failureKind) {
                  ProbeFailureKind.INVALID_URL -> R.string.downloader_err_invalid_url
                  ProbeFailureKind.REDIRECT_ERROR -> R.string.downloader_err_redirect
                  ProbeFailureKind.LOGIN_REQUIRED -> R.string.downloader_err_login_required
                  ProbeFailureKind.UNAVAILABLE -> R.string.downloader_err_unavailable
                  ProbeFailureKind.DRM_OR_POLICY -> R.string.downloader_err_policy
                  ProbeFailureKind.NO_MEDIA_FOUND -> R.string.downloader_err_no_media
                  ProbeFailureKind.NETWORK_ERROR -> R.string.downloader_err_network
                  null -> R.string.downloader_unsupported_title
                }
            }
          val errorIcon =
            when (probeState.failureKind) {
              ProbeFailureKind.DRM_OR_POLICY, ProbeFailureKind.LOGIN_REQUIRED -> Icons.Filled.Lock
              ProbeFailureKind.NETWORK_ERROR -> Icons.Filled.WifiOff
              else ->
                if (probeState.message.contains("DRM", true)) Icons.Filled.Lock else Icons.Filled.ErrorOutline
            }
          Card(
            colors = CardDefaults.cardColors(containerColor = containerColor),
            modifier = Modifier.fillMaxWidth().testTag("downloader_error_card"),
          ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                if (detectedDesc != null) {
                  PlatformBadge(descriptor = detectedDesc, size = 28)
                } else {
                  Icon(
                    imageVector = errorIcon,
                    contentDescription = null,
                    tint = contentColor,
                  )
                }
                Text(
                  text = stringResource(errorTitleRes),
                  style = MaterialTheme.typography.titleMedium,
                  color = contentColor,
                )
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
                      modifier = Modifier.size(width = 88.dp, height = 54.dp).clip(RoundedCornerShape(8.dp)),
                    )
                  }
                  Column(modifier = Modifier.weight(1f)) {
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
                        style = MaterialTheme.typography.labelSmall,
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
              if (FormatUtils.isValidHttpUrl(targetOpenUrl) &&
                (probeState.requiresBrowserFallback || probeState.canOpenOriginalPlatform)
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  if (probeState.requiresBrowserFallback) {
                    OutlinedButton(
                      onClick = { onOpenInBrowser(targetOpenUrl) },
                      modifier = Modifier.weight(1f).testTag("downloader_open_browser_btn"),
                    ) {
                      Icon(Icons.Filled.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(Modifier.width(6.dp))
                      Text(
                        stringResource(R.string.downloader_open_in_browser),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                  }
                  if (probeState.canOpenOriginalPlatform) {
                    OutlinedButton(
                      onClick = {
                        runCatching {
                          context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetOpenUrl)))
                        }
                      },
                      modifier = Modifier.weight(1f).testTag("downloader_open_original_btn"),
                    ) {
                      Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                      )
                      Spacer(Modifier.width(6.dp))
                      Text(
                        stringResource(R.string.social_open_original),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                  }
                }
              }
            }
          }
        }
      }
      is ProbeUiState.Success -> {
        val probe = probeState.result
        val displayedFormats =
          if (audioFocusMode) {
            val audioOnly = probe.formats.filter { it.isAudioOnly }
            audioOnly.ifEmpty { probe.formats }
          } else {
            probe.formats
          }

        item {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            shape = RoundedCornerShape(16.dp),
          ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                if (!probe.thumbnailUrl.isNullOrBlank()) {
                  AsyncImage(
                    model = probe.thumbnailUrl,
                    contentDescription = probe.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(width = 96.dp, height = 60.dp).clip(RoundedCornerShape(10.dp)),
                  )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  Text(probe.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                  Text(
                    text = "${stringResource(R.string.downloader_adapter_label)}: ${probe.adapterName}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
              if (!probe.resolvedUrl.isNullOrBlank() && probe.resolvedUrl != probe.sourceUrl) {
                Text(
                  text = stringResource(R.string.downloader_resolved_url, probe.resolvedUrl),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Surface(
                shape = RoundedCornerShape(8.dp),
                color =
                  if (probe.supportsRange) {
                    MaterialTheme.colorScheme.secondaryContainer
                  } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                  },
              ) {
                Text(
                  text =
                    stringResource(
                      if (probe.supportsRange) R.string.downloader_range_supported
                      else R.string.downloader_range_unsupported,
                    ),
                  style = MaterialTheme.typography.labelMedium,
                  color =
                    if (probe.supportsRange) {
                      MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                      MaterialTheme.colorScheme.onSurfaceVariant
                    },
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
              }
              OutlinedTextField(
                value = customFilename,
                onValueChange = { customFilename = it },
                label = { Text(stringResource(R.string.downloader_filename_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
            }
          }
        }

        item {
          Text(
            text =
              stringResource(
                if (audioFocusMode) R.string.downloader_audio_tracks else R.string.downloader_available_formats,
              ),
            style = MaterialTheme.typography.titleMedium,
          )
        }

        items(displayedFormats, key = { it.id }) { format ->
          val selected = format.id == selectedFormatId
          FormatOptionCard(
            format = format,
            selected = selected,
            onSelect = { selectedFormatId = format.id },
          )
        }

        item {
          val chosen = displayedFormats.firstOrNull { it.id == selectedFormatId } ?: displayedFormats.firstOrNull()
          if (chosen != null) {
            Button(
              onClick = { onStartDownload(probe, chosen, customFilename.ifBlank { null }) },
              modifier = Modifier.fillMaxWidth().height(52.dp).testTag("downloader_start_btn"),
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

@Composable
private fun FormatOptionCard(
  format: MediaFormatOption,
  selected: Boolean,
  onSelect: () -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect),
    shape = RoundedCornerShape(14.dp),
    border =
      if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
      else BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
    colors =
      CardDefaults.cardColors(
        containerColor =
          if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
          else MaterialTheme.colorScheme.surfaceContainerLow,
      ),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = if (format.isAudioOnly) Icons.Filled.AudioFile else Icons.Filled.HighQuality,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = format.resolutionLabel,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
          ) {
            Text(
              text = format.formatContainer,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
          }
        }
        Row(
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text =
              if (format.estimatedBytes > 0L) FormatUtils.formatBytes(format.estimatedBytes)
              else stringResource(R.string.downloader_unknown_size),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = format.downloadType.name,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
          )
          if (!format.videoCodec.isNullOrBlank()) {
            Text(
              text = format.videoCodec,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            imageVector = if (format.audioAvailable) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text =
              stringResource(
                when {
                  format.isAudioOnly -> R.string.downloader_audio_only
                  format.audioAvailable -> R.string.downloader_audio_included
                  else -> R.string.downloader_video_only
                },
              ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      if (selected) {
        Icon(
          imageVector = Icons.Filled.CheckCircle,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }
}
