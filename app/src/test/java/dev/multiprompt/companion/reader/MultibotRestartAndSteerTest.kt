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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MultibotRestartAndSteerTest {
    private val session = MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")

    @Test fun restartKeepsTheAgentAndTheComposerModelOverride() {
        val target = MultibotRestart.target("codex", "gpt-5.4")
        assertEquals("codex", target.agent)
        assertEquals("gpt-5.4", target.model)
        assertEquals("Codex", target.label)
    }

    @Test fun restartNeverSendsAModelTheDaemonWouldReject() {
        assertNull(MultibotRestart.target("cursor", "gpt-5.4").model)
        assertNull(MultibotRestart.target("claude", "  ").model)
        assertEquals("claude", MultibotRestart.target("claude", null).agent)
        assertEquals("Claude", MultibotRestart.target("claude", "opus").label)
    }

    @Test fun restartUsesTheComposerOverrideNotTheTranscriptLabel() {
        val transcript = session.copy(multibotModel = "opus")
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(transport, connection, transcript)
        reader.setMultibotOptions(MultibotSessionOptions(model = "sonnet"))
        val target = MultibotRestart.target(transcript.multibotAgent, reader.state.value.multibotOptions.model)
        assertEquals("sonnet", target.model)
        assertEquals("opus", transcript.multibotModel)
        assertEquals("claude", target.agent)
        reader.close()
        connection.close()
    }

    @Test fun restartRejectsShellAndNonMultibotChats() {
        assertEquals(MultibotRestart.UNAVAILABLE, MultibotRestart.refused(multibot = false, agent = "claude", working = false))
        assertEquals(MultibotRestart.UNAVAILABLE, MultibotRestart.refused(multibot = true, agent = "shell", working = false))
        assertEquals(MultibotRestart.UNAVAILABLE, MultibotRestart.refused(multibot = true, agent = "", working = false))
        assertEquals(MultibotRestart.UNAVAILABLE, MultibotRestart.refused(multibot = true, agent = "shell", working = true))
    }

    @Test fun restartRefusesWhileTheAgentIsWorking() {
        assertEquals(MultibotRestart.BUSY, MultibotRestart.refused(multibot = true, agent = "claude", working = true))
        assertNull(MultibotRestart.refused(multibot = true, agent = "claude", working = false))
    }

    @Test fun steerSendsTheSteerOperationWithTheComposerOptions(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(transport, connection)
        try {
            reader.setMultibotOptions(MultibotSessionOptions(model = "opus", effort = "high", permission = "ask"))
            val steered = async { reader.steerPrompt("Stop and run the tests") }
            val request = transport.next("steer_session")
            assertEquals("s", request.getString("session_id"))
            assertEquals("claude", request.getString("agent"))
            assertEquals("Stop and run the tests", request.getString("text"))
            assertEquals("opus", request.getJSONObject("options").getString("model"))
            assertEquals("high", request.getJSONObject("options").getString("effort"))
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"steer-1","status":"forcing","detail":"Steering"}""")
            val admission = steered.await()
            assertTrue(admission is PromptAdmission.Recorded)
            assertEquals("steer-1", (admission as PromptAdmission.Recorded).messageId)
            assertEquals(1L, reader.state.value.completedActions)
            assertEquals(0L, reader.state.value.failedActions)
            assertNull(reader.state.value.actionError)
        } finally { reader.close(); connection.close() }
    }

    @Test fun steerRejectsABlankDraftWithoutTouchingTheDaemon(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(transport, connection)
        try {
            assertTrue(reader.steerPrompt("   ") is PromptAdmission.Rejected)
            assertTrue(transport.sent.isEmpty())
            assertEquals(0L, reader.state.value.failedActions)
        } finally { reader.close(); connection.close() }
    }

    @Test fun steerRejectsAShellSession(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val shell = session.copy(multibotAgent = "shell")
        val reader = reader(transport, connection, shell)
        try {
            val admission = reader.steerPrompt("Run ls")
            assertEquals(PromptAdmission.Rejected(MultibotProtocol.READ_ONLY), admission)
            assertTrue(transport.sent.isEmpty())
        } finally { reader.close(); connection.close() }
    }

    @Test fun steerRejectsADisconnectedReader(): Unit = runBlocking {
        val reader = reader(Transport())
        val admission = reader.steerPrompt("Steer me")
        assertEquals(PromptAdmission.Rejected(MultibotProtocol.READ_ONLY), admission)
    }

    @Test fun steerSurfacesADaemonErrorAndCountsTheFailure(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(transport, connection)
        try {
            val steered = async { reader.steerPrompt("Steer me") }
            transport.next("steer_session")
            transport.emit("""{"event":"error","code":"bad_request","message":"Session is not running"}""")
            val admission = steered.await()
            assertEquals(PromptAdmission.Rejected("Multibot daemon: Session is not running (bad_request)"), admission)
            assertEquals("Multibot daemon: Session is not running (bad_request)", reader.state.value.actionError)
            assertEquals(1L, reader.state.value.failedActions)
            assertEquals(0L, reader.state.value.completedActions)
        } finally { reader.close(); connection.close() }
    }

    @Test fun steerSurfacesAFailedPromptStatus(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(transport, connection)
        try {
            val steered = async { reader.steerPrompt("Steer me") }
            transport.next("steer_session")
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"steer-2","status":"failed","detail":"Nothing to steer"}""")
            assertEquals(PromptAdmission.Rejected("Nothing to steer"), steered.await())
            assertEquals("Nothing to steer", reader.state.value.actionError)
            assertEquals(1L, reader.state.value.failedActions)
            assertEquals(0L, reader.state.value.completedActions)
        } finally { reader.close(); connection.close() }
    }

    @Test fun steerTreatsAnUnknownStatusAsUnconfirmed(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(transport, connection)
        try {
            val steered = async { reader.steerPrompt("Steer me") }
            transport.next("steer_session")
            transport.emit("""{"event":"prompt_status","session_id":"s","message_id":"steer-3","status":"not_found"}""")
            assertEquals(PromptAdmission.Rejected(SessionReaderConnection.STEER_UNCONFIRMED), steered.await())
            assertEquals(SessionReaderConnection.STEER_UNCONFIRMED, reader.state.value.actionError)
            assertEquals(1L, reader.state.value.failedActions)
        } finally { reader.close(); connection.close() }
    }

    private fun reader(
        transport: Transport,
        connection: MultibotConnection = MultibotConnection("h", { transport }, 5_000),
        active: dev.multiprompt.companion.model.TmuxSession = session,
    ) = SessionReaderConnection(
        SshRepository(object : SecretStorage {
            override fun get(id: String): ByteArray? = error("Legacy SSH authentication must never run")
            override fun put(id: String, bytes: ByteArray) = error("No secret write")
            override fun remove(id: String?) = error("No secret removal")
        }),
        HostProfile(id = "h", label = "Daemon", hostname = "invalid", username = "u", backend = HostBackend.MULTIBOT),
        "s", AgentKind.CLAUDE, byteArrayOf(), ChatHistoryCache(Files.createTempDirectory("multibot-restart-steer").toFile()),
        multibotConnection = connection, multibotSession = active,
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
