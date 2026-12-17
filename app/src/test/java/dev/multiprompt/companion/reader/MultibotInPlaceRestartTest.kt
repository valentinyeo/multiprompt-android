package dev.multiprompt.companion.reader

import android.app.Application
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.security.SecretStorage
import dev.multiprompt.companion.ssh.SshRepository
import java.nio.file.Files
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MultibotInPlaceRestartTest {
    private val session = MultibotSessionSummary("same", "claude", "Demo", "/repo", "/old.jsonl", 1000, false).toTmuxSession("h")

    @Test fun metadataOnlyUpdateKeepsTheExistingSubscription(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(connection)
        try {
            val lease = reader.observe()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            assertEquals("/old.jsonl", transport.next("watch_session").getString("source_path"))
            transport.emit("""{"event":"history","session_id":"same","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            val metadata = session.copy(title = "Renamed", multibotUpdatedAtMs = 2000, multibotContextTokens = 4096)
            assertFalse(reader.syncMultibotSession(metadata))
            assertSame(chat, reader.chatHistory(AgentKind.CLAUDE, "/repo"))
            assertEquals("Renamed", reader.multibotSession?.title)
            assertEquals("/old.jsonl", reader.multibotSession?.multibotSourcePath)
            assertTrue(transport.requests.tryReceive().isFailure)
            lease.close()
        } finally { reader.close(); connection.close() }
    }

    @Test fun sourcePathChangeForSameSessionResubscribesToTheNewTranscript(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(connection)
        val lease = reader.observe()
        try {
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            assertEquals("/old.jsonl", transport.next("watch_session").getString("source_path"))
            transport.emit("""{"event":"history","session_id":"same","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            val rotated = session.copy(multibotSourcePath = "/new.jsonl")
            assertTrue(reader.syncMultibotSession(rotated))
            val request = transport.nextWatch()
            assertEquals("same", request.getString("session_id"))
            assertEquals("/new.jsonl", request.getString("source_path"))
            val updated = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            assertNotSame(chat, updated)
            transport.emit("""{"event":"history","session_id":"same","messages":[{"id":"m2","role":"assistant","text":"Rotated"}]}""")
            withTimeout(5_000) { updated.state.first { it.history.projectMessages().singleOrNull()?.text == "Rotated" } }
            assertEquals("/new.jsonl", reader.multibotSession?.multibotSourcePath)
        } finally { lease.close(); reader.close(); connection.close() }
    }

    @Test fun optionChangesSendSetSessionOptionsImmediatelyWithSendableNormalization(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val restricted = session.copy(multibotFullAccessDisabled = true)
        val reader = reader(connection, restricted)
        try {
            val lease = reader.observe()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"same","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            reader.setMultibotOptions(MultibotSessionOptions(model = "opus 5", effort = "high", permission = "full_access"))
            val request = transport.next("set_session_options")
            assertEquals("same", request.getString("session_id"))
            assertEquals("claude", request.getString("agent"))
            assertEquals("/old.jsonl", request.getString("source_path"))
            val options = request.getJSONObject("options")
            assertFalse(options.has("model"))
            assertEquals("high", options.getString("effort"))
            assertFalse(options.has("permission"))
            assertEquals(1, transport.sent.count { it == "set_session_options" })
            reader.setMultibotOptions(MultibotSessionOptions(model = "opus 5", effort = "high", permission = "full_access"))
            delay(200)
            assertEquals(1, transport.sent.count { it == "set_session_options" })
            lease.close()
        } finally { reader.close(); connection.close() }
    }

    @Test fun differentSessionOrHostNeverSyncs(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(connection)
        try {
            val lease = reader.observe()
            val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
            assertEquals("/old.jsonl", transport.next("watch_session").getString("source_path"))
            transport.emit("""{"event":"history","session_id":"same","messages":[]}""")
            withTimeout(5_000) { chat.state.first { it.loaded } }
            assertFalse(reader.syncMultibotSession(session.copy(multibotSessionId = "other")))
            assertFalse(reader.syncMultibotSession(session.copy(hostId = "other")))
            assertSame(chat, reader.chatHistory(AgentKind.CLAUDE, "/repo"))
            assertEquals("same", reader.multibotSession?.multibotSessionId)
            assertEquals("h", reader.multibotSession?.hostId)
            lease.close()
        } finally { reader.close(); connection.close() }
    }

    private fun reader(connection: MultibotConnection, active: dev.multiprompt.companion.model.TmuxSession = session) = SessionReaderConnection(
        SshRepository(object : SecretStorage {
            override fun get(id: String): ByteArray? = error("Legacy SSH authentication must never run")
            override fun put(id: String, bytes: ByteArray) = error("No secret write")
            override fun remove(id: String?) = error("No secret removal")
        }),
        HostProfile(id = "h", label = "Daemon", hostname = "invalid", username = "u", backend = HostBackend.MULTIBOT),
        "same", AgentKind.CLAUDE, byteArrayOf(), ChatHistoryCache(Files.createTempDirectory("multibot-restart-rotate").toFile()),
        multibotConnection = connection, multibotSession = active,
    )

    private class Transport : MultibotTransport {
        override val stdout = Channel<ByteArray>(32)
        override val stderr = Channel<ByteArray>(32)
        val requests = Channel<JSONObject>(64)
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
        suspend fun nextWatch(): JSONObject = withTimeout(5_000) {
            var request = requests.receive()
            while (request.getString("op") != "watch_session") {
                if (request.getString("op") == "list_commands") {
                    emit("""{"event":"commands","agent":"claude","cwd":"/repo","items":[]}""")
                }
                request = requests.receive()
            }
            request
        }
        override suspend fun exitDescription(): String = "exit 0"
        override suspend fun close() { stdout.close(); stderr.close() }
    }
}
