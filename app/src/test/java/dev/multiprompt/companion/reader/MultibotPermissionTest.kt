package dev.multiprompt.companion.reader

import android.app.Application
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.security.SecretStorage
import dev.multiprompt.companion.ssh.SshRepository
import java.nio.file.Files
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MultibotPermissionTest {
    private val prompt = MultibotPermissionPrompt(
        sessionId = "s", requestId = "r-1", agent = "claude", toolName = "Bash",
        summary = "rm -rf build/", detail = "build/output", reason = "Needs confirmation",
        canAllowForSession = true, createdAtMs = 1_700_000_000_000,
    )

    private fun permissionEvent(sessionId: String, requestId: String, summary: String = "rm -rf build/") =
        """{"event":"permission_request","prompt":{"session_id":"$sessionId","request_id":"$requestId","agent":"claude","tool_name":"Bash","summary":"$summary","detail":"build/output","reason":"Needs confirmation","can_allow_for_session":true,"created_at_ms":1700000000000}}"""

    private fun reader(connection: MultibotConnection, session: dev.multiprompt.companion.model.TmuxSession) = SessionReaderConnection(
        SshRepository(object : SecretStorage {
            override fun get(id: String): ByteArray? = error("Legacy SSH authentication must never run")
            override fun put(id: String, bytes: ByteArray) = error("No secret write")
            override fun remove(id: String?) = error("No secret removal")
        }),
        HostProfile(id = "h", label = "Daemon", hostname = "invalid", username = "u", backend = HostBackend.MULTIBOT),
        "s", AgentKind.CLAUDE, byteArrayOf(), ChatHistoryCache(Files.createTempDirectory("multibot-permission").toFile()),
        multibotConnection = connection, multibotSession = session,
    )

    private suspend fun watch(connection: MultibotConnection, reader: SessionReaderConnection, transport: Transport): AutoCloseable {
        val lease = reader.observe(pane = false)
        reader.start()
        val chat = reader.chatHistory(AgentKind.CLAUDE, "/repo")
        transport.next("watch_session")
        transport.emit("""{"event":"history","session_id":"s","messages":[]}""")
        withTimeout(5_000) { chat.state.first { it.loaded } }
        return lease
    }

    @Test fun approvalsQueueOnlyForTheWatchedSessionAndUpsertByRequestId(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(connection, MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h"))
        val lease = watch(connection, reader, transport)
        try {
            transport.emit(permissionEvent("other", "r-9"))
            transport.emit(permissionEvent("s", "r-1"))
            withTimeout(5_000) { reader.state.first { it.pendingPermissions.isNotEmpty() } }
            assertEquals(listOf(prompt), reader.state.value.pendingPermissions)
            transport.emit(permissionEvent("s", "r-1", summary = "rm -rf dist/"))
            withTimeout(5_000) { reader.state.first { state -> state.pendingPermissions.single().summary == "rm -rf dist/" } }
            assertEquals(listOf(prompt.copy(summary = "rm -rf dist/")), reader.state.value.pendingPermissions)
            assertNull(reader.state.value.respondingPermissionId)
        } finally {
            lease.close()
            reader.close()
            connection.close()
        }
    }

    @Test fun aStaleOrForeignApprovalTapNeverResponds(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(connection, MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h"))
        val lease = watch(connection, reader, transport)
        try {
            transport.emit(permissionEvent("s", "r-1"))
            withTimeout(5_000) { reader.state.first { it.pendingPermissions.isNotEmpty() } }
            assertFalse(reader.respondPermission(prompt.copy(sessionId = "other"), MultibotPermissionDecision.AllowOnce))
            assertFalse(reader.respondPermission(prompt.copy(requestId = "r-2"), MultibotPermissionDecision.Deny()))
            assertEquals(listOf(prompt), reader.state.value.pendingPermissions)
            assertNull(reader.state.value.respondingPermissionId)
            assertTrue(transport.sent.none { it == "respond_permission" })
        } finally {
            lease.close()
            reader.close()
            connection.close()
        }
    }

    @Test fun approvingSendsTheDecisionAndDropsTheCardOnResolution(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(connection, MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h"))
        val lease = watch(connection, reader, transport)
        try {
            transport.emit(permissionEvent("s", "r-1"))
            withTimeout(5_000) { reader.state.first { it.pendingPermissions.isNotEmpty() } }
            assertTrue(reader.respondPermission(prompt, MultibotPermissionDecision.AllowForSession))
            val request = transport.next("respond_permission")
            assertEquals("s", request.getString("session_id"))
            assertEquals("r-1", request.getString("request_id"))
            assertEquals("allow_for_session", request.getJSONObject("decision").getString("behavior"))
            assertEquals("r-1", reader.state.value.respondingPermissionId)
            transport.emit("""{"event":"permission_resolved","session_id":"s","request_id":"r-1"}""")
            withTimeout(5_000) { reader.state.first { it.pendingPermissions.isEmpty() && it.respondingPermissionId == null } }
            assertNull(reader.state.value.actionError)
        } finally {
            lease.close()
            reader.close()
            connection.close()
        }
    }

    @Test fun aDaemonRejectionSurfacesAFailureAndKeepsTheCardForARetry(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(connection, MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h"))
        val lease = watch(connection, reader, transport)
        try {
            transport.emit(permissionEvent("s", "r-1"))
            withTimeout(5_000) { reader.state.first { it.pendingPermissions.isNotEmpty() } }
            assertTrue(reader.respondPermission(prompt, MultibotPermissionDecision.Deny("Not that branch")))
            val request = transport.next("respond_permission")
            assertEquals("deny", request.getJSONObject("decision").getString("behavior"))
            assertEquals("Not that branch", request.getJSONObject("decision").getString("message"))
            transport.emit("""{"event":"error","code":"permission_failed","message":"Approval is no longer pending"}""")
            withTimeout(5_000) { reader.state.first { it.actionError != null } }
            assertEquals("Approval is no longer pending", reader.state.value.actionError)
            assertEquals(listOf(prompt), reader.state.value.pendingPermissions)
            assertNull(reader.state.value.respondingPermissionId)
        } finally {
            lease.close()
            reader.close()
            connection.close()
        }
    }

    @Test fun aResolutionFromAnyClientRemovesTheQueuedCard(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val reader = reader(connection, MultibotSessionSummary("s", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h"))
        val lease = watch(connection, reader, transport)
        try {
            transport.emit(permissionEvent("s", "r-1"))
            withTimeout(5_000) { reader.state.first { it.pendingPermissions.isNotEmpty() } }
            transport.emit("""{"event":"permission_resolved","session_id":"other","request_id":"r-1"}""")
            transport.emit("""{"event":"permission_resolved","session_id":"s","request_id":"r-1"}""")
            withTimeout(5_000) { reader.state.first { it.pendingPermissions.isEmpty() } }
            assertEquals(0L, reader.state.value.failedActions)
        } finally {
            lease.close()
            reader.close()
            connection.close()
        }
    }

    private class Transport : MultibotTransport {
        override val stdout = Channel<ByteArray>(32)
        override val stderr = Channel<ByteArray>(32)
        private val requests = Channel<JSONObject>(64)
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
