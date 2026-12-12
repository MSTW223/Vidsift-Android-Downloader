package com.example.platforms.adapters

import android.net.Uri
import com.example.data.DownloadType
import com.example.data.MediaFormatOption
import com.example.network.HtmlMediaExtractor
import com.example.network.NetworkClient
import com.example.platforms.PlatformAuthenticationManager
import com.example.platforms.PlatformDescriptor
import com.example.platforms.PlatformDetector
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.PlatformMetadata
import com.example.platforms.PlatformResolver
import com.example.platforms.SocialPlatformId
import com.example.utils.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class RedditPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val jsonEndpointOverride: String? = null,
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.REDDIT)

  override fun canHandle(url: String): Boolean {
    val host = Uri.parse(url).host?.lowercase(Locale.US) ?: return false
    return host == "reddit.com" ||
      host.endsWith(".reddit.com") ||
      host == "redd.it" ||
      host == "v.redd.it"
  }

  override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata =
    withContext(Dispatchers.IO) {
      val bearer = authManager.getValidAccessToken(descriptor.id)
      // Resolve redd.it or short/share links first if needed
      val initialFetch = SharedPlatformHttp.fetchPage(client, url, bearerToken = bearer)
      if (initialFetch.error != null) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = initialFetch.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Could not connect to Reddit: ${initialFetch.error.message ?: initialFetch.error.javaClass.simpleName}",
          requiresBrowserFallback = true,
        )
      }

      val resolvedUrl = initialFetch.finalUrl
      if (initialFetch.statusCode == 404 || initialFetch.statusCode == 410) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = resolvedUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Reddit post not found or removed (HTTP ${initialFetch.statusCode}).",
        )
      }
      if (initialFetch.statusCode == 401 || initialFetch.statusCode == 403) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = resolvedUrl,
          capability = PlatformDownloadCapability.PermissionRequired,
          reason = "Reddit subreddit or post requires authorization or sign-in (HTTP ${initialFetch.statusCode}).",
          requiresBrowserFallback = true,
        )
      }

      // Query official Reddit post JSON when URL points to a post
      val jsonUrl = jsonEndpointOverride ?: buildRedditJsonUrl(resolvedUrl)
      var title = HtmlMediaExtractor.extractTitle(initialFetch.body, "Reddit Video")
      var author: String? = null
      var thumb = HtmlMediaExtractor.extractThumbnail(initialFetch.body)
      var durationMs = 0L
      val formats = mutableListOf<MediaFormatOption>()

      if (jsonUrl != null) {
        val jsonFetch =
          SharedPlatformHttp.fetchPage(
            client = client,
            url = jsonUrl,
            bearerToken = bearer,
            acceptHeader = "application/json",
          )
        if (jsonFetch.statusCode == 401 || jsonFetch.statusCode == 403) {
          return@withContext SharedPlatformHttp.buildFailureMetadata(
            descriptor = descriptor,
            sourceUrl = url,
            resolvedUrl = resolvedUrl,
            capability = PlatformDownloadCapability.AuthenticationRequired,
            reason = "Reddit requires authentication for this private or gated subreddit.",
            title = title,
            thumbnailUrl = thumb,
            requiresBrowserFallback = true,
          )
        }
        if (jsonFetch.statusCode in 200..299 && jsonFetch.body.trimStart().startsWith("[")) {
          runCatching {
            val listing = JSONArray(jsonFetch.body)
            val postData =
              listing.optJSONObject(0)
                ?.optJSONObject("data")
                ?.optJSONArray("children")
                ?.optJSONObject(0)
                ?.optJSONObject("data")
            if (postData != null) {
              title = postData.optString("title").takeIf { it.isNotBlank() } ?: title
              author = postData.optString("author").takeIf { it.isNotBlank() }?.let { "u/$it" }
              val previewThumb =
                postData.optJSONObject("preview")
                  ?.optJSONArray("images")
                  ?.optJSONObject(0)
                  ?.optJSONObject("source")
                  ?.optString("url")
                  ?.let { HtmlMediaExtractor.unescapeUrl(it) }
              val fallbackThumb =
                postData.optString("thumbnail").takeIf { FormatUtils.isValidHttpUrl(it) }
              thumb = previewThumb?.takeIf { FormatUtils.isValidHttpUrl(it) } ?: fallbackThumb ?: thumb

              val redditVideo =
                postData.optJSONObject("secure_media")?.optJSONObject("reddit_video")
                  ?: postData.optJSONArray("crosspost_parent_list")?.optJSONObject(0)
                    ?.optJSONObject("secure_media")?.optJSONObject("reddit_video")
                  ?: postData.optJSONObject("preview")?.optJSONObject("reddit_video_preview")

              if (redditVideo != null) {
                durationMs = redditVideo.optLong("duration", 0L) * 1000L
                val height = redditVideo.optInt("height", 720)
                val width = redditVideo.optInt("width", 1280)
                val hlsUrl = redditVideo.optString("hls_url").let { HtmlMediaExtractor.unescapeUrl(it) }
                val fallbackUrl = redditVideo.optString("fallback_url").let { HtmlMediaExtractor.unescapeUrl(it) }
                val isGif = redditVideo.optBoolean("is_gif", false)

                if (FormatUtils.isValidHttpUrl(hlsUrl)) {
                  formats.add(
                    MediaFormatOption(
                      id = "reddit_hls",
                      resolutionLabel = "${height}p (HLS + Audio)",
                      heightPx = height,
                      widthPx = width,
                      formatContainer = "TS / HLS",
                      videoCodec = "H.264",
                      audioAvailable = !isGif,
                      isAudioOnly = false,
                      downloadType = DownloadType.HLS,
                      estimatedBytes = -1L,
                      streamUrl = hlsUrl,
                      mimeType = "video/mp2t",
                    )
                  )
                }
                if (FormatUtils.isValidHttpUrl(fallbackUrl)) {
                  val (bytes, _) = HtmlMediaExtractor.probeDirectMetadata(client, fallbackUrl, referer = resolvedUrl)
                  formats.add(
                    MediaFormatOption(
                      id = "reddit_mp4_$height",
                      resolutionLabel = "${height}p MP4",
                      heightPx = height,
                      widthPx = width,
                      formatContainer = "MP4",
                      videoCodec = "H.264",
                      audioAvailable = false, // Reddit fallback_url carries video track only unless muxed via HLS
                      isAudioOnly = false,
                      downloadType = DownloadType.DIRECT,
                      estimatedBytes = bytes,
                      streamUrl = fallbackUrl,
                      mimeType = "video/mp4",
                    )
                  )
                }
              }
            }
          }
        }
      }

      if (formats.isEmpty() && initialFetch.body.isNotEmpty()) {
        formats.addAll(
          SharedPlatformHttp.extractPublicVideoFormats(
            client = client,
            html = initialFetch.body,
            pageUrl = resolvedUrl,
            idPrefix = "rd_html",
          )
        )
      }

      if (formats.isNotEmpty()) {
        return@withContext PlatformMetadata(
          platform = descriptor.id,
          sourceUrl = url,
          resolvedUrl = resolvedUrl,
          title = title,
          author = author,
          thumbnailUrl = thumb,
          durationMs = durationMs,
          capability = PlatformDownloadCapability.Supported,
          statusMessage = "Public Reddit video resolved (${formats.size} format).",
          supportsRange = formats.any { it.downloadType == DownloadType.DIRECT },
          formats = formats,
          headers = mapOf("Referer" to resolvedUrl),
          adapterName = "${descriptor.displayName} Adapter",
        )
      }

      if (title != "Reddit Video" || !thumb.isNullOrBlank()) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = resolvedUrl,
          capability = PlatformDownloadCapability.MetadataOnly,
          reason = "This Reddit post appears to be text, link, or image-only without a downloadable video stream.",
          title = title,
          author = author,
          thumbnailUrl = thumb,
          requiresBrowserFallback = true,
        )
      }

      SharedPlatformHttp.buildFailureMetadata(
        descriptor = descriptor,
        sourceUrl = url,
        resolvedUrl = resolvedUrl,
        capability = PlatformDownloadCapability.Unsupported,
        reason = "No downloadable Reddit video was found at this URL.",
        requiresBrowserFallback = true,
      )
    }

  private fun buildRedditJsonUrl(url: String): String? {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
    val path = uri.path.orEmpty()
    if (!path.contains("/comments/")) return null
    val cleanPath = path.trimEnd('/')
    val jsonPath = if (cleanPath.endsWith(".json")) cleanPath else "$cleanPath.json"
    return uri.buildUpon().path(jsonPath).clearQuery().appendQueryParameter("raw_json", "1").build().toString()
  }
}
