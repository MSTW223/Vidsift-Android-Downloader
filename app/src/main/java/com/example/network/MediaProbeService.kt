package com.example.network

import com.example.data.MediaPlatform
import com.example.data.MediaProbeResult
import com.example.data.ProbeFailureKind
import com.example.platforms.PlatformDownloadCapability
import com.example.platforms.SocialPlatformRegistry
import com.example.utils.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

class MediaProbeService(
  private val adapters: List<MediaSourceAdapter>? = null,
  private val socialRegistry: SocialPlatformRegistry? = null,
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

  suspend fun probeUrl(rawUrl: String): MediaProbeResult = withContext(Dispatchers.IO) {
    try {
      probeUrlInternal(rawUrl, depth = 0)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppLogger.e("Probe", "Unexpected top-level failure for ${UrlNormalizer.redactUrlForLog(rawUrl)}", e)
      MediaProbeResult(
        sourceUrl = rawUrl.trim(),
        title = "Media Link",
        adapterName = "MediaProbeService",
        isSupported = false,
        unsupportedReason = "Could not inspect link: ${e.message ?: e.javaClass.simpleName}",
        failureKind = ProbeFailureKind.UNAVAILABLE,
        resolvedUrl = rawUrl.trim(),
        requiresBrowserFallback = true,
        capability = PlatformDownloadCapability.TemporarilyUnavailable,
      )
    }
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
        capability = PlatformDownloadCapability.Unsupported,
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
        capability = PlatformDownloadCapability.Unsupported,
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
        capability = PlatformDownloadCapability.DRMProtected,
      )
    }

    // Route recognized social platforms through modular PlatformResolvers when wired
    if (adapters == null && socialRegistry != null) {
      val socialResolver = socialRegistry.findResolver(cleanUrl)
      if (socialResolver != null) {
        return try {
          AppLogger.d(
            "Probe",
            "Resolving [${socialResolver.descriptor.displayName}] ${UrlNormalizer.redactUrlForLog(cleanUrl)}",
          )
          val meta = socialResolver.resolve(cleanUrl, authManager = socialRegistry.authManager)
          // If shortlink redirected to another external URL/platform outside this resolver, inspect recursively
          if (meta.resolvedUrl != cleanUrl &&
            socialRegistry.findResolver(meta.resolvedUrl)?.descriptor?.id != socialResolver.descriptor.id &&
            !meta.isDownloadable &&
            depth < 3
          ) {
            val reProbed = probeUrlInternal(meta.resolvedUrl, depth + 1)
            if (reProbed.isSupported || reProbed.socialPlatformId != null) {
              return reProbed.copy(sourceUrl = cleanUrl)
            }
          }
          socialRegistry.toMediaProbeResult(meta)
        } catch (e: CancellationException) {
          throw e
        } catch (e: IOException) {
          AppLogger.e("Probe", "Network error resolving ${socialResolver.descriptor.displayName}", e)
          MediaProbeResult(
            sourceUrl = cleanUrl,
            title = socialResolver.descriptor.displayName,
            adapterName = "${socialResolver.descriptor.displayName} Adapter",
            isSupported = false,
            unsupportedReason = "Network error while inspecting URL: ${e.message ?: e.javaClass.simpleName}",
            platform = normalized.platform,
            failureKind = ProbeFailureKind.NETWORK_ERROR,
            resolvedUrl = cleanUrl,
            requiresBrowserFallback = true,
            socialPlatformId = socialResolver.descriptor.id,
            capability = PlatformDownloadCapability.TemporarilyUnavailable,
            canOpenOriginalPlatform = true,
          )
        } catch (e: Exception) {
          AppLogger.e(
            "Probe",
            "Resolver error for ${socialResolver.descriptor.displayName} on ${UrlNormalizer.redactUrlForLog(cleanUrl)}",
            e,
          )
          MediaProbeResult(
            sourceUrl = cleanUrl,
            title = socialResolver.descriptor.displayName,
            adapterName = "${socialResolver.descriptor.displayName} Adapter",
            isSupported = false,
            unsupportedReason = "Could not inspect ${socialResolver.descriptor.displayName} link: ${e.message ?: e.javaClass.simpleName}",
            platform = normalized.platform,
            failureKind = ProbeFailureKind.UNAVAILABLE,
            resolvedUrl = cleanUrl,
            requiresBrowserFallback = true,
            socialPlatformId = socialResolver.descriptor.id,
            capability = PlatformDownloadCapability.TemporarilyUnavailable,
            canOpenOriginalPlatform = true,
          )
        }
      }
    }

    val adapter = resolvedAdapters.firstOrNull { runCatching { it.canHandle(cleanUrl) }.getOrDefault(false) }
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
        capability = PlatformDownloadCapability.Unsupported,
      )

    return try {
      AppLogger.d(
        "Probe",
        "Probing [${normalized.platform}] ${UrlNormalizer.redactUrlForLog(cleanUrl)} via ${adapter.name}",
      )
      val result = adapter.probe(cleanUrl)
      if (!result.isSupported && result.isDrmProtected && result.failureKind == null) {
        result.copy(
          failureKind = ProbeFailureKind.DRM_OR_POLICY,
          capability = result.capability ?: PlatformDownloadCapability.DRMProtected,
        )
      } else {
        result
      }
    } catch (e: CancellationException) {
      throw e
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
        capability = PlatformDownloadCapability.TemporarilyUnavailable,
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
        capability = PlatformDownloadCapability.TemporarilyUnavailable,
      )
    }
  }
}
