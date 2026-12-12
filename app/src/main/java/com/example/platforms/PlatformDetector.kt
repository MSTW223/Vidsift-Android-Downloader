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
        authType = PlatformAuthType.OFFICIAL_BROWSER_SESSION,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Public reels/watch videos & authorized browser sessions via OpenGraph / progressive streams.",
        policySummaryAr = "فيديوهات العامة وجلسات المتصفح المصرح بها عبر OpenGraph والروابط المتاحة للعامة.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.INSTAGRAM,
        displayName = "Instagram",
        shortBadge = "IG",
        accentColorHex = 0xFFE4405F,
        supportedDomains = listOf("instagram.com", "instagr.am"),
        officialBaseUrl = "https://www.instagram.com",
        authType = PlatformAuthType.OFFICIAL_BROWSER_SESSION,
        supportsAuthorizedPublicMediaDownload = false,
        policySummaryEn = "Metadata preview & authorized session browser detection; private/unauthenticated posts are restricted.",
        policySummaryAr = "معاينة البيانات الوصفية واكتشاف الوسائط عبر جلسة المتصفح المصرح بها؛ المحتوى الخاص مقيد.",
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
        oauthScopes = "https://www.googleapis.com/auth/youtube.readonly",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = false,
        policySummaryEn = "Official oEmbed metadata & OAuth read-only linking. Downloading prohibited by ToS & DRM.",
        policySummaryAr = "جلب البيانات عبر oEmbed الرسمي وربط OAuth؛ التنزيل غير مسموح وفق الشروط وحماية DRM.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.TIKTOK,
        displayName = "TikTok",
        shortBadge = "TT",
        accentColorHex = 0xFF00F2EA,
        supportedDomains = listOf("tiktok.com", "vm.tiktok.com", "vt.tiktok.com"),
        officialBaseUrl = "https://www.tiktok.com",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://www.tiktok.com/v2/auth/authorize/",
        oauthTokenUrl = "https://open.tiktokapis.com/v2/oauth/token/",
        oauthScopes = "user.info.basic,video.list",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = false,
        policySummaryEn = "Official oEmbed preview & Login Kit OAuth. Direct video download is blocked unless publicly exposed.",
        policySummaryAr = "معاينة oEmbed الرسمية وربط OAuth؛ التنزيل المباشر غير متاح ما لم يتوفر مسار عام مصرح به.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.X_TWITTER,
        displayName = "X (Twitter)",
        shortBadge = "X",
        accentColorHex = 0xFF1DA1F2,
        supportedDomains = listOf("x.com", "twitter.com", "t.co", "fxtwitter.com", "vxtwitter.com"),
        officialBaseUrl = "https://x.com",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://twitter.com/i/oauth2/authorize",
        oauthTokenUrl = "https://api.twitter.com/2/oauth2/token",
        oauthScopes = "tweet.read users.read offline.access",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Public video tweets via embed syndication / OpenGraph, plus t.co redirect & OAuth 2.0 support.",
        policySummaryAr = "فيديوهات المنشورات العامة عبر التضمين الرسمي وOpenGraph مع فك روابط t.co ودعم OAuth 2.0.",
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
        policySummaryEn = "Public Spotlight & shared Story pages exposing OpenGraph/JSON-LD streams; private snaps blocked.",
        policySummaryAr = "روابط Spotlight والقصص العامة التي توفر بثاً مفتوحاً؛ اللقطات الخاصة محمية.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.PINTEREST,
        displayName = "Pinterest",
        shortBadge = "PIN",
        accentColorHex = 0xFFE60023,
        supportedDomains = listOf("pinterest.com", "pin.it", "pinterest.co.uk", "pinterest.de", "pinterest.fr"),
        officialBaseUrl = "https://www.pinterest.com",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://www.pinterest.com/oauth/",
        oauthTokenUrl = "https://api.pinterest.com/v5/oauth/token",
        oauthScopes = "pins:read,boards:read,user_accounts:read",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Public video Pins via pin.it redirect resolution, OpenGraph, JSON-LD & embedded video lists.",
        policySummaryAr = "دبابيس الفيديو العامة بعد فك روابط pin.it وقراءة OpenGraph وJSON-LD.",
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
        oauthScopes = "read identity",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Public posts via official JSON/oEmbed endpoints (HLS with audio & MP4 fallback) + OAuth 2.0.",
        policySummaryAr = "المنشورات العامة عبر JSON وoEmbed الرسميين (بث HLS مع صوت وMP4 احتياطي) مع OAuth 2.0.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.THREADS,
        displayName = "Threads",
        shortBadge = "TH",
        accentColorHex = 0xFF7C3AED,
        supportedDomains = listOf("threads.net", "threads.com"),
        officialBaseUrl = "https://www.threads.net",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://threads.net/oauth/authorize",
        oauthTokenUrl = "https://graph.threads.net/oauth/access_token",
        oauthScopes = "threads_basic",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Public video posts via OpenGraph/JSON-LD when accessible; private/login-gated posts flagged.",
        policySummaryAr = "منشورات الفيديو العامة عبر OpenGraph وJSON-LD عند إتاحتها دون قيود.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.TWITCH,
        displayName = "Twitch",
        shortBadge = "TW",
        accentColorHex = 0xFF9146FF,
        supportedDomains = listOf("twitch.tv", "clips.twitch.tv", "m.twitch.tv"),
        officialBaseUrl = "https://www.twitch.tv",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://id.twitch.tv/oauth2/authorize",
        oauthTokenUrl = "https://id.twitch.tv/oauth2/token",
        oauthScopes = "user:read:email",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = false,
        policySummaryEn = "Public clip/VOD metadata preview & Twitch OAuth linking; protected live/VOD streams respect ToS.",
        policySummaryAr = "معاينة بيانات المقاطع والبثوث مع ربط Twitch OAuth؛ البثوث المحمية لا تُستخرج مباشرة.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.VIMEO,
        displayName = "Vimeo",
        shortBadge = "VM",
        accentColorHex = 0xFF1AB7EA,
        supportedDomains = listOf("vimeo.com", "player.vimeo.com"),
        officialBaseUrl = "https://vimeo.com",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://api.vimeo.com/oauth/authorize",
        oauthTokenUrl = "https://api.vimeo.com/oauth/access_token",
        oauthScopes = "public private",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Official oEmbed + public non-DRM player config progressive/HLS streams + Vimeo OAuth 2.0.",
        policySummaryAr = "تكامل oEmbed الرسمي واستخراج الصيغ العامة غير المحمية بـ DRM مع دعم Vimeo OAuth 2.0.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.DAILYMOTION,
        displayName = "Dailymotion",
        shortBadge = "DM",
        accentColorHex = 0xFF00AAFF,
        supportedDomains = listOf("dailymotion.com", "dai.ly"),
        officialBaseUrl = "https://www.dailymotion.com",
        authType = PlatformAuthType.OAUTH2_PKCE,
        oauthAuthorizeUrl = "https://www.dailymotion.com/oauth/authorize",
        oauthTokenUrl = "https://api.dailymotion.com/oauth/token",
        oauthScopes = "userinfo read_videos",
        requiresDeveloperClientId = true,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Official oEmbed & public player metadata streams (HLS/MP4) with geo/DRM verification.",
        policySummaryAr = "تكامل oEmbed الرسمي وبيانات المشغل العامة لبثوث HLS/MP4 مع فحص القيود والحماية.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.LIKEE,
        displayName = "Likee",
        shortBadge = "LK",
        accentColorHex = 0xFFFF2E7E,
        supportedDomains = listOf("likee.video", "l.likee.video", "like.video"),
        officialBaseUrl = "https://likee.video",
        authType = PlatformAuthType.OFFICIAL_BROWSER_SESSION,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Shortlink resolution & public OpenGraph/HTML5 stream detection; protected links open in Browser.",
        policySummaryAr = "فك الروابط المختصرة واكتشاف البث العام عبر OpenGraph/HTML5 مع بديل المتصفح المدمج.",
      ),
      PlatformDescriptor(
        id = SocialPlatformId.KWAI,
        displayName = "Kwai",
        shortBadge = "KW",
        accentColorHex = 0xFFFF6D00,
        supportedDomains = listOf("kwai.com", "s.kwai.app", "kwai-video.com", "m.kwai.com"),
        officialBaseUrl = "https://www.kwai.com",
        authType = PlatformAuthType.OFFICIAL_BROWSER_SESSION,
        supportsAuthorizedPublicMediaDownload = true,
        policySummaryEn = "Shortlink resolution & public OpenGraph/HTML5 stream detection; protected links open in Browser.",
        policySummaryAr = "فك روابط s.kwai.app واكتشاف البث العام عبر OpenGraph/HTML5 مع بديل المتصفح المدمج.",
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
