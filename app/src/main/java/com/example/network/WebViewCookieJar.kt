package com.example.network

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Shares WebView browser session cookies with OkHttp (MediaProbeService & DownloadEngine)
 * without logging or persisting sensitive credentials externally. Falls back to an in-memory jar
 * when running under JVM/Robolectric unit tests where WebView CookieManager may not be initialized.
 */
class WebViewCookieJar : CookieJar {
  private val memoryStore = ConcurrentHashMap<String, List<Cookie>>()

  override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
    if (cookies.isEmpty()) return
    val key = url.host.lowercase(Locale.US)
    val existing = memoryStore[key].orEmpty().filter { prev -> cookies.none { it.name == prev.name } }
    memoryStore[key] = existing + cookies

    runCatching {
      val cm = CookieManager.getInstance()
      cookies.forEach { cookie ->
        cm.setCookie(url.toString(), cookie.toString())
      }
      cm.flush()
    }
  }

  override fun loadForRequest(url: HttpUrl): List<Cookie> {
    val combined = LinkedHashMap<String, Cookie>()
    val hostKey = url.host.lowercase(Locale.US)

    // 1. In-memory cookies from redirects/responses
    memoryStore[hostKey].orEmpty().forEach { cookie ->
      if (cookie.expiresAt >= System.currentTimeMillis()) {
        combined[cookie.name] = cookie
      }
    }

    // 2. Cookies from integrated WebView CookieManager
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
            if (name.isNotEmpty() && value.isNotEmpty()) {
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
      runCatching { parseCookieHeaderHasActiveCookie(CookieManager.getInstance().getCookie(url)) }
        .getOrDefault(false)
    if (cmHas) return true
    val host = runCatching { java.net.URI(url).host?.lowercase(Locale.US) }.getOrNull() ?: return false
    val now = System.currentTimeMillis()
    return memoryStore[host].orEmpty().any { it.expiresAt >= now && it.value.isNotEmpty() }
  }

  private fun parseCookieHeaderHasActiveCookie(rawHeader: String?): Boolean {
    if (rawHeader.isNullOrBlank()) return false
    return rawHeader.split(";").any { part ->
      val trimmed = part.trim()
      val eqIdx = trimmed.indexOf('=')
      if (eqIdx <= 0) return@any false
      val name = trimmed.substring(0, eqIdx).trim()
      val value = trimmed.substring(eqIdx + 1).trim()
      name.isNotEmpty() && value.isNotEmpty()
    }
  }

  /**
   * Thoroughly clears both in-memory OkHttp cookies and Android WebView CookieManager entries
   * across root domains and common platform subdomains (www, m, i, l, api, graph).
   */
  fun clearDomains(domains: List<String>) {
    val normalizedDomains = domains.map { it.trim().lowercase(Locale.US).removePrefix(".") }.filter { it.isNotEmpty() }
    if (normalizedDomains.isEmpty()) return

    val keysToRemove =
      memoryStore.keys.filter { host ->
        normalizedDomains.any { d -> host == d || host.endsWith(".$d") }
      }
    keysToRemove.forEach { memoryStore.remove(it) }

    runCatching {
      val cm = CookieManager.getInstance()
      val prefixes = listOf("", "www.", "m.", "mbasic.", "i.", "l.", "api.", "graph.")
      normalizedDomains.forEach { domain ->
        prefixes.forEach { prefix ->
          val urls = listOf("https://$prefix$domain/", "https://$prefix$domain")
          urls.forEach { targetUrl ->
            val rawCookies = cm.getCookie(targetUrl)
            if (!rawCookies.isNullOrBlank()) {
              rawCookies.split(";").forEach { part ->
                val name = part.substringBefore('=').trim()
                if (name.isNotEmpty()) {
                  // First overwrite value to empty (handles engines/shadows that ignore pre-expired cookies)
                  cm.setCookie(targetUrl, "$name=; Path=/")
                  cm.setCookie(targetUrl, "$name=; Domain=$domain; Path=/")
                  cm.setCookie(targetUrl, "$name=; Domain=.$domain; Path=/")
                  // Then set immediate expiration so Chromium/WebView evicts the entry from storage
                  cm.setCookie(targetUrl, "$name=; Expires=Thu, 01 Jan 1970 00:00:00 GMT")
                  cm.setCookie(targetUrl, "$name=; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0")
                  cm.setCookie(targetUrl, "$name=; Domain=.$domain; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0")
                  cm.setCookie(targetUrl, "$name=; Domain=$domain; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0")
                }
              }
            }
          }
        }
      }
      cm.flush()
    }
  }
}
