package dev.multiprompt.companion.ui

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionActivityLabelTest {
    @Test fun shortTimesAndYesterdayFollowLocalDay() {
        val now = Instant.parse("2026-10-26T14:00:00Z").epochSecond
        val zone = ZoneId.of("UTC")
        assertEquals("Now", sessionActivityLabel(now + 10, now, zone))
        assertEquals("38m", sessionActivityLabel(now - 38 * 60, now, zone))
        assertEquals("2h", sessionActivityLabel(now - 2 * 3600, now, zone))
        assertEquals("Yesterday", sessionActivityLabel(now - 24 * 3600, now, zone))
        assertEquals("2d", sessionActivityLabel(now - 48 * 3600, now, zone))
        assertEquals("Yesterday", sessionActivityLabel(now - 2 * 3600, now, ZoneId.of("Australia/Sydney")))
    }

    @Test fun missingOrPre2000TimestampsShowNoAge() {
        val now = Instant.parse("2026-12-01T12:00:00Z").epochSecond
        val zone = ZoneId.of("UTC")
        assertEquals("", sessionActivityLabel(0L, now, zone))
        assertEquals("", sessionActivityLabel(-1L, now, zone))
        assertEquals("", sessionActivityLabel(-86_400L * 365, now, zone))
        assertEquals("", sessionActivityLabel(946_684_799L, now, zone))
        assertEquals("", sessionActivityLabel(20L, now, zone))
    }

    @Test fun firstValidTimestampStillFormats() {
        val now = Instant.parse("2026-12-01T12:00:00Z").epochSecond
        val zone = ZoneId.of("UTC")
        assertEquals("9831d", sessionActivityLabel(946_684_800L, now, zone))
        assertEquals("4m", sessionActivityLabel(now - 4 * 60, now, zone))
        assertEquals("Now", sessionActivityLabel(now, now, zone))
        assertEquals("Yesterday", sessionActivityLabel(now - 86_400, now, zone))
    }

    @Test fun onlyReadRowsThatNeedNothingRecede() {
        for (working in listOf(false, true)) {
            assertTrue(shouldRecedeSessionRow(false, false, working, false))
            assertFalse(shouldRecedeSessionRow(true, false, working, false))
            assertFalse(shouldRecedeSessionRow(false, true, working, false))
            assertFalse(shouldRecedeSessionRow(false, false, working, true))
        }
    }
}
