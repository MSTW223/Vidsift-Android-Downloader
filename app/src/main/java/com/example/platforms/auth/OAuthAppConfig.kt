package com.example.platforms.auth

import com.example.BuildConfig
import com.example.platforms.SocialPlatformId

data class OAuthAppConfig(
  val redirectUri: String = DEFAULT_REDIRECT_URI,
  val tokenProxyBaseUrl: String = "",
  val clientIds: Map<SocialPlatformId, String> = emptyMap(),
) {
  fun clientIdFor(platform: SocialPlatformId): String =
    clientIds[platform]?.trim().orEmpty()

  fun hasTokenProxy(): Boolean =
    tokenProxyBaseUrl.trim().let { it.startsWith("https://") || it.startsWith("http://") }

  companion object {
    const val DEFAULT_REDIRECT_URI = "streamvault://oauth/callback"

    fun fromBuildConfig(): OAuthAppConfig {
      val ids = linkedMapOf<SocialPlatformId, String>()
      fun putIfPresent(id: SocialPlatformId, value: String) {
        val trimmed = value.trim()
        if (trimmed.isNotEmpty()) ids[id] = trimmed
      }
      putIfPresent(SocialPlatformId.FACEBOOK, BuildConfig.FACEBOOK_OAUTH_CLIENT_ID)
      putIfPresent(SocialPlatformId.INSTAGRAM, BuildConfig.INSTAGRAM_OAUTH_CLIENT_ID)
      putIfPresent(SocialPlatformId.YOUTUBE, BuildConfig.YOUTUBE_OAUTH_CLIENT_ID)
      putIfPresent(SocialPlatformId.X_TWITTER, BuildConfig.X_OAUTH_CLIENT_ID)
      putIfPresent(SocialPlatformId.REDDIT, BuildConfig.REDDIT_OAUTH_CLIENT_ID)
      putIfPresent(SocialPlatformId.SNAPCHAT, BuildConfig.SNAPCHAT_OAUTH_CLIENT_ID)
      putIfPresent(SocialPlatformId.TIKTOK, BuildConfig.TIKTOK_OAUTH_CLIENT_KEY)
      putIfPresent(SocialPlatformId.TWITCH, BuildConfig.TWITCH_OAUTH_CLIENT_ID)
      putIfPresent(SocialPlatformId.PINTEREST, BuildConfig.PINTEREST_OAUTH_CLIENT_ID)
      putIfPresent(SocialPlatformId.THREADS, BuildConfig.THREADS_OAUTH_CLIENT_ID)
      putIfPresent(SocialPlatformId.VIMEO, BuildConfig.VIMEO_OAUTH_CLIENT_ID)
      putIfPresent(SocialPlatformId.DAILYMOTION, BuildConfig.DAILYMOTION_OAUTH_CLIENT_ID)
      return OAuthAppConfig(
        redirectUri = DEFAULT_REDIRECT_URI,
        tokenProxyBaseUrl = BuildConfig.OAUTH_TOKEN_PROXY_URL.trim().trimEnd('/'),
        clientIds = ids,
      )
    }
  }
}
