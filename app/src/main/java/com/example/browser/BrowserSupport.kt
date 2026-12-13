package com.example.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.utils.FormatUtils

data class DetectedWebMedia(
  val url: String,
  val label: String,
  val isAudio: Boolean,
)

object WebMediaSniffer {
  private val mediaExtensions =
    setOf("mp4", "webm", "mkv", "mov", "m4v", "mp3", "m4a", "aac", "flac", "ogg", "wav", "m3u8", "mpd")

  fun isDirectMediaUrl(url: String): Boolean {
    val clean = url.substringBefore('?').substringBefore('#').lowercase()
    val ext = clean.substringAfterLast('.', "")
    return ext in mediaExtensions
  }

  const val DOM_INSPECT_JS = """
    (function() {
      var found = [];
      var els = document.querySelectorAll('video, audio, source');
      for (var i = 0; i < els.length; i++) {
        var src = els[i].currentSrc || els[i].getAttribute('src');
        if (src && (src.indexOf('http://') === 0 || src.indexOf('https://') === 0)) {
          found.push(src);
        }
      }
      var metas = document.querySelectorAll('meta[property="og:video"], meta[property="og:video:secure_url"], meta[property="og:video:url"]');
      for (var j = 0; j < metas.length; j++) {
        var content = metas[j].getAttribute('content');
        if (content && (content.indexOf('http://') === 0 || content.indexOf('https://') === 0)) {
          found.push(content);
        }
      }
      return JSON.stringify(found);
    })();
  """
}

@SuppressLint("SetJavaScriptEnabled")
fun configureBrowserWebView(
  webView: WebView,
  autoDetectMedia: Boolean,
  isDisposed: () -> Boolean = { false },
  onUrlChanged: (String) -> Unit,
  onTitleChanged: (String) -> Unit,
  onProgressChanged: (Int) -> Unit,
  onNavigationStateChanged: (canGoBack: Boolean, canGoForward: Boolean) -> Unit,
  onMediaDetected: (DetectedWebMedia) -> Unit,
) {
  runCatching {
    webView.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      builtInZoomControls = true
      displayZoomControls = false
      useWideViewPort = true
      loadWithOverviewMode = true
      mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    }
  }

  webView.webChromeClient =
    object : WebChromeClient() {
      override fun onProgressChanged(view: WebView?, newProgress: Int) {
        if (isDisposed()) return
        runCatching { onProgressChanged(newProgress) }
      }

      override fun onReceivedTitle(view: WebView?, title: String?) {
        if (isDisposed()) return
        if (!title.isNullOrBlank()) runCatching { onTitleChanged(title) }
      }
    }

  webView.webViewClient =
    object : WebViewClient() {
      override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        if (isDisposed()) return
        if (!url.isNullOrBlank()) runCatching { onUrlChanged(url) }
        view?.let { wv ->
          runCatching { onNavigationStateChanged(wv.canGoBack(), wv.canGoForward()) }
        }
      }

      override fun onPageFinished(view: WebView?, url: String?) {
        if (isDisposed()) return
        if (!url.isNullOrBlank()) runCatching { onUrlChanged(url) }
        runCatching { android.webkit.CookieManager.getInstance().flush() }
        view?.let { wv ->
          runCatching { onNavigationStateChanged(wv.canGoBack(), wv.canGoForward()) }
          if (autoDetectMedia && !isDisposed()) {
            runCatching {
              wv.evaluateJavascript(WebMediaSniffer.DOM_INSPECT_JS) { jsonResult ->
                if (isDisposed()) return@evaluateJavascript
                runCatching {
                  parseJsMediaArray(jsonResult).forEach { mediaUrl ->
                    if (FormatUtils.isValidHttpUrl(mediaUrl)) {
                      val name = FormatUtils.guessFileNameFromUrl(mediaUrl, null, null)
                      onMediaDetected(
                        DetectedWebMedia(
                          url = mediaUrl,
                          label = name,
                          isAudio = FormatUtils.isAudioFile(null, name),
                        )
                      )
                    }
                  }
                }
              }
            }
          }
        }
      }

      override fun onLoadResource(view: WebView?, url: String?) {
        if (isDisposed()) return
        if (autoDetectMedia && !url.isNullOrBlank() && WebMediaSniffer.isDirectMediaUrl(url) && FormatUtils.isValidHttpUrl(url)) {
          runCatching {
            val name = FormatUtils.guessFileNameFromUrl(url, null, null)
            onMediaDetected(
              DetectedWebMedia(
                url = url,
                label = name,
                isAudio = FormatUtils.isAudioFile(null, name),
              )
            )
          }
        }
      }

      override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        if (isDisposed()) return true
        val target = runCatching { request?.url?.toString() }.getOrNull() ?: return false
        return !(target.startsWith("http://") || target.startsWith("https://"))
      }
    }
}

private fun parseJsMediaArray(raw: String?): List<String> {
  if (raw.isNullOrBlank() || raw == "null") return emptyList()
  val unquoted =
    raw.trim()
      .removeSurrounding("\"")
      .replace("\\\"", "\"")
      .replace("\\/", "/")
  return Regex("""https?://[^\s"\],]+""")
    .findAll(unquoted)
    .map { it.value }
    .distinct()
    .toList()
}
