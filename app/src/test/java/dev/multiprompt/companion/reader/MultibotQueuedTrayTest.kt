package dev.multiprompt.companion.reader

import android.app.Application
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MultibotQueuedTrayTest {
    @Test fun queueMultibotUpgradesBlankTextInPlace() {
        val blank = ChatHistory().queueMultibot(MultibotQueuedPrompt("q-1", ""))
        assertEquals(listOf(MultibotQueuedPrompt("q-1", "")), blank.multibotQueued)
        val filled = blank.queueMultibot(MultibotQueuedPrompt("q-1", "Write the changelog"))
        assertEquals(listOf(MultibotQueuedPrompt("q-1", "Write the changelog")), filled.multibotQueued)
        assertEquals(filled, filled.queueMultibot(MultibotQueuedPrompt("q-1", "")))
        assertEquals(filled, filled.queueMultibot(MultibotQueuedPrompt("q-1", "Write the changelog")))
        assertTrue(filled.messages.none { it.pending })
    }

    @Test fun reconnectDropsQueuedItemsThatAlreadyLanded() {
        val queued = ChatHistory("s", multibotHostId = "h")
            .queueMultibot(MultibotQueuedPrompt("q-1", "Landed while offline"))
            .queueMultibot(MultibotQueuedPrompt("q-2", "Still queued on reconnect"))
        val settled = MultibotMessage("m-1", "user", "Landed while offline", 1_000)
        val page = MultibotProtocol.Event.History("s", listOf(settled), fileMtimeMs = 60_000)
        assertEquals(listOf(MultibotQueuedPrompt("q-2", "Still queued on reconnect")), queued.applyMultibot("h", page).multibotQueued)
        val older = queued.applyMultibot("h", MultibotProtocol.Event.History("s", listOf(settled)), older = true)
        assertEquals(queued.multibotQueued, older.multibotQueued)
    }

    @Test fun reconnectKeepsALiveQueueWhenNothingLandedYet() {
        val queued = ChatHistory(multibotHostId = "h")
            .queueMultibot(MultibotQueuedPrompt("q-1", "Behind a long turn"))
        val earlier = MultibotMessage("m-1", "user", "Earlier question", 1_000)
        val page = MultibotProtocol.Event.History("s", listOf(earlier), fileMtimeMs = 60_000)
        assertEquals(listOf(MultibotQueuedPrompt("q-1", "Behind a long turn")), queued.applyMultibot("h", page).multibotQueued)
        val fresh = ChatHistory("s", multibotHostId = "h").queueMultibot(MultibotQueuedPrompt("q-1", "Behind a long turn"))
        assertEquals(listOf(MultibotQueuedPrompt("q-1", "Behind a long turn")), fresh.applyMultibot("h", page).multibotQueued)
    }

    @Test fun reconnectDropsABlankPlaceholderNobodyTexted() {
        val queued = ChatHistory(multibotHostId = "h").queueMultibot(MultibotQueuedPrompt("q-1", ""))
        assertEquals(emptyList<MultibotQueuedPrompt>(), queued.applyMultibot("h", MultibotProtocol.Event.History("s", emptyList())).multibotQueued)
    }

    @Test fun editingQueuedPromptCancelsThenResendsExactlyOnce(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = reader(connection, session)
        val lease = reader.observe(pane = false)
        try {
            reader.start()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            (chat as MultibotHistoryReader).recordQueued("q-1", "First try")
            val editing = async { reader.editWaiting("q-1", "Second try") }
            transport.next("cancel_queued_prompt")
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"q-1","status":"canceled"}""")
            val resend = transport.next("send_prompt")
            assertEquals("Second try", resend.getString("text"))
            val request = resend.getString("client_request_id")
            transport.emit("""{"event":"send_accepted","queue_id":"q-2","client_request_id":"$request","session_id":"s","detail":"queued"}""")
            assertTrue(editing.await() is QueuedEdit.Outcome.Sent)
            withTimeout(5_000) { chat.state.first { state -> state.history.multibotQueued.any { it.queueId == "q-2" } } }
            val queued = chat.state.value.history.multibotQueued
            assertEquals(listOf(MultibotQueuedPrompt("q-2", "Second try")), queued)
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun editingAPromptTheDaemonAlreadySentDropsTheStaleRow(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = reader(connection, session)
        val lease = reader.observe(pane = false)
        try {
            reader.start()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            (chat as MultibotHistoryReader).recordQueued("q-3", "Already running")
            val editing = async { reader.editWaiting("q-3", "Too late") }
            transport.next("cancel_queued_prompt")
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"q-3","status":"sent"}""")
            assertEquals(QueuedEdit.Outcome.TooLate, editing.await())
            assertTrue(chat.state.value.history.multibotQueued.isEmpty())
            assertEquals(1, transport.sent.count { it == "cancel_queued_prompt" })
            assertFalse(transport.sent.contains("send_prompt"))
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun sendNowAsksTheDaemonToForceSendWithoutCancellingOrSteering(): Unit = runBlocking {
        for (status in listOf("sent", "forcing")) {
            val transport = Transport()
            val connection = MultibotConnection("h", { transport }, 5_000)
            val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
            val reader = reader(connection, session)
            val lease = reader.observe(pane = false)
            try {
                reader.start()
                val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
                transport.next("watch_session")
                transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
                withTimeout(5_000) { chat.state.first { it.loaded } }
                (chat as MultibotHistoryReader).recordQueued("q-4", "Skip the queue")
                assertTrue(reader.forceSendQueued(MultibotQueuedPrompt("q-4", "Skip the queue")))
                val request = transport.next("force_send_queued_prompt")
                assertEquals("s", request.getString("session_id"))
                assertEquals("q-4", request.getString("message_id"))
                transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"q-4","status":"$status","detail":"Stopped chat"}""")
                withTimeout(5_000) { reader.state.first { it.completedActions == 1L } }
                assertTrue(chat.state.value.history.multibotQueued.isEmpty())
                assertEquals(null, reader.state.value.actionError)
                assertEquals(0L, reader.state.value.failedActions)
                assertFalse(transport.sent.contains("cancel_queued_prompt"))
                assertFalse(transport.sent.contains("steer_session"))
                assertFalse(transport.sent.contains("send_prompt"))
            } finally { lease.close(); reader.close(); connection.close() }
        }
    }

    @Test fun sendNowFallsBackToCancelAndSteerOnAnOldDaemon(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = reader(connection, session)
        val lease = reader.observe(pane = false)
        try {
            reader.start()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            (chat as MultibotHistoryReader).recordQueued("q-6", "Skip the queue")
            reader.publishQueued(listOf(MultibotQueuedPrompt("q-6", "Skip the queue")))
            assertTrue(reader.forceSendQueued(MultibotQueuedPrompt("q-6", "Skip the queue")))
            transport.next("force_send_queued_prompt")
            transport.emit("""{"event":"error","code":"bad_request","message":"Invalid request JSON: unknown variant `force_send_queued_prompt`"}""")
            transport.next("cancel_queued_prompt")
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"q-6","status":"cancelled","detail":"removed from queue"}""")
            val steer = transport.next("steer_session")
            assertEquals("Skip the queue", steer.getString("text"))
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"q-6","status":"forcing","detail":"Stopped chat"}""")
            withTimeout(5_000) { reader.state.first { it.completedActions == 1L } }
            assertTrue(chat.state.value.history.multibotQueued.isEmpty())
            assertEquals(null, reader.state.value.actionError)
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun sendNowRestoresTheQueuedRowWhenTheTransportFails(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = reader(connection, session)
        val lease = reader.observe(pane = false)
        try {
            reader.start()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            (chat as MultibotHistoryReader).recordQueued("q-7", "Keep me queued")
            assertTrue(reader.forceSendQueued(MultibotQueuedPrompt("q-7", "Keep me queued")))
            transport.next("force_send_queued_prompt")
            transport.stdout.close()
            withTimeout(5_000) { reader.state.first { it.failedActions == 1L } }
            withTimeout(5_000) { chat.state.first { state -> state.history.multibotQueued.any { it.queueId == "q-7" } } }
            assertEquals("Keep me queued", chat.state.value.history.multibotQueued.single().text)
            assertTrue(reader.state.value.actionError != QueuedEdit.TOO_LATE_NOTICE)
            assertFalse(transport.sent.contains("steer_session"))
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun sendNowNeverHoldsTheComposerWhileItRuns(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = reader(connection, session)
        val lease = reader.observe(pane = false)
        try {
            reader.start()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            (chat as MultibotHistoryReader).recordQueued("q-7", "Jump the line")
            assertTrue(reader.forceSendQueued(MultibotQueuedPrompt("q-7", "Jump the line")))
            assertFalse(reader.state.value.sending)
            assertTrue(chat.state.value.history.multibotQueued.isEmpty())
            transport.next("force_send_queued_prompt")
            assertFalse(reader.state.value.sending)
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"q-7","status":"forcing","detail":"Stopped chat"}""")
            withTimeout(5_000) { reader.state.first { it.completedActions == 1L } }
            assertFalse(reader.state.value.sending)
            assertEquals(null, reader.state.value.actionError)
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun sendNowDropsTheItemWhenTheDaemonAlreadyRanIt(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = reader(connection, session)
        val lease = reader.observe(pane = false)
        try {
            reader.start()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            (chat as MultibotHistoryReader).recordQueued("q-5", "Already gone")
            assertTrue(reader.forceSendQueued(MultibotQueuedPrompt("q-5", "Already gone")))
            transport.next("force_send_queued_prompt")
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"q-5","status":"not_found","detail":"prompt not queued or already dispatched"}""")
            withTimeout(5_000) { reader.state.first { it.failedActions == 1L } }
            assertTrue(chat.state.value.history.multibotQueued.isEmpty())
            assertEquals(QueuedEdit.TOO_LATE_NOTICE, reader.state.value.actionError)
            assertFalse(transport.sent.contains("cancel_queued_prompt"))
            assertFalse(transport.sent.contains("steer_session"))
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun deleteOnAnOlderHubShowsThePlainVersionNoticeAndKeepsTheRow(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000, hostLabel = "contabo", appVersion = "0.9.1")
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = reader(connection, session)
        val lease = reader.observe(pane = false)
        try {
            reader.start()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            (chat as MultibotHistoryReader).recordQueued("q-8", "Keep me")
            assertTrue(reader.cancelQueuedPrompt(MultibotQueuedPrompt("q-8", "Keep me")))
            transport.next("cancel_queued_prompt")
            transport.emit("""{"event":"error","code":"bad_request","message":"Invalid request JSON: unknown variant `cancel_queued_prompt`, expected `ping`"}""")
            val shown = withTimeout(5_000) { reader.state.first { it.actionError != null } }.actionError.orEmpty()
            assertTrue(shown.startsWith("Prompt queue controls needs a newer contabo hub (running v"))
            assertEquals(listOf("q-8"), chat.state.value.history.multibotQueued.map { it.queueId })
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun editOnAnOlderHubReturnsTheVersionNoticeWithoutResending(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000, hostLabel = "contabo", appVersion = "0.9.1")
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = reader(connection, session)
        val lease = reader.observe(pane = false)
        try {
            reader.start()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            (chat as MultibotHistoryReader).recordQueued("q-9", "First try")
            val editing = async { reader.editWaiting("q-9", "Second try") }
            transport.next("cancel_queued_prompt")
            transport.emit("""{"event":"error","code":"bad_request","message":"unknown variant `cancel_queued_prompt`, expected `ping`"}""")
            val outcome = withTimeout(5_000) { editing.await() } as QueuedEdit.Outcome.Lost
            assertTrue(outcome.reason.startsWith("Prompt queue controls needs a newer contabo hub"))
            assertEquals(outcome.reason, reader.state.value.actionError)
            assertFalse(transport.sent.contains("send_prompt"))
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun deleteClearsTheGhostRowWhenTheDaemonCannotFindIt(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = reader(connection, session)
        val lease = reader.observe(pane = false)
        try {
            reader.start()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            (chat as MultibotHistoryReader).recordQueued("q-6", "Keep me")
            assertTrue(reader.cancelQueuedPrompt(MultibotQueuedPrompt("q-6", "Keep me")))
            transport.next("cancel_queued_prompt")
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"q-6","status":"not_found"}""")
            withTimeout(5_000) { reader.state.first { it.actionError == QueuedEdit.TOO_LATE_NOTICE } }
            assertTrue(chat.state.value.history.multibotQueued.isEmpty())
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun queueSnapshotReplacesLocalRowsAndEmptySnapshotClearsThem(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = reader(connection, session)
        val lease = reader.observe(pane = false)
        try {
            reader.start()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo") as MultibotHistoryReader
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            chat.recordQueued("q-1", "Stale row")
            chat.recordQueued("q-2", "Kept row")
            transport.emit("""{"event":"prompt_queue_snapshot","session_id":"s","items":[{"message_id":"q-2","preview":"Kept row"},{"message_id":"q-9","preview":"From the laptop"}]}""")
            withTimeout(5_000) { chat.state.first { state -> state.history.multibotQueued.any { it.queueId == "q-9" } } }
            assertEquals(listOf(MultibotQueuedPrompt("q-2", "Kept row"), MultibotQueuedPrompt("q-9", "From the laptop")), chat.state.value.history.multibotQueued)
            transport.emit("""{"event":"prompt_queue_snapshot","session_id":"s","items":[]}""")
            withTimeout(5_000) { chat.state.first { state -> state.history.multibotQueued.isEmpty() } }
            assertTrue(chat.state.value.history.multibotQueued.isEmpty())
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun snapshotRestoresFullMultiLineTextAndKeepsLocalTextOnTruncatedPreview() {
        val full = "Line one\nLine two\nLine three"
        val local = ChatHistory("s", multibotHostId = "h")
            .queueMultibot(MultibotQueuedPrompt("q-1", "Line one…"))
        val restored = local.replaceQueuedMultibot(MultibotProtocol.Event.PromptQueueSnapshot(
            "s",
            listOf(MultibotQueuedPrompt("q-1", full)),
        ).items)
        assertEquals(listOf(MultibotQueuedPrompt("q-1", full)), restored.multibotQueued)

        val older = ChatHistory("s", multibotHostId = "h")
            .queueMultibot(MultibotQueuedPrompt("q-1", full))
            .replaceQueuedMultibot(listOf(MultibotQueuedPrompt("q-1", "Line one…")))
        assertEquals(listOf(MultibotQueuedPrompt("q-1", full)), older.multibotQueued)
    }

    @Test fun queuedStatusFromAnotherDeviceShowsItsPreview(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val reader = reader(connection, session)
        val lease = reader.observe(pane = false)
        try {
            reader.start()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"q-8","status":"queued","preview":"Queued from the laptop"}""")
            withTimeout(5_000) { chat.state.first { state -> state.history.multibotQueued.any { it.queueId == "q-8" } } }
            assertEquals(listOf(MultibotQueuedPrompt("q-8", "Queued from the laptop")), chat.state.value.history.multibotQueued)
        } finally { lease.close(); reader.close(); connection.close() }
    }

    private fun reader(connection: MultibotConnection, session: dev.multiprompt.companion.model.TmuxSession) = SessionReaderConnection(
        SshRepository(object : SecretStorage {
            override fun get(id: String): ByteArray? = error("Legacy SSH authentication must never run")
            override fun put(id: String, bytes: ByteArray) = error("No secret write")
            override fun remove(id: String?) = error("No secret removal")
        }),
        HostProfile(id = "h", label = "Daemon", hostname = "invalid", username = "u", backend = HostBackend.MULTIBOT),
        "s", AgentKind.CLAUDE, byteArrayOf(), ChatHistoryCache(Files.createTempDirectory("multibot-queued-tray").toFile()),
        multibotConnection = connection, multibotSession = session,
    )

    private class Transport : MultibotTransport {
        override val stdout = kotlinx.coroutines.channels.Channel<ByteArray>(32)
        override val stderr = kotlinx.coroutines.channels.Channel<ByteArray>(32)
        private val requests = kotlinx.coroutines.channels.Channel<JSONObject>(64)
        val sent = mutableListOf<String>()
        override suspend fun write(bytes: ByteArray) {
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            sent += request.getString("op")
            requests.send(request)
            if (request.getString("op") == "hello") {
                emit("""{"event":"hello_ack","protocol_version":1,"daemon_version":"test","hostname":"test","pid":1}""")
            }
        }
        suspend fun emit(line: String) { stdout.send((line + "\n").toByteArray()) }
        suspend fun next(op: String): JSONObject = withTimeout(5_000) {
            var request = requests.receive()
            while (request.getString("op") != op) request = requests.receive()
            request
        }
        override suspend fun exitDescription(): String = "exit 0"
        override suspend fun close() { stdout.close(); stderr.close() }
    }
}
