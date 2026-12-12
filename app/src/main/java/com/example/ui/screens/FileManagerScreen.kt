package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.example.R
import com.example.data.AppSettings
import com.example.data.FileSortField
import com.example.data.LocalMediaFile
import com.example.utils.FormatUtils
import java.text.DateFormat
import java.util.Date

@Composable
fun FileManagerScreen(
  files: List<LocalMediaFile>,
  settings: AppSettings,
  sortField: FileSortField,
  sortAscending: Boolean,
  onRefresh: (FileSortField, Boolean) -> Unit,
  onSafFolderPicked: (String, String?) -> Unit,
  onPlayInternal: (LocalMediaFile) -> Unit,
  onOpenExternal: (LocalMediaFile) -> Unit,
  onShare: (LocalMediaFile) -> Unit,
  onDelete: (LocalMediaFile) -> Unit,
) {
  val context = LocalContext.current
  var filterIndex by rememberSaveable { mutableIntStateOf(0) } // 0=All, 1=Video, 2=Audio
  var pendingDelete by remember { mutableStateOf<LocalMediaFile?>(null) }

  val safLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
      if (uri != null) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        val displayName = DocumentFile.fromTreeUri(context, uri)?.name ?: uri.lastPathSegment
        onSafFolderPicked(uri.toString(), displayName)
      }
    }

  LaunchedEffect(Unit) {
    onRefresh(sortField, sortAscending)
  }

  pendingDelete?.let { target ->
    AlertDialog(
      onDismissRequest = { pendingDelete = null },
      title = { Text(target.name) },
      text = { Text(stringResource(R.string.common_confirm_delete)) },
      confirmButton = {
        Button(onClick = {
          onDelete(target)
          pendingDelete = null
        }) { Text(stringResource(R.string.common_delete)) }
      },
      dismissButton = {
        TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.common_cancel)) }
      },
    )
  }

  val filteredFiles =
    when (filterIndex) {
      1 -> files.filter { it.isVideo }
      2 -> files.filter { it.isAudio }
      else -> files
    }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(stringResource(R.string.files_title), style = MaterialTheme.typography.headlineSmall)
      IconButton(onClick = { onRefresh(sortField, sortAscending) }) {
        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.browser_refresh))
      }
    }

    // Active SAF / MediaStore Folder Banner
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
      Row(
        modifier = Modifier.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(stringResource(R.string.files_folder_label), style = MaterialTheme.typography.labelMedium)
          Text(
            text = settings.safFolderDisplayName ?: stringResource(R.string.files_folder_default),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        OutlinedButton(
          onClick = { safLauncher.launch(null) },
          modifier = Modifier.testTag("files_choose_folder_btn"),
        ) {
          Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.files_change_folder))
        }
      }
    }

    // Media Type Filter & Sort Row
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      listOf(
        0 to R.string.files_filter_all,
        1 to R.string.files_filter_video,
        2 to R.string.files_filter_audio,
      ).forEach { (idx, strId) ->
        FilterChip(
          selected = filterIndex == idx,
          onClick = { filterIndex = idx },
          label = { Text(stringResource(strId)) },
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      listOf(
        FileSortField.DATE to R.string.files_sort_date,
        FileSortField.SIZE to R.string.files_sort_size,
        FileSortField.NAME to R.string.files_sort_name,
      ).forEach { (field, strId) ->
        FilterChip(
          selected = sortField == field,
          onClick = {
            val nextAsc = if (sortField == field) !sortAscending else false
            onRefresh(field, nextAsc)
          },
          label = { Text(stringResource(strId)) },
          trailingIcon = {
            if (sortField == field) {
              Icon(
                imageVector = if (sortAscending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
              )
            }
          },
        )
      }
    }

    if (filteredFiles.isEmpty()) {
      EmptyDownloadsState(modifier = Modifier.fillMaxSize())
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        items(filteredFiles, key = { it.id }) { file ->
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            shape = RoundedCornerShape(14.dp),
          ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector = if (file.isAudio) Icons.Filled.AudioFile else Icons.Filled.VideoFile,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  val dateStr = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(file.dateModifiedMs))
                  Text(
                    text = "${FormatUtils.formatBytes(file.sizeBytes)} • $dateStr",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
              ) {
                IconButton(onClick = { onPlayInternal(file) }) {
                  Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.files_play_internal))
                }
                IconButton(onClick = { onOpenExternal(file) }) {
                  Icon(Icons.Filled.OpenInNew, contentDescription = stringResource(R.string.files_open_external))
                }
                IconButton(onClick = { onShare(file) }) {
                  Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.files_share))
                }
                IconButton(onClick = { pendingDelete = file }) {
                  Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.files_delete))
                }
              }
            }
          }
        }
      }
    }
  }
}
