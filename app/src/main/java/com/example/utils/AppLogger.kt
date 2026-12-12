package com.example.utils

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LogEntry(
  val timestampMs: Long,
  val level: String,
  val tag: String,
  val message: String,
) {
  fun formattedTime(): String {
    val sdf = SimpleDateFormat("HH:mm:ss", Locale.US)
    return sdf.format(Date(timestampMs))
  }
}

object AppLogger {
  private const val MAX_LOGS = 200
  private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
  val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

  fun d(tag: String, message: String) {
    Log.d("SV_$tag", message)
    append("D", tag, message)
  }

  fun w(tag: String, message: String) {
    Log.w("SV_$tag", message)
    append("W", tag, message)
  }

  fun e(tag: String, message: String, throwable: Throwable? = null) {
    Log.e("SV_$tag", message, throwable)
    val detail = if (throwable != null) "$message: ${throwable.message}" else message
    append("E", tag, detail)
  }

  fun clear() {
    _logs.value = emptyList()
  }

  private fun append(level: String, tag: String, message: String) {
    _logs.update { current ->
      val next = current + LogEntry(System.currentTimeMillis(), level, tag, message)
      if (next.size > MAX_LOGS) next.takeLast(MAX_LOGS) else next
    }
  }
}
