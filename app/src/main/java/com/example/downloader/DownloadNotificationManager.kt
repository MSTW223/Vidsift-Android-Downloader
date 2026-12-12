package com.example.downloader

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.utils.FormatUtils

class DownloadNotificationManager(private val context: Context) {

  companion object {
    const val CHANNEL_PROGRESS = "sv_download_progress"
    const val CHANNEL_EVENTS = "sv_download_events"
  }

  private val manager = NotificationManagerCompat.from(context)

  init {
    ensureChannels()
  }

  fun ensureChannels() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val sysMgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      val progressChannel =
        NotificationChannel(
          CHANNEL_PROGRESS,
          context.getString(R.string.notif_channel_progress_name),
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = context.getString(R.string.notif_channel_progress_desc)
          setShowBadge(false)
        }
      val eventChannel =
        NotificationChannel(
          CHANNEL_EVENTS,
          context.getString(R.string.notif_channel_events_name),
          NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
          description = context.getString(R.string.notif_channel_events_desc)
        }
      sysMgr.createNotificationChannel(progressChannel)
      sysMgr.createNotificationChannel(eventChannel)
    }
  }

  fun buildProgressNotification(
    downloadId: Long,
    title: String,
    downloadedBytes: Long,
    totalBytes: Long,
    speedBytesPerSec: Double,
    etaSeconds: Long,
  ): Notification {
    val openIntent =
      PendingIntent.getActivity(
        context,
        downloadId.toInt(),
        Intent(context, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val indeterminate = totalBytes <= 0L
    val progress =
      if (indeterminate) 0 else ((downloadedBytes.toFloat() / totalBytes.toFloat()) * 100f).toInt().coerceIn(0, 100)
    val speedStr = FormatUtils.formatSpeedMbPerSec(speedBytesPerSec)
    val sizeStr =
      if (totalBytes > 0L) {
        "${FormatUtils.formatBytes(downloadedBytes)} / ${FormatUtils.formatBytes(totalBytes)}"
      } else {
        FormatUtils.formatBytes(downloadedBytes)
      }
    val etaStr = if (etaSeconds > 0L) " • ${FormatUtils.formatDuration(etaSeconds * 1000L)}" else ""

    return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
      .setSmallIcon(android.R.drawable.stat_sys_download)
      .setContentTitle(title)
      .setContentText("$sizeStr • $speedStr$etaStr")
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setProgress(100, progress, indeterminate)
      .setContentIntent(openIntent)
      .build()
  }

  fun notifyCompleted(downloadId: Long, title: String) {
    if (!canPostNotifications()) return
    val openIntent =
      PendingIntent.getActivity(
        context,
        downloadId.toInt() + 10000,
        Intent(context, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val notification =
      NotificationCompat.Builder(context, CHANNEL_EVENTS)
        .setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setContentTitle(context.getString(R.string.notif_download_complete))
        .setContentText(title)
        .setAutoCancel(true)
        .setContentIntent(openIntent)
        .build()
    manager.notify(downloadId.toInt() + 10000, notification)
  }

  fun notifyFailed(downloadId: Long, title: String, reason: String) {
    if (!canPostNotifications()) return
    val notification =
      NotificationCompat.Builder(context, CHANNEL_EVENTS)
        .setSmallIcon(android.R.drawable.stat_notify_error)
        .setContentTitle(context.getString(R.string.notif_download_failed))
        .setContentText("$title: $reason")
        .setAutoCancel(true)
        .build()
    manager.notify(downloadId.toInt() + 20000, notification)
  }

  private fun canPostNotifications(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    } else {
      true
    }
  }
}
