package com.aura.assistant.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AuraLog {
    private val formatter = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val lines = ArrayDeque<String>()
    private const val MAX_LINES = 250

    private val _logText = MutableStateFlow("جاهز.")
    val logText: StateFlow<String> = _logText

    private val _liveTranscript = MutableStateFlow("")
    val liveTranscript: StateFlow<String> = _liveTranscript

    private val _status = MutableStateFlow("متوقف")
    val status: StateFlow<String> = _status

    private val _location = MutableStateFlow("غير معروف")
    val location: StateFlow<String> = _location

    private val _activeProvider = MutableStateFlow("Autonomous Local Brain · v6.8")
    val activeProvider: StateFlow<String> = _activeProvider

    @Synchronized
    fun add(msg: String) {
        val stamp = formatter.format(Date())
        lines.addLast("[$stamp] $msg")
        while (lines.size > MAX_LINES) lines.removeFirst()
        _logText.value = lines.joinToString("\n")
    }

    @Synchronized
    fun getAllText(extraHeader: String = ""): String {
        val body = if (lines.isEmpty()) _logText.value else lines.joinToString("\n")
        return buildString {
            appendLine("=== Aura v6.8.0 Diagnostic Log ===")
            if (extraHeader.isNotBlank()) appendLine(extraHeader)
            appendLine("Status: ${_status.value}")
            appendLine("Provider: ${_activeProvider.value}")
            appendLine("Location: ${_location.value}")
            appendLine("--- Log Entries ---")
            append(body)
        }
    }

    fun setLiveTranscript(text: String) { _liveTranscript.value = text }
    fun setStatus(s: String) { _status.value = s }
    fun setLocation(loc: String) { _location.value = loc }
    fun setActiveProvider(p: String) { _activeProvider.value = p }

    @Synchronized
    fun clear() {
        lines.clear()
        _logText.value = ""
    }
}
