package dev.multiprompt.companion.ui

import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ForkChatPaletteTest {
    private var forks = 0
    private val actions = PaletteActions(
        newSession = {}, newWorkspace = {}, openSettings = {}, voiceSettings = {}, setTheme = {},
        selectBucket = {}, unreadOnly = false, toggleUnreadOnly = {}, refresh = {}, aiUsage = {},
        releaseNotes = {}, account = PaletteAccount(true, {}, {}), theme = AppTheme.DARK,
    )
    private val chat = TmuxSession("host", "chat", 1, 0, 1, multibotSessionId = "chat", multibotAgent = "claude")

    private fun command(session: TmuxSession) =
        chatPaletteCommands(session, actions, PaletteChatActions(fork = { forks++ })).singleOrNull { it.id == "fork-chat" }

    @Test fun onlyMultibotAgentChatsOfferFork() {
        listOf("claude", "codex", "antigravity", "pi", "cursor").forEach { assertNotNull(it, command(chat.copy(multibotAgent = it))) }
        assertNull(command(chat.copy(multibotAgent = "shell")))
        assertNull(command(TmuxSession("host", "tmux", 1, 0, 1)))
    }

    @Test fun runningItForksAndTheAliasesFindIt() {
        val command = command(chat)!!
        assertEquals("Fork chat", command.label)
        command.keywords.forEach { assertNotNull(it, CommandPaletteRanking.score(command, it)) }
        command.onRun()
        assertEquals(1, forks)
    }
}
