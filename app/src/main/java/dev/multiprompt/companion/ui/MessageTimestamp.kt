package dev.multiprompt.companion.ui

import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object MessageTimestamp {
    private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val SAME_YEAR_FORMAT = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH)
    private val OTHER_YEAR_FORMAT = DateTimeFormatter.ofPattern("MMM d, yyyy, HH:mm", Locale.ENGLISH)

    fun format(timestampMs: Long?, now: ZonedDateTime = ZonedDateTime.now()): String? {
        if (timestampMs == null || timestampMs <= 0L) return null
        val at = Instant.ofEpochMilli(timestampMs).atZone(now.zone)
        val date = at.toLocalDate()
        val today = now.toLocalDate()
        return when {
            date == today -> "Today, " + at.format(TIME_FORMAT)
            date == today.minusDays(1) -> "Yesterday, " + at.format(TIME_FORMAT)
            at.year == now.year -> at.format(SAME_YEAR_FORMAT)
            else -> at.format(OTHER_YEAR_FORMAT)
        }
    }

    fun parseEpochMs(isoTimestamp: String?): Long? {
        if (isoTimestamp.isNullOrBlank()) return null
        return runCatching { Instant.parse(isoTimestamp.trim()).toEpochMilli() }.getOrNull()?.takeIf { it > 0L }
    }

    fun resolveEpochMs(multibotTimestampMs: Long?, isoTimestamp: String?): Long? =
        multibotTimestampMs?.takeIf { it > 0L } ?: parseEpochMs(isoTimestamp)
}
