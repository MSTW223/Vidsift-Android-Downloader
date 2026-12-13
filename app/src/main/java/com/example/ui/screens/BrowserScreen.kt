package com.example.ui.screens

import android.content.Intent
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.browser.DetectedWebMedia
import com.example.browser.configureBrowserWebView
import com.example.data.BookmarkRecord
import com.example.utils.FormatUtils
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
  initialUrl: String?,
  autoDetectMedia: Boolean,
  bookmarks: List<BookmarkRecord>,
  onAddBookmark: (String, String) -> Unit,
  onRemoveBookmark: (Long) -> Unit,
  onDownloadMediaUrl: (String, Boolean) -> Unit,
  onShowMessage: (String) -> Unit,
) {
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current

  var currentUrl by rememberSaveable { mutableStateOf(initialUrl ?: "https://archive.org/details/movies") }
  var addressInput by rememberSaveable { mutableStateOf(currentUrl) }
  var pageTitle by rememberSaveable { mutableStateOf("Browser") }
  var loadProgress by remember { mutableIntStateOf(0) }
  var canGoBack by remember { mutableStateOf(false) }
  var canGoForward by remember { mutableStateOf(false) }
  var showBookmarksSheet by remember { mutableStateOf(false) }
  var showDetectedSheet by remember { mutableStateOf(false) }
  val detectedMedia = remember { mutableStateListOf<DetectedWebMedia>() }
  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  val isDisposed = remember { AtomicBoolean(false) }

  val isBookmarked = bookmarks.any { it.url.equals(currentUrl, ignoreCase = true) }

  BackHandler(enabled = canGoBack) {
    runCatching { webViewRef?.goBack() }
  }

  DisposableEffect(Unit) {
    isDisposed.set(false)
    onDispose {
      isDisposed.set(true)
      runCatching {
        webViewRef?.apply {
          stopLoading()
          webViewClient = WebViewClient()
          destroy()
        }
      }
      webViewRef = null
    }
  }

  fun navigateTo(raw: String) {
    val normalized = FormatUtils.normalizeBrowserInput(raw)
    currentUrl = normalized
    addressInput = normalized
    detectedMedia.clear()
    runCatching { webViewRef?.loadUrl(normalized) }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    // Top URL / Search + Navigation Toolbar
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp) {
      Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
        OutlinedTextField(
          value = addressInput,
          onValueChange = { addressInput = it },
          placeholder = { Text(stringResource(R.string.browser_url_hint)) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
          keyboardActions = KeyboardActions(onGo = { navigateTo(addressInput) }),
          trailingIcon = {
            Row {
              IconButton(
                onClick = {
                  if (isBookmarked) {
                    bookmarks.firstOrNull { it.url.equals(currentUrl, true) }?.let { onRemoveBookmark(it.id) }
                  } else {
                    onAddBookmark(pageTitle, currentUrl)
                  }
                },
                modifier = Modifier.testTag("browser_bookmark_toggle"),
              ) {
                Icon(
                  imageVector = if (isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                  contentDescription = stringResource(R.string.browser_add_bookmark),
                  tint = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          },
          modifier = Modifier.fillMaxWidth().testTag("browser_url_input"),
          shape = RoundedCornerShape(14.dp),
        )

        Row(
          modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row {
            IconButton(
              onClick = { runCatching { webViewRef?.goBack() } },
              enabled = canGoBack,
              modifier = Modifier.testTag("browser_back_btn"),
            ) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.browser_back))
            }
            IconButton(
              onClick = { runCatching { webViewRef?.goForward() } },
              enabled = canGoForward,
              modifier = Modifier.testTag("browser_forward_btn"),
            ) {
              Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = stringResource(R.string.browser_forward))
            }
            IconButton(
              onClick = { runCatching { webViewRef?.reload() } },
              modifier = Modifier.testTag("browser_refresh_btn"),
            ) {
              Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.browser_refresh))
            }
          }
          Row {
            IconButton(
              onClick = { showBookmarksSheet = true },
              modifier = Modifier.testTag("browser_bookmarks_btn"),
            ) {
              Icon(Icons.Filled.Bookmarks, contentDescription = stringResource(R.string.browser_bookmarks))
            }
            val copiedMsg = stringResource(R.string.browser_url_copied)
            IconButton(
              onClick = {
                clipboard.setText(AnnotatedString(currentUrl))
                onShowMessage(copiedMsg)
              },
              modifier = Modifier.testTag("browser_copy_btn"),
            ) {
              Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.browser_copy_url))
            }
            IconButton(
              onClick = {
                runCatching {
                  val share =
                    Intent(Intent.ACTION_SEND).apply {
                      type = "text/plain"
                      putExtra(Intent.EXTRA_TEXT, currentUrl)
                    }
                  context.startActivity(Intent.createChooser(share, currentUrl))
                }
              },
              modifier = Modifier.testTag("browser_share_btn"),
            ) {
              Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.browser_share_url))
            }
          }
        }
        if (loadProgress in 1..99) {
          LinearProgressIndicator(
            progress = { loadProgress / 100f },
            modifier = Modifier.fillMaxWidth().height(2.dp),
          )
        }
      }
    }

    // WebView + Floating Download Detection Button
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
          WebView(ctx).apply {
            configureBrowserWebView(
              webView = this,
              autoDetectMedia = autoDetectMedia,
              isDisposed = { isDisposed.get() },
              onUrlChanged = { url ->
                if (!isDisposed.get()) {
                  currentUrl = url
                  addressInput = url
                }
              },
              onTitleChanged = { title ->
                if (!isDisposed.get()) pageTitle = title
              },
              onProgressChanged = { pct ->
                if (!isDisposed.get()) loadProgress = pct
              },
              onNavigationStateChanged = { back, fwd ->
                if (!isDisposed.get()) {
                  canGoBack = back
                  canGoForward = fwd
                }
              },
              onMediaDetected = { media ->
                if (!isDisposed.get() && detectedMedia.none { it.url == media.url }) {
                  detectedMedia.add(media)
                }
              },
            )
            runCatching { loadUrl(currentUrl) }
            webViewRef = this
          }
        },
      )

      this@Column.AnimatedVisibility(
        visible = detectedMedia.isNotEmpty(),
        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
      ) {
        ExtendedFloatingActionButton(
          onClick = { showDetectedSheet = true },
          icon = { Icon(Icons.Filled.Download, contentDescription = null) },
          text = { Text(stringResource(R.string.browser_detected_media, detectedMedia.size)) },
          containerColor = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary,
          modifier = Modifier.testTag("browser_detected_fab"),
        )
      }
    }
  }

  if (showBookmarksSheet) {
    ModalBottomSheet(onDismissRequest = { showBookmarksSheet = false }) {
      Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Text(stringResource(R.string.browser_bookmarks), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(10.dp))
        if (bookmarks.isEmpty()) {
          Text(
            text = stringResource(R.string.browser_empty_bookmarks),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            items(bookmarks, key = { it.id }) { bm ->
              ListItem(
                headlineContent = { Text(bm.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = { Text(bm.url, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingContent = {
                  IconButton(onClick = { onRemoveBookmark(bm.id) }) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.common_delete))
                  }
                },
                modifier =
                  Modifier.clickable {
                    showBookmarksSheet = false
                    navigateTo(bm.url)
                  },
              )
            }
          }
        }
      }
    }
  }

  if (showDetectedSheet) {
    ModalBottomSheet(onDismissRequest = { showDetectedSheet = false }) {
      Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Text(
          text = stringResource(R.string.browser_detected_media, detectedMedia.size),
          style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          text = stringResource(R.string.browser_legal_note),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        LazyColumn(
          modifier = Modifier.fillMaxWidth(),
          contentPadding = PaddingValues(bottom = 24.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(detectedMedia, key = { it.url }) { media ->
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier =
                Modifier.fillMaxWidth().clickable {
                  showDetectedSheet = false
                  onDownloadMediaUrl(media.url, media.isAudio)
                },
            ) {
              Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector = if (media.isAudio) Icons.Filled.AudioFile else Icons.Filled.VideoFile,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(media.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  Text(
                    media.url,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                Icon(
                  imageVector = Icons.Filled.Download,
                  contentDescription = stringResource(R.string.browser_download_btn),
                  tint = MaterialTheme.colorScheme.secondary,
                )
              }
            }
          }
        }
      }
    }
  }
}
