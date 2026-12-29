package dev.multiprompt.companion

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MultibotCliVersionInfo
import dev.multiprompt.companion.reader.MultibotConnection
import dev.multiprompt.companion.reader.MultibotTransport
import dev.multiprompt.companion.ssh.SshRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MultibotDirectoryLiveTest {
    @get:Rule val compose = createComposeRule()
    private val models = ViewModelStore()
    private lateinit var model: MainViewModel
    private lateinit var foreground: MutableStateFlow<Boolean>
    private val host = HostProfile(
        id = "host", label = "VPS", hostname = "example.com", username = "user",
        backend = HostBackend.MULTIBOT, backendPinned = true,
    )

    private class Transport : MultibotTransport {
        override val stdout = Channel<ByteArray>(64)
        override val stderr = Channel<ByteArray>(64)
        val requests = Channel<JSONObject>(64)
        var closed = false
        override suspend fun write(bytes: ByteArray) {
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            requests.send(request)
            if (request.getString("op") == "hello") {
                emit("""{"event":"hello_ack","protocol_version":1,"daemon_version":"test","hostname":"test","pid":1}""")
            }
            if (request.getString("op") == "list_harnesses") emit("""{"event":"harnesses","choices":[]}""")
            if (request.getString("op") == "list_rooms") emit("""{"event":"rooms","rooms":[]}""")
        }
        suspend fun emit(line: String) { stdout.send((line + "\n").toByteArray()) }
        override suspend fun exitDescription(): String = "exit 127"
        override suspend fun close() { closed = true; stdout.close(); stderr.close() }
    }

    private val transport = Transport()
    private val connection = MultibotConnection("host", { transport }, 5_000)

    @Before fun setup() {
        val app = MultipromptApplication()
        ReflectionHelpers.callInstanceMethod<Unit>(app, "attach",
            ReflectionHelpers.ClassParameter.from(Context::class.java, RuntimeEnvironment.getApplication()))
        app.getSharedPreferences("hosts", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
            .putLong("last_check_ms", System.currentTimeMillis()).commit()
        app.hostStore.upsert(host)
        model = MainViewModel(app).also { models.put("main", it) }
        foreground = ReflectionHelpers.getField(model, "foreground")
        ReflectionHelpers.getField<MutableMap<String, Pair<HostProfile, MultibotConnection>>>(model, "multibotConnections")[host.id] = host to connection
        model.sessionLister = { SshRepository.HostSessions(emptyList()) }
        model.daemonReader = { emptyList() }
        ReflectionHelpers.getField<MutableStateFlow<AppUiState>>(model, "_state").value = AppUiState(hosts = listOf(host))
        foreground.value = true
        watchDirectory()
    }

    @After fun cleanup() { models.clear() }

    private fun idle(ms: Long = 20) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    private fun watchDirectory() {
        compose.waitUntil(10_000) {
            idle()
            transport.requests.tryReceive().getOrNull()?.getString("op").let { it == "watch_directory" }
        }
    }

    private fun deliver(line: String) {
        runBlocking { transport.emit(line) }
    }

    private fun await(condition: () -> Boolean) {
        compose.waitUntil(10_000) {
            idle()
            condition()
        }
    }

    @Test fun aChatSpawnedOnTheDesktopAppearsWithoutAPoll() {
        deliver("""{"event":"session_spawned","session":{"id":"spawned-1","agent":"claude","title":"Desktop chat","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":2000,"working":false}}""")
        await { model.state.value.sessions.any { it.name == "spawned-1" } }
        val session = model.state.value.sessions.single()
        assertEquals("Desktop chat", session.title)
        assertEquals("host", session.hostId)
        assertFalse(transport.closed)
    }

    @Test fun reportedCliVersionsAreKeptPerHostWithoutTouchingTheChats() {
        deliver("""{"event":"sessions","sessions":[{"id":"s1","agent":"codex","title":"Demo","cwd":"/repo","source_path":"/p","updated_at_ms":1000,"working":false}]}""")
        await { model.state.value.sessions.any { it.name == "s1" } }
        deliver("""{"event":"harnesses","choices":[],"cli_versions":{"codex":{"installed":"0.160.0","latest":"0.180.0"}}}""")
        await { model.state.value.multibotCliVersions.isNotEmpty() }
        val expected = mapOf("host" to mapOf("codex" to MultibotCliVersionInfo("0.160.0", "0.180.0")))
        assertEquals(expected, model.state.value.multibotCliVersions)
        deliver("""{"event":"harnesses","choices":[]}""")
        deliver("""{"event":"session_spawned","session":{"id":"s2","agent":"claude","title":"Next","cwd":"/repo","source_path":"/n","updated_at_ms":2000,"working":false}}""")
        await { model.state.value.sessions.any { it.name == "s2" } }
        assertEquals(expected, model.state.value.multibotCliVersions)
        assertEquals(setOf("s1", "s2"), model.state.value.sessions.map { it.name }.toSet())
    }

    @Test fun usageLimitsAreReadPerHostAndForgottenWhenItDisconnects() {
        await { connection.activeLink.value != null }
        model.setAllowAgentUsageLimits(true)
        assertTrue(nextRequest("set_agent_usage_limits_visible").getBoolean("enabled"))
        model.showUsageLimits()
        assertFalse(nextRequest("get_usage_limits").getBoolean("refresh"))
        assertEquals(setOf("host"), model.state.value.usageLimitsPendingHosts)
        deliver("""{"event":"usage_limits","snapshots":[{"agent":"codex","pool_label":"Codex","updated_at_ms":1,"source":"test"}]}""")
        await { model.state.value.usageLimitsPendingHosts.isEmpty() }
        assertEquals("codex", model.state.value.usageLimitsByHost.getValue("host").single().agent)
        model.refreshUsageLimits(forceRefresh = true)
        assertTrue(nextRequest("get_usage_limits").getBoolean("refresh"))
        runBlocking { connection.disconnect() }
        await { model.state.value.usageLimitsByHost.isEmpty() && model.state.value.usageLimitsPendingHosts.isEmpty() }
    }

    @Test fun anOldHubIsMarkedDoneWithAPlainNotice() {
        await { connection.activeLink.value != null }
        model.showUsageLimits()
        nextRequest("get_usage_limits")
        deliver("""{"event":"error","code":"bad_request","message":"unknown variant `get_usage_limits`, expected `hello`"}""")
        await { model.state.value.usageLimitsPendingHosts.isEmpty() }
        assertTrue(model.state.value.usageLimitsNotices.getValue("host").startsWith("Usage limits needs a newer"))
        assertTrue(model.state.value.hostErrors.isEmpty())
    }

    @Test fun aHarnessSwitchReplacesTheChatOnTheDirectory() {
        deliver("""{"event":"sessions","sessions":[{"id":"s1","agent":"antigravity","title":"Demo","cwd":"/repo","source_path":"/p","updated_at_ms":1000,"working":false}]}""")
        await { model.state.value.sessions.any { it.name == "s1" } }
        deliver("""{"event":"harness_switched","previous":{"id":"s1","agent":"antigravity","title":"Demo","cwd":"/repo","source_path":"/p","updated_at_ms":1000,"working":false},"session":{"id":"s1","agent":"codex","title":"Demo","cwd":"/repo","source_path":"/next","updated_at_ms":2000,"working":false}}""")
        await { model.state.value.sessions.singleOrNull()?.multibotAgent == "codex" }
        val session = model.state.value.sessions.single()
        assertEquals("s1", session.name)
        assertTrue(session.isMultibot)
    }

    private val sourceLine = """{"id":"s1","agent":"claude","title":"Demo","cwd":"/repo","source_path":"/p","updated_at_ms":1000,"working":false}"""

    private fun forkedLine(id: String) =
        """{"event":"session_forked","source_id":"s1","session":{"id":"$id","agent":"claude","title":"Demo (fork)","cwd":"/repo","source_path":"/$id","updated_at_ms":2000,"working":false}}"""

    private fun nextRequest(op: String): JSONObject {
        var found: JSONObject? = null
        await {
            found = transport.requests.tryReceive().getOrNull()?.takeIf { it.getString("op") == op }
            found != null
        }
        return found!!
    }

    private fun openSource(): TmuxSession {
        model.sessionLister = { SshRepository.HostSessions(model.state.value.sessions) }
        model.daemonReader = { model.state.value.sessions }
        deliver("""{"event":"sessions","sessions":[$sourceLine]}""")
        await { model.state.value.sessions.any { it.name == "s1" } }
        val source = model.state.value.sessions.single()
        model.openReader(source)
        return source
    }

    @Test fun aForkFromAnotherDeviceIsListedWithoutLeavingTheOpenChat() {
        val source = openSource()
        deliver(forkedLine("theirs"))
        await { model.state.value.sessions.any { it.name == "theirs" } }
        assertEquals("s1", model.state.value.readerSession?.name)
        assertEquals(source, model.state.value.sessions.single { it.name == "s1" })
    }

    @Test fun anEmptyChatRefusesToFork() {
        val source = openSource()
        assertFalse(model.forkMultibotSession(source))
        assertEquals("This chat has no messages to fork yet.", model.state.value.sessionActionError)
        assertFalse(model.forkMultibotSession(source.copy(multibotAgent = "shell")))
        assertEquals("Shell sessions cannot be forked.", model.state.value.sessionActionError)
    }

    @Test fun forkingOpensTheNewChatInTheSameWorkspaceAndKeepsTheSource() {
        val source = openSource()
        val sourceKey = SessionReadStore.key("host", "s1")
        val state = ReflectionHelpers.getField<MutableStateFlow<AppUiState>>(model, "_state")
        val placed = mapOf(sourceKey to "Work")
        state.value = state.value.copy(
            syncedWorkspaces = listOf("Work"),
            syncedSessionWorkspaces = placed,
            exportedSessionWorkspaces = placed,
        )
        val reader = model.state.value.reader!!
        val lease = reader.observe(pane = false)
        try {
            nextRequest("watch_session")
            deliver("""{"event":"history","session_id":"s1","messages":[{"id":"m1","role":"user","text":"ask"},{"id":"m2","role":"assistant","text":"answer"},{"id":"m3","role":"user","text":"later"}]}""")
            await { reader.chatHistorySource.value?.state?.value?.history?.messages?.size == 3 }
            assertTrue(model.forkMultibotSession(source, "Second try"))
            assertFalse(model.forkMultibotSession(source, "Second try"))
            val request = nextRequest("fork_session")
            assertEquals("Second try", request.getString("title"))
            assertEquals("Work", request.getJSONObject("session").getString("workspace"))
            assertEquals(2, request.getJSONObject("context").getJSONArray("turns").length())
            deliver(forkedLine("mine"))
            await { model.state.value.readerSession?.name == "mine" }
            assertEquals(setOf("s1", "mine"), model.state.value.sessions.map { it.name }.toSet())
            val kept = model.state.value.sessions.single { it.name == "s1" }
            assertEquals(source.title, kept.title)
            assertEquals(source.multibotSourcePath, kept.multibotSourcePath)
            assertFalse(kept.multibotArchived)
            assertEquals(placed + (SessionReadStore.key("host", "mine") to "Work"), model.state.value.exportedSessionWorkspaces)
        } finally { lease.close() }
    }
}
