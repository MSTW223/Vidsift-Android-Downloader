package com.example.network

import android.net.Uri
import com.example.data.MediaProbeResult

interface MediaSourceAdapter {
  val name: String
  fun canHandle(url: String): Boolean
  suspend fun probe(url: String): MediaProbeResult
}

object RestrictedPlatformPolicy {
  private val restrictedDomains =
    mapOf(
      "youtube.com" to "YouTube prohibits unauthorized stream downloading under its Terms of Service and uses protected adaptive streams.",
      "youtu.be" to "YouTube prohibits unauthorized stream downloading under its Terms of Service and uses protected adaptive streams.",
      "netflix.com" to "Netflix streams are DRM-protected (Widevine) and cannot be downloaded.",
      "disneyplus.com" to "Disney+ streams are DRM-protected and cannot be downloaded.",
      "primevideo.com" to "Prime Video streams are DRM-protected and cannot be downloaded.",
      "hulu.com" to "Hulu streams are DRM-protected and cannot be downloaded.",
      "spotify.com" to "Spotify audio streams are DRM-encrypted and cannot be downloaded.",
      "music.apple.com" to "Apple Music streams are DRM-encrypted and cannot be downloaded.",
      "instagram.com" to "Instagram requires authenticated private sessions and does not expose authorized public media downloads.",
      "tiktok.com" to "TikTok does not expose an authorized direct media download endpoint via public URL.",
      "facebook.com" to "Facebook does not expose authorized unauthenticated media download endpoints.",
      "fb.watch" to "Facebook does not expose authorized unauthenticated media download endpoints.",
    )

  fun checkRestriction(url: String): String? {
    val host = Uri.parse(url).host?.lowercase() ?: return null
    for ((domain, reason) in restrictedDomains) {
      if (host == domain || host.endsWith(".$domain")) {
        return reason
      }
    }
    return null
  }
}
