package com.smokianlord.skinclubgwfinder.data

import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * The last 2000 log lines. Writing only adds a line: a Deep Search writes thousands of them, so the
 * Logs tab picks the lines up while it is open (as on the desktop), not after every line.
 */
object ActivityLog {
    private val lock = Any()
    private val lines = ArrayDeque<String>(2048)
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    private var version = 0L

    fun write(category: String, message: String?) {
        val clean = (message ?: "")
            .replace('\r', ' ')
            .replace('\n', ' ')
            .let { if (it.length > 500) it.substring(0, 500) else it }
        val entry = "${timeFormatter.format(LocalTime.now())}  [$category]  $clean"
        synchronized(lock) {
            lines.addLast(entry)
            while (lines.size > 2000) lines.removeFirst()
            version++
        }
    }

    fun clear() {
        synchronized(lock) {
            lines.clear()
            version++
        }
    }

    fun snapshot(): String = synchronized(lock) { lines.joinToString("\n") }

    /** The version and the lines, or null when nothing was written since version [seen]. */
    fun linesSince(seen: Long): Pair<Long, List<String>>? =
        synchronized(lock) { if (seen == version) null else version to lines.toList() }
}
