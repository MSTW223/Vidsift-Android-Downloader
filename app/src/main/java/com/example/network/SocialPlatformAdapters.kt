package com.example.network

import android.net.Uri
import com.example.data.DownloadType
import com.example.data.MediaFormatOption
import com.example.data.MediaPlatform
import com.example.data.MediaProbeResult
import com.example.data.ProbeFailureKind
import com.example.utils.AppLogger
import com.example.utils.FormatUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class DirectMetaProbe(
  val contentLength: Long,
  val supportsRange: Boolean,
  val contentType: String,
)

internal object HtmlMediaExtractor {
  fun readBoundedText(body: ResponseBody?, maxChars: Int = 1_500_000): String {
    if (body == null) return ""
    return runCatching {
      body.charStream().use { reader ->
        val buf = CharArray(8192)
        val sb = StringBuilder()
        while (sb.length < maxChars) {
          val read = reader.read(buf, 0, minOf(buf.size, maxChars - sb.length))
          if (read <= 0) break
          sb.appendRange(buf, 0, read)
        }
        sb.toString()
      }
    }.getOrDefault("")
  }

  fun unescapeUrl(raw: String): String {
    return raw
      .replace("&amp;", "&")
      .replace("\\u002F", "/")
      .replace("\\u002f", "/")
      .replace("\\u0026", "&")
      .replace("\\u003D", "=")
      .replace("\\u003d", "=")
      .replace("\\u0025", "%")
      .replace("\\/", "/")
      .trim()
  }

  fun extractMetaContent(html: String, key: String): String? {
    val p1 =
      Regex(
        """<meta[^>]+(?:property|name)=["']${Regex.escape(key)}["'][^>]+content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
      ).find(html)?.groupValues?.getOrNull(1)
    if (!p1.isNullOrBlank()) return unescapeUrl(p1)

    val p2 =
      Regex(
        """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']${Regex.escape(key)}["']""",
        RegexOption.IGNORE_CASE,
      ).find(html)?.groupValues?.getOrNull(1)
    return p2?.takeIf { it.isNotBlank() }?.let(::unescapeUrl)
  }

  fun extractTitle(html: String, fallback: String): String {
    val ogTitle = extractMetaContent(html, "og:title") ?: extractMetaContent(html, "twitter:title")
    if (!ogTitle.isNullOrBlank()) return decodeBasicEntities(ogTitle)
    val htmlTitle =
      Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)
        .find(html)?.groupValues?.getOrNull(1)?.trim()
    return htmlTitle?.takeIf { it.isNotBlank() }?.let(::decodeBasicEntities) ?: fallback
  }

  fun extractThumbnail(html: String): String? {
    return extractMetaContent(html, "og:image:secure_url")
      ?: extractMetaContent(html, "og:image")
      ?: extractMetaContent(html, "twitter:image")
  }

  fun extractOgVideoUrls(html: String, baseUrl: String): List<String> {
    val keys = listOf("og:video:secure_url", "og:video:url", "og:video", "twitter:player:stream")
    return keys
      .mapNotNull { extractMetaContent(html, it) }
      .map { HlsDashManifestAdapter.resolveRelativeUrl(baseUrl, it) }
      .filter { FormatUtils.isValidHttpUrl(it) }
      .distinct()
  }

  fun extractJsonLdVideoUrls(html: String, baseUrl: String): List<String> {
    val regex = Regex(""""contentUrl"\s*:\s*"(https?:[^"]+)"""", RegexOption.IGNORE_CASE)
    return regex
      .findAll(html)
      .map { HlsDashManifestAdapter.resolveRelativeUrl(baseUrl, unescapeUrl(it.groupValues[1])) }
      .filter { FormatUtils.isValidHttpUrl(it) }
      .distinct()
      .toList()
  }

  fun extractHtmlVideoAudioTags(html: String, baseUrl: String): List<String> {
    val tagRegex =
      Regex(
        """<(?:video|audio|source)[^>]+src=["']([^"']+)["'][^>]*>""",
        RegexOption.IGNORE_CASE,
      )
    return tagRegex
      .findAll(html)
      .map { HlsDashManifestAdapter.resolveRelativeUrl(baseUrl, unescapeUrl(it.groupValues[1])) }
      .filter { FormatUtils.isValidHttpUrl(it) }
      .distinct()
      .toList()
  }

  fun probeDirectMetadataWithType(
    client: OkHttpClient,
    mediaUrl: String,
    referer: String? = null,
  ): DirectMetaProbe {
    return try {
      if (!FormatUtils.isValidHttpUrl(mediaUrl)) {
        return DirectMetaProbe(-1L, false, "")
      }
      val builder = Request.Builder().url(mediaUrl).head()
      if (!referer.isNullOrBlank()) builder.header("Referer", referer)
      client.newCall(builder.build()).execute().use { resp ->
        if (resp.isSuccessful) {
          val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
          val range = resp.header("Accept-Ranges")?.contains("bytes", true) == true
          val ctype = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
          DirectMetaProbe(len, range, ctype)
        } else {
          DirectMetaProbe(-1L, false, "")
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      DirectMetaProbe(-1L, false, "")
    }
  }

  fun probeDirectMetadata(
    client: OkHttpClient,
    mediaUrl: String,
    referer: String? = null,
  ): Pair<Long, Boolean> {
    val res = probeDirectMetadataWithType(client, mediaUrl, referer)
    return res.contentLength to res.supportsRange
  }

  private fun decodeBasicEntities(text: String): String {
    return text
      .replace("&amp;", "&")
      .replace("&quot;", "\"")
      .replace("&#039;", "'")
      .replace("&apos;", "'")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .trim()
  }
}

class YouTubeOfficialAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val oEmbedEndpointBase: String = "https://www.youtube.com/oembed",
) : MediaSourceAdapter {

  override val name: String = "YouTube Official Policy Adapter"

  override fun canHandle(url: String): Boolean {
    val host = runCatching { Uri.parse(url).host?.lowercase(Locale.US) }.getOrNull() ?: return false
    return UrlNormalizer.isYouTubeHost(host)
  }

  override suspend fun probe(url: String): MediaProbeResult = withContext(Dispatchers.IO) {
    val shortTimeoutClient =
      client.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    var officialTitle: String? = null
    var officialThumb: String? = null
    var oEmbedUnavailableReason: String? = null

    val oEmbedUrl = "$oEmbedEndpointBase?url=${Uri.encode(url)}&format=json"
    try {
      val req = Request.Builder().url(oEmbedUrl).get().build()
      shortTimeoutClient.newCall(req).execute().use { resp ->
        when {
          resp.isSuccessful -> {
            val raw = HtmlMediaExtractor.readBoundedText(resp.body, 250_000)
            if (raw.trimStart().startsWith("{")) {
              val json = JSONObject(raw)
              val title = json.optString("title").trim()
              val author = json.optString("author_name").trim()
              officialTitle =
                if (title.isNotEmpty() && author.isNotEmpty()) "$title — $author"
                else title.ifBlank { null }
              officialThumb = json.optString("thumbnail_url").takeIf { it.isNotBlank() }
            }
          }
          resp.code == 401 || resp.code == 403 -> {
            oEmbedUnavailableReason = "Embedding or external metadata is disabled for this YouTube video (HTTP ${resp.code})."
          }
          resp.code == 404 -> {
            oEmbedUnavailableReason = "YouTube video was not found or is private/unavailable (HTTP 404)."
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (err: Exception) {
      AppLogger.w("YouTubeAdapter", "Official oEmbed lookup skipped/failed: ${err.javaClass.simpleName}")
    }

    val policyMessage =
      buildString {
        append(
          "YouTube prohibits third-party downloading under its Terms of Service and uses protected adaptive streams. " +
            "StreamVault does not bypass YouTube restrictions or DRM."
        )
        if (!oEmbedUnavailableReason.isNullOrBlank()) {
          append(" ($oEmbedUnavailableReason)")
        }
      }

    AppLogger.w("YouTubeAdapter", "Blocked unauthorized download for ${UrlNormalizer.redactUrlForLog(url)}")

    MediaProbeResult(
      sourceUrl = url,
      title = officialTitle ?: "YouTube Video",
      thumbnailUrl = officialThumb,
      adapterName = name,
      isSupported = false,
      isDrmProtected = true,
      unsupportedReason = policyMessage,
      platform = MediaPlatform.YOUTUBE,
      failureKind = ProbeFailureKind.DRM_OR_POLICY,
      resolvedUrl = url,
      requiresBrowserFallback = true,
    )
  }
}

class FacebookSourceAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val cookieJar: WebViewCookieJar = NetworkClient.cookieJar,
) : MediaSourceAdapter {

  override val name: String = "Facebook Public & Session Adapter"

  override fun canHandle(url: String): Boolean {
    val host = runCatching { Uri.parse(url).host?.lowercase(Locale.US) }.getOrNull() ?: return false
    return UrlNormalizer.isFacebookHost(host)
  }

  override suspend fun probe(url: String): MediaProbeResult = withContext(Dispatchers.IO) {
    try {
      if (!FormatUtils.isValidHttpUrl(url)) {
        return@withContext MediaProbeResult(
          sourceUrl = url,
          title = "Facebook Video",
          adapterName = name,
          isSupported = false,
          unsupportedReason = "Invalid Facebook URL.",
          platform = MediaPlatform.FACEBOOK,
          failureKind = ProbeFailureKind.INVALID_URL,
        )
      }
      val hasSession = cookieJar.hasCookiesForUrl(url)
      AppLogger.d(
        "FacebookAdapter",
        "Probing ${UrlNormalizer.redactUrlForLog(url)} (authorizedBrowserCookies=$hasSession)",
      )

      val req =
        Request.Builder()
          .url(url)
          .header("User-Agent", NetworkClient.DESKTOP_USER_AGENT)
          .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
          .header("Sec-Fetch-Mode", "navigate")
          .get()
          .build()

      client.newCall(req).execute().use { resp ->
        val finalUrl = resp.request.url.toString()
        val statusCode = resp.code
        val contentType = resp.header("Content-Type")?.lowercase(Locale.US).orEmpty()

        // If server redirected directly to an MP4/M3U8 asset
        if (FormatUtils.isVideoFile(contentType, finalUrl) || contentType.contains("mpegurl")) {
          return@withContext DirectMediaSourceAdapter(client).probe(finalUrl).copy(
            sourceUrl = url,
            resolvedUrl = finalUrl,
            platform = MediaPlatform.FACEBOOK,
          )
        }

        if (statusCode == 401 || statusCode == 403) {
          return@withContext loginRequiredResult(
            sourceUrl = url,
            finalUrl = finalUrl,
            detail = "Facebook returned HTTP $statusCode. Sign in inside the integrated Browser or ensure the post is public.",
          )
        }

        if (statusCode == 404 || statusCode == 410) {
          return@withContext MediaProbeResult(
            sourceUrl = url,
            title = "Facebook Video",
            adapterName = name,
            isSupported = false,
            unsupportedReason = "Facebook post not found or was removed (HTTP $statusCode).",
            platform = MediaPlatform.FACEBOOK,
            failureKind = ProbeFailureKind.UNAVAILABLE,
            resolvedUrl = finalUrl,
          )
        }

        if (statusCode == 429 || statusCode >= 500) {
          return@withContext MediaProbeResult(
            sourceUrl = url,
            title = "Facebook Video",
            adapterName = name,
            isSupported = false,
            unsupportedReason = "Facebook returned HTTP $statusCode (rate limited or temporarily unavailable).",
            platform = MediaPlatform.FACEBOOK,
            failureKind = ProbeFailureKind.UNAVAILABLE,
            resolvedUrl = finalUrl,
            requiresBrowserFallback = true,
          )
        }

        if (!resp.isSuccessful) {
          return@withContext MediaProbeResult(
            sourceUrl = url,
            title = "Facebook Video",
            adapterName = name,
            isSupported = false,
            unsupportedReason = "Facebook returned HTTP $statusCode ${resp.message}.",
            platform = MediaPlatform.FACEBOOK,
            failureKind = ProbeFailureKind.UNAVAILABLE,
            resolvedUrl = finalUrl,
            requiresBrowserFallback = true,
          )
        }

        val html = HtmlMediaExtractor.readBoundedText(resp.body, 1_500_000)
        val title = HtmlMediaExtractor.extractTitle(html, "Facebook Video")
        val thumb = HtmlMediaExtractor.extractThumbnail(html)

        // Check for login redirect or login wall
        val finalPath = runCatching { Uri.parse(finalUrl).path?.lowercase(Locale.US) }.getOrNull().orEmpty()
        val isLoginRedirect =
          finalPath.startsWith("/login") ||
            finalPath.contains("/checkpoint") ||
            html.contains("""id="login_form"""", ignoreCase = true) ||
            html.contains("You must log in to continue", ignoreCase = true)

        val candidates = linkedMapOf<String, Pair<String, Int>>() // url -> (label, height)

        // 1. Public OpenGraph / JSON-LD / HTML5 video tags
        HtmlMediaExtractor.extractOgVideoUrls(html, finalUrl).forEach {
          candidates.putIfAbsent(it, "Original (Public OG)" to 720)
        }
        HtmlMediaExtractor.extractJsonLdVideoUrls(html, finalUrl).forEach {
          candidates.putIfAbsent(it, "Original (Video)" to 720)
        }
        HtmlMediaExtractor.extractHtmlVideoAudioTags(html, finalUrl).forEach {
          candidates.putIfAbsent(it, "Original (HTML5)" to 480)
        }

        // 2. Publicly embedded progressive stream metadata in page payload (if served by Facebook)
        val hdPatterns =
          listOf(
            """"browser_native_hd_url"\s*:\s*"(https?:[^"]+)"""",
            """"playable_url_quality_hd"\s*:\s*"(https?:[^"]+)"""",
            """"hd_src_no_ratelimit"\s*:\s*"(https?:[^"]+)"""",
            """"hd_src"\s*:\s*"(https?:[^"]+)"""",
          )
        val sdPatterns =
          listOf(
            """"browser_native_sd_url"\s*:\s*"(https?:[^"]+)"""",
            """"playable_url"\s*:\s*"(https?:[^"]+)"""",
            """"sd_src_no_ratelimit"\s*:\s*"(https?:[^"]+)"""",
            """"sd_src"\s*:\s*"(https?:[^"]+)"""",
          )

        for (pattern in hdPatterns) {
          Regex(pattern).findAll(html).forEach { match ->
            val resolved = HtmlMediaExtractor.unescapeUrl(match.groupValues[1])
            if (FormatUtils.isValidHttpUrl(resolved)) {
              candidates.putIfAbsent(resolved, "720p HD" to 720)
            }
          }
        }
        for (pattern in sdPatterns) {
          Regex(pattern).findAll(html).forEach { match ->
            val resolved = HtmlMediaExtractor.unescapeUrl(match.groupValues[1])
            if (FormatUtils.isValidHttpUrl(resolved)) {
              candidates.putIfAbsent(resolved, "480p SD" to 480)
            }
          }
        }

        val formats =
          candidates.entries.take(6).mapIndexedNotNull { index, (mediaUrl, meta) ->
            val isHls = mediaUrl.contains(".m3u8", ignoreCase = true)
            val isDash = mediaUrl.contains(".mpd", ignoreCase = true)
            val directMeta =
              if (!isHls && !isDash) {
                HtmlMediaExtractor.probeDirectMetadataWithType(client, mediaUrl, referer = finalUrl)
              } else {
                DirectMetaProbe(-1L, false, "")
              }
            if (!isHls && !isDash && (directMeta.contentType.contains("html") || directMeta.contentType.contains("xhtml"))) {
              return@mapIndexedNotNull null
            }
            val (label, height) = meta
            MediaFormatOption(
              id = "fb_${index}_$height",
              resolutionLabel = label,
              heightPx = height,
              widthPx = if (height >= 720) 1280 else 854,
              formatContainer = if (isHls) "TS / HLS" else "MP4",
              videoCodec = "H.264",
              audioAvailable = true,
              isAudioOnly = false,
              downloadType =
                when {
                  isHls -> DownloadType.HLS
                  isDash -> DownloadType.DASH
                  else -> DownloadType.DIRECT
                },
              estimatedBytes = directMeta.contentLength,
              streamUrl = mediaUrl,
              mimeType = if (isHls) "video/mp2t" else "video/mp4",
            )
          }.sortedByDescending { it.heightPx }

        if (formats.isEmpty()) {
          return@withContext if (isLoginRedirect) {
            loginRequiredResult(
              sourceUrl = url,
              finalUrl = finalUrl,
              title = title,
              thumb = thumb,
              detail =
                if (hasSession) {
                  "Facebook requires a fresh sign-in or does not permit downloading this video. Open it in the integrated Browser to play and detect authorized media."
                } else {
                  "Facebook requires login or restricts unauthenticated access for this link. Open in the integrated Browser to sign in, or verify the video is public."
                },
            )
          } else {
            AppLogger.w("FacebookAdapter", "No public media streams found at ${UrlNormalizer.redactUrlForLog(finalUrl)}")
            MediaProbeResult(
              sourceUrl = url,
              title = title,
              thumbnailUrl = thumb,
              adapterName = name,
              isSupported = false,
              unsupportedReason =
                "No directly accessible video stream was found in this Facebook link (the post may be private, photo-only, or require interactive playback in the Browser).",
              platform = MediaPlatform.FACEBOOK,
              failureKind = ProbeFailureKind.NO_MEDIA_FOUND,
              resolvedUrl = finalUrl,
              requiresBrowserFallback = true,
            )
          }
        }

        AppLogger.d("FacebookAdapter", "Resolved ${formats.size} Facebook media format(s)")
        MediaProbeResult(
          sourceUrl = url,
          title = title,
          thumbnailUrl = thumb,
          adapterName = name,
          isSupported = true,
          supportsRange = formats.any { it.downloadType == DownloadType.DIRECT },
          formats = formats,
          headers = mapOf("Referer" to finalUrl),
          platform = MediaPlatform.FACEBOOK,
          resolvedUrl = finalUrl,
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: IOException) {
      AppLogger.e("FacebookAdapter", "Network failure for ${UrlNormalizer.redactUrlForLog(url)}", e)
      MediaProbeResult(
        sourceUrl = url,
        title = "Facebook Video",
        adapterName = name,
        isSupported = false,
        unsupportedReason = "Network error connecting to Facebook: ${e.message ?: e.javaClass.simpleName}",
        platform = MediaPlatform.FACEBOOK,
        failureKind = ProbeFailureKind.NETWORK_ERROR,
        requiresBrowserFallback = true,
      )
    } catch (e: Exception) {
      AppLogger.e("FacebookAdapter", "Unexpected failure for ${UrlNormalizer.redactUrlForLog(url)}", e)
      MediaProbeResult(
        sourceUrl = url,
        title = "Facebook Video",
        adapterName = name,
        isSupported = false,
        unsupportedReason = "Could not inspect Facebook link: ${e.message ?: e.javaClass.simpleName}",
        platform = MediaPlatform.FACEBOOK,
        failureKind = ProbeFailureKind.UNAVAILABLE,
        requiresBrowserFallback = true,
      )
    }
  }

  private fun loginRequiredResult(
    sourceUrl: String,
    finalUrl: String,
    title: String = "Facebook Video",
    thumb: String? = null,
    detail: String,
  ): MediaProbeResult {
    AppLogger.w("FacebookAdapter", "Login required for ${UrlNormalizer.redactUrlForLog(finalUrl)}")
    return MediaProbeResult(
      sourceUrl = sourceUrl,
      title = title,
      thumbnailUrl = thumb,
      adapterName = name,
      isSupported = false,
      unsupportedReason = detail,
      platform = MediaPlatform.FACEBOOK,
      failureKind = ProbeFailureKind.LOGIN_REQUIRED,
      resolvedUrl = finalUrl,
      requiresBrowserFallback = true,
    )
  }
}

class XTwitterSourceAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val cookieJar: WebViewCookieJar = NetworkClient.cookieJar,
  private val syndicationEndpointBase: String = "https://cdn.syndication.twimg.com/tweet-result",
  private val onRedirectToExternalUrl: (suspend (String) -> MediaProbeResult)? = null,
) : MediaSourceAdapter {

  override val name: String = "X (Twitter) Public & Syndication Adapter"

  override fun canHandle(url: String): Boolean {
    val host = runCatching { Uri.parse(url).host?.lowercase(Locale.US) }.getOrNull() ?: return false
    return UrlNormalizer.isXHost(host)
  }

  override suspend fun probe(url: String): MediaProbeResult = withContext(Dispatchers.IO) {
    try {
      if (!FormatUtils.isValidHttpUrl(url)) {
        return@withContext MediaProbeResult(
          sourceUrl = url,
          title = "X Video",
          adapterName = name,
          isSupported = false,
          unsupportedReason = "Invalid X (Twitter) URL.",
          platform = MediaPlatform.X_TWITTER,
          failureKind = ProbeFailureKind.INVALID_URL,
        )
      }

      val hasSession = cookieJar.hasCookiesForUrl(url)
      AppLogger.d(
        "XAdapter",
        "Probing ${UrlNormalizer.redactUrlForLog(url)} (authorizedBrowserCookies=$hasSession)",
      )

      // 1. Resolve t.co or HTTP redirects first
      var resolvedUrl = url
      var pageHtml = ""
      var pageStatus = 0

      val req =
        Request.Builder()
          .url(url)
          .header("User-Agent", NetworkClient.DESKTOP_USER_AGENT)
          .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
          .get()
          .build()

      client.newCall(req).execute().use { resp ->
        pageStatus = resp.code
        resolvedUrl = resp.request.url.toString()
        val contentType = resp.header("Content-Type")?.lowercase(Locale.US).orEmpty()

        // If t.co or x.com redirected outside X (or directly to a media asset), delegate cleanly
        val originalHost = runCatching { Uri.parse(url).host?.lowercase(Locale.US) }.getOrNull().orEmpty()
        val resolvedHost = runCatching { Uri.parse(resolvedUrl).host?.lowercase(Locale.US) }.getOrNull().orEmpty()
        if (resolvedHost.isNotEmpty() && resolvedHost != originalHost && !UrlNormalizer.isXHost(resolvedHost)) {
          AppLogger.d("XAdapter", "Shortlink redirected outside X to ${UrlNormalizer.redactUrlForLog(resolvedUrl)}")
          onRedirectToExternalUrl?.let { delegate ->
            return@withContext delegate(resolvedUrl).copy(sourceUrl = url, resolvedUrl = resolvedUrl)
          }
          return@withContext DirectMediaSourceAdapter(client).probe(resolvedUrl).copy(
            sourceUrl = url,
            resolvedUrl = resolvedUrl,
          )
        }

        if (FormatUtils.isVideoFile(contentType, resolvedUrl) || contentType.contains("mpegurl")) {
          return@withContext DirectMediaSourceAdapter(client).probe(resolvedUrl).copy(
            sourceUrl = url,
            resolvedUrl = resolvedUrl,
            platform = MediaPlatform.X_TWITTER,
          )
        }

        if (resp.isSuccessful) {
          pageHtml = HtmlMediaExtractor.readBoundedText(resp.body, 1_000_000)
        }
      }

      if (pageStatus == 404 || pageStatus == 410) {
        return@withContext MediaProbeResult(
          sourceUrl = url,
          title = "X Post",
          adapterName = name,
          isSupported = false,
          unsupportedReason = "X post not found or deleted (HTTP $pageStatus).",
          platform = MediaPlatform.X_TWITTER,
          failureKind = ProbeFailureKind.UNAVAILABLE,
          resolvedUrl = resolvedUrl,
        )
      }

      var title = HtmlMediaExtractor.extractTitle(pageHtml, "X Video")
      var thumb = HtmlMediaExtractor.extractThumbnail(pageHtml)
      val formats = mutableListOf<MediaFormatOption>()

      // 2. Check OpenGraph / HTML5 tags if page already served public metadata
      val directUrls =
        (HtmlMediaExtractor.extractOgVideoUrls(pageHtml, resolvedUrl) +
          HtmlMediaExtractor.extractJsonLdVideoUrls(pageHtml, resolvedUrl) +
          HtmlMediaExtractor.extractHtmlVideoAudioTags(pageHtml, resolvedUrl)).distinct()

      directUrls.forEachIndexed { idx, mediaUrl ->
        val isHls = mediaUrl.contains(".m3u8", true)
        val directMeta =
          if (!isHls) HtmlMediaExtractor.probeDirectMetadataWithType(client, mediaUrl, referer = resolvedUrl)
          else DirectMetaProbe(-1L, false, "")
        if (!isHls && (directMeta.contentType.contains("html") || directMeta.contentType.contains("xhtml"))) {
          return@forEachIndexed
        }
        formats.add(
          MediaFormatOption(
            id = "x_html_$idx",
            resolutionLabel = if (isHls) "HLS Stream" else "Original",
            heightPx = 720,
            widthPx = 1280,
            formatContainer = if (isHls) "TS / HLS" else "MP4",
            videoCodec = "H.264",
            audioAvailable = true,
            isAudioOnly = false,
            downloadType = if (isHls) DownloadType.HLS else DownloadType.DIRECT,
            estimatedBytes = directMeta.contentLength,
            streamUrl = mediaUrl,
            mimeType = if (isHls) "video/mp2t" else "video/mp4",
          )
        )
      }

      // 3. If SPA shell returned no media tags, check X's public embed syndication endpoint when status ID exists
      val tweetId = extractTweetId(resolvedUrl) ?: extractTweetId(url)
      var syndicationStatus = 0
      if (formats.isEmpty() && tweetId != null) {
        val synUrl = "$syndicationEndpointBase?id=$tweetId&token=a"
        if (FormatUtils.isValidHttpUrl(synUrl)) {
          val synReq =
            Request.Builder()
              .url(synUrl)
              .header("User-Agent", NetworkClient.DESKTOP_USER_AGENT)
              .get()
              .build()
          runCatching {
            client.newCall(synReq).execute().use { synResp ->
              syndicationStatus = synResp.code
              if (synResp.isSuccessful) {
                val bodyStr = HtmlMediaExtractor.readBoundedText(synResp.body, 500_000)
                if (bodyStr.trimStart().startsWith("{")) {
                  val json = JSONObject(bodyStr)
                  val tweetText = json.optString("text").trim()
                  val userName = json.optJSONObject("user")?.optString("name")?.trim().orEmpty()
                  if (tweetText.isNotEmpty()) {
                    title =
                      if (userName.isNotEmpty()) "$userName: ${tweetText.take(60)}"
                      else tweetText.take(70)
                  }
                  val videoObj = json.optJSONObject("video")
                    ?: json.optJSONArray("mediaDetails")?.optJSONObject(0)?.let { media ->
                      thumb = thumb ?: media.optString("media_url_https").takeIf { it.isNotBlank() }
                      media.optJSONObject("video_info")?.let { vi ->
                        val wrapped = JSONObject()
                        wrapped.put("poster", media.optString("media_url_https"))
                        wrapped.put("variants", vi.optJSONArray("variants"))
                        wrapped
                      }
                    }
                  if (videoObj != null) {
                    thumb = thumb ?: videoObj.optString("poster").takeIf { it.isNotBlank() }
                    val variants = videoObj.optJSONArray("variants")
                    if (variants != null) {
                      for (i in 0 until variants.length()) {
                        val v = variants.optJSONObject(i) ?: continue
                        val vType = v.optString("type").ifBlank { v.optString("content_type") }
                        val vSrc = v.optString("src").ifBlank { v.optString("url") }
                        if (!FormatUtils.isValidHttpUrl(vSrc)) continue
                        val bitrate = v.optLong("bitrate", 0L).coerceAtLeast(0L)
                        val isM3u8 = vType.contains("mpegurl", true) || vSrc.contains(".m3u8", true)
                        val isMp4 = vType.contains("mp4", true) || vSrc.contains(".mp4", true)
                        if (!isMp4 && !isM3u8) continue
                        val directMeta =
                          if (isMp4) HtmlMediaExtractor.probeDirectMetadataWithType(client, vSrc, referer = resolvedUrl)
                          else DirectMetaProbe(-1L, false, "")
                        if (isMp4 && (directMeta.contentType.contains("html") || directMeta.contentType.contains("xhtml"))) {
                          continue
                        }
                        val (w, h) = parseDimensionsFromTwimgUrl(vSrc)
                        val label =
                          when {
                            h > 0 -> HlsDashManifestAdapter.mapResolutionLabel(h, w, isAudioOnly = false)
                            isM3u8 -> "Adaptive HLS"
                            bitrate > 0 -> "${bitrate / 1000} kbps"
                            else -> "Original"
                          }
                        formats.add(
                          MediaFormatOption(
                            id = "x_var_${i}_$h",
                            resolutionLabel = label,
                            heightPx = h,
                            widthPx = w,
                            formatContainer = if (isM3u8) "TS / HLS" else "MP4",
                            videoCodec = "H.264",
                            audioAvailable = true,
                            isAudioOnly = false,
                            downloadType = if (isM3u8) DownloadType.HLS else DownloadType.DIRECT,
                            estimatedBytes = directMeta.contentLength,
                            streamUrl = vSrc,
                            mimeType = if (isM3u8) "video/mp2t" else "video/mp4",
                            bitrateBps = bitrate,
                          )
                        )
                      }
                    }
                  }
                }
              }
            }
          }.onFailure { err ->
            if (err is CancellationException) throw err
            AppLogger.w("XAdapter", "Public syndication check failed: ${err.javaClass.simpleName}")
          }
        }
      }

      val distinctFormats =
        formats.distinctBy { it.streamUrl }.sortedByDescending {
          if (it.heightPx > 0) it.heightPx.toLong() * 1_000_000L else it.bitrateBps
        }

      if (distinctFormats.isNotEmpty()) {
        AppLogger.d("XAdapter", "Resolved ${distinctFormats.size} X media format(s)")
        return@withContext MediaProbeResult(
          sourceUrl = url,
          title = title,
          thumbnailUrl = thumb,
          adapterName = name,
          isSupported = true,
          supportsRange = distinctFormats.any { it.downloadType == DownloadType.DIRECT },
          formats = distinctFormats,
          headers = mapOf("Referer" to resolvedUrl),
          platform = MediaPlatform.X_TWITTER,
          resolvedUrl = resolvedUrl,
        )
      }

      val isLoginOrRestricted =
        pageStatus == 401 ||
          pageStatus == 403 ||
          syndicationStatus == 401 ||
          syndicationStatus == 403 ||
          runCatching { Uri.parse(resolvedUrl).path }.getOrNull().orEmpty().contains("/login", true) ||
          pageHtml.contains("Log in to X", ignoreCase = true)

      if (isLoginOrRestricted) {
        AppLogger.w("XAdapter", "Login or session restriction on ${UrlNormalizer.redactUrlForLog(resolvedUrl)}")
        return@withContext MediaProbeResult(
          sourceUrl = url,
          title = title,
          thumbnailUrl = thumb,
          adapterName = name,
          isSupported = false,
          unsupportedReason =
            "X (Twitter) requires login or restricts access to this post. Open it in the integrated Browser to sign in and detect playable video.",
          platform = MediaPlatform.X_TWITTER,
          failureKind = ProbeFailureKind.LOGIN_REQUIRED,
          resolvedUrl = resolvedUrl,
          requiresBrowserFallback = true,
        )
      }

      if (pageStatus == 429 || pageStatus >= 500 || syndicationStatus == 429 || syndicationStatus >= 500) {
        val code = listOf(syndicationStatus, pageStatus).firstOrNull { it == 429 || it >= 500 } ?: 503
        return@withContext MediaProbeResult(
          sourceUrl = url,
          title = title,
          thumbnailUrl = thumb,
          adapterName = name,
          isSupported = false,
          unsupportedReason = "X (Twitter) returned HTTP $code (rate limited or temporarily unavailable).",
          platform = MediaPlatform.X_TWITTER,
          failureKind = ProbeFailureKind.UNAVAILABLE,
          resolvedUrl = resolvedUrl,
          requiresBrowserFallback = true,
        )
      }

      AppLogger.w("XAdapter", "No video stream found in X post ${UrlNormalizer.redactUrlForLog(resolvedUrl)}")
      MediaProbeResult(
        sourceUrl = url,
        title = title,
        thumbnailUrl = thumb,
        adapterName = name,
        isSupported = false,
        unsupportedReason =
          if (tweetId == null) {
            "No video post ID found in this X link. Paste a direct post link (x.com/user/status/...) or open it in the integrated Browser."
          } else {
            "No downloadable public video was found in this X post (it may be text/image-only, age-gated, or protected). You can open it in the integrated Browser."
          },
        platform = MediaPlatform.X_TWITTER,
        failureKind = ProbeFailureKind.NO_MEDIA_FOUND,
        resolvedUrl = resolvedUrl,
        requiresBrowserFallback = true,
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: IOException) {
      AppLogger.e("XAdapter", "Network failure for ${UrlNormalizer.redactUrlForLog(url)}", e)
      MediaProbeResult(
        sourceUrl = url,
        title = "X Video",
        adapterName = name,
        isSupported = false,
        unsupportedReason = "Network error connecting to X (Twitter): ${e.message ?: e.javaClass.simpleName}",
        platform = MediaPlatform.X_TWITTER,
        failureKind = ProbeFailureKind.NETWORK_ERROR,
        requiresBrowserFallback = true,
      )
    } catch (e: Exception) {
      AppLogger.e("XAdapter", "Unexpected failure for ${UrlNormalizer.redactUrlForLog(url)}", e)
      MediaProbeResult(
        sourceUrl = url,
        title = "X Video",
        adapterName = name,
        isSupported = false,
        unsupportedReason = "Could not inspect X (Twitter) link: ${e.message ?: e.javaClass.simpleName}",
        platform = MediaPlatform.X_TWITTER,
        failureKind = ProbeFailureKind.UNAVAILABLE,
        requiresBrowserFallback = true,
      )
    }
  }

  private fun extractTweetId(url: String): String? {
    return Regex("""/status(?:es)?/(\d+)""").find(url)?.groupValues?.getOrNull(1)
  }

  private fun parseDimensionsFromTwimgUrl(url: String): Pair<Int, Int> {
    val match = Regex("""/(\d{2,4})x(\d{2,4})/""").find(url) ?: return 0 to 0
    val w = match.groupValues[1].toIntOrNull() ?: 0
    val h = match.groupValues[2].toIntOrNull() ?: 0
    return w to h
  }
}
