package com.example.ui.screens

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.data.LocalMediaFile
import com.example.player.PlayerUiState
import com.example.player.rememberPlaybackController
import com.example.utils.FormatUtils

@Composable
fun VideoPlayerScreen(
  videoFiles: List<LocalMediaFile>,
  initialUri: String?,
  isFullscreen: Boolean,
  onToggleFullscreen: (Boolean) -> Unit,
) {
  val context = LocalContext.current
  val activity = context as? Activity
  val (player, state) = rememberPlaybackController(playlist = videoFiles, initialUri = initialUri)

  DisposableEffect(Unit) {
    onDispose {
      activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
  }

  Column(
    modifier = Modifier.fillMaxSize().background(if (isFullscreen) Color.Black else MaterialTheme.colorScheme.background),
  ) {
    if (!isFullscreen) {
      Text(
        text = stringResource(R.string.player_video_title),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
      )
    }

    if (videoFiles.isEmpty() && initialUri.isNullOrBlank()) {
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
          text = stringResource(R.string.player_no_media),
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(24.dp),
        )
      }
      return
    }

    // Video Surface
    Box(
      modifier =
        if (isFullscreen) {
          Modifier.fillMaxWidth().weight(1f).background(Color.Black)
        } else {
          Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)
        },
    ) {
      AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
          PlayerView(ctx).apply {
            useController = false
            keepScreenOn = true
          }
        },
        update = { pv ->
          if (pv.player !== player) {
            pv.player = player
          }
        },
      )

      // Fullscreen & Rotate Landscape Controls overlay
      Row(
        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        IconButton(
          onClick = {
            val current = activity?.requestedOrientation
            val isLandscape = current == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            activity?.requestedOrientation =
              if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
              else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
          },
          modifier = Modifier.testTag("player_rotate_btn"),
        ) {
          Icon(
            Icons.Filled.ScreenRotation,
            contentDescription = stringResource(R.string.player_landscape),
            tint = Color.White,
          )
        }
        IconButton(
          onClick = { onToggleFullscreen(!isFullscreen) },
          modifier = Modifier.testTag("player_fullscreen_btn"),
        ) {
          Icon(
            imageVector = if (isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
            contentDescription =
              stringResource(if (isFullscreen) R.string.player_exit_fullscreen else R.string.player_fullscreen),
            tint = Color.White,
          )
        }
      }
    }

    // Playback Controls Panel
    PlayerControlsBar(player = player, state = state)

    if (!isFullscreen && videoFiles.isNotEmpty()) {
      LazyColumn(
        modifier = Modifier.fillMaxWidth().weight(1f),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        itemsIndexed(videoFiles, key = { _, f -> f.id }) { index, file ->
          val active = index == state.currentIndex
          Surface(
            shape = RoundedCornerShape(12.dp),
            color =
              if (active) MaterialTheme.colorScheme.primaryContainer
              else MaterialTheme.colorScheme.surfaceContainerLow,
            modifier =
              Modifier.fillMaxWidth().clickable {
                player?.seekTo(index, 0L)
                player?.play()
              },
          ) {
            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Filled.PlayArrow, contentDescription = null)
              Spacer(Modifier.width(8.dp))
              Text(
                file.name,
                style = MaterialTheme.typography.bodyLarge,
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

@Composable
fun MusicPlayerScreen(
  audioFiles: List<LocalMediaFile>,
  initialUri: String?,
) {
  val (player, state) = rememberPlaybackController(playlist = audioFiles, initialUri = initialUri)

  Column(modifier = Modifier.fillMaxSize()) {
    Text(
      text = stringResource(R.string.player_music_title),
      style = MaterialTheme.typography.headlineSmall,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )

    if (audioFiles.isEmpty() && initialUri.isNullOrBlank()) {
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
          text = stringResource(R.string.player_no_media),
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(24.dp),
        )
      }
      return
    }

    // Studio Album Art Card
    Box(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 24.dp, vertical = 8.dp)
          .height(180.dp)
          .clip(RoundedCornerShape(24.dp))
          .background(
            Brush.linearGradient(
              listOf(
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.secondaryContainer,
              )
            )
          ),
      contentAlignment = Alignment.Center,
    ) {
      Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
          modifier = Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            Icons.Filled.MusicNote,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(34.dp),
          )
        }
        Text(
          text = state.currentTitle.ifBlank { stringResource(R.string.player_music_title) },
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(horizontal = 16.dp),
        )
        Text(
          text = stringResource(R.string.player_background_note),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 16.dp),
        )
      }
    }

    PlayerControlsBar(player = player, state = state)

    LazyColumn(
      modifier = Modifier.fillMaxWidth().weight(1f),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      itemsIndexed(audioFiles, key = { _, f -> f.id }) { index, file ->
        val active = index == state.currentIndex
        Surface(
          shape = RoundedCornerShape(12.dp),
          color =
            if (active) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow,
          modifier =
            Modifier.fillMaxWidth().clickable {
              player?.seekTo(index, 0L)
              player?.play()
            },
        ) {
          Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(Icons.Filled.AudioFile, contentDescription = null)
            Column(modifier = Modifier.weight(1f)) {
              Text(file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(
                FormatUtils.formatBytes(file.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun PlayerControlsBar(
  player: Player?,
  state: PlayerUiState,
) {
  var showSpeedMenu by remember { mutableStateOf(false) }

  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
      if (state.currentTitle.isNotBlank()) {
        Text(
          text = state.currentTitle,
          style = MaterialTheme.typography.titleSmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      val duration = state.durationMs.coerceAtLeast(1L)
      val sliderVal = (state.currentPositionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
      Slider(
        value = sliderVal,
        onValueChange = { frac ->
          player?.seekTo((frac * duration).toLong())
        },
        modifier = Modifier.fillMaxWidth().testTag("player_seek_bar"),
      )

      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(FormatUtils.formatDuration(state.currentPositionMs), style = MaterialTheme.typography.labelSmall)
        Text(FormatUtils.formatDuration(state.durationMs), style = MaterialTheme.typography.labelSmall)
      }

      Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = { player?.seekToPrevious() },
          enabled = state.playlistSize > 1,
          modifier = Modifier.testTag("player_prev_btn"),
        ) {
          Icon(Icons.Filled.SkipPrevious, contentDescription = stringResource(R.string.player_previous))
        }

        FilledIconButton(
          onClick = {
            if (state.isPlaying) player?.pause() else player?.play()
          },
          modifier = Modifier.size(52.dp).testTag("player_play_pause_btn"),
        ) {
          Icon(
            imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            contentDescription = stringResource(if (state.isPlaying) R.string.player_pause else R.string.player_play),
          )
        }

        IconButton(
          onClick = { player?.seekToNext() },
          enabled = state.playlistSize > 1,
          modifier = Modifier.testTag("player_next_btn"),
        ) {
          Icon(Icons.Filled.SkipNext, contentDescription = stringResource(R.string.player_next))
        }

        Box {
          IconButton(onClick = { showSpeedMenu = true }, modifier = Modifier.testTag("player_speed_btn")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Filled.Speed, contentDescription = stringResource(R.string.player_speed))
            }
          }
          DropdownMenu(expanded = showSpeedMenu, onDismissRequest = { showSpeedMenu = false }) {
            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
              DropdownMenuItem(
                text = { Text("${spd}x") },
                onClick = {
                  player?.playbackParameters = PlaybackParameters(spd)
                  showSpeedMenu = false
                },
              )
            }
          }
        }
      }

      // Volume Slider
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(Icons.Filled.VolumeUp, contentDescription = stringResource(R.string.player_volume), modifier = Modifier.size(20.dp))
        Slider(
          value = state.volume,
          onValueChange = { vol -> player?.volume = vol.coerceIn(0f, 1f) },
          modifier = Modifier.weight(1f).testTag("player_volume_slider"),
        )
        Text("${state.playbackSpeed}x", style = MaterialTheme.typography.labelSmall)
      }
    }
  }
}
