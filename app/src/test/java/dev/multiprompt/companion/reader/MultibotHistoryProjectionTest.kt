package dev.multiprompt.companion.reader

import android.app.Application
import dev.multiprompt.companion.data.HostStore
import dev.multiprompt.companion.data.SessionCacheCodec
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.security.SecretStorage
import dev.multiprompt.companion.ssh.SshRepository
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MultibotHistoryProjectionTest {
    @Test fun sameIdPatchesInPlaceAndOlderPagesPrepend() {
        val initial = MultibotProtocol.Event.History("s", listOf(MultibotMessage("a", "user", "Question"), MultibotMessage("b", "assistant", "Par")), 100, 200, true, probeSha256 = "probe")
        var history = ChatHistory().applyMultibot("host", initial)
        history = history.appendMultibot(MultibotProtocol.Event.HistoryAppend("s", listOf(MultibotMessage("b", "assistant", "Partial answer"), MultibotMessage("c", "user", "Next")), 300, true, probeSha256 = "new"))
        assertEquals(listOf("Question", "Partial answer", "Next"), history.projectMessages().map { it.text })
        assertEquals(100L, history.start)
        assertEquals(300L, history.offset)
        assertTrue(history.more)
        assertEquals("new", history.probe)
        val older = MultibotProtocol.Event.History("s", listOf(MultibotMessage("old", "assistant", "Older"), MultibotMessage("a", "user", "Question")), 0, 100, false, probeSha256 = "new")
        history = history.applyMultibot("host", older, older = true)
        assertEquals(listOf("Older", "Question", "Partial answer", "Next"), history.messages.map { it.text })
        assertFalse(history.more)
        assertEquals(0L, history.start)
        assertEquals(300L, history.offset)
        assertEquals(4, history.messages.map { it.key }.toSet().size)
    }

    @Test fun nonTextTurnsAreReadableAndKeepMetadata() {
        val blocks = listOf(
            MultibotMessageBlock.ToolUse("call", "Read", "Read file", "detail", "completed", null, "output"),
            MultibotMessageBlock.Image(null, "/remote/file.png", "photo"),
            MultibotMessageBlock.QuestionPrompt("q", "claude", listOf(MultibotPromptQuestion("Which file?", "", false, emptyList()))),
        )
        val message = MultibotMessage("m", "assistant", "", 1000, blocks, sourceByteRange = 4L to 8L)
        val history = ChatHistory().applyMultibot("h", MultibotProtocol.Event.History("s", listOf(message)))
        val projected = history.projectMessages().single()
        assertTrue(projected.text.contains("[Tool: Read — Read file]"))
        assertTrue(projected.text.contains("[Image]"))
        assertTrue(projected.text.contains("[Question] Which file?"))
        assertEquals(message, projected.multibot)
        assertEquals("1970-01-01T00:00:01Z", projected.timestamp)
        assertEquals(4L, projected.offset)
        assertEquals(8L, projected.end)
        val textBlock = message.copy(blocks = listOf(MultibotMessageBlock.Text("Text block")))
        assertEquals("Text block", ChatHistory().applyMultibot("h", MultibotProtocol.Event.History("s", listOf(textBlock))).messages.single().text)
    }

    @Test fun sameIdsOnTwoHostsNeverShareRowKeys() {
        val page = MultibotProtocol.Event.History("same", listOf(MultibotMessage("same-message", "assistant", "reply")))
        val a = ChatHistory().applyMultibot("a", page).messages.single().key
        val b = ChatHistory().applyMultibot("b", page).messages.single().key
        assertEquals("@multibot:a:same:same-message", a)
        assertNotEquals(a, b)
        assertEquals(a, MessageIdentity.multibot("a", "same", "same-message"))
    }

    @Test fun hostBackendDefaultsAndRoundTripsWithoutLosingPins() {
        val context = RuntimeEnvironment.getApplication<Application>()
        val prefs = context.getSharedPreferences("hosts", 0)
        prefs.edit().clear().commit()
        val store = HostStore(context)
        val host = HostProfile(id = "legacy", label = "Host", hostname = "host", username = "u", hostKeyType = "ssh-ed25519", hostKeyFingerprint = "pinned")
        store.upsert(host)
        val raw = prefs.getString("profiles_json", "")!!.replace(",\"backend\":\"legacy\"", "").replace("\"backend\":\"legacy\",", "")
        prefs.edit().putString("profiles_json", raw).commit()
        assertEquals(HostBackend.LEGACY, store.load().single().backend)
        assertEquals(HostBackend.LEGACY, HostBackend.fromWire("future"))
        assertEquals(HostBackend.LEGACY, HostBackend.fromWire(null))
        store.upsert(host.copy(backend = HostBackend.MULTIBOT))
        assertEquals(host.copy(backend = HostBackend.MULTIBOT), store.load().single())
    }

    @Test fun cachedDaemonSessionsRetainRoutingAndWorkspace() {
        val session = MultibotSessionSummary("s", "antigravity", "Demo", "/repo", "/p.jsonl", 1000, true, workspace = "Work").toTmuxSession("h")
        assertEquals(session, SessionCacheCodec.decode("h", SessionCacheCodec.encode(listOf(session))).single())
    }

    @Test fun readOnlyMutationsNeverOpenLegacyTransport() = runBlocking {
        val secrets = object : SecretStorage {
            override fun get(id: String): ByteArray? = error("Legacy SSH authentication must never run")
            override fun put(id: String, bytes: ByteArray) = error("No secret write")
            override fun remove(id: String?) = error("No secret removal")
        }
        val reader = SessionReaderConnection(SshRepository(secrets), HostProfile(label = "Daemon", hostname = "invalid", username = "u", backend = HostBackend.MULTIBOT),
            "s", AgentKind.CLAUDE, byteArrayOf(), ChatHistoryCache(Files.createTempDirectory("multibot-test").toFile()))
        try {
            reader.start()
            assertEquals(PromptAdmission.Rejected(MultibotProtocol.READ_ONLY), reader.sendPrompt("Hello"))
            assertFalse(reader.sendRuntimeCommand("/model opus"))
            assertFalse(reader.restartAi("/repo"))
            assertFalse(reader.freshStart())
            assertFalse(reader.selectModelPickerOption(0))
            reader.interrupt()
            reader.sendEnter()
            assertTrue(reader.switchAi("codex") is SwitchAi.Outcome.Failed)
            assertEquals(MessageActionResult.Rejected(MultibotProtocol.READ_ONLY), reader.resetConversation().await())
            assertEquals(MultibotProtocol.READ_ONLY, reader.state.value.actionError)
            assertFalse(reader.sharedMessages)
            assertEquals(0L, reader.state.value.completedActions)
        } finally { reader.close() }
    }
}
