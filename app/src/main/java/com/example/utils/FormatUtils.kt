package com.example.utils

import android.net.Uri
import android.webkit.URLUtil
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale
import kotlin.math.roundToLong

object FormatUtils {

  fun formatBytes(bytes: Long): String {
    if (bytes < 0L) return "—"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
  }

  fun formatSpeedMbPerSec(bytesPerSec: Double): String {
    if (bytesPerSec <= 0.0) return "0.00 MB/s"
    val mbPerSec = bytesPerSec / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.2f MB/s", mbPerSec)
  }

  fun formatEta(remainingBytes: Long, bytesPerSec: Double): String {
    if (remainingBytes <= 0L || bytesPerSec <= 1.0) return "--:--"
    val seconds = (remainingBytes / bytesPerSec).roundToLong().coerceAtLeast(0L)
    return formatDuration(seconds * 1000L)
  }

  fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSeconds = ms / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
      String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
      String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
  }

  fun isValidHttpUrl(rawUrl: String): Boolean {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return false
    if (trimmed.any { it.isISOControl() || it.isWhitespace() }) return false
    val httpUrl = runCatching { trimmed.toHttpUrlOrNull() }.getOrNull() ?: return false
    val scheme = httpUrl.scheme.lowercase(Locale.US)
    if (scheme != "http" && scheme != "https") return false
    val host = httpUrl.host
    if (host.isBlank()) return false
    val validHost = host.equals("localhost", ignoreCase = true) || host.contains('.') || host.contains(':')
    if (!validHost) return false
    return runCatching {
      val uri = Uri.parse(trimmed)
      !uri.host.isNullOrBlank()
    }.getOrDefault(false)
  }

  fun normalizeBrowserInput(input: String): String {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return "https://archive.org/details/movies"
    if (trimmed.startsWith("http://", ignoreCase = true) ||
      trimmed.startsWith("https://", ignoreCase = true)
    ) {
      return trimmed
    }
    val looksLikeDomain =
      !trimmed.contains(' ') &&
        trimmed.contains('.') &&
        !trimmed.startsWith(".") &&
        !trimmed.endsWith(".")
    return if (looksLikeDomain) {
      "https://$trimmed"
    } else {
      "https://duckduckgo.com/?q=${Uri.encode(trimmed)}"
    }
  }

  fun sanitizeFileName(rawName: String, fallbackExt: String): String {
    val baseCleaned =
      rawName
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        .trim()
        .take(100)
        .ifBlank { "streamvault_media_${System.currentTimeMillis()}" }
    val extClean = fallbackExt.trimStart('.').lowercase(Locale.US).ifBlank { "mp4" }
    return if (baseCleaned.contains('.') && baseCleaned.substringAfterLast('.').length in 2..5) {
      baseCleaned
    } else {
      "$baseCleaned.$extClean"
    }
  }

  fun guessFileNameFromUrl(url: String, contentDisposition: String?, mimeType: String?): String {
    val guessed =
      runCatching { URLUtil.guessFileName(url, contentDisposition, mimeType) }
        .getOrNull()
        .orEmpty()
    val ext = guessExtensionFromMime(mimeType) ?: "mp4"
    return sanitizeFileName(guessed.ifBlank { "media_${System.currentTimeMillis()}.$ext" }, ext)
  }

  fun guessExtensionFromMime(mimeType: String?): String? {
    val clean = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US) ?: return null
    return when (clean) {
      "video/mp4" -> "mp4"
      "video/webm" -> "webm"
      "video/x-matroska", "video/matroska" -> "mkv"
      "video/quicktime" -> "mov"
      "video/mp2t" -> "ts"
      "audio/mpeg" -> "mp3"
      "audio/mp4", "audio/aac", "audio/x-m4a" -> "m4a"
      "audio/flac", "audio/x-flac" -> "flac"
      "audio/ogg", "application/ogg" -> "ogg"
      "audio/wav", "audio/x-wav" -> "wav"
      "audio/webm" -> "webm"
      "application/vnd.apple.mpegurl", "application/x-mpegurl" -> "ts"
      "application/dash+xml" -> "mp4"
      else -> null
    }
  }

  fun guessMimeFromExtension(fileName: String): String {
    return when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
      "mp4", "m4v" -> "video/mp4"
      "webm" -> "video/webm"
      "mkv" -> "video/x-matroska"
      "mov" -> "video/quicktime"
      "ts" -> "video/mp2t"
      "mp3" -> "audio/mpeg"
      "m4a", "aac" -> "audio/mp4"
      "flac" -> "audio/flac"
      "ogg", "opus" -> "audio/ogg"
      "wav" -> "audio/wav"
      else -> "application/octet-stream"
    }
  }

  fun isVideoFile(mimeType: String?, fileName: String): Boolean {
    if (mimeType?.startsWith("video/", ignoreCase = true) == true) return true
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
    return ext in setOf("mp4", "webm", "mkv", "mov", "m4v", "ts", "3gp", "avi")
  }

  fun isAudioFile(mimeType: String?, fileName: String): Boolean {
    if (mimeType?.startsWith("audio/", ignoreCase = true) == true) return true
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
    return ext in setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav")
  }
}
