package dev.multiprompt.companion.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundUpdateCheckTest {
    private val now = 20_000_000_000L
    private val cooldown = 5 * 60 * 1000L

    private val release = UpdateRelease(
        versionCode = 1_002L,
        versionName = "0.1.2",
        apkUrl = "https://example.test/app.apk",
        sha256 = "a".repeat(64),
        sizeBytes = 1024L,
        notes = "",
    )

    @Test fun cooldownIsFiveMinutes() {
        assertEquals(cooldown, ForegroundUpdateCheck.COOLDOWN_MS)
    }

    @Test fun firstResumeChecks() {
        assertTrue(ForegroundUpdateCheck.shouldCheck(0L, now))
    }

    @Test fun immediateRepeatWithinCooldownSkips() {
        assertFalse(ForegroundUpdateCheck.shouldCheck(now, now))
        assertFalse(ForegroundUpdateCheck.shouldCheck(now - 1L, now))
        assertFalse(ForegroundUpdateCheck.shouldCheck(now - cooldown + 1L, now))
    }

    @Test fun resumeAfterCooldownChecksAgain() {
        assertTrue(ForegroundUpdateCheck.shouldCheck(now - cooldown, now))
        assertTrue(ForegroundUpdateCheck.shouldCheck(now - cooldown - 1L, now))
        assertTrue(ForegroundUpdateCheck.shouldCheck(now - 3_600_000L, now))
    }

    @Test fun clockMovedBackwardsChecks() {
        assertTrue(ForegroundUpdateCheck.shouldCheck(now + 1L, now))
    }

    @Test fun busyOrDebugSkipsEvenWithoutAStamp() {
        assertFalse(ForegroundUpdateCheck.shouldCheck(0L, now, busy = true))
        assertFalse(ForegroundUpdateCheck.shouldCheck(0L, now, debugBuild = true))
    }

    @Test fun runningStatesCountAsBusy() {
        assertTrue(ForegroundUpdateCheck.isBusy(UpdateState.Checking))
        assertTrue(ForegroundUpdateCheck.isBusy(UpdateState.Downloading(release, 0.5f)))
        assertTrue(ForegroundUpdateCheck.isBusy(UpdateState.Installing(release)))
        assertTrue(ForegroundUpdateCheck.isBusy(UpdateState.PermissionRequired(release)))
        assertFalse(ForegroundUpdateCheck.isBusy(UpdateState.Idle))
        assertFalse(ForegroundUpdateCheck.isBusy(UpdateState.Available(release)))
        assertFalse(ForegroundUpdateCheck.isBusy(UpdateState.Current("0.1.1")))
        assertFalse(ForegroundUpdateCheck.isBusy(UpdateState.Failed("offline")))
    }
}
