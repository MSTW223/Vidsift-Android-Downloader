package com.example.platforms.adapters

import android.net.Uri
import com.example.data.DownloadType
import com.example.data.MediaFormatOption
import com.example.network.HlsDashManifestAdapter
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

class VimeoPlatformAdapter(
  private val client: OkHttpClient = NetworkClient.okHttpClient,
  private val oEmbedEndpointBase: String = "https://vimeo.com/api/oembed.json",
  private val playerConfigEndpointBase: String = "https://player.vimeo.com/video",
) : PlatformResolver {

  override val descriptor: PlatformDescriptor = PlatformDetector.getDescriptor(SocialPlatformId.VIMEO)

  override fun canHandle(url: String): Boolean {
    val host = Uri.parse(url).host?.lowercase(Locale.US) ?: return false
    return host == "vimeo.com" || host.endsWith(".vimeo.com")
  }

  override suspend fun resolve(url: String, authManager: PlatformAuthenticationManager): PlatformMetadata =
    withContext(Dispatchers.IO) {
      val bearer = authManager.getValidAccessToken(descriptor.id)
      val oembed = SharedPlatformHttp.fetchOEmbed(client, oEmbedEndpointBase, url)
      val videoId = extractVimeoId(url)

      var title = oembed.title ?: "Vimeo Video"
      var author = oembed.author
      var thumb = oembed.thumbnailUrl
      var durationMs = 0L
      val formats = mutableListOf<MediaFormatOption>()
      var configStatus = 0
      var isDrm = false

      if (videoId != null) {
        val configUrl = "${playerConfigEndpointBase.trimEnd('/')}/$videoId/config"
        val cfgFetch =
          SharedPlatformHttp.fetchPage(
            client = client,
            url = configUrl,
            bearerToken = bearer,
            acceptHeader = "application/json",
          )
        configStatus = cfgFetch.statusCode
        if (cfgFetch.statusCode in 200..299 && cfgFetch.body.trimStart().startsWith("{")) {
          runCatching {
            val root = JSONObject(cfgFetch.body)
            val videoObj = root.optJSONObject("video")
            if (videoObj != null) {
              title = videoObj.optString("title").takeIf { it.isNotBlank() } ?: title
              durationMs = videoObj.optLong("duration", 0L) * 1000L
              author = videoObj.optJSONObject("owner")?.optString("name")?.takeIf { it.isNotBlank() } ?: author
              thumb =
                videoObj.optJSONObject("thumbs")?.let { thumbs ->
                  thumbs.optString("1280").ifBlank { thumbs.optString("960") }.ifBlank { thumbs.optString("640") }
                }?.takeIf { FormatUtils.isValidHttpUrl(it) } ?: thumb
            }
            val requestObj = root.optJSONObject("request")
            val filesObj = requestObj?.optJSONObject("files")
            if (filesObj != null) {
              if (filesObj.has("drm") && filesObj.optJSONObject("drm")?.length() ?: 0 > 0) {
                isDrm = true
              }
              val progressive = filesObj.optJSONArray("progressive")
              if (progressive != null) {
                for (i in 0 until progressive.length()) {
                  val item = progressive.optJSONObject(i) ?: continue
                  val streamUrl = item.optString("url")
                  if (!FormatUtils.isValidHttpUrl(streamUrl)) continue
                  val w = item.optInt("width", 0)
                  val h = item.optInt("height", 0)
                  val quality = item.optString("quality").ifBlank {
                    HlsDashManifestAdapter.mapResolutionLabel(h, w, false)
                  }
                  val (bytes, _) = HtmlMediaExtractor.probeDirectMetadata(client, streamUrl, referer = url)
                  formats.add(
                    MediaFormatOption(
                      id = "vimeo_mp4_${i}_$h",
                      resolutionLabel = if (h > 0) HlsDashManifestAdapter.mapResolutionLabel(h, w, false) else quality,
                      heightPx = h,
                      widthPx = w,
                      formatContainer = "MP4",
                      videoCodec = "H.264",
                      audioAvailable = true,
                      isAudioOnly = false,
                      downloadType = DownloadType.DIRECT,
                      estimatedBytes = bytes,
                      streamUrl = streamUrl,
                      mimeType = item.optString("mime", "video/mp4").ifBlank { "video/mp4" },
                    )
                  )
                }
              }
              val hlsObj = filesObj.optJSONObject("hls")
              val defaultCdn = hlsObj?.optString("default_cdn")
              val cdns = hlsObj?.optJSONObject("cdns")
              val hlsUrl =
                cdns?.optJSONObject(defaultCdn.orEmpty())?.optString("url")
                  ?: cdns?.keys()?.asSequence()?.firstOrNull()?.let { cdns.optJSONObject(it)?.optString("url") }
              if (!hlsUrl.isNullOrBlank() && FormatUtils.isValidHttpUrl(hlsUrl)) {
                formats.add(
                  MediaFormatOption(
                    id = "vimeo_hls",
                    resolutionLabel = "Adaptive HLS",
                    heightPx = 720,
                    widthPx = 1280,
                    formatContainer = "TS / HLS",
                    videoCodec = "H.264",
                    audioAvailable = true,
                    isAudioOnly = false,
                    downloadType = DownloadType.HLS,
                    estimatedBytes = -1L,
                    streamUrl = hlsUrl,
                    mimeType = "video/mp2t",
                  )
                )
              }
            }
          }
        }
      }

      if (isDrm) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = url,
          capability = PlatformDownloadCapability.DRMProtected,
          reason = "This Vimeo video uses DRM encryption and cannot be downloaded.",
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
          resolvedUrl = url,
          title = title,
          author = author,
          thumbnailUrl = thumb,
          durationMs = durationMs,
          capability = PlatformDownloadCapability.Supported,
          statusMessage = "Public Vimeo video formats resolved (${sorted.size} options).",
          supportsRange = sorted.any { it.downloadType == DownloadType.DIRECT },
          formats = sorted,
          headers = mapOf("Referer" to url),
          adapterName = "${descriptor.displayName} Adapter",
        )
      }

      // Check HTML page OpenGraph as fallback for public open Vimeo URLs
      val page = SharedPlatformHttp.fetchPage(client, url, bearerToken = bearer)
      if (page.error != null && oembed.title == null) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Network error inspecting Vimeo URL: ${page.error.message ?: page.error.javaClass.simpleName}",
          requiresBrowserFallback = true,
        )
      }
      if (page.statusCode == 404 || oembed.httpStatus == 404) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.TemporarilyUnavailable,
          reason = "Vimeo video was not found or was removed.",
        )
      }
      if (page.statusCode == 401 || page.statusCode == 403 || configStatus == 403 || configStatus == 401) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.PermissionRequired,
          reason = "This Vimeo video is private, password-protected, or restricted from external embedding.",
          title = title,
          author = author,
          thumbnailUrl = thumb,
          requiresBrowserFallback = true,
        )
      }

      val htmlFormats =
        SharedPlatformHttp.extractPublicVideoFormats(
          client = client,
          html = page.body,
          pageUrl = page.finalUrl,
          idPrefix = "vimeo_html",
        )
      if (htmlFormats.isNotEmpty()) {
        return@withContext PlatformMetadata(
          platform = descriptor.id,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          title = title,
          author = author,
          thumbnailUrl = thumb,
          durationMs = durationMs,
          capability = PlatformDownloadCapability.Supported,
          statusMessage = "Public Vimeo stream resolved.",
          supportsRange = htmlFormats.any { it.downloadType == DownloadType.DIRECT },
          formats = htmlFormats,
          headers = mapOf("Referer" to page.finalUrl),
          adapterName = "${descriptor.displayName} Adapter",
        )
      }

      if (oembed.title != null || !thumb.isNullOrBlank()) {
        return@withContext SharedPlatformHttp.buildFailureMetadata(
          descriptor = descriptor,
          sourceUrl = url,
          resolvedUrl = page.finalUrl,
          capability = PlatformDownloadCapability.MetadataOnly,
          reason = "Vimeo metadata loaded, but direct stream configuration was restricted by the creator.",
          title = title,
          author = author,
          thumbnailUrl = thumb,
          requiresBrowserFallback = true,
        )
      }

      SharedPlatformHttp.buildFailureMetadata(
        descriptor = descriptor,
        sourceUrl = url,
        resolvedUrl = page.finalUrl,
        capability = PlatformDownloadCapability.Unsupported,
        reason = "No downloadable Vimeo stream found for this link.",
        requiresBrowserFallback = true,
      )
    }

  private fun extractVimeoId(url: String): String? {
    Regex("""vimeo\.com/(?:video/|channels/[^/]+/|groups/[^/]+/videos/)?(\d+)""")
      .find(url)
      ?.groupValues
      ?.getOrNull(1)
      ?.let { return it }
    return Uri.parse(url).pathSegments.lastOrNull()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
  }
}
