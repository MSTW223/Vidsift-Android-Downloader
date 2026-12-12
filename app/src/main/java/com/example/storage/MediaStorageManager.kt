package com.example.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.example.data.FileSortField
import com.example.data.LocalMediaFile
import com.example.data.MediaType
import com.example.utils.AppLogger
import com.example.utils.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class MediaStorageManager(private val context: Context) {

  fun getStagingDirectory(): File {
    val base = context.getExternalFilesDir("downloads") ?: File(context.filesDir, "downloads")
    if (!base.exists()) base.mkdirs()
    return base
  }

  fun getCompletedFallbackDirectory(): File {
    val base = context.getExternalFilesDir("completed") ?: File(context.filesDir, "completed")
    if (!base.exists()) base.mkdirs()
    return base
  }

  fun allocateTempFile(downloadId: Long, fileName: String): File {
    val safeName = FormatUtils.sanitizeFileName(fileName, "mp4")
    return File(getStagingDirectory(), "${downloadId}_$safeName.part")
  }

  suspend fun commitCompletedFile(
    tempFile: File,
    desiredFileName: String,
    mimeType: String,
    mediaType: MediaType,
    safFolderUri: String?,
  ): Result<Uri> = withContext(Dispatchers.IO) {
    runCatching {
      if (!tempFile.exists() || tempFile.length() == 0L) {
        throw IllegalStateException("Downloaded temporary file is missing or empty")
      }

      val cleanName = FormatUtils.sanitizeFileName(desiredFileName, FormatUtils.guessExtensionFromMime(mimeType) ?: "mp4")

      // 1. If user chose a custom SAF folder via ACTION_OPEN_DOCUMENT_TREE, write directly there first.
      if (!safFolderUri.isNullOrBlank()) {
        val treeUri = Uri.parse(safFolderUri)
        val folder = DocumentFile.fromTreeUri(context, treeUri)
        if (folder != null && folder.canWrite()) {
          val uniqueName = ensureUniqueDocumentName(folder, cleanName)
          val docFile = folder.createFile(mimeType, uniqueName)
          if (docFile != null) {
            context.contentResolver.openOutputStream(docFile.uri)?.use { out ->
              FileInputStream(tempFile).use { input ->
                input.copyTo(out, bufferSize = 64 * 1024)
              }
            } ?: throw IllegalStateException("Unable to open SAF output stream")
            tempFile.delete()
            AppLogger.d("Storage", "Saved to SAF folder: ${docFile.uri}")
            return@runCatching docFile.uri
          }
        } else {
          AppLogger.w("Storage", "SAF folder not writable, falling back to MediaStore")
        }
      }

      // 2. MediaStore on Android 10+ (API 29+)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val collection =
          when (mediaType) {
            MediaType.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            MediaType.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
          }
        val relativePath =
          when (mediaType) {
            MediaType.VIDEO -> "${Environment.DIRECTORY_MOVIES}/StreamVault"
            MediaType.AUDIO -> "${Environment.DIRECTORY_MUSIC}/StreamVault"
          }
        val fileSize = tempFile.length()
        val values =
          ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.SIZE, fileSize)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
          }
        val resolver = context.contentResolver
        val itemUri = resolver.insert(collection, values)
        if (itemUri != null) {
          try {
            resolver.openOutputStream(itemUri)?.use { out ->
              FileInputStream(tempFile).use { input ->
                input.copyTo(out, bufferSize = 64 * 1024)
              }
            } ?: throw IllegalStateException("Failed to open MediaStore OutputStream")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            values.put(MediaStore.MediaColumns.SIZE, fileSize)
            resolver.update(itemUri, values, null, null)
            tempFile.delete()
            AppLogger.d("Storage", "Saved to MediaStore: $itemUri")
            return@runCatching itemUri
          } catch (e: Exception) {
            resolver.delete(itemUri, null, null)
            throw e
          }
        }
      }

      // 3. Fallback to app-specific external media folder + FileProvider (works on API 26-36 even in Robolectric)
      val destDir = getCompletedFallbackDirectory()
      var targetFile = File(destDir, cleanName)
      var index = 1
      val base = cleanName.substringBeforeLast('.')
      val ext = cleanName.substringAfterLast('.', "mp4")
      while (targetFile.exists()) {
        targetFile = File(destDir, "${base}_$index.$ext")
        index++
      }
      FileInputStream(tempFile).use { input ->
        FileOutputStream(targetFile).use { out ->
          input.copyTo(out, bufferSize = 64 * 1024)
        }
      }
      tempFile.delete()
      MediaScannerConnection.scanFile(context, arrayOf(targetFile.absolutePath), arrayOf(mimeType), null)
      val uri =
        runCatching {
          FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetFile)
        }.getOrElse { Uri.fromFile(targetFile) }
      AppLogger.d("Storage", "Saved to app media directory: ${targetFile.absolutePath}")
      uri
    }
  }

  private fun ensureUniqueDocumentName(folder: DocumentFile, name: String): String {
    if (folder.findFile(name) == null) return name
    val base = name.substringBeforeLast('.')
    val ext = name.substringAfterLast('.', "")
    var counter = 1
    while (true) {
      val candidate = if (ext.isNotEmpty()) "${base}_$counter.$ext" else "${base}_$counter"
      if (folder.findFile(candidate) == null) return candidate
      counter++
    }
  }

  suspend fun listMediaFiles(
    safFolderUri: String?,
    sortField: FileSortField,
    ascending: Boolean,
  ): List<LocalMediaFile> = withContext(Dispatchers.IO) {
    val results = mutableListOf<LocalMediaFile>()
    val seenKeys = mutableSetOf<String>()

    // 1. Scan SAF folder if selected
    if (!safFolderUri.isNullOrBlank()) {
      runCatching {
        val folder = DocumentFile.fromTreeUri(context, Uri.parse(safFolderUri))
        folder?.listFiles()?.forEach { doc ->
          if (doc.isFile) {
            val name = doc.name ?: return@forEach
            val mime = doc.type ?: FormatUtils.guessMimeFromExtension(name)
            val isVideo = FormatUtils.isVideoFile(mime, name)
            val isAudio = FormatUtils.isAudioFile(mime, name)
            if (isVideo || isAudio) {
              val size = doc.length()
              val key = "$name|$size"
              if (seenKeys.add(key)) {
                results.add(
                  LocalMediaFile(
                    id = doc.uri.toString(),
                    name = name,
                    uriString = doc.uri.toString(),
                    sizeBytes = size,
                    dateModifiedMs = doc.lastModified(),
                    mimeType = mime,
                    isVideo = isVideo,
                    isAudio = isAudio,
                    durationMs = probeDuration(doc.uri),
                  )
                )
              }
            }
          }
        }
      }
    }

    // 2. Scan MediaStore StreamVault items (API 29+)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      queryMediaStore(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), true, results, seenKeys)
      queryMediaStore(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), false, results, seenKeys)
    }

    // 3. Scan local completed fallback folder
    getCompletedFallbackDirectory().listFiles()?.forEach { file ->
      if (file.isFile) {
        val mime = FormatUtils.guessMimeFromExtension(file.name)
        val isVideo = FormatUtils.isVideoFile(mime, file.name)
        val isAudio = FormatUtils.isAudioFile(mime, file.name)
        if (isVideo || isAudio) {
          val key = "${file.name}|${file.length()}"
          if (seenKeys.add(key)) {
            val uri =
              runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
              }.getOrElse { Uri.fromFile(file) }
            results.add(
              LocalMediaFile(
                id = file.absolutePath,
                name = file.name,
                uriString = uri.toString(),
                filePath = file.absolutePath,
                sizeBytes = file.length(),
                dateModifiedMs = file.lastModified(),
                mimeType = mime,
                isVideo = isVideo,
                isAudio = isAudio,
                durationMs = probeDuration(Uri.fromFile(file)),
              )
            )
          }
        }
      }
    }

    val sorted =
      when (sortField) {
        FileSortField.DATE -> results.sortedBy { it.dateModifiedMs }
        FileSortField.SIZE -> results.sortedBy { it.sizeBytes }
        FileSortField.NAME -> results.sortedBy { it.name.lowercase() }
      }
    if (ascending) sorted else sorted.reversed()
  }

  private fun queryMediaStore(
    collection: Uri,
    isVideoCollection: Boolean,
    out: MutableList<LocalMediaFile>,
    seenKeys: MutableSet<String>,
  ) {
    runCatching {
      val projection =
        arrayOf(
          MediaStore.MediaColumns._ID,
          MediaStore.MediaColumns.DISPLAY_NAME,
          MediaStore.MediaColumns.SIZE,
          MediaStore.MediaColumns.DATE_MODIFIED,
          MediaStore.MediaColumns.MIME_TYPE,
          MediaStore.MediaColumns.DURATION,
          MediaStore.MediaColumns.RELATIVE_PATH,
        )
      val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
      val selectionArgs = arrayOf("%StreamVault%")
      context.contentResolver.query(collection, projection, selection, selectionArgs, null)?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
        val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
        val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
        val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
        val durCol = cursor.getColumnIndex(MediaStore.MediaColumns.DURATION)
        while (cursor.moveToNext()) {
          val id = cursor.getLong(idCol)
          val name = cursor.getString(nameCol) ?: continue
          val size = cursor.getLong(sizeCol)
          val dateMs = cursor.getLong(dateCol) * 1000L
          val mime = cursor.getString(mimeCol) ?: FormatUtils.guessMimeFromExtension(name)
          val isVideo = FormatUtils.isVideoFile(mime, name)
          val isAudio = FormatUtils.isAudioFile(mime, name)
          if (isVideoCollection && !isVideo) continue
          if (!isVideoCollection && !isAudio) continue
          val duration = if (durCol >= 0) cursor.getLong(durCol) else 0L
          val uri = ContentUris.withAppendedId(collection, id)
          val key = "$name|$size"
          if (seenKeys.add(key)) {
            out.add(
              LocalMediaFile(
                id = uri.toString(),
                name = name,
                uriString = uri.toString(),
                sizeBytes = size,
                dateModifiedMs = dateMs,
                mimeType = mime,
                isVideo = isVideoCollection,
                isAudio = !isVideoCollection,
                durationMs = duration,
              )
            )
          }
        }
      }
    }
  }

  private fun probeDuration(uri: Uri): Long {
    return runCatching {
      val retriever = MediaMetadataRetriever()
      retriever.setDataSource(context, uri)
      val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
      retriever.release()
      dur
    }.getOrDefault(0L)
  }

  suspend fun deleteMediaFile(file: LocalMediaFile): Boolean = withContext(Dispatchers.IO) {
    if (!file.filePath.isNullOrBlank()) {
      return@withContext File(file.filePath).delete()
    }
    val uri = Uri.parse(file.uriString)
    if (android.provider.DocumentsContract.isDocumentUri(context, uri)) {
      val deletedDoc =
        runCatching { DocumentFile.fromSingleUri(context, uri)?.delete() == true }.getOrDefault(false)
      if (deletedDoc) return@withContext true
    }
    val directDeleted =
      runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
    if (directDeleted) return@withContext true
    runCatching {
      val id = ContentUris.parseId(uri)
      val baseUri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          if (file.isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
          else MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
          if (file.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
          else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
      context.contentResolver.delete(baseUri, "${MediaStore.MediaColumns._ID} = ?", arrayOf(id.toString())) > 0
    }.getOrDefault(false)
  }

  fun createOpenExternalIntent(uriString: String, mimeType: String): Intent {
    val uri = Uri.parse(uriString)
    return Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(uri, mimeType)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }

  fun createShareIntent(uriString: String, mimeType: String, title: String): Intent {
    val uri = Uri.parse(uriString)
    val shareIntent =
      Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    return Intent.createChooser(shareIntent, title).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }
}
