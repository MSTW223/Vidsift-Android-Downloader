package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.ads.RewardBoostChipsRow
import com.example.ads.RewardConfirmationDialog
import com.example.ads.RewardState
import com.example.ads.RewardType
import com.example.data.DownloadCategory
import com.example.data.DownloadRecord
import com.example.data.DownloadStatus
import com.example.data.MediaType
import com.example.utils.FormatUtils

@Composable
fun DownloadManagerScreen(
  downloads: List<DownloadRecord>,
  onPause: (Long) -> Unit,
  onResume: (Long) -> Unit,
  onCancel: (Long) -> Unit,
  onRetry: (Long) -> Unit,
  onDelete: (Long) -> Unit,
  onOpen: (DownloadRecord) -> Unit,
  rewardState: RewardState = RewardState(),
  canRequestAds: Boolean = false,
  isPremiumAdFree: Boolean = false,
  onRequestReward: (RewardType) -> Unit = {},
) {
  var selectedTab by rememberSaveable { mutableIntStateOf(0) }
  var pendingConfirmReward by remember { mutableStateOf<RewardType?>(null) }
  val categories = DownloadCategory.entries
  val activeCategory = categories[selectedTab]
  val filtered = downloads.filter { it.category == activeCategory }

  Column(modifier = Modifier.fillMaxSize()) {
    Text(
      text = stringResource(R.string.dm_title),
      style = MaterialTheme.typography.headlineSmall,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )

    ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 12.dp) {
      categories.forEachIndexed { idx, cat ->
        val count = downloads.count { it.category == cat }
        val title =
          when (cat) {
            DownloadCategory.DOWNLOADING -> stringResource(R.string.dm_tab_downloading)
            DownloadCategory.COMPLETED -> stringResource(R.string.dm_tab_completed)
            DownloadCategory.PAUSED -> stringResource(R.string.dm_tab_paused)
            DownloadCategory.FAILED -> stringResource(R.string.dm_tab_failed)
          }
        Tab(
          selected = selectedTab == idx,
          onClick = { selectedTab = idx },
          text = { Text("$title ($count)") },
          modifier = Modifier.testTag("dm_tab_${cat.name.lowercase()}"),
        )
      }
    }

    RewardBoostChipsRow(
      rewardState = rewardState,
      canRequestAds = canRequestAds,
      isPremiumAdFree = isPremiumAdFree,
      onSelectReward = { type ->
        if (!rewardState.isActive(type)) {
          pendingConfirmReward = type
        }
      },
    )

    if (filtered.isEmpty()) {
      EmptyDownloadsState(modifier = Modifier.fillMaxSize())
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        items(filtered, key = { it.id }) { item ->
          DownloadItemCard(
            item = item,
            onPause = { onPause(item.id) },
            onResume = { onResume(item.id) },
            onCancel = { onCancel(item.id) },
            onRetry = { onRetry(item.id) },
            onDelete = { onDelete(item.id) },
            onOpen = { onOpen(item) },
          )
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
private fun DownloadItemCard(
  item: DownloadRecord,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onCancel: () -> Unit,
  onRetry: () -> Unit,
  onDelete: () -> Unit,
  onOpen: () -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth().testTag("download_card_${item.id}"),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        // Thumbnail / Media Type Emblem
        Box(
          modifier =
            Modifier
              .size(56.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(MaterialTheme.colorScheme.primaryContainer),
          contentAlignment = Alignment.Center,
        ) {
          if (!item.thumbnailUrl.isNullOrBlank()) {
            AsyncImage(
              model = item.thumbnailUrl,
              contentDescription = item.title,
              modifier = Modifier.fillMaxSize(),
              contentScale = ContentScale.Crop,
            )
          } else {
            Icon(
              imageVector = if (item.mediaType == MediaType.AUDIO) Icons.Filled.AudioFile else Icons.Filled.VideoFile,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.size(28.dp),
            )
          }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Text(
            text = item.fileName,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
              shape = RoundedCornerShape(6.dp),
              color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
              Text(
                text = item.resolutionLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
              )
            }
            Text(
              text = statusLabel(item.status),
              style = MaterialTheme.typography.labelMedium,
              color =
                when (item.status) {
                  DownloadStatus.COMPLETED -> MaterialTheme.colorScheme.secondary
                  DownloadStatus.FAILED, DownloadStatus.CANCELED -> MaterialTheme.colorScheme.error
                  else -> MaterialTheme.colorScheme.primary
                },
            )
          }
          val sizeText =
            if (item.totalBytes > 0L) {
              "${FormatUtils.formatBytes(item.downloadedBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}"
            } else {
              FormatUtils.formatBytes(item.downloadedBytes)
            }
          Text(
            text = sizeText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.PAUSED || item.status == DownloadStatus.QUEUED) {
        if (item.totalBytes > 0L || item.totalSegments > 0) {
          LinearProgressIndicator(
            progress = { item.progressFraction },
            modifier = Modifier.fillMaxWidth(),
          )
        } else {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          val pct = if (item.totalBytes > 0L || item.totalSegments > 0) "${item.progressPercent}%" else "—"
          Text(
            text = "$pct • ${FormatUtils.formatSpeedMbPerSec(item.speedBytesPerSec)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
          )
          val eta = if (item.etaSeconds > 0L) FormatUtils.formatDuration(item.etaSeconds * 1000L) else "--:--"
          Text(
            text = "ETA $eta",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (!item.errorMessage.isNullOrBlank() && (item.status == DownloadStatus.FAILED || item.status == DownloadStatus.CANCELED)) {
        Text(
          text = item.errorMessage,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.error,
        )
      }

      // Action buttons
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        when (item.status) {
          DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
            FilledTonalIconButton(onClick = onPause, modifier = Modifier.testTag("dm_pause_${item.id}")) {
              Icon(Icons.Filled.Pause, contentDescription = stringResource(R.string.dm_action_pause))
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onCancel, modifier = Modifier.testTag("dm_cancel_${item.id}")) {
              Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.dm_action_cancel))
            }
          }
          DownloadStatus.PAUSED -> {
            FilledTonalIconButton(onClick = onResume, modifier = Modifier.testTag("dm_resume_${item.id}")) {
              Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.dm_action_resume))
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onCancel, modifier = Modifier.testTag("dm_cancel_${item.id}")) {
              Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.dm_action_cancel))
            }
          }
          DownloadStatus.FAILED, DownloadStatus.CANCELED -> {
            FilledTonalIconButton(onClick = onRetry, modifier = Modifier.testTag("dm_retry_${item.id}")) {
              Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.dm_action_retry))
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onDelete, modifier = Modifier.testTag("dm_delete_${item.id}")) {
              Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.dm_action_delete))
            }
          }
          DownloadStatus.COMPLETED -> {
            FilledTonalIconButton(onClick = onOpen, modifier = Modifier.testTag("dm_open_${item.id}")) {
              Icon(Icons.Filled.OpenInNew, contentDescription = stringResource(R.string.dm_action_open))
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onDelete, modifier = Modifier.testTag("dm_delete_${item.id}")) {
              Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.dm_action_delete))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun statusLabel(status: DownloadStatus): String =
  when (status) {
    DownloadStatus.QUEUED -> stringResource(R.string.dm_status_queued)
    DownloadStatus.DOWNLOADING -> stringResource(R.string.dm_status_downloading)
    DownloadStatus.PAUSED -> stringResource(R.string.dm_status_paused)
    DownloadStatus.COMPLETED -> stringResource(R.string.dm_status_completed)
    DownloadStatus.FAILED -> stringResource(R.string.dm_status_failed)
    DownloadStatus.CANCELED -> stringResource(R.string.dm_status_canceled)
  }

@Composable
fun EmptyDownloadsState(modifier: Modifier = Modifier) {
  Column(
    modifier = modifier.padding(32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Image(
      painter = painterResource(id = R.drawable.img_empty_downloads),
      contentDescription = null,
      modifier = Modifier.size(180.dp).clip(RoundedCornerShape(22.dp)),
      contentScale = ContentScale.Crop,
    )
    Spacer(Modifier.height(16.dp))
    Text(
      text = stringResource(R.string.dm_empty_title),
      style = MaterialTheme.typography.titleLarge,
    )
    Spacer(Modifier.height(6.dp))
    Text(
      text = stringResource(R.string.dm_empty_subtitle),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
