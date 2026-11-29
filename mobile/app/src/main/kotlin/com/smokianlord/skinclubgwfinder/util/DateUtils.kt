package com.smokianlord.skinclubgwfinder.util

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoUnit
import java.util.Locale

object DateUtils {
    private val displayDateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

    private val shortTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)

    private val isoUtcFormatter: DateTimeFormatter = DateTimeFormatter.ISO_INSTANT

    private val dateParsers: List<DateTimeFormatter> = listOf(
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("MMM d, yyyy").toFormatter(Locale.US),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("MMM dd, yyyy").toFormatter(Locale.US),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("MMMM d, yyyy").toFormatter(Locale.US),
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.US),
        DateTimeFormatter.ofPattern("d.M.yyyy", Locale.US),
        DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.US),
        DateTimeFormatter.ofPattern("MM/dd/yyyy", Locale.US),
        DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.US)
    )

    private val dateTimeParsers: List<DateTimeFormatter> = listOf(
        DateTimeFormatter.ISO_OFFSET_DATE_TIME,
        DateTimeFormatter.ISO_ZONED_DATE_TIME,
        DateTimeFormatter.ISO_LOCAL_DATE_TIME,
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
    )

    fun nowUtcIso(): String = isoUtcFormatter.format(Instant.now())

    fun formatDisplayDateUpper(date: LocalDate): String =
        displayDateFormatter.format(date).uppercase(Locale.US)

    fun formatDisplayDate(date: LocalDate): String =
        displayDateFormatter.format(date)

    fun formatLastChecked(iso: String?): String {
        val instant = parseInstantUtc(iso) ?: return "never"
        val local = instant.atZone(ZoneId.systemDefault())
        return shortTimeFormatter.format(local)
    }

    fun parseInstantUtc(raw: String?): Instant? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        try {
            return Instant.parse(s)
        } catch (_: Exception) {
        }
        try {
            return OffsetDateTime.parse(s, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant()
        } catch (_: Exception) {
        }
        for (fmt in dateTimeParsers) {
            try {
                return LocalDateTime.parse(s, fmt).atZone(ZoneOffset.UTC).toInstant()
            } catch (_: Exception) {
            }
        }
        val ld = parseLocalDate(s)
        if (ld != null) {
            return ld.atStartOfDay(ZoneId.systemDefault()).toInstant()
        }
        return null
    }

    fun parseLocalDate(raw: String?): LocalDate? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty() || s == "-" || s.equals("Ended", ignoreCase = true)) return null
        try {
            return Instant.parse(s).atZone(ZoneId.systemDefault()).toLocalDate()
        } catch (_: Exception) {
        }
        try {
            return OffsetDateTime.parse(s, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                .atZoneSameInstant(ZoneId.systemDefault()).toLocalDate()
        } catch (_: Exception) {
        }
        for (fmt in dateParsers) {
            try {
                return LocalDate.parse(s, fmt)
            } catch (_: Exception) {
            }
        }
        for (fmt in dateTimeParsers) {
            try {
                return LocalDateTime.parse(s, fmt).toLocalDate()
            } catch (_: Exception) {
            }
        }
        return null
    }

    fun daysBetween(from: LocalDate, to: LocalDate): Long =
        ChronoUnit.DAYS.between(from, to)
}
