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
import org.json.JSONObject
import java.util.Locale

class DailymotionPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val oEmbedEndpointBase: String = "https://www.dailymotion.com/services/oembed",
  private val metadataEndpointBase: String = "https://www.dailymotion.com/player/metadata/video",
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.DAILYMOTION)

  override fun canHandle(url: String): Boolean {
    val host = Uri.parse(url).host?.lowercase(Locale.US) ?: return false
    return host == "dailymotion.com" || host.endsWith(".dailymotion.com") || host == "dai.ly"
  }

  override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata =
    withContext(Dispatchers.IO) {
      val bearer = authManager.getValidAccessToken(descriptor.id)
      val oembed = SharedPlatformHttp.fetchOEmbed(client, oEmbedEndpointBase, url)

      var resolvedUrl = url
      var pageBody = ""
      var pageError: java.io.IOException? = null
      var videoId = extractDailymotionId(url)

      // Resolve dai.ly shortlink if needed
      if (videoId == null || url.contains("dai.ly", ignoreCase = true)) {
        val page = SharedPlatformHttp.fetchPage(client, url, bearerToken = bearer)
        resolvedUrl = page.finalUrl
        pageBody = page.body
        pageError = page.error
        videoId = extractDailymotionId(resolvedUrl) ?: videoId
      }

      var title = oembed.title ?: "Dailymotion Video"
      var author = oembed.author
      var thumb = oembed.thumbnailUrl
      var durationMs = 0L
      val formats = mutableListOf<MediaFormatOption>()
      var blockedReason: String? = null
      var blockedCapability: PlatformDownloadCapability? = null

      if (videoId != null) {
        val metaUrl = "${metadataEndpointBase.trimEnd('/')}/$videoId"
        val metaFetch =
          SharedPlatformHttp.fetchPage(
            client = client,
            url = metaUrl,
            bearerToken = bearer,
            acceptHeader = "application/json",
          )
        if (metaFetch.error != null && pageError == null) {
          pageError = metaFetch.error
        }
        if (metaFetch.statusCode == 404 || metaFetch.statusCode == 410) {
          return@withContext SharedPlatformHttp.buildFailureMetadata(
            descriptor = descriptor,
            sourceUrl = url,
            resolvedUrl = resolvedUrl,
            capability = PlatformDownloadCapability.TemporarilyUnavailable,
            reason = "Dailymotion video was removed or is unavailable (HTTP ${metaFetch.statusCode}).",
          )
        }
        if (metaFetch.statusCode == 401 || metaFetch.statusCode == 403) {
          return@withContext SharedPlatformHttp.buildFailureMetadata(
            descriptor = descriptor,
            sourceUrl = url,
            resolvedUrl = resolvedUrl,
            capability = PlatformDownloadCapability.PermissionRequired,
            reason = "Dailymotion restricted playback for this video (private or region-locked).",
            title = title,
            author = author,
            thumbnailUrl = thumb,
            requiresBrowserFallback = true,
          )
        }

        if (metaFetch.statusCode in 200..299 && metaFetch.body.trimStart().startsWith("{")) {
          runCatching {
            val json = JSONObject(metaFetch.body)
            val errObj = json.optJSONObject("error")
            if (errObj != null) {
              val errMsg = errObj.optString("message").ifBlank { errObj.optString("title") }
              val errType = errObj.optString("type").lowercase(Locale.US)
              blockedReason = errMsg.ifBlank { "Dailymotion video access restricted." }
              blockedCapability =
                when {
                  errType.contains("drm") -> PlatformDownloadCapability.DRMProtected
                  errType.contains("private") || errType.contains("geo") -> PlatformDownloadCapability.PermissionRequired
                  else -> PlatformDownloadCapability.TemporarilyUnavailable
                }
            } else {
              title = json.optString("title").takeIf { it.isNotBlank() } ?: title
              author = json.optJSONObject("owner")?.optString("screenname")?.takeIf { it.isNotBlank() } ?: author
              durationMs = json.optLong("duration", 0L) * 1000L
              val posters = json.optJSONObject("posters")
              if (posters != null) {
                thumb =
                  posters.optString("720").ifBlank { posters.optString("480") }.ifBlank { posters.optString("240") }
                    .takeIf { FormatUtils.isValidHttpUrl(it) } ?: thumb
              }
              val qualities = json.optJSONObject("qualities")
              if (qualities != null) {
                val keys = qualities.keys()
                while (keys.hasNext()) {
                  val qualityKey = keys.next()
                  val arr = qualities.optJSONArray(qualityKey) ?: continue
                  for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val streamUrl = item.optString("url")
                    if (!FormatUtils.isValidHttpUrl(streamUrl)) continue
                    val type = item.optString("type").lowercase(Locale.US)
                    val isHls = type.contains("mpegurl") || streamUrl.contains(".m3u8", true)
                    val isMp4 = type.contains("mp4") || streamUrl.contains(".mp4", true)
                    if (!isHls && !isMp4) continue
                    val height = qualityKey.toIntOrNull() ?: if (qualityKey == "auto") 720 else 480
                    val label =
                      when {
                        qualityKey == "auto" -> "Adaptive HLS"
                        height >= 1080 -> "${height}p Full HD"
                        height >= 720 -> "${height}p HD"
                        else -> "${height}p"
                      }
                    val (bytes, _) =
                      if (isMp4) HtmlMediaExtractor.probeDirectMetadata(client, streamUrl, referer = resolvedUrl)
                      else -1L to false
                    formats.add(
                      MediaFormatOption(
                        id = "dm_${qualityKey}_$i",
                        resolutionLabel = label,
                        heightPx = height,
                        widthPx = if (height >= 720) 1280 else 854,
                        formatContainer = if (isHls) "TS / HLS" else "MP4",
                        videoCodec = "H.264",
                        audioAvailable = true,
                        isAudioOnly = false,
                        downloadType = if (isHls) DownloadType.HLS else DownloadType.DIRECT,
                        estimatedBytes = bytes,
                        streamUrl = streamUrl,
                        mimeType = if (isHls) "video/mp2t" else "video/mp4",
                      )
                    )
                  }
                }
              }
            }
          }
        }
      }

      if (blockedCapability != null) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = resolvedUrl,
          capability = blockedCapability,
          reason = blockedReason ?: "Dailymotion access restricted.",
          title = title,
          author = author,
          thumbnailUrl = thumb,
          requiresBrowserFallback = true,
        )
      }

      if (formats.isNotEmpty()) {
        val sorted = formats.distinctBy { it.streamUrl }.sortedByDescending { it.heightPx }
        return@withContext PlatformMetadata(
          platform = descriptor.id,
          sourceUrl = url,
          resolvedUrl = resolvedUrl,
          title = title,
          author = author,
          thumbnailUrl = thumb,
          durationMs = durationMs,
          capability = PlatformDownloadCapability.Supported,
          statusMessage = "Public Dailymotion formats resolved (${sorted.size} options).",
          supportsRange = sorted.any { it.downloadType == DownloadType.DIRECT },
          formats = sorted,
          headers = mapOf("Referer" to resolvedUrl),
          adapterName = "${descriptor.displayName} Adapter",
        )
      }

      if (pageBody.isNotEmpty()) {
        val htmlFormats =
          SharedPlatformHttp.extractPublicVideoFormats(
            client = client,
            html = pageBody,
            pageUrl = resolvedUrl,
            idPrefix = "dm_html",
          )
        if (htmlFormats.isNotEmpty()) {
          return@withContext PlatformMetadata(
            platform = descriptor.id,
            sourceUrl = url,
            resolvedUrl = resolvedUrl,
            title = title,
            author = author,
            thumbnailUrl = thumb,
            durationMs = durationMs,
            capability = PlatformDownloadCapability.Supported,
            statusMessage = "Public Dailymotion stream resolved.",
            supportsRange = htmlFormats.any { it.downloadType == DownloadType.DIRECT },
            formats = htmlFormats,
            headers = mapOf("Referer" to resolvedUrl),
            adapterName = "${descriptor.displayName} Adapter",
          )
        }
      }

      if (pageError != null && oembed.title == null) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = resolvedUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Network error inspecting Dailymotion URL: ${pageError.message ?: pageError.javaClass.simpleName}",
          requiresBrowserFallback = true,
        )
      }

      if (oembed.title != null || !thumb.isNullOrBlank()) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = resolvedUrl,
          capability = PlatformDownloadCapability.MetadataOnly,
          reason = "Dailymotion preview loaded, but no direct downloadable stream was exposed.",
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
        reason = "No downloadable Dailymotion video was found at this URL.",
        requiresBrowserFallback = true,
      )
    }

  private fun extractDailymotionId(url: String): String? {
    Regex("""(?:dailymotion\.com/(?:video|embed/video)/|dai\.ly/)([A-Za-z0-9]+)""")
      .find(url)
      ?.groupValues
      ?.getOrNull(1)
      ?.let { return it }
    return Regex("""/(?:video|embed/video)/([A-Za-z0-9]+)""")
      .find(Uri.parse(url).path.orEmpty())
      ?.groupValues
      ?.getOrNull(1)
  }
}
