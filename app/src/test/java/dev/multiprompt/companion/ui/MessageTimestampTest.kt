package dev.multiprompt.companion.ui

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageTimestampTest {
    private val zone = ZoneId.of("Europe/London")
    private val now = ZonedDateTime.of(2026, 12, 15, 12, 0, 0, 0, zone)

    private fun at(text: String): Long = Instant.parse(text).toEpochMilli()

    @Test fun sameDayShowsTodayAndLocalTime() {
        assertEquals("Today, 09:30", MessageTimestamp.format(at("2026-12-15T09:30:00Z"), now))
        assertEquals("Today, 00:00", MessageTimestamp.format(at("2026-12-15T00:00:00Z"), now))
    }

    @Test fun previousDayShowsYesterdayAndLocalTime() {
        assertEquals("Yesterday, 23:45", MessageTimestamp.format(at("2026-12-14T23:45:00Z"), now))
        assertEquals("Yesterday, 08:15", MessageTimestamp.format(at("2026-12-14T08:15:00Z"), now))
    }

    @Test fun sameYearShowsMonthDayAndTime() {
        assertEquals("Dec 1, 09:30", MessageTimestamp.format(at("2026-12-01T09:30:00Z"), now))
        assertEquals("Jan 2, 14:05", MessageTimestamp.format(at("2026-01-02T14:05:00Z"), now))
    }

    @Test fun otherYearShowsFullDateAndTime() {
        assertEquals("Dec 14, 2025, 09:30", MessageTimestamp.format(at("2025-12-14T09:30:00Z"), now))
        assertEquals("Dec 16, 2024, 21:07", MessageTimestamp.format(at("2024-12-16T21:07:00Z"), now))
    }

    @Test fun missingOrNonPositiveTimestampHasNoLabel() {
        assertNull(MessageTimestamp.format(null, now))
        assertNull(MessageTimestamp.format(0L, now))
        assertNull(MessageTimestamp.format(-1000L, now))
    }

    @Test fun parsesIsoTimestampsAndRejectsBlankOrInvalid() {
        val expected = at("2026-12-15T09:30:00Z")
        assertEquals(expected, MessageTimestamp.parseEpochMs("2026-12-15T09:30:00Z"))
        assertEquals(expected, MessageTimestamp.parseEpochMs("  2026-12-15T09:30:00Z  "))
        assertNull(MessageTimestamp.parseEpochMs(null))
        assertNull(MessageTimestamp.parseEpochMs(""))
        assertNull(MessageTimestamp.parseEpochMs("   "))
        assertNull(MessageTimestamp.parseEpochMs("not a timestamp"))
        assertNull(MessageTimestamp.parseEpochMs("1970-01-01T00:00:00Z"))
        assertNull(MessageTimestamp.parseEpochMs("1969-12-31T23:59:59Z"))
    }

    @Test fun resolvePrefersMultibotMillisOverIsoTimestamp() {
        val multibot = 1_800_000_000_000L
        val iso = "2026-12-15T09:30:00Z"
        assertEquals(multibot, MessageTimestamp.resolveEpochMs(multibot, iso))
        assertEquals(multibot, MessageTimestamp.resolveEpochMs(multibot, null))
        assertEquals(at(iso), MessageTimestamp.resolveEpochMs(null, iso))
        assertEquals(at(iso), MessageTimestamp.resolveEpochMs(0L, iso))
        assertEquals(at(iso), MessageTimestamp.resolveEpochMs(-5L, iso))
        assertNull(MessageTimestamp.resolveEpochMs(null, null))
        assertNull(MessageTimestamp.resolveEpochMs(0L, ""))
    }
}
