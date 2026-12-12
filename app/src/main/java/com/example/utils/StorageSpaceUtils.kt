package com.example.utils

import android.content.Context
import android.os.StatFs
import java.io.File

object StorageSpaceUtils {
  private const val SAFETY_BUFFER_BYTES = 20L * 1024L * 1024L // 20 MB

  fun getAvailableBytes(context: Context, directory: File? = null): Long {
    return try {
      val target = directory ?: context.getExternalFilesDir(null) ?: context.filesDir
      if (!target.exists()) target.mkdirs()
      val stat = StatFs(target.absolutePath)
      if (stat.totalBytes <= 0L) Long.MAX_VALUE else stat.availableBytes
    } catch (e: Exception) {
      AppLogger.w("StorageSpace", "StatFs lookup failed: ${e.message}")
      Long.MAX_VALUE
    }
  }

  fun hasEnoughSpace(context: Context, expectedBytes: Long, directory: File? = null): Boolean {
    val available = getAvailableBytes(context, directory)
    if (expectedBytes <= 0L) {
      return available > SAFETY_BUFFER_BYTES
    }
    return available >= expectedBytes + SAFETY_BUFFER_BYTES
  }
}
