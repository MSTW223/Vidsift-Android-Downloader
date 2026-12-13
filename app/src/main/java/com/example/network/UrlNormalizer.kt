package com.example.network

import android.net.Uri
import com.example.data.MediaPlatform
import com.example.utils.FormatUtils
import java.net.URLDecoder
import java.util.Locale

data class NormalizedUrlResult(
  val rawInput: String,
  val normalizedUrl: String?,
  val platform: MediaPlatform,
  val isValid: Boolean,
  val isShortLink: Boolean = false,
  val errorMessage: String? = null,
)

object UrlNormalizer {
  private val urlInTextRegex = Regex("""https?://[^\s<>"'\]\)]+""", RegexOption.IGNORE_CASE)
  private val bareDomainRegex =
    Regex("""(?:^|\s)((?:[a-zA-Z0-9-]+\.)+[a-zA-Z]{2,}(?:/[^\s<>"']*)?)""")

  private val trackingParams =
    setOf(
      "fbclid",
      "utm_source",
      "utm_medium",
      "utm_campaign",
      "utm_term",
      "utm_content",
      "si",
      "s",
      "t",
      "ref_src",
      "ref_url",
      "__cft__[0]",
      "__tn__",
      "is_from_webapp",
      "sender_device",
    )

  private val sensitiveLogParams =
    setOf("token", "auth", "authorization", "key", "password", "pass", "sig", "signature", "h", "cookie", "session")

  fun extractAndNormalize(rawInput: String): NormalizedUrlResult {
    return runCatching {
      val trimmed = rawInput.trim()
      if (trimmed.isEmpty()) {
        return@runCatching NormalizedUrlResult(
          rawInput = rawInput,
          normalizedUrl = null,
          platform = MediaPlatform.DIRECT,
          isValid = false,
          errorMessage = "Please enter or paste a URL.",
        )
      }

      var candidate =
        urlInTextRegex.find(trimmed)?.value
          ?: bareDomainRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { "https://$it" }
          ?: trimmed

      candidate = stripWrappingPunctuation(candidate)

      if (!FormatUtils.isValidHttpUrl(candidate)) {
        return@runCatching NormalizedUrlResult(
          rawInput = rawInput,
          normalizedUrl = null,
          platform = MediaPlatform.DIRECT,
          isValid = false,
          errorMessage = "Invalid URL. Enter a valid http:// or https:// media or post link.",
        )
      }

      // Unwrap Facebook external redirect shim (l.facebook.com/l.php?u=...)
      candidate = unwrapRedirectShim(candidate)
      // Remove benign tracking query parameters while keeping essential media/video IDs
      candidate = stripTrackingParams(candidate)

      if (!FormatUtils.isValidHttpUrl(candidate)) {
        return@runCatching NormalizedUrlResult(
          rawInput = rawInput,
          normalizedUrl = null,
          platform = MediaPlatform.DIRECT,
          isValid = false,
          errorMessage = "Invalid URL. Enter a valid http:// or https:// media or post link.",
        )
      }

      val parsedUri = Uri.parse(candidate)
      val host = parsedUri.host?.lowercase(Locale.US).orEmpty()
      val path = parsedUri.path?.lowercase(Locale.US).orEmpty()
      val platform = classifyPlatform(host, path, candidate)
      val isShortLink =
        host == "fb.watch" ||
          host == "t.co" ||
          host == "bit.ly" ||
          host == "tinyurl.com" ||
          host == "goo.gl" ||
          host == "fb.com" ||
          host == "pin.it" ||
          host == "redd.it" ||
          host == "dai.ly" ||
          host == "vm.tiktok.com" ||
          host == "vt.tiktok.com" ||
          host == "l.likee.video" ||
          host == "s.kwai.app" ||
          host == "t.snapchat.com" ||
          host == "instagr.am" ||
          path.contains("/share/") ||
          path.contains("/r/")

      NormalizedUrlResult(
        rawInput = rawInput,
        normalizedUrl = candidate,
        platform = platform,
        isValid = true,
        isShortLink = isShortLink,
      )
    }.getOrElse {
      NormalizedUrlResult(
        rawInput = rawInput,
        normalizedUrl = null,
        platform = MediaPlatform.DIRECT,
        isValid = false,
        errorMessage = "Invalid URL format.",
      )
    }
  }

  fun classifyPlatform(host: String, path: String = "", fullUrl: String = ""): MediaPlatform {
    val h = host.lowercase(Locale.US)
    val isDirectAssetPath =
      FormatUtils.isVideoFile(null, path) ||
        FormatUtils.isAudioFile(null, path) ||
        path.endsWith(".m3u8") ||
        path.endsWith(".mpd") ||
        fullUrl.contains(".m3u8", ignoreCase = true) ||
        fullUrl.contains(".mpd", ignoreCase = true)

    return when {
      // CDN direct video/audio streams from social CDNs go straight to direct/HLS engines
      (h.endsWith("fbcdn.net") || h.endsWith("twimg.com")) && isDirectAssetPath -> {
        if (fullUrl.contains(".m3u8", true) || fullUrl.contains(".mpd", true)) {
          MediaPlatform.HLS_DASH
        } else {
          MediaPlatform.DIRECT
        }
      }
      isDirectAssetPath && !isFacebookHost(h) && !isXHost(h) && !isYouTubeHost(h) -> {
        if (fullUrl.contains(".m3u8", true) || fullUrl.contains(".mpd", true)) {
          MediaPlatform.HLS_DASH
        } else {
          MediaPlatform.DIRECT
        }
      }
      isFacebookHost(h) -> MediaPlatform.FACEBOOK
      isXHost(h) -> MediaPlatform.X_TWITTER
      isYouTubeHost(h) -> MediaPlatform.YOUTUBE
      h == "archive.org" || h.endsWith(".archive.org") -> MediaPlatform.INTERNET_ARCHIVE
      else -> MediaPlatform.OPEN_WEB
    }
  }

  fun isFacebookHost(host: String): Boolean {
    val h = host.lowercase(Locale.US)
    return h == "facebook.com" ||
      h.endsWith(".facebook.com") ||
      h == "fb.watch" ||
      h == "fb.com" ||
      h.endsWith(".fb.com")
  }

  fun isXHost(host: String): Boolean {
    val h = host.lowercase(Locale.US)
    return h == "x.com" ||
      h.endsWith(".x.com") ||
      h == "twitter.com" ||
      h.endsWith(".twitter.com") ||
      h == "t.co" ||
      h == "fxtwitter.com" ||
      h == "vxtwitter.com"
  }

  fun isYouTubeHost(host: String): Boolean {
    val h = host.lowercase(Locale.US)
    return h == "youtube.com" ||
      h.endsWith(".youtube.com") ||
      h == "youtu.be" ||
      h == "youtube-nocookie.com" ||
      h.endsWith(".youtube-nocookie.com")
  }

  fun redactUrlForLog(url: String): String {
    return runCatching {
      val uri = Uri.parse(url)
      val base = "${uri.scheme}://${uri.host}${uri.path.orEmpty()}"
      val queryKeys = uri.queryParameterNames
      if (queryKeys.isEmpty()) {
        base
      } else {
        val redacted =
          queryKeys.joinToString("&") { key ->
            val lower = key.lowercase(Locale.US)
            if (sensitiveLogParams.any { lower.contains(it) }) {
              "$key=***"
            } else {
              "$key=${uri.getQueryParameter(key)?.take(24).orEmpty()}"
            }
          }
        "$base?$redacted"
      }
    }.getOrDefault("(invalid-url)")
  }

  private fun stripWrappingPunctuation(url: String): String {
    var s = url.trim().trim('"', '\'', '<', '>')
    while (s.isNotEmpty() && s.last() in charArrayOf('.', ',', ';', ')', ']', '!')) {
      // Keep ')' only if there's an unclosed '(' inside URL
      if (s.last() == ')' && s.count { it == '(' } >= s.count { it == ')' }) break
      s = s.dropLast(1)
    }
    return s
  }

  private fun unwrapRedirectShim(url: String): String {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return url
    val host = uri.host?.lowercase(Locale.US).orEmpty()
    if ((host == "l.facebook.com" || host == "lm.facebook.com") && uri.path == "/l.php") {
      val target = uri.getQueryParameter("u")
      if (!target.isNullOrBlank()) {
        val decoded = runCatching { URLDecoder.decode(target, "UTF-8") }.getOrDefault(target)
        if (FormatUtils.isValidHttpUrl(decoded)) return decoded
      }
    }
    return url
  }

  private fun stripTrackingParams(url: String): String {
    return runCatching {
      val uri = Uri.parse(url)
      val keys = uri.queryParameterNames
      if (keys.isEmpty()) return@runCatching url
      val filteredKeys = keys.filterNot { it.lowercase(Locale.US) in trackingParams }
      if (filteredKeys.size == keys.size) return@runCatching url
      val builder = uri.buildUpon().clearQuery()
      for (key in filteredKeys) {
        uri.getQueryParameters(key).forEach { value ->
          builder.appendQueryParameter(key, value)
        }
      }
      builder.build().toString()
    }.getOrDefault(url)
  }
}
