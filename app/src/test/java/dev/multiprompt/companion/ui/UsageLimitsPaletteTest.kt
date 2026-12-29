package dev.multiprompt.companion.ui

import dev.multiprompt.companion.AppUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class UsageLimitsPaletteTest {
    @Test fun usageLimitsOpensFromThePaletteAndItsAliasesFindIt() {
        var opened = 0
        val actions = PaletteActions(
            newSession = {}, newWorkspace = {}, openSettings = {}, voiceSettings = {}, setTheme = {},
            selectBucket = {}, unreadOnly = false, toggleUnreadOnly = {}, refresh = {}, aiUsage = {},
            usageLimits = { opened++ },
            releaseNotes = {}, account = PaletteAccount(true, {}, {}), theme = AppTheme.DARK,
        )
        val command = globalPaletteCommands(actions).single { it.id == PaletteIds.USAGE_LIMITS }
        assertEquals("Usage limits", command.label)
        for (alias in listOf("quota", "subscription", "5-hour", "weekly", "rate limit")) {
            assertNotNull(alias, CommandPaletteRanking.score(command, alias))
        }
        command.onRun()
        assertEquals(1, opened)
    }

    @Test fun theEmptyStateNamesAnOldHubOnlyWhenNoHostAnswered() {
        val old = AppUiState(usageLimitsNotices = mapOf("a" to "Usage limits needs a newer contabo hub."))
        assertEquals("Usage limits needs a newer contabo hub.", usageLimitsStatus(old))
        assertEquals(USAGE_LIMITS_READING, usageLimitsStatus(old.copy(usageLimitsPendingHosts = setOf("b"))))
        assertEquals(USAGE_LIMITS_EMPTY, usageLimitsStatus(old.copy(usageLimitsByHost = mapOf("b" to emptyList()))))
        assertEquals(USAGE_LIMITS_EMPTY, usageLimitsStatus(AppUiState()))
    }
}
