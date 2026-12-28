package dev.multiprompt.companion.terminal

import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MultibotQueuedPrompt
import dev.multiprompt.companion.reader.ReaderState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SessionCliResumeTest {
    private val nativeId = "6a127764-6968-4554-a487-4f3ddafe62bf"
    private val chat = TmuxSession("host", "chat", 1, 0, 1, multibotSessionId = "chat", multibotAgent = "codex")

    @Test fun eachAgentRunsItsOwnCommandThenLeavesALoginShell() {
        val commands = mapOf(
            "claude" to "claude --resume",
            "codex" to "codex resume",
            "antigravity" to "agy --conversation",
        )
        commands.forEach { (agent, cli) ->
            val resume = SessionCliResume.of(agent, nativeId)!!
            assertEquals(cli.split(" ") + nativeId, resume.argv())
            assertEquals(
                "export PATH=\"\$HOME/.local/bin:\$HOME/.npm-global/bin:\$PATH\"; cd -- '/srv/it'\\''s; rm -rf ~' 2>/dev/null; " +
                    "$cli $nativeId; exec \"\${SHELL:-/bin/sh}\" -l",
                buildRemoteCliResumeCommand(resume, "/srv/it's; rm -rf ~"),
            )
        }
    }

    @Test fun anUnusableFolderSkipsTheCd() {
        val resume = SessionCliResume.of("claude", nativeId)!!
        for (cwd in listOf(null, "", "   ", "/srv\nwhoami", "/srv\u0000")) {
            assertEquals(
                "export PATH=\"\$HOME/.local/bin:\$HOME/.npm-global/bin:\$PATH\"; claude --resume $nativeId; exec \"\${SHELL:-/bin/sh}\" -l",
                buildRemoteCliResumeCommand(resume, cwd),
            )
        }
    }

    @Test fun unsafeIdsAreRefused() {
        val bad = listOf(
            null, "", " ", "; rm -rf /", "../foo", "id\nwhoami", "id\u0007", "\$(id)", "a b", "é",
            "--dangerously-skip-permissions", "a".repeat(129),
        )
        bad.forEach { assertNull("$it", SessionCliResume.of("claude", it)) }
        assertNotNull(SessionCliResume.of("claude", "a".repeat(128)))
        assertNotNull(SessionCliResume.of("claude", "ses_1-A"))
    }

    @Test fun agentsWithoutAResumeAreRefused() {
        listOf("shell", "pi", "cursor", "", "Claude", "mystery").forEach {
            assertNull(it, SessionCliResume.of(it, nativeId))
        }
    }

    @Test fun theChatIdIsNeverUsedInPlaceOfTheNativeId() {
        assertNull(SessionCliResume.forSession(chat))
        val known = chat.copy(multibotNativeSessionId = nativeId)
        assertEquals(listOf("codex", "resume", nativeId), SessionCliResume.forSession(known)!!.argv())
        assertNull(SessionCliResume.forSession(known.copy(multibotSessionId = "")))
    }

    @Test fun quotingKeepsAPathOneShellWord() {
        assertEquals("'/srv/my app'", posixShellQuote("/srv/my app"))
        assertEquals("'it'\\''s'", posixShellQuote("it's"))
        assertEquals("'\$(id)`id`'", posixShellQuote("\$(id)`id`"))
        listOf("", "a\u0000b", "a\nb", "a\rb", "a\u001Bb").forEach { assertNull(posixShellQuote(it)) }
    }

    @Test fun aBusyChatHasToWait() {
        assertEquals("Wait for the active turn to finish before opening this session in the CLI.", CLI_BUSY_NOTICE)
        assertNull(cliBusyNotice(chat, null))
        assertNull(cliBusyNotice(chat, ReaderState()))
        assertEquals(CLI_BUSY_NOTICE, cliBusyNotice(chat.copy(multibotWorking = true), null))
        assertEquals(CLI_BUSY_NOTICE, cliBusyNotice(chat.copy(multibotWaitingForPermission = true), null))
        val busyReaders = listOf(
            ReaderState(working = true),
            ReaderState(sending = true),
            ReaderState(queued = listOf(MultibotQueuedPrompt("q1", "Next"))),
        )
        busyReaders.forEach { assertEquals(CLI_BUSY_NOTICE, cliBusyNotice(chat, it)) }
    }

    @Test fun theResumeCommandHasNoLineBreaks() {
        val resume = SessionCliResume.of("claude", nativeId)!!
        assertFalse(buildRemoteCliResumeCommand(resume, "/srv").any { it == '\n' || it == '\r' })
    }
}
