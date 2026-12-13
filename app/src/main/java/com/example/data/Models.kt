package com.example.data

enum class AppThemeMode {
  SYSTEM,
  DARK,
  LIGHT,
}

enum class AppLanguage {
  SYSTEM,
  ENGLISH,
  ARABIC,
}

enum class DownloadStatus {
  QUEUED,
  DOWNLOADING,
  PAUSED,
  COMPLETED,
  FAILED,
  CANCELED,
}

enum class MediaType {
  VIDEO,
  AUDIO,
}

enum class DownloadType {
  DIRECT,
  HLS,
  DASH,
  SYSTEM_DM,
}

enum class DownloadCategory {
  DOWNLOADING,
  COMPLETED,
  PAUSED,
  FAILED,
}

enum class FileSortField {
  DATE,
  SIZE,
  NAME,
}

data class MediaFormatOption(
  val id: String,
  val resolutionLabel: String,
  val heightPx: Int,
  val widthPx: Int,
  val formatContainer: String,
  val videoCodec: String?,
  val audioAvailable: Boolean,
  val isAudioOnly: Boolean,
  val downloadType: DownloadType,
  val estimatedBytes: Long,
  val streamUrl: String,
  val mimeType: String,
  val bitrateBps: Long = 0L,
)

enum class MediaPlatform {
  DIRECT,
  HLS_DASH,
  INTERNET_ARCHIVE,
  FACEBOOK,
  X_TWITTER,
  YOUTUBE,
  OPEN_WEB,
}

enum class ProbeFailureKind {
  INVALID_URL,
  REDIRECT_ERROR,
  LOGIN_REQUIRED,
  UNAVAILABLE,
  DRM_OR_POLICY,
  NO_MEDIA_FOUND,
  NETWORK_ERROR,
}

data class MediaProbeResult(
  val sourceUrl: String,
  val title: String,
  val thumbnailUrl: String? = null,
  val durationMs: Long = 0L,
  val adapterName: String,
  val isSupported: Boolean,
  val unsupportedReason: String? = null,
  val isDrmProtected: Boolean = false,
  val supportsRange: Boolean = false,
  val formats: List<MediaFormatOption> = emptyList(),
  val headers: Map<String, String> = emptyMap(),
  val platform: MediaPlatform = MediaPlatform.DIRECT,
  val failureKind: ProbeFailureKind? = null,
  val resolvedUrl: String? = null,
  val requiresBrowserFallback: Boolean = false,
  val socialPlatformId: com.example.platforms.SocialPlatformId? = null,
  val capability: com.example.platforms.PlatformDownloadCapability? = null,
  val author: String? = null,
  val canOpenOriginalPlatform: Boolean = false,
)

data class DownloadRecord(
  val id: Long = 0L,
  val sourceUrl: String,
  val streamUrl: String,
  val fileName: String,
  val title: String,
  val thumbnailUrl: String? = null,
  val resolutionLabel: String,
  val formatContainer: String,
  val mimeType: String,
  val mediaType: MediaType,
  val downloadType: DownloadType,
  val status: DownloadStatus,
  val downloadedBytes: Long = 0L,
  val totalBytes: Long = -1L,
  val speedBytesPerSec: Double = 0.0,
  val etaSeconds: Long = -1L,
  val supportsRange: Boolean = false,
  val completedSegments: Int = 0,
  val totalSegments: Int = 0,
  val localTempPath: String = "",
  val outputUri: String? = null,
  val systemDownloadId: Long? = null,
  val errorMessage: String? = null,
  val createdAtMs: Long = System.currentTimeMillis(),
  val updatedAtMs: Long = System.currentTimeMillis(),
) {
  val progressFraction: Float
    get() =
      when {
        status == DownloadStatus.COMPLETED -> 1f
        totalSegments > 0 && completedSegments >= 0 ->
          (completedSegments.toFloat() / totalSegments.toFloat()).coerceIn(0f, 1f)
        totalBytes > 0L ->
          (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        else -> 0f
      }

  val progressPercent: Int
    get() = (progressFraction * 100f).toInt().coerceIn(0, 100)

  val category: DownloadCategory
    get() =
      when (status) {
        DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> DownloadCategory.DOWNLOADING
        DownloadStatus.PAUSED -> DownloadCategory.PAUSED
        DownloadStatus.COMPLETED -> DownloadCategory.COMPLETED
        DownloadStatus.FAILED, DownloadStatus.CANCELED -> DownloadCategory.FAILED
      }
}

data class BookmarkRecord(
  val id: Long = 0L,
  val title: String,
  val url: String,
  val category: String = "Public Media",
  val createdAtMs: Long = System.currentTimeMillis(),
)

data class LocalMediaFile(
  val id: String,
  val name: String,
  val uriString: String,
  val filePath: String? = null,
  val sizeBytes: Long,
  val dateModifiedMs: Long,
  val mimeType: String,
  val isVideo: Boolean,
  val isAudio: Boolean,
  val durationMs: Long = 0L,
)

data class AppSettings(
  val themeMode: AppThemeMode = AppThemeMode.DARK,
  val language: AppLanguage = AppLanguage.SYSTEM,
  val maxSimultaneousDownloads: Int = 2,
  val wifiOnlyDownloads: Boolean = false,
  val safFolderUri: String? = null,
  val safFolderDisplayName: String? = null,
  val useSystemDownloadManager: Boolean = false,
  val browserAutoDetectMedia: Boolean = true,
  val bannerAdUnitId: String = com.example.ads.AdConfig.current().bannerAdUnitId,
  val interstitialAdUnitId: String = com.example.ads.AdConfig.current().interstitialAdUnitId,
  val rewardedAdUnitId: String = com.example.ads.AdConfig.current().rewardedAdUnitId,
  val nativeAdUnitId: String = com.example.ads.AdConfig.current().nativeAdUnitId,
)

data class PublicSampleMedia(
  val title: String,
  val subtitle: String,
  val url: String,
  val mediaType: MediaType,
  val sourceLicense: String,
)

object SampleMediaCatalog {
  val items: List<PublicSampleMedia> =
    listOf(
      PublicSampleMedia(
        title = "Big Buck Bunny (MP4)",
        subtitle = "Blender Foundation • Direct MP4",
        url = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4",
        mediaType = MediaType.VIDEO,
        sourceLicense = "Creative Commons Attribution 3.0",
      ),
      PublicSampleMedia(
        title = "For Bigger Blazes (MP4)",
        subtitle = "Short HD Sample • Direct MP4",
        url = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ForBiggerBlazes.mp4",
        mediaType = MediaType.VIDEO,
        sourceLicense = "Public Sample Media",
      ),
      PublicSampleMedia(
        title = "Sintel Trailer (HLS Stream)",
        subtitle = "Multi-Resolution Adaptive M3U8",
        url = "https://bitdash-a.akamaihd.net/content/sintel/hls/playlist.m3u8",
        mediaType = MediaType.VIDEO,
        sourceLicense = "Creative Commons Attribution 3.0",
      ),
      PublicSampleMedia(
        title = "SoundHelix Song 1 (MP3)",
        subtitle = "Algorithmic Instrumental • Direct MP3",
        url = "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3",
        mediaType = MediaType.AUDIO,
        sourceLicense = "Public Demo Audio",
      ),
    )
}
