package com.example.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.data.LocalMediaFile
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.delay

data class PlayerUiState(
  val isPlaying: Boolean = false,
  val currentPositionMs: Long = 0L,
  val durationMs: Long = 0L,
  val currentTitle: String = "",
  val currentIndex: Int = 0,
  val playlistSize: Int = 0,
  val playbackSpeed: Float = 1.0f,
  val volume: Float = 1.0f,
  val isBuffering: Boolean = false,
  val errorMessage: String? = null,
)

@Composable
fun rememberPlaybackController(
  playlist: List<LocalMediaFile>,
  initialUri: String?,
): Pair<Player?, PlayerUiState> {
  val context = LocalContext.current
  var controller by remember { mutableStateOf<MediaController?>(null) }
  var controllerFuture by remember { mutableStateOf<ListenableFuture<MediaController>?>(null) }
  var uiState by remember { mutableStateOf(PlayerUiState()) }

  DisposableEffect(context) {
    val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
    val future = MediaController.Builder(context, token).buildAsync()
    controllerFuture = future
    future.addListener(
      {
        runCatching { controller = future.get() }
      },
      ContextCompat.getMainExecutor(context),
    )

    onDispose {
      controllerFuture?.let { MediaController.releaseFuture(it) }
      controller = null
    }
  }

  LaunchedEffect(controller, playlist, initialUri) {
    val player = controller ?: return@LaunchedEffect
    if (playlist.isEmpty() && initialUri.isNullOrBlank()) return@LaunchedEffect

    val mediaItems =
      if (playlist.isNotEmpty()) {
        playlist.map { file ->
          MediaItem.Builder()
            .setUri(Uri.parse(file.uriString))
            .setMediaId(file.uriString)
            .setMediaMetadata(
              MediaMetadata.Builder()
                .setTitle(file.name.substringBeforeLast('.'))
                .build()
            )
            .build()
        }
      } else {
        listOf(
          MediaItem.Builder()
            .setUri(Uri.parse(initialUri!!))
            .setMediaId(initialUri)
            .build()
        )
      }

    val startIdx =
      if (!initialUri.isNullOrBlank()) {
        playlist.indexOfFirst { it.uriString == initialUri }.coerceAtLeast(0)
      } else {
        0
      }

    val currentMediaId = player.currentMediaItem?.mediaId
    val targetMediaId = mediaItems.getOrNull(startIdx)?.mediaId
    if (currentMediaId != targetMediaId || player.mediaItemCount == 0) {
      player.setMediaItems(mediaItems, startIdx, 0L)
      player.prepare()
      player.playWhenReady = true
    }
  }

  LaunchedEffect(controller) {
    val player = controller ?: return@LaunchedEffect
    while (true) {
      uiState =
        PlayerUiState(
          isPlaying = player.isPlaying,
          currentPositionMs = player.currentPosition.coerceAtLeast(0L),
          durationMs = player.duration.coerceAtLeast(0L),
          currentTitle =
            player.currentMediaItem?.mediaMetadata?.title?.toString()
              ?: player.currentMediaItem?.mediaId?.substringAfterLast('/')
              ?: "",
          currentIndex = player.currentMediaItemIndex,
          playlistSize = player.mediaItemCount,
          playbackSpeed = player.playbackParameters.speed,
          volume = player.volume,
          isBuffering = player.playbackState == Player.STATE_BUFFERING,
          errorMessage = player.playerError?.localizedMessage,
        )
      delay(250L)
    }
  }

  return controller to uiState
}
