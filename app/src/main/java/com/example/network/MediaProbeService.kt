package com.example.network

import com.example.data.MediaProbeResult
import com.example.utils.AppLogger
import com.example.utils.FormatUtils

class MediaProbeService(
  private val adapters: List<MediaSourceAdapter> =
    listOf(
      ArchiveOrgSourceAdapter(),
      HlsDashManifestAdapter(),
      DirectMediaSourceAdapter(),
    ),
) {

  suspend fun probeUrl(rawUrl: String): MediaProbeResult {
    val cleanUrl = rawUrl.trim()
    if (!FormatUtils.isValidHttpUrl(cleanUrl)) {
      return MediaProbeResult(
        sourceUrl = cleanUrl,
        title = cleanUrl,
        adapterName = "Validator",
        isSupported = false,
        unsupportedReason = "Invalid URL. Enter a valid http:// or https:// media URL.",
      )
    }

    RestrictedPlatformPolicy.checkRestriction(cleanUrl)?.let { restrictionReason ->
      AppLogger.w("Probe", "Restricted platform URL: $cleanUrl")
      return MediaProbeResult(
        sourceUrl = cleanUrl,
        title = cleanUrl,
        adapterName = "Legal & DRM Policy",
        isSupported = false,
        isDrmProtected = true,
        unsupportedReason = restrictionReason,
      )
    }

    val adapter = adapters.firstOrNull { it.canHandle(cleanUrl) }
      ?: return MediaProbeResult(
        sourceUrl = cleanUrl,
        title = cleanUrl,
        adapterName = "MediaProbeService",
        isSupported = false,
        unsupportedReason = "No compatible media adapter found for this URL.",
      )

    return try {
      AppLogger.d("Probe", "Probing $cleanUrl via ${adapter.name}")
      adapter.probe(cleanUrl)
    } catch (e: Exception) {
      AppLogger.e("Probe", "Probe failed for $cleanUrl", e)
      MediaProbeResult(
        sourceUrl = cleanUrl,
        title = cleanUrl,
        adapterName = adapter.name,
        isSupported = false,
        unsupportedReason = e.message ?: "Network error while inspecting URL.",
      )
    }
  }
}
