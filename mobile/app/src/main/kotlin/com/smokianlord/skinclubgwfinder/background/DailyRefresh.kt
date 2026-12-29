package com.smokianlord.skinclubgwfinder.background

import com.smokianlord.skinclubgwfinder.util.DateUtils
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime

/** The phone's one automatic Refresh a day, at the time set in Settings (6 AM), in the phone's own time zone. */
object DailyRefresh {
    const val DEFAULT = "06:00"
    private val clock = Regex("""(\d{1,2})(?:[:.](\d{2}))?""")

    /** "06:00", "6:00", "6.30" or "6"; null for anything else. */
    fun parse(text: String): LocalTime? {
        val m = clock.matchEntire(text.trim()) ?: return null
        val hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].ifEmpty { "0" }.toInt()
        return if (hour > 23 || minute > 59) null else LocalTime.of(hour, minute)
    }

    fun next(at: String, now: ZonedDateTime): ZonedDateTime {
        val today = now.toLocalDate().atTime(time(at)).atZone(now.zone)
        return if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(time(at)).atZone(now.zone)
    }

    /** True from that time on until the list was refreshed, by any refresh or Deep Search. */
    fun due(lastScanIso: String?, at: String, now: ZonedDateTime): Boolean {
        val last = DateUtils.parseInstantUtc(lastScanIso) ?: return true
        val today = now.toLocalDate().atTime(time(at)).atZone(now.zone)
        val latest = if (today.isAfter(now)) now.toLocalDate().minusDays(1).atTime(time(at)).atZone(now.zone) else today
        // A time in the future means the phone's clock was changed.
        return last.isBefore(latest.toInstant()) || Duration.between(now.toInstant(), last) > Duration.ofMinutes(10)
    }

    private fun time(at: String) = parse(at) ?: LocalTime.of(6, 0)
}
