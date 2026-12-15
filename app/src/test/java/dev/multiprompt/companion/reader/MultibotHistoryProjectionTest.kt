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
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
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
        val older = MultibotProtocol.Event.History("s", listOf(MultibotMessage("old", "assistant", "Older"), MultibotMessage("a", "user", "Question")), 0, 100, false, probeSha256 = "older-probe")
        history = history.applyMultibot("host", older, older = true)
        assertEquals(listOf("Older", "Question", "Partial answer", "Next"), history.messages.map { it.text })
        assertFalse(history.more)
        assertEquals(0L, history.start)
        assertEquals(300L, history.offset)
        assertEquals("new", history.probe)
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
        assertEquals("", projected.text)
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
        val context = RuntimeEnvironment.getApplication()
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

    @Test fun readOnlyMutationsNeverOpenLegacyTransport(): Unit = runBlocking {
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

    @Test fun multibotSendGoesThroughTheDaemonAndKeepsTheDraftOnRejection(): Unit = runBlocking {
        val transport = DaemonTransport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = multibotReader(connection, session)
        try {
            reader.start()
            val sending = async { reader.sendPrompt("Hello daemon") }
            val request = transport.next("send_prompt")
            assertEquals("Hello daemon", request.getString("text"))
            assertEquals("claude", request.getString("agent"))
            transport.emit("""{"event":"error","code":"send_failed","message":"Session is archived; unarchive it before sending"}""")
            assertEquals(PromptAdmission.Rejected("Session is archived; unarchive it before sending"), sending.await())
            assertEquals("Session is archived; unarchive it before sending", reader.state.value.actionError)
            assertFalse(transport.closed)
            val again = async { reader.sendPrompt("Second try") }
            val secondReq = transport.next("send_prompt")
            val reqId = secondReq.getString("client_request_id")
            transport.emit("""{"event":"send_accepted","queue_id":"q-1","client_request_id":"$reqId","session_id":"s","detail":"queued behind active turn"}""")
            assertTrue(again.await() is PromptAdmission.Recorded)
            assertEquals(MultibotQueuedPrompt("q-1", "Second try"), reader.chatHistory(AgentKind.CLAUDE, "/repo").state.value.history.multibotQueued.single())
            assertEquals(1L, reader.state.value.completedActions)
            assertEquals(1L, reader.state.value.failedActions)
            assertFalse(reader.sendRuntimeCommand("/model opus"))
            assertTrue(reader.switchAi("codex") is SwitchAi.Outcome.Failed)
            assertEquals(MultibotProtocol.READ_ONLY, reader.state.value.actionError)
        } finally { reader.close(); connection.close() }
    }

    @Test fun droppedConnectionReportsUnknownDeliveryWithoutReplay(): Unit = runBlocking {
        val transport = DaemonTransport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = multibotReader(connection, session)
        try {
            reader.start()
            val sending = async { reader.sendPrompt("Maybe delivered") }
            transport.next("send_prompt")
            transport.stdout.close()
            assertEquals(PromptAdmission.Rejected(MultibotProtocol.UNKNOWN_DELIVERY), sending.await())
            assertEquals(MultibotProtocol.UNKNOWN_DELIVERY, reader.state.value.actionError)
            assertEquals(0L, reader.state.value.completedActions)
            assertEquals(1L, reader.state.value.failedActions)
            assertEquals(1, transport.sent.count { it == "send_prompt" })
        } finally { reader.close(); connection.close() }
    }

    @Test fun asyncPromptStatusReachesTheOpenChatAndCancelIsSent(): Unit = runBlocking {
        val transport = DaemonTransport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = multibotReader(connection, session)
        reader.start()
        val lease = reader.observe()
        try {
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            (chat as MultibotHistoryReader).recordQueued("q-9", "Queued text")
            assertTrue(chat.state.value.history.multibotQueued.any { it.queueId == "q-9" })
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"q-9","status":"failed","detail":"agent exited with 1: no API key"}""")
            withTimeout(5_000) { reader.state.first { it.actionError == "agent exited with 1: no API key" } }
            assertTrue(chat.state.value.history.multibotQueued.none { it.queueId == "q-9" })
            assertTrue(reader.cancelQueued("q-9"))
            transport.next("cancel_queued_prompt")
            Unit
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun forcingDropsOnlyTheMatchingQueuedPromptWithoutAnError(): Unit = runBlocking {
        val transport = DaemonTransport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = multibotReader(connection, session)
        reader.start()
        val lease = reader.observe()
        try {
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            (chat as MultibotHistoryReader).recordQueued("q-1", "Send now")
            chat.recordQueued("q-2", "Keep queued")
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"unknown","status":"forcing","detail":"Stopped chat"}""")
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"q-1","status":"forcing","detail":"Stopped chat"}""")
            withTimeout(5_000) { chat.state.first { it.history.multibotQueued.none { prompt -> prompt.queueId == "q-1" } } }
            assertEquals(listOf(MultibotQueuedPrompt("q-2", "Keep queued")), chat.state.value.history.multibotQueued)
            assertNull(chat.state.value.messageError)
            assertNull(chat.state.value.connectionError)
            assertNull(reader.state.value.actionError)
            assertEquals(0L, reader.state.value.failedActions)
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun interruptReportsTheDaemonsOwnTruth(): Unit = runBlocking {
        val transport = DaemonTransport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = multibotReader(connection, session)
        try {
            reader.start()
            reader.interrupt()
            transport.next("interrupt_session")
            transport.emit("""{"event":"session_interrupted","session_id":"s","ok":false,"detail":"No active turn to stop"}""")
            withTimeout(5_000) { reader.state.first { it.actionError == "No active turn to stop" } }
            assertEquals(0L, reader.state.value.completedActions)
            reader.interrupt()
            transport.next("interrupt_session")
            transport.emit("""{"event":"session_interrupted","session_id":"s","ok":true}""")
            withTimeout(5_000) { reader.state.first { it.completedActions == 1L } }
            assertNull(reader.state.value.actionError)
        } finally { reader.close(); connection.close() }
    }

    private fun multibotReader(connection: MultibotConnection, session: dev.multiprompt.companion.model.TmuxSession) = SessionReaderConnection(
        SshRepository(object : SecretStorage {
            override fun get(id: String): ByteArray? = error("Legacy SSH authentication must never run")
            override fun put(id: String, bytes: ByteArray) = error("No secret write")
            override fun remove(id: String?) = error("No secret removal")
        }),
        HostProfile(id = "h", label = "Daemon", hostname = "invalid", username = "u", backend = HostBackend.MULTIBOT),
        "s", AgentKind.CLAUDE, byteArrayOf(), ChatHistoryCache(Files.createTempDirectory("multibot-wave-two").toFile()),
        multibotConnection = connection, multibotSession = session,
    )

    private class DaemonTransport : MultibotTransport {
        override val stdout = kotlinx.coroutines.channels.Channel<ByteArray>(32)
        override val stderr = kotlinx.coroutines.channels.Channel<ByteArray>(32)
        val requests = kotlinx.coroutines.channels.Channel<JSONObject>(64)
        val sent = mutableListOf<String>()
        var closed = false
        override suspend fun write(bytes: ByteArray) {
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            sent += request.getString("op")
            requests.send(request)
            if (request.getString("op") == "hello") {
                emit("""{"event":"hello_ack","protocol_version":1,"daemon_version":"test","hostname":"test","pid":1}""")
            }
        }
        suspend fun emit(line: String) { stdout.send((line + "\n").toByteArray()) }
        override suspend fun exitDescription(): String = "exit 0"
        override suspend fun close() { closed = true; stdout.close(); stderr.close() }
        suspend fun next(op: String): JSONObject = withTimeout(5_000) {
            var request = requests.receive()
            while (request.getString("op") != op) request = requests.receive()
            request
        }
    }
}
