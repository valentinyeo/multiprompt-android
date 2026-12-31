package dev.multiprompt.companion.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SidebarGroupsPaletteTest {
    private val ran = mutableListOf<String>()
    private val actions = PaletteActions(
        newSession = {}, newWorkspace = {}, openSettings = {}, voiceSettings = {}, setTheme = {},
        selectBucket = {}, unreadOnly = false, toggleUnreadOnly = {}, refresh = {}, aiUsage = {},
        releaseNotes = {}, account = PaletteAccount(true, {}, {}), theme = AppTheme.DARK,
        toggleSidebarGroups = { ran += "groups" },
        switchToAll = { ran += "all" },
        switchToProactive = { ran += "proactive" },
    )

    private fun command(label: String, from: PaletteActions = actions) =
        globalPaletteCommands(from).single { it.label == label }

    @Test fun showSidebarGroupsMatchesItsAliasesAndTellsTheCurrentState() {
        val command = command("Show sidebar groups")
        assertEquals(PaletteCategory.SETTINGS, command.category)
        assertEquals("On", command.detail)
        assertEquals("Off", command("Show sidebar groups", actions.copy(showSidebarGroups = false)).detail)
        listOf("hide groups", "ungroup", "flat list", "grouping", "sidebar groups").forEach {
            assertNotNull(it, CommandPaletteRanking.score(command, it))
        }
        command.onRun()
        assertEquals(listOf("groups"), ran)
    }

    @Test fun switchToAllWorkspaceMatchesItsAliases() {
        val command = command("Switch to All workspace")
        assertEquals(PaletteCategory.WORKSPACES, command.category)
        listOf("all sessions", "all chats", "all workspace", "flat list").forEach {
            assertNotNull(it, CommandPaletteRanking.score(command, it))
        }
        command.onRun()
        assertEquals(listOf("all"), ran)
    }

    @Test fun switchToProactiveWorkspaceMatchesItsAliases() {
        val command = command("Switch to Proactive workspace")
        assertEquals(PaletteCategory.WORKSPACES, command.category)
        listOf("proactive", "proactive chats", "scheduled", "autopilot", "heartbeat").forEach {
            assertNotNull(it, CommandPaletteRanking.score(command, it))
        }
        command.onRun()
        assertEquals(listOf("proactive"), ran)
    }

    @Test fun smartSectionCommandsMatchTheirAliasesAndFollowOpenSettings() {
        val smart = PaletteSmartSections(SmartSectionsConfig(), toggleAll = { ran += "all smart" }, toggleSection = { ran += it.label })
        val from = actions.copy(smartSections = smart)
        val aliases = mapOf(
            "Smart sections in All" to listOf("auto sections", "split all sidebar"),
            "Smart section: Unread" to listOf("unread section"),
            "Smart section: Proactive" to listOf("proactive section"),
            "Smart section: Idle (24h+)" to listOf("idle section", "sleeping chats"),
        )
        val ids = globalPaletteCommands(from).map { it.id }
        aliases.forEach { (label, words) ->
            val command = command(label, from)
            assertEquals(PaletteCategory.SETTINGS, command.category)
            words.forEach { assertNotNull(it, CommandPaletteRanking.score(command, it)) }
            assertTrue(ids.indexOf(command.id) > ids.indexOf(PaletteIds.OPEN_SETTINGS))
            command.onRun()
        }
        assertEquals(listOf("all smart", "Unread", "Proactive", "Idle"), ran)
        aliases.keys.forEach { assertEquals(it, "Off", command(it, from).detail) }
        val config = SmartSectionsConfig(enabled = true, unread = true, proactive = false, idle = true)
        val some = from.copy(smartSections = PaletteSmartSections(config, toggleAll = {}, toggleSection = {}))
        assertEquals(listOf("On", "On", "Off", "On"), aliases.keys.map { command(it, some).detail })
    }
}
