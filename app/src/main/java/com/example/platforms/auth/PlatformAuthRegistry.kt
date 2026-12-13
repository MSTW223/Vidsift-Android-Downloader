package com.example.platforms.auth

import com.example.platforms.SocialPlatformId
import org.json.JSONObject

class PlatformAuthRegistry(
  providers: List<PlatformAuthProvider> = defaultProviders(),
) {
  private val byId: Map<SocialPlatformId, PlatformAuthProvider> = providers.associateBy { it.platformId }

  fun providerFor(platform: SocialPlatformId): PlatformAuthProvider =
    byId.getValue(platform)

  fun allProviders(): List<PlatformAuthProvider> = byId.values.toList()

  companion object {
    fun defaultProviders(): List<PlatformAuthProvider> =
      listOf(
        FacebookAuthProvider(),
        InstagramAuthProvider(),
        YouTubeAuthProvider(),
        createTikTokProvider(),
        XTwitterAuthProvider(),
        SnapchatAuthProvider(),
        createPinterestProvider(),
        RedditAuthProvider(),
        createThreadsProvider(),
        createTwitchProvider(),
        createVimeoProvider(),
        createDailymotionProvider(),
        NoPublicOAuthProvider(SocialPlatformId.LIKEE, "Likee"),
        NoPublicOAuthProvider(SocialPlatformId.KWAI, "Kwai"),
      )

    fun createTikTokProvider(): PlatformAuthProvider =
      ConfidentialProxyOAuthProvider(
        platformId = SocialPlatformId.TIKTOK,
        providerName = "TikTok Login Kit",
        proxySlug = "tiktok",
        authorizeBaseUrl = "https://www.tiktok.com/v2/auth/authorize/",
        scopes = "user.info.basic",
        clientIdParamName = "client_key",
        profileEndpointUrl = "https://open.tiktokapis.com/v2/user/info/?fields=open_id,display_name,avatar_url",
        externalRevokeEndpointUrl = "https://open.tiktokapis.com/v2/oauth/revoke/",
        profileParser = { code, json ->
          if (code == 401 || code == 403) {
            OAuthProfileOutcome.Failure("TikTok token rejected (HTTP $code).", isUnauthorized = true)
          } else {
            val user = json?.optJSONObject("data")?.optJSONObject("user")
            val id = user?.optString("open_id")?.trim().orEmpty()
            val name = user?.optString("display_name")?.trim().orEmpty()
            if (code in 200..299 && id.isNotEmpty() && name.isNotEmpty()) {
              OAuthProfileOutcome.Verified(
                accountId = id,
                displayName = name,
                avatarUrl = user?.optString("avatar_url")?.takeIf { it.startsWith("http") },
              )
            } else {
              OAuthProfileOutcome.Failure("TikTok /v2/user/info verification failed (HTTP $code).")
            }
          }
        },
      )

    fun createPinterestProvider(): PlatformAuthProvider =
      ConfidentialProxyOAuthProvider(
        platformId = SocialPlatformId.PINTEREST,
        providerName = "Pinterest OAuth v5",
        proxySlug = "pinterest",
        authorizeBaseUrl = "https://www.pinterest.com/oauth/",
        scopes = "user_accounts:read,pins:read",
        profileEndpointUrl = "https://api.pinterest.com/v5/user_account",
        profileParser = { code, json ->
          if (code == 401 || code == 403) {
            OAuthProfileOutcome.Failure("Pinterest token rejected (HTTP $code).", isUnauthorized = true)
          } else if (code in 200..299 && json != null) {
            val username = json.optString("username").trim()
            val id = json.optString("id").ifBlank { username }.trim()
            if (id.isNotEmpty() && username.isNotEmpty()) {
              OAuthProfileOutcome.Verified(
                accountId = id,
                displayName = username,
                accountHandle = "@$username",
                avatarUrl = json.optString("profile_image").takeIf { it.startsWith("http") },
              )
            } else {
              OAuthProfileOutcome.Failure("Pinterest user_account returned incomplete data.")
            }
          } else {
            OAuthProfileOutcome.Failure("Pinterest profile verification failed (HTTP $code).")
          }
        },
      )

    fun createThreadsProvider(): PlatformAuthProvider =
      ConfidentialProxyOAuthProvider(
        platformId = SocialPlatformId.THREADS,
        providerName = "Threads API",
        proxySlug = "threads",
        authorizeBaseUrl = "https://threads.net/oauth/authorize",
        scopes = "threads_basic",
        profileEndpointUrl = "https://graph.threads.net/v1.0/me?fields=id,username,name,threads_profile_picture_url",
        profileParser = { code, json ->
          if (code == 401 || code == 403) {
            OAuthProfileOutcome.Failure("Threads token rejected (HTTP $code).", isUnauthorized = true)
          } else if (code in 200..299 && json != null) {
            val id = json.optString("id").trim()
            val username = json.optString("username").trim()
            val name = json.optString("name").trim().ifBlank { username }
            if (id.isNotEmpty() && name.isNotEmpty()) {
              OAuthProfileOutcome.Verified(
                accountId = id,
                displayName = name,
                accountHandle = if (username.isNotEmpty()) "@$username" else null,
                avatarUrl = json.optString("threads_profile_picture_url").takeIf { it.startsWith("http") },
              )
            } else {
              OAuthProfileOutcome.Failure("Threads /me returned incomplete data.")
            }
          } else {
            OAuthProfileOutcome.Failure("Threads profile verification failed (HTTP $code).")
          }
        },
      )

    fun createTwitchProvider(): PlatformAuthProvider =
      ConfidentialProxyOAuthProvider(
        platformId = SocialPlatformId.TWITCH,
        providerName = "Twitch OAuth",
        proxySlug = "twitch",
        authorizeBaseUrl = "https://id.twitch.tv/oauth2/authorize",
        scopes = "user:read:email",
        profileEndpointUrl = "https://api.twitch.tv/helix/users",
        externalRevokeEndpointUrl = "https://id.twitch.tv/oauth2/revoke",
        profileParser = { code, json ->
          if (code == 401 || code == 403) {
            OAuthProfileOutcome.Failure("Twitch token rejected (HTTP $code).", isUnauthorized = true)
          } else {
            val user = json?.optJSONArray("data")?.optJSONObject(0)
            val id = user?.optString("id")?.trim().orEmpty()
            val name = user?.optString("display_name")?.trim().orEmpty()
            val login = user?.optString("login")?.trim().orEmpty()
            if (code in 200..299 && id.isNotEmpty() && name.isNotEmpty()) {
              OAuthProfileOutcome.Verified(
                accountId = id,
                displayName = name,
                accountHandle = if (login.isNotEmpty()) "@$login" else null,
                avatarUrl = user?.optString("profile_image_url")?.takeIf { it.startsWith("http") },
              )
            } else {
              OAuthProfileOutcome.Failure("Twitch /helix/users verification failed (HTTP $code).")
            }
          }
        },
      )

    fun createVimeoProvider(): PlatformAuthProvider =
      ConfidentialProxyOAuthProvider(
        platformId = SocialPlatformId.VIMEO,
        providerName = "Vimeo OAuth",
        proxySlug = "vimeo",
        authorizeBaseUrl = "https://api.vimeo.com/oauth/authorize",
        scopes = "public private",
        profileEndpointUrl = "https://api.vimeo.com/me",
        profileParser = { code, json ->
          if (code == 401 || code == 403) {
            OAuthProfileOutcome.Failure("Vimeo token rejected (HTTP $code).", isUnauthorized = true)
          } else if (code in 200..299 && json != null) {
            val uri = json.optString("uri").trim()
            val id = uri.substringAfterLast('/').ifBlank { uri }
            val name = json.optString("name").trim()
            if (id.isNotEmpty() && name.isNotEmpty()) {
              OAuthProfileOutcome.Verified(
                accountId = id,
                displayName = name,
                avatarUrl =
                  json.optJSONObject("pictures")
                    ?.optJSONArray("sizes")
                    ?.optJSONObject(0)
                    ?.optString("link")
                    ?.takeIf { it.startsWith("http") },
              )
            } else {
              OAuthProfileOutcome.Failure("Vimeo /me returned incomplete data.")
            }
          } else {
            OAuthProfileOutcome.Failure("Vimeo profile verification failed (HTTP $code).")
          }
        },
      )

    fun createDailymotionProvider(): PlatformAuthProvider =
      ConfidentialProxyOAuthProvider(
        platformId = SocialPlatformId.DAILYMOTION,
        providerName = "Dailymotion OAuth",
        proxySlug = "dailymotion",
        authorizeBaseUrl = "https://www.dailymotion.com/oauth/authorize",
        scopes = "userinfo read_videos",
        profileEndpointUrl = "https://api.dailymotion.com/me?fields=id,screenname,username,avatar_360_url",
        profileParser = { code, json ->
          if (code == 401 || code == 403) {
            OAuthProfileOutcome.Failure("Dailymotion token rejected (HTTP $code).", isUnauthorized = true)
          } else if (code in 200..299 && json != null) {
            val id = json.optString("id").trim()
            val name = json.optString("screenname").ifBlank { json.optString("username") }.trim()
            if (id.isNotEmpty() && name.isNotEmpty()) {
              OAuthProfileOutcome.Verified(
                accountId = id,
                displayName = name,
                accountHandle = json.optString("username").takeIf { it.isNotBlank() },
                avatarUrl = json.optString("avatar_360_url").takeIf { it.startsWith("http") },
              )
            } else {
              OAuthProfileOutcome.Failure("Dailymotion /me returned incomplete data.")
            }
          } else {
            OAuthProfileOutcome.Failure("Dailymotion profile verification failed (HTTP $code).")
          }
        },
      )
  }
}
