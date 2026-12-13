package com.example.platforms

import android.net.Uri
import com.example.network.UrlNormalizer
import java.util.Locale

data class PlatformDetectionResult(
  val rawInput: String,
  val normalizedUrl: String?,
  val platformId: SocialPlatformId?,
  val descriptor: PlatformDescriptor?,
  val isValidUrl: Boolean,
  val errorMessage: String? = null,
)

object PlatformDetector {

  val descriptors: List<PlatformDescriptor> =
    listOf(
      PlatformDescriptor(
        id = SocialPlatformId.FACEBOOK,
        displayName = "Facebook",
        shortBadge = "FB",
        accentColorHex = 0xFF1877F2,
        supportedDomains = listOf("facebook.com", "fb.watch", "fb.com"),
        officialBaseUrl = "https://www.facebook.com",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://www.facebook.com/v21.0/dialog/oauth",
        oauthTokenUrl = "https://graph.facebook.com/v21.0/oauth/access_token",
        oauthScopes = "public_profile",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Official Facebook Login (OAuth 2.0 PKCE + Graph API /me & permission revocation) + public reels/watch extraction.",
        policySummaryAr = "تسجيل دخول فيسبوك الرسمي (OAuth 2.0 PKCE وGraph API مع إلغاء الأذونات) واستخراج المقاطع العامة.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.INSTAGRAM,
        displayName = "Instagram",
        shortBadge = "IG",
        accentColorHex = 0xFFE4405F,
        supportedDomains = listOf("instagram.com", "instagr.am"),
        officialBaseUrl = "https://www.instagram.com",
        authType = PlatformAuthType.CONFIDENTIAL_BACKEND_OAUTH,
        oauthAuthorizeUrl = "https://www.instagram.com/oauth/authorize",
        oauthScopes = "instagram_business_basic",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = false,
        policySummaryEn = "Official Instagram Login supports Professional (Business/Creator) accounts only and requires a backend token-exchange proxy.",
        policySummaryAr = "تسجيل دخول إنستغرام الرسمي يدعم الحسابات الاحترافية فقط ويتطلب خادماً وسيطاً لتبادل الرمز بأمان.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.YOUTUBE,
        displayName = "YouTube",
        shortBadge = "YT",
        accentColorHex = 0xFFFF0000,
        supportedDomains = listOf("youtube.com", "youtu.be", "youtube-nocookie.com"),
        officialBaseUrl = "https://www.youtube.com",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://accounts.google.com/o/oauth2/v2/auth",
        oauthTokenUrl = "https://oauth2.googleapis.com/token",
        oauthScopes = "openid profile https://www.googleapis.com/auth/youtube.readonly",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = false,
        policySummaryEn = "Official Google OAuth 2.0 PKCE read-only linking & oEmbed metadata. Downloading prohibited by ToS & DRM.",
        policySummaryAr = "ربط Google OAuth 2.0 الرسمي وبيانات oEmbed؛ التنزيل غير مسموح وفق الشروط وحماية DRM.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.TIKTOK,
        displayName = "TikTok",
        shortBadge = "TT",
        accentColorHex = 0xFF00F2EA,
        supportedDomains = listOf("tiktok.com", "vm.tiktok.com", "vt.tiktok.com"),
        officialBaseUrl = "https://www.tiktok.com",
        authType = PlatformAuthType.CONFIDENTIAL_BACKEND_OAUTH,
        oauthAuthorizeUrl = "https://www.tiktok.com/v2/auth/authorize/",
        oauthScopes = "user.info.basic",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = false,
        policySummaryEn = "TikTok Login Kit REST token exchange requires confidential server proxy + registered Client Key.",
        policySummaryAr = "يتطلب تسجيل دخول TikTok عبر Login Kit خادماً وسيطاً لتبادل الرمز ومعرّف Client Key مسجلاً.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.X_TWITTER,
        displayName = "X (Twitter)",
        shortBadge = "X",
        accentColorHex = 0xFF1DA1F2,
        supportedDomains = listOf("x.com", "twitter.com", "t.co", "fxtwitter.com", "vxtwitter.com"),
        officialBaseUrl = "https://x.com",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://x.com/i/oauth2/authorize",
        oauthTokenUrl = "https://api.x.com/2/oauth2/token",
        oauthScopes = "tweet.read users.read offline.access",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Official X API v2 OAuth 2.0 PKCE + public video tweets via embed syndication / OpenGraph.",
        policySummaryAr = "ربط X API v2 الرسمي عبر OAuth 2.0 PKCE مع فك روابط t.co واستخراج المنشورات العامة.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.SNAPCHAT,
        displayName = "Snapchat",
        shortBadge = "SC",
        accentColorHex = 0xFFFFFC00,
        supportedDomains = listOf("snapchat.com", "t.snapchat.com", "story.snapchat.com"),
        officialBaseUrl = "https://www.snapchat.com",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://accounts.snapchat.com/accounts/oauth2/auth",
        oauthTokenUrl = "https://accounts.snapchat.com/accounts/oauth2/token",
        oauthScopes = "https://auth.snapchat.com/oauth2/api/user.display_name",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Official Snap Kit OAuth 2.0 PKCE + public Spotlight & shared Story streams.",
        policySummaryAr = "ربط Snap Kit الرسمي عبر OAuth 2.0 PKCE مع روابط Spotlight والقصص العامة.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.PINTEREST,
        displayName = "Pinterest",
        shortBadge = "PIN",
        accentColorHex = 0xFFE60023,
        supportedDomains = listOf("pinterest.com", "pin.it", "pinterest.co.uk", "pinterest.de", "pinterest.fr"),
        officialBaseUrl = "https://www.pinterest.com",
        authType = PlatformAuthType.CONFIDENTIAL_BACKEND_OAUTH,
        oauthAuthorizeUrl = "https://www.pinterest.com/oauth/",
        oauthScopes = "user_accounts:read,pins:read",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Pinterest OAuth v5 requires a confidential backend token proxy; public video Pins resolve without login.",
        policySummaryAr = "يتطلب Pinterest OAuth v5 خادماً وسيطاً لتبادل الرمز؛ بينما تُحلّل الدبابيس العامة مباشرة.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.REDDIT,
        displayName = "Reddit",
        shortBadge = "RD",
        accentColorHex = 0xFFFF4500,
        supportedDomains = listOf("reddit.com", "redd.it", "v.redd.it", "old.reddit.com"),
        officialBaseUrl = "https://www.reddit.com",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://www.reddit.com/api/v1/authorize.compact",
        oauthTokenUrl = "https://www.reddit.com/api/v1/access_token",
        oauthScopes = "identity read",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Official Reddit Installed-App OAuth 2.0 + public JSON/oEmbed endpoints (HLS with audio & MP4 fallback).",
        policySummaryAr = "ربط Reddit الرسمي للتطبيقات المثبتة عبر OAuth 2.0 مع بثوث HLS وMP4 العامة.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.THREADS,
        displayName = "Threads",
        shortBadge = "TH",
        accentColorHex = 0xFF7C3AED,
        supportedDomains = listOf("threads.net", "threads.com"),
        officialBaseUrl = "https://www.threads.net",
        authType = PlatformAuthType.CONFIDENTIAL_BACKEND_OAUTH,
        oauthAuthorizeUrl = "https://threads.net/oauth/authorize",
        oauthScopes = "threads_basic",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Threads API OAuth requires a confidential backend proxy + Meta App ID; public posts resolve via OpenGraph.",
        policySummaryAr = "يتطلب Threads API OAuth خادماً وسيطاً ومعرّف Meta App؛ المنشورات العامة تُحلّل عبر OpenGraph.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.TWITCH,
        displayName = "Twitch",
        shortBadge = "TW",
        accentColorHex = 0xFF9146FF,
        supportedDomains = listOf("twitch.tv", "clips.twitch.tv", "m.twitch.tv"),
        officialBaseUrl = "https://www.twitch.tv",
        authType = PlatformAuthType.CONFIDENTIAL_BACKEND_OAUTH,
        oauthAuthorizeUrl = "https://id.twitch.tv/oauth2/authorize",
        oauthScopes = "user:read:email",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = false,
        policySummaryEn = "Twitch OAuth Code Grant requires a confidential backend proxy; public clip metadata preview supported.",
        policySummaryAr = "يتطلب Twitch OAuth خادماً وسيطاً لتبادل الرمز مع دعم معاينة المقاطع العامة.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.VIMEO,
        displayName = "Vimeo",
        shortBadge = "VM",
        accentColorHex = 0xFF1AB7EA,
        supportedDomains = listOf("vimeo.com", "player.vimeo.com"),
        officialBaseUrl = "https://vimeo.com",
        authType = PlatformAuthType.CONFIDENTIAL_BACKEND_OAUTH,
        oauthAuthorizeUrl = "https://api.vimeo.com/oauth/authorize",
        oauthScopes = "public private",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Vimeo OAuth requires a confidential backend proxy; public non-DRM videos download directly via oEmbed/config.",
        policySummaryAr = "يتطلب Vimeo OAuth خادماً وسيطاً؛ بينما تُحمّل الفيديوهات العامة غير المحمية مباشرة.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.DAILYMOTION,
        displayName = "Dailymotion",
        shortBadge = "DM",
        accentColorHex = 0xFF00AAFF,
        supportedDomains = listOf("dailymotion.com", "dai.ly"),
        officialBaseUrl = "https://www.dailymotion.com",
        authType = PlatformAuthType.CONFIDENTIAL_BACKEND_OAUTH,
        oauthAuthorizeUrl = "https://www.dailymotion.com/oauth/authorize",
        oauthScopes = "userinfo read_videos",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Dailymotion OAuth requires a confidential backend proxy; public streams resolve directly with DRM checks.",
        policySummaryAr = "يتطلب Dailymotion OAuth خادماً وسيطاً؛ البثوث العامة تُحلّل مباشرة مع فحص الحماية.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.LIKEE,
        displayName = "Likee",
        shortBadge = "LK",
        accentColorHex = 0xFFFF2E7E,
        supportedDomains = listOf("likee.video", "l.likee.video", "like.video"),
        officialBaseUrl = "https://likee.video",
        authType = PlatformAuthType.NONE,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "No official third-party mobile OAuth API; public links are analyzed without account linking.",
        policySummaryAr = "لا تتوفر واجهة OAuth رسمية لتطبيقات الطرف الثالث؛ تُحلّل الروابط العامة دون ربط حساب.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.KWAI,
        displayName = "Kwai",
        shortBadge = "KW",
        accentColorHex = 0xFFFF6D00,
        supportedDomains = listOf("kwai.com", "s.kwai.app", "kwai-video.com", "m.kwai.com"),
        officialBaseUrl = "https://www.kwai.com",
        authType = PlatformAuthType.NONE,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "No official third-party mobile OAuth API; public links are analyzed without account linking.",
        policySummaryAr = "لا تتوفر واجهة OAuth رسمية لتطبيقات الطرف الثالث؛ تُحلّل الروابط العامة دون ربط حساب.",
      ),
    )

  private val descriptorMap: Map<SocialPlatformId, PlatformDescriptor> =
    descriptors.associateBy { it.id }

  fun getDescriptor(id: SocialPlatformId): PlatformDescriptor =
    descriptorMap.getValue(id)

  fun detectByHost(host: String): SocialPlatformId? {
    val h = host.lowercase(Locale.US).trim()
    if (h.isEmpty()) return null
    for (desc in descriptors) {
      if (desc.supportedDomains.any { domain -> h == domain || h.endsWith(".$domain") }) {
        return desc.id
      }
    }
    return null
  }

  fun detectByUrl(url: String): SocialPlatformId? {
    val host = runCatching { Uri.parse(url).host }.getOrNull().orEmpty()
    return detectByHost(host)
  }

  fun normalizeAndDetect(rawInput: String): PlatformDetectionResult {
    val normalized = UrlNormalizer.extractAndNormalize(rawInput)
    val cleanUrl = normalized.normalizedUrl
    if (!normalized.isValid || cleanUrl == null) {
      return PlatformDetectionResult(
        rawInput = rawInput,
        normalizedUrl = null,
        platformId = null,
        descriptor = null,
        isValidUrl = false,
        errorMessage = normalized.errorMessage ?: "Invalid URL",
      )
    }
    val platformId = detectByUrl(cleanUrl)
    return PlatformDetectionResult(
      rawInput = rawInput,
      normalizedUrl = cleanUrl,
      platformId = platformId,
      descriptor = platformId?.let { getDescriptor(it) },
      isValidUrl = true,
    )
  }
}
