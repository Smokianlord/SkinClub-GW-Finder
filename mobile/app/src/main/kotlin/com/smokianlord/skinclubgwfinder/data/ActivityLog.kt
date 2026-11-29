package com.smokianlord.skinclubgwfinder.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalTime
import java.time.format.DateTimeFormatter

object ActivityLog {
    private val lock = Any()
    private val lines = ArrayDeque<String>(2048)
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    private val _textFlow = MutableStateFlow("")
    val textFlow: StateFlow<String> = _textFlow.asStateFlow()

    fun write(category: String, message: String?) {
        val clean = (message ?: "")
            .replace('\r', ' ')
            .replace('\n', ' ')
            .let { if (it.length > 500) it.substring(0, 500) else it }
        val entry = "${timeFormatter.format(LocalTime.now())}  [$category]  $clean"
        val snapshot = synchronized(lock) {
            lines.addLast(entry)
            while (lines.size > 2000) {
                lines.removeFirst()
            }
            if (lines.isEmpty()) "" else lines.joinToString("\n") + "\n"
        }
        _textFlow.value = snapshot
    }

    fun clear() {
        synchronized(lock) {
            lines.clear()
        }
        _textFlow.value = ""
    }

    fun snapshot(): String = _textFlow.value
}
