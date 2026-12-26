package dev.multiprompt.companion.ui

import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenInCliPaletteTest {
    private var opened = 0
    private val actions = PaletteActions(
        newSession = {}, newWorkspace = {}, openSettings = {}, voiceSettings = {}, setTheme = {},
        selectBucket = {}, unreadOnly = false, toggleUnreadOnly = {}, refresh = {}, aiUsage = {},
        releaseNotes = {}, account = PaletteAccount(true, {}, {}), theme = AppTheme.DARK,
    )
    private val chat = TmuxSession(
        "host", "chat", 1, 0, 1,
        multibotSessionId = "chat", multibotAgent = "claude", multibotNativeSessionId = "native-1",
    )

    private fun command(session: TmuxSession) =
        chatPaletteCommands(session, actions, PaletteChatActions(openInCli = { opened++ }))
            .singleOrNull { it.label == "Terminal: Open session in CLI" }

    @Test fun onlyAChatWithACliIsOffered() {
        listOf("claude", "codex", "antigravity").forEach { assertNotNull(it, command(chat.copy(multibotAgent = it))) }
        listOf("shell", "pi", "cursor").forEach { assertNull(it, command(chat.copy(multibotAgent = it))) }
        assertNull(command(chat.copy(multibotNativeSessionId = null)))
        assertNull(command(chat.copy(multibotNativeSessionId = "--flag")))
        assertNull(command(TmuxSession("host", "tmux", 1, 0, 1)))
    }

    @Test fun aWorkingChatStillListsARunnableCommand() {
        val command = command(chat.copy(multibotWorking = true))!!
        assertTrue(command.enabled)
        command.onRun()
        assertEquals(1, opened)
    }

    @Test fun desktopAliasesFindIt() {
        val command = command(chat)!!
        assertEquals(listOf("open in cli", "cli", "resume cli", "tui", "attach cli"), command.keywords)
        command.keywords.forEach { assertNotNull(it, CommandPaletteRanking.score(command, it)) }
    }
}
