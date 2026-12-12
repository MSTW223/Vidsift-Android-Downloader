package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DownloadRecord
import com.example.data.DownloadStatus
import com.example.data.MediaType
import com.example.utils.FormatUtils
import java.text.DateFormat
import java.util.Date

@Composable
fun HistoryScreen(
  downloads: List<DownloadRecord>,
  onOpen: (DownloadRecord) -> Unit,
  onRedownload: (DownloadRecord) -> Unit,
  onDeleteRecord: (Long) -> Unit,
  onClearHistory: () -> Unit,
) {
  var searchQuery by rememberSaveable { mutableStateOf("") }
  var showClearConfirm by remember { mutableStateOf(false) }

  val historyItems =
    downloads.filter {
      it.status == DownloadStatus.COMPLETED ||
        it.status == DownloadStatus.FAILED ||
        it.status == DownloadStatus.CANCELED
    }.filter {
      searchQuery.isBlank() ||
        it.title.contains(searchQuery, ignoreCase = true) ||
        it.fileName.contains(searchQuery, ignoreCase = true)
    }

  if (showClearConfirm) {
    AlertDialog(
      onDismissRequest = { showClearConfirm = false },
      title = { Text(stringResource(R.string.history_clear_all)) },
      text = { Text(stringResource(R.string.common_confirm_delete)) },
      confirmButton = {
        Button(onClick = {
          showClearConfirm = false
          onClearHistory()
        }) { Text(stringResource(R.string.common_delete)) }
      },
      dismissButton = {
        TextButton(onClick = { showClearConfirm = false }) { Text(stringResource(R.string.common_cancel)) }
      },
    )
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(stringResource(R.string.history_title), style = MaterialTheme.typography.headlineSmall)
      if (historyItems.isNotEmpty()) {
        TextButton(
          onClick = { showClearConfirm = true },
          modifier = Modifier.testTag("history_clear_btn"),
        ) {
          Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(4.dp))
          Text(stringResource(R.string.history_clear_all))
        }
      }
    }

    OutlinedTextField(
      value = searchQuery,
      onValueChange = { searchQuery = it },
      placeholder = { Text(stringResource(R.string.history_search_hint)) },
      leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("history_search_input"),
      shape = RoundedCornerShape(14.dp),
    )

    if (historyItems.isEmpty()) {
      EmptyDownloadsState(modifier = Modifier.fillMaxSize())
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        items(historyItems, key = { it.id }) { item ->
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            shape = RoundedCornerShape(14.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = if (item.mediaType == MediaType.AUDIO) Icons.Filled.AudioFile else Icons.Filled.VideoFile,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  item.fileName,
                  style = MaterialTheme.typography.titleSmall,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                val dateStr = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(item.updatedAtMs))
                Text(
                  text = "${item.resolutionLabel} • ${FormatUtils.formatBytes(item.downloadedBytes)} • $dateStr",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (item.status == DownloadStatus.COMPLETED && !item.outputUri.isNullOrBlank()) {
                IconButton(onClick = { onOpen(item) }) {
                  Icon(Icons.Filled.OpenInNew, contentDescription = stringResource(R.string.dm_action_open))
                }
              }
              IconButton(onClick = { onRedownload(item) }) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.history_redownload))
              }
              IconButton(onClick = { onDeleteRecord(item.id) }) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.dm_action_delete))
              }
            }
          }
        }
      }
    }
  }
}
