package dev.multiprompt.companion.reader

import android.app.Application
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.security.SecretStorage
import dev.multiprompt.companion.ssh.SshRepository
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MultibotRestartTest {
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

    private fun reader(
        transport: Transport,
        connection: MultibotConnection? = null,
        active: dev.multiprompt.companion.model.TmuxSession = session,
    ) = SessionReaderConnection(
        SshRepository(object : SecretStorage {
            override fun get(id: String): ByteArray? = error("Legacy SSH authentication must never run")
            override fun put(id: String, bytes: ByteArray) = error("No secret write")
            override fun remove(id: String?) = error("No secret removal")
        }),
        HostProfile(id = "h", label = "Daemon", hostname = "invalid", username = "u", backend = HostBackend.MULTIBOT),
        "s", AgentKind.CLAUDE, byteArrayOf(), ChatHistoryCache(Files.createTempDirectory("multibot-restart").toFile()),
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
