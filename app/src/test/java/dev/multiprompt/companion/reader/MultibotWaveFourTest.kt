package dev.multiprompt.companion.reader

import android.app.Application
import dev.multiprompt.companion.data.SessionCacheCodec
import dev.multiprompt.companion.data.WorkspaceStore
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.SessionWorker
import dev.multiprompt.companion.model.Workspace
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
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
class MultibotWaveFourTest {
    private val summaryJson = """{"id":"s","agent":"claude","title":"Demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false,"workspace":"Team","subworkers":[{"pid":42,"label":"Verifier","ticket":"MBRU-218","cwd":"/work","runtime":"codex","model":"gpt-6.1-sol","started_at_ms":900},{"pid":43,"label":"Builder"}]}"""
    private fun summary() = (MultibotProtocol.decodeEvent("""{"event":"sessions","sessions":[$summaryJson]}""") as MultibotProtocol.Event.Sessions).sessions.single()
    private fun wire(request: MultibotProtocol.Request) = JSONObject(MultibotProtocol.encodeRequest(request))

    @Test fun lifecycleRequestsCarryDaemonIdentityAndNeverKillByDefault(): Unit {
        val rename = wire(MultibotProtocol.Request.RenameSession("s", "claude", "/p.jsonl", "Renamed Wave 4"))
        assertEquals("rename_session", rename.getString("op"))
        assertEquals("s", rename.getString("session_id"))
        assertEquals("claude", rename.getString("agent"))
        assertEquals("/p.jsonl", rename.getString("source_path"))
        assertEquals("Renamed Wave 4", rename.getString("title"))
        for (kill in listOf(false, true)) {
            val archive = wire(MultibotProtocol.Request.ArchiveSession("s", "claude", "/p.jsonl", kill))
            assertEquals("archive_session", archive.getString("op"))
            assertEquals(kill, archive.getBoolean("kill_process"))
            assertEquals("s", archive.getString("session_id"))
            assertEquals("claude", archive.getString("agent"))
            assertEquals("/p.jsonl", archive.getString("source_path"))
        }
        assertFalse(wire(MultibotProtocol.Request.ArchiveSession("s", "claude", "/p.jsonl")).getBoolean("kill_process"))
        val restore = wire(MultibotProtocol.Request.UnarchiveSession("s"))
        assertEquals("unarchive_session", restore.getString("op"))
        assertEquals("s", restore.getString("session_id"))
        val list = wire(MultibotProtocol.Request.ListLifecycleSessions(100))
        assertEquals("list_lifecycle_sessions", list.getString("op"))
        assertEquals(100, list.getInt("limit"))
        assertEquals(MultibotProtocol.Event.SessionArchived("s", true), MultibotProtocol.decodeEvent("""{"event":"session_archived","session_id":"s","archived":true}"""))
        assertEquals(MultibotProtocol.Event.SessionArchived("s", false), MultibotProtocol.decodeEvent("""{"event":"session_archived","session_id":"s","archived":false}"""))
        assertEquals(summary(), (MultibotProtocol.decodeEvent("""{"event":"session_updated","session":$summaryJson}""") as MultibotProtocol.Event.SessionUpdated).session)
    }

    @Test fun idleParentKeepsItsWorkersAcrossProjectionAndCache(): Unit {
        val summary = summary()
        val session = summary.toTmuxSession("host")
        assertFalse(session.multibotWorking)
        assertEquals(listOf(SessionWorker(42, "Verifier", "MBRU-218", "/work", "codex", "gpt-6.1-sol", 900), SessionWorker(43, "Builder")), session.multibotSubworkers)
        assertEquals(summary.subworkers, session.toMultibotSummary().subworkers)
        assertEquals("Team", session.toMultibotSummary().workspace)
        assertFalse(session.toMultibotSummary().working)
        assertEquals(session, SessionCacheCodec.decode("host", SessionCacheCodec.encode(listOf(session))).single())
        assertTrue(SessionCacheCodec.decode("host", """[{"name":"legacy"}]""").single().multibotSubworkers.isEmpty())
        val busy = summary.copy(working = true).toTmuxSession("host")
        assertTrue(busy.multibotWorking)
        assertEquals(session.multibotSubworkers, busy.multibotSubworkers)
    }

    @Test fun richBlocksKeepBodyCleanAndRetainToolsDiffTodosImagesAndQuestions(): Unit {
        val page = MultibotProtocol.decodeEvent("""{"event":"history","session_id":"s","todos":[{"content":"Verify Wave 4 todos","status":"in_progress"}],"messages":[{"id":"m","role":"assistant","text":"Update config","todos":[{"content":"Verify Wave 4 todos","status":"in_progress"}],"blocks":[{"type":"tool_use","call_id":"edit","name":"Edit","summary":"Update config","detail":"config.json","status":"completed","output":"TOOL_OUTPUT_218","diff":{"path":"config.json","added":1,"removed":1,"lines":["+added","-removed"],"truncated_lines":2}},{"type":"image","url":"https://example.test/image.png","alt":"Remote image"},{"type":"image","local_path":"/tmp/image.png","alt":"Local image"},{"type":"question_prompt","prompt_id":"q","provider":"claude","questions":[{"question":"Continue?","header":"Review","options":[{"label":"Yes","description":"Continue the task"}]}]}]}]}""") as MultibotProtocol.Event.History
        val message = page.messages.single()
        val tool = message.blocks[0] as MultibotMessageBlock.ToolUse
        assertEquals("Edit", tool.name)
        assertEquals("Update config", tool.summary)
        assertEquals("completed", tool.status)
        assertEquals("config.json", tool.detail)
        assertEquals("TOOL_OUTPUT_218", tool.output)
        assertEquals(MultibotDiffBlock("config.json", 1, 1, listOf("+added", "-removed"), 2), tool.diff)
        assertEquals(MultibotMessageBlock.Image("https://example.test/image.png", null, "Remote image"), message.blocks[1])
        assertEquals(MultibotMessageBlock.Image(null, "/tmp/image.png", "Local image"), message.blocks[2])
        assertEquals("Continue?", (message.blocks[3] as MultibotMessageBlock.QuestionPrompt).questions.single().question)
        assertEquals(listOf(MultibotTodoItem("Verify Wave 4 todos", "in_progress")), page.todos)
        assertEquals(page.todos, message.todos)
        val projected = ChatHistory().applyMultibot("host", page).messages.single()
        assertEquals("Update config", projected.text)
        assertEquals(message, projected.multibot)
        val blank = page.copy(messages = listOf(message.copy(text = "")))
        assertEquals("", ChatHistory().applyMultibot("host", blank).messages.single().text)
    }

    @Test fun workspaceHintsNeverOverridePhoneAssignments(): Unit {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("workspaces", 0).edit().clear().commit()
        val store = WorkspaceStore(context)
        val session = summary().toTmuxSession("host")
        val manual = Workspace("manual", "Personal", "host", "/other")
        store.upsert(manual)
        var workspaces = store.discover(listOf(session))
        val hinted = workspaces.single { it.name == "Team" }
        assertEquals("host", hinted.hostId)
        assertEquals("/repo", hinted.remotePath)
        assertEquals(hinted.id, store.workspaceIdFor(session, workspaces))
        assertEquals(hinted.id, store.workspaceIdFor(session.copy(workspaceName = "TEAM"), workspaces))
        assertEquals(1, store.discover(listOf(session.copy(workspaceName = "team"))).count { it.name.equals("Team", true) })
        store.assign(session, manual.id)
        val changed = session.copy(workspaceName = "Server reassignment", workingDirectory = "/new")
        workspaces = store.discover(listOf(changed))
        assertEquals(manual.id, store.workspaceIdFor(changed, workspaces))
        store.assign(session, WorkspaceStore.OTHER_WORKSPACE_ID)
        assertEquals(WorkspaceStore.OTHER_WORKSPACE_ID, store.workspaceIdFor(changed, workspaces))
        val otherHost = session.copy(hostId = "other")
        val acrossHosts = store.discover(listOf(session, otherHost))
        assertNotEquals(hinted.id, store.workspaceIdFor(otherHost, acrossHosts))
    }

    @Test fun connectionReturnsLifecycleResultsAndPublishesMutationEvents(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("host", { transport }, 5_000)
        val session = summary().toTmuxSession("host")
        try {
            val listing = async { connection.listLifecycleSessions() }
            assertEquals(100, transport.next("list_lifecycle_sessions").getInt("limit"))
            transport.emit("""{"event":"sessions","sessions":[$summaryJson]}""")
            assertEquals(listOf(summary()), listing.await())
            val update = async(start = CoroutineStart.UNDISPATCHED) { connection.directory.first() }
            val rename = async { connection.renameSession(session, "Renamed Wave 4") }
            val request = transport.next("rename_session")
            assertEquals("Renamed Wave 4", request.getString("title"))
            assertEquals("/p.jsonl", request.getString("source_path"))
            val renamed = JSONObject(summaryJson).put("title", "Renamed Wave 4")
            transport.emit("""{"event":"session_updated","session":$renamed}""")
            assertEquals("Renamed Wave 4", rename.await().session.title)
            assertEquals(rename.await(), withTimeout(5_000) { update.await() })
            for (kill in listOf(false, true)) {
                val archiveEvent = async(start = CoroutineStart.UNDISPATCHED) { connection.directory.first() }
                val archive = async { connection.archiveSession(session, killProcess = kill) }
                assertEquals(kill, transport.next("archive_session").getBoolean("kill_process"))
                transport.emit("""{"event":"session_archived","session_id":"s","archived":true}""")
                assertEquals(MultibotProtocol.Event.SessionArchived("s", true), archive.await())
                assertEquals(archive.await(), withTimeout(5_000) { archiveEvent.await() })
                val restoreEvent = async(start = CoroutineStart.UNDISPATCHED) { connection.directory.first() }
                val restore = async { connection.unarchiveSession("s") }
                assertEquals("s", transport.next("unarchive_session").getString("session_id"))
                transport.emit("""{"event":"session_archived","session_id":"s","archived":false}""")
                assertEquals(MultibotProtocol.Event.SessionArchived("s", false), restore.await())
                assertEquals(restore.await(), withTimeout(5_000) { restoreEvent.await() })
            }
            Unit
        } finally { connection.close() }
    }

    @Test fun setProactiveReturnsTheSavedScheduleOrTheDaemonError(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("host", { transport }, 5_000)
        val session = summary().toTmuxSession("host")
        try {
            val saved = MultibotProactiveConfig(true, 30, "Watch CI", nextRunMs = 9L)
            val enable = async { connection.setProactive(session, MultibotProactiveConfig(true, 30, "Watch CI"), runNow = true) }
            assertTrue(transport.next("set_session_proactive").getBoolean("run_now"))
            transport.emit(JSONObject().put("event", "session_updated").put("session", JSONObject(summaryJson).put("proactive", saved.toWireJson())).toString())
            assertEquals(saved, enable.await().session.proactive)
            val rejected = async { runCatching { connection.setProactive(session, null) } }
            assertFalse(transport.next("set_session_proactive").has("proactive"))
            transport.emit("""{"event":"error","code":"proactive_failed","message":"disk full"}""")
            assertEquals("disk full", (rejected.await().exceptionOrNull() as MultibotProtocol.DaemonError).message)
        } finally { connection.close() }
    }

    private class Transport : MultibotTransport {
        override val stdout = Channel<ByteArray>(32)
        override val stderr = Channel<ByteArray>(32)
        private val requests = Channel<JSONObject>(32)
        override suspend fun write(bytes: ByteArray) {
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            requests.send(request)
            if (request.getString("op") == "hello") emit("""{"event":"hello_ack","protocol_version":1,"daemon_version":"test","hostname":"test","pid":1}""")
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
