package com.example.network

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.concurrent.ConcurrentHashMap

/**
 * Shares authorized WebView browser session cookies with OkHttp (MediaProbeService & DownloadEngine)
 * without logging or persisting sensitive credentials externally. Falls back to an in-memory jar
 * when running under JVM/Robolectric unit tests where WebView CookieManager may not be initialized.
 */
class WebViewCookieJar : CookieJar {
  private val memoryStore = ConcurrentHashMap<String, List<Cookie>>()

  override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
    if (cookies.isEmpty()) return
    val key = url.host
    val existing = memoryStore[key].orEmpty().filter { prev -> cookies.none { it.name == prev.name } }
    memoryStore[key] = existing + cookies

    runCatching {
      val cm = CookieManager.getInstance()
      cookies.forEach { cookie ->
        cm.setCookie(url.toString(), cookie.toString())
      }
    }
  }

  override fun loadForRequest(url: HttpUrl): List<Cookie> {
    val combined = LinkedHashMap<String, Cookie>()

    // 1. In-memory cookies from redirects/responses
    memoryStore[url.host].orEmpty().forEach { cookie ->
      if (cookie.expiresAt >= System.currentTimeMillis()) {
        combined[cookie.name] = cookie
      }
    }

    // 2. Authorized cookies from integrated WebView CookieManager (e.g., if user signed in via Browser)
    runCatching {
      val cm = CookieManager.getInstance()
      val rawHeader = cm.getCookie(url.toString())
      if (!rawHeader.isNullOrBlank()) {
        rawHeader.split(";").forEach { part ->
          val trimmed = part.trim()
          val eqIdx = trimmed.indexOf('=')
          if (eqIdx > 0) {
            val name = trimmed.substring(0, eqIdx).trim()
            val value = trimmed.substring(eqIdx + 1).trim()
            if (name.isNotEmpty()) {
              Cookie.Builder()
                .name(name)
                .value(value)
                .domain(url.host)
                .build()
                .let { combined[name] = it }
            }
          }
        }
      }
    }

    return combined.values.toList()
  }

  fun hasCookiesForUrl(url: String): Boolean {
    val cmHas =
      runCatching { !CookieManager.getInstance().getCookie(url).isNullOrBlank() }.getOrDefault(false)
    if (cmHas) return true
    val host = runCatching { java.net.URI(url).host }.getOrNull() ?: return false
    return !memoryStore[host].isNullOrEmpty()
  }
}
