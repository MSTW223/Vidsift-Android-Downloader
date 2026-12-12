package com.example.network

import com.example.data.MediaPlatform
import com.example.data.MediaProbeResult
import com.example.data.ProbeFailureKind
import com.example.utils.AppLogger
import java.io.IOException

class MediaProbeService(
  private val adapters: List<MediaSourceAdapter>? = null,
) {

  private val resolvedAdapters: List<MediaSourceAdapter> by lazy {
    adapters ?: listOf(
      YouTubeOfficialAdapter(),
      FacebookSourceAdapter(),
      XTwitterSourceAdapter(
        onRedirectToExternalUrl = { redirected ->
          probeUrlInternal(redirected, depth = 1)
        },
      ),
      ArchiveOrgSourceAdapter(),
      HlsDashManifestAdapter(),
      DirectMediaSourceAdapter(
        onRedirectToPlatformUrl = { redirected ->
          probeUrlInternal(redirected, depth = 1)
        },
      ),
    )
  }

  suspend fun probeUrl(rawUrl: String): MediaProbeResult {
    return probeUrlInternal(rawUrl, depth = 0)
  }

  private suspend fun probeUrlInternal(rawUrl: String, depth: Int): MediaProbeResult {
    if (depth > 3) {
      return MediaProbeResult(
        sourceUrl = rawUrl,
        title = rawUrl,
        adapterName = "Redirect Guard",
        isSupported = false,
        unsupportedReason = "Too many cross-platform redirects while resolving URL.",
        failureKind = ProbeFailureKind.REDIRECT_ERROR,
      )
    }

    val normalized = UrlNormalizer.extractAndNormalize(rawUrl)
    val cleanUrl = normalized.normalizedUrl
    if (!normalized.isValid || cleanUrl == null) {
      return MediaProbeResult(
        sourceUrl = rawUrl.trim(),
        title = rawUrl.trim(),
        adapterName = "URL Validator",
        isSupported = false,
        unsupportedReason = normalized.errorMessage ?: "Invalid URL. Enter a valid http:// or https:// media URL.",
        failureKind = ProbeFailureKind.INVALID_URL,
      )
    }

    RestrictedPlatformPolicy.checkRestriction(cleanUrl)?.let { restrictionReason ->
      AppLogger.w("Probe", "Restricted platform URL: ${UrlNormalizer.redactUrlForLog(cleanUrl)}")
      return MediaProbeResult(
        sourceUrl = cleanUrl,
        title = cleanUrl,
        adapterName = "Legal & DRM Policy",
        isSupported = false,
        isDrmProtected = true,
        unsupportedReason = restrictionReason,
        failureKind = ProbeFailureKind.DRM_OR_POLICY,
        resolvedUrl = cleanUrl,
      )
    }

    val adapter = resolvedAdapters.firstOrNull { it.canHandle(cleanUrl) }
      ?: return MediaProbeResult(
        sourceUrl = cleanUrl,
        title = cleanUrl,
        adapterName = "MediaProbeService",
        isSupported = false,
        unsupportedReason = "No compatible media adapter found for this URL.",
        platform = normalized.platform,
        failureKind = ProbeFailureKind.NO_MEDIA_FOUND,
        resolvedUrl = cleanUrl,
        requiresBrowserFallback = true,
      )

    return try {
      AppLogger.d(
        "Probe",
        "Probing [${normalized.platform}] ${UrlNormalizer.redactUrlForLog(cleanUrl)} via ${adapter.name}",
      )
      val result = adapter.probe(cleanUrl)
      if (!result.isSupported && result.isDrmProtected && result.failureKind == null) {
        result.copy(failureKind = ProbeFailureKind.DRM_OR_POLICY)
      } else {
        result
      }
    } catch (e: IOException) {
      AppLogger.e("Probe", "Network error probing ${UrlNormalizer.redactUrlForLog(cleanUrl)}", e)
      MediaProbeResult(
        sourceUrl = cleanUrl,
        title = cleanUrl,
        adapterName = adapter.name,
        isSupported = false,
        unsupportedReason = "Network error while inspecting URL: ${e.message ?: e.javaClass.simpleName}",
        platform = normalized.platform,
        failureKind = ProbeFailureKind.NETWORK_ERROR,
        resolvedUrl = cleanUrl,
        requiresBrowserFallback = normalized.platform in setOf(MediaPlatform.FACEBOOK, MediaPlatform.X_TWITTER, MediaPlatform.OPEN_WEB),
      )
    } catch (e: Exception) {
      AppLogger.e("Probe", "Probe failed for ${UrlNormalizer.redactUrlForLog(cleanUrl)}", e)
      MediaProbeResult(
        sourceUrl = cleanUrl,
        title = cleanUrl,
        adapterName = adapter.name,
        isSupported = false,
        unsupportedReason = e.message ?: "Unexpected error while inspecting URL.",
        platform = normalized.platform,
        failureKind = ProbeFailureKind.UNAVAILABLE,
        resolvedUrl = cleanUrl,
      )
    }
  }
}
