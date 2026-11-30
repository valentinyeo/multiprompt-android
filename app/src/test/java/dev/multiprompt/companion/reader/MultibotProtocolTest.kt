package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.model.MultibotHarness
import dev.multiprompt.companion.model.AgentHarness
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MultibotProtocolTest {
    private fun event(json: String) = MultibotProtocol.decodeEvent(json)

    @Test fun serdeHelloAndOptionalFields() {
        val ack = event("""{"event":"hello_ack","protocol_version":1,"daemon_version":"0.1.0","hostname":"vps","pid":99}""") as MultibotProtocol.Event.HelloAck
        assertEquals("", ack.binaryHash)
        assertTrue(MultibotProtocol.validateHelloAck(ack).isSuccess)
        val failure = MultibotProtocol.validateHelloAck(ack.copy(protocolVersion = 2)).exceptionOrNull()
        assertTrue(failure is MultibotProtocol.IncompatibleProtocol)
        assertTrue(failure!!.message!!.contains("incompatible"))
        assertEquals(MultibotProtocol.Event.Pong(1, 42), event("""{"event":"pong","nonce":1,"server_time_ms":42,"future":true}"""))
        assertEquals(MultibotProtocol.Event.Unknown("new_event"), event("""{"event":"new_event","payload":{"future":true}}"""))
        assertEquals(MultibotProtocol.Event.Error("watch_failed", "not found"), event("""{"event":"error","code":"watch_failed","message":"not found"}"""))
    }

    @Test fun serdeSessionsAndAllSixAgents() {
        val expected = listOf(AgentKind.CLAUDE, AgentKind.ANTIGRAVITY, AgentKind.CODEX, AgentKind.PI, AgentKind.CURSOR, AgentKind.OTHER)
        val agents = listOf("claude", "antigravity", "codex", "pi", "cursor", "shell")
        val summaries = agents.map { agent ->
            """{"id":"$agent","agent":"$agent","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1234567,"working":true,"last_assistant_id":"m1","last_assistant_ms":1222333,"last_assistant_preview":"reply","workspace":"Work","needs_attention":true,"future":{}}"""
        }
        val sessions = (event("""{"event":"sessions","sessions":[${summaries.joinToString(",")}]}""") as MultibotProtocol.Event.Sessions).sessions
        sessions.forEachIndexed { index, summary ->
            val session = summary.toTmuxSession("host-one")
            assertEquals(expected[index], session.agent)
            assertEquals(1234L, session.lastActivityEpochSeconds)
            assertEquals(1222L, session.replyAtEpochSeconds)
            assertEquals("/repo", session.workingDirectory)
            assertEquals("Work", session.workspaceName)
            assertEquals("reply", session.preview)
            assertEquals(summary.id, session.name)
            assertEquals("demo", session.displayName)
            assertEquals(false, session.replyWaiting)
            assertTrue(session.multibotWorking)
            assertTrue(session.multibotNeedsAttention)
            assertEquals("demo", session.copy(accountName = "demo").displayName)
        }
        assertEquals(AgentKind.OTHER, AgentKind.fromMultibotWire("future"))
        val legacy = event("""{"event":"sessions","sessions":[{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":true}]}""") as MultibotProtocol.Event.Sessions
        assertTrue(legacy.sessions.single().subworkers.isEmpty())
        assertNull(legacy.sessions.single().lastAssistantMs)
        assertEquals(AgentKind.OTHER, sessions.last().toTmuxSession("a").copy(title = "Claude Code", paneCommand = "claude").agent)
        assertEquals("shell", sessions.last().copy(title = "").toTmuxSession("a").displayName)
        val updated = event("""{"event":"session_updated","session":${summaries.first()}}""") as MultibotProtocol.Event.SessionUpdated
        assertEquals(sessions.first(), updated.session)
        assertEquals(MultibotProtocol.Event.SessionArchived("s1", true), event("""{"event":"session_archived","session_id":"s1","archived":true}"""))
    }

    @Test fun serdeHistoryAndRichBlocksRetainMetadata() {
        val minimal = event("""{"event":"history","session_id":"s1","messages":[{"id":"m1","role":"user","text":"hello","timestamp_ms":100}]}""") as MultibotProtocol.Event.History
        assertNull(minimal.oldestOffset)
        assertFalse(minimal.hasMore)
        val append = event("""{"event":"history_append","session_id":"s1","messages":[{"id":"m2","role":"assistant","text":"ok","timestamp_ms":200}]}""") as MultibotProtocol.Event.HistoryAppend
        assertNull(append.working)
        assertEquals("ok", append.messages.single().text)
        val rich = event("""{"event":"history","session_id":"s1","oldest_offset":0,"latest_offset":512,"has_more":true,"file_size":2048,"file_mtime_ms":123456,"probe_sha256":"abc123","todos":[{"content":"Ship","status":"in_progress"}],"messages":[{"id":"m-rich","role":"assistant","text":"Summary","timestamp_ms":123456,"source_byte_range":[10,420],"quoted_message_id":"m-prev","blocks":[{"type":"text","text":"Here is the diff"},{"type":"tool_use","call_id":"call_1","name":"Edit","summary":"Edit src/lib.rs","detail":"replace line 1","status":"completed","diff":{"path":"src/lib.rs","added":2,"removed":1,"lines":["-old","+new1","+new2"],"truncated_lines":0},"output":"ok"},{"type":"image","url":"https://example.com/img.png","local_path":"/tmp/img.png","alt":"screenshot"},{"type":"question_prompt","prompt_id":"q1","provider":"claude","questions":[{"question":"Pick one","header":"Mode","multiSelect":true,"options":[{"label":"Fast","description":"Quick path"}]}]},{"type":"future_block","value":42}]}]}""") as MultibotProtocol.Event.History
        assertEquals(0L, rich.oldestOffset)
        assertEquals(512L, rich.latestOffset)
        assertEquals(2048L, rich.fileSize)
        assertEquals(123456L, rich.fileMtimeMs)
        assertEquals("abc123", rich.probeSha256)
        val message = rich.messages.single()
        assertEquals(10L to 420L, message.sourceByteRange)
        assertEquals("m-prev", message.quotedMessageId)
        assertEquals(2, (message.blocks[1] as MultibotMessageBlock.ToolUse).diff!!.added)
        assertTrue((message.blocks[3] as MultibotMessageBlock.QuestionPrompt).questions.single().multiSelect)
        assertTrue((message.blocks.last() as MultibotMessageBlock.Unknown).json.contains("42"))
        assertEquals("in_progress", rich.todos.single().status)
    }

    @Test fun requestWireShapesAndEscaping() {
        val requests = listOf(
            MultibotProtocol.Request.Hello("v\n1") to "hello",
            MultibotProtocol.Request.Ping(1) to "ping",
            MultibotProtocol.Request.ListSessions() to "list_sessions",
            MultibotProtocol.Request.ListLifecycleSessions() to "list_lifecycle_sessions",
            MultibotProtocol.Request.WatchDirectory to "watch_directory",
            MultibotProtocol.Request.UnwatchDirectory to "unwatch_directory",
            MultibotProtocol.Request.ReadHistory("s1", "/p.jsonl", "claude", 50, 1024, 524288, "deadbeef") to "read_history",
            MultibotProtocol.Request.WatchSession("s1", "/p.jsonl", "codex") to "watch_session",
            MultibotProtocol.Request.UnwatchSession("s1") to "unwatch_session",
        )
        requests.forEach { (request, op) ->
            val line = MultibotProtocol.encodeRequest(request)
            assertEquals(1, line.count { it == '\n' })
            assertTrue(line.endsWith('\n'))
            assertEquals(op, JSONObject(line).getString("op"))
        }
        val read = JSONObject(MultibotProtocol.encodeRequest(requests[6].first))
        assertEquals(1024L, read.getLong("before_offset"))
        assertEquals("deadbeef", read.getString("known_probe"))
        val optional = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.ReadHistory("s", "/p", "pi")))
        assertFalse(optional.has("known_probe"))
        assertFalse(optional.has("before_offset"))
    }

    @Test fun waveTwoRequestsMatchTheRustWireShapes() {
        val options = MultibotSessionOptions(model = "opus", effort = "high", permission = "auto")
        val cases = listOf(
            MultibotProtocol.Request.SendPrompt("c-1", "s1", "claude", "/repo with space", "Hello\nthere", options) to "send_prompt",
            MultibotProtocol.Request.SteerSession("s1", "codex", null, "Steer") to "steer_session",
            MultibotProtocol.Request.CancelQueuedPrompt("s1", "q-1") to "cancel_queued_prompt",
            MultibotProtocol.Request.InterruptSession("s1", "antigravity") to "interrupt_session",
            MultibotProtocol.Request.SpawnSession("pi", "/srv/My Projects/api", "API", "First turn", options) to "spawn_session",
        )
        cases.forEach { (request, op) -> assertEquals(op, JSONObject(MultibotProtocol.encodeRequest(request)).getString("op")) }

        val send = JSONObject(MultibotProtocol.encodeRequest(cases[0].first))
        assertEquals("c-1", send.getString("client_request_id"))
        assertEquals("s1", send.getString("session_id"))
        assertEquals("claude", send.getString("agent"))
        assertEquals("/repo with space", send.getString("cwd"))
        assertEquals("Hello\nthere", send.getString("text"))
        assertEquals("opus", send.getJSONObject("options").getString("model"))
        assertEquals("high", send.getJSONObject("options").getString("effort"))
        assertEquals("auto", send.getJSONObject("options").getString("permission"))

        val plain = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SendPrompt("c-2", "s1", "pi", null, "Hi")))
        assertTrue(plain.isNull("cwd"))
        assertFalse(plain.has("options"))

        val empty = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SteerSession("s1", "pi", null, "Hi", MultibotSessionOptions())))
        assertFalse(empty.has("options"))

        val spawn = JSONObject(MultibotProtocol.encodeRequest(cases[4].first))
        assertEquals("/srv/My Projects/api", spawn.getString("cwd"))
        assertEquals("API", spawn.getString("title"))
        assertEquals("First turn", spawn.getString("initial_prompt"))
        assertTrue(MultibotSessionOptions().isEmpty)
        assertFalse(options.isEmpty)
    }

    @Test fun waveTwoEventsRoundTripIncludingEmptyOptionals() {
        val accepted = event("""{"event":"send_accepted","queue_id":"q-1","client_request_id":"c-1","session_id":"s1","detail":"queued behind active turn"}""") as MultibotProtocol.Event.SendAccepted
        assertEquals("q-1", accepted.queueId)
        assertEquals("c-1", accepted.clientRequestId)
        assertEquals("s1", accepted.sessionId)
        assertEquals("queued behind active turn", accepted.detail)
        val immediate = event("""{"event":"send_accepted","session_id":"s1","detail":"dispatched claude (pid 7)"}""") as MultibotProtocol.Event.SendAccepted
        assertNull(immediate.queueId)
        assertNull(immediate.clientRequestId)

        listOf("queued", "sent", "canceled", "failed").forEach { status ->
            assertEquals(MultibotProtocol.Event.PromptStatus("s1", "q-1", status, ""),
                event("""{"event":"prompt_status","session_id":"s1","message_id":"q-1","status":"$status"}"""))
        }
        val failed = event("""{"event":"prompt_status","session_id":"s1","message_id":"q-1","status":"failed","detail":"agent exited with 1: no API key"}""") as MultibotProtocol.Event.PromptStatus
        assertEquals("agent exited with 1: no API key", failed.detail)

        assertEquals(MultibotProtocol.Event.SessionInterrupted("s1", true, ""), event("""{"event":"session_interrupted","session_id":"s1","ok":true}"""))
        val stopped = event("""{"event":"session_interrupted","session_id":"s1","ok":false,"detail":"No active turn to stop"}""") as MultibotProtocol.Event.SessionInterrupted
        assertFalse(stopped.ok)
        assertEquals("No active turn to stop", stopped.detail)

        val spawned = event("""{"event":"session_spawned","session":{"id":"new","agent":"antigravity","title":"API","cwd":"/srv/My Projects/api","source_path":"/p.jsonl","updated_at_ms":1000,"working":true}}""") as MultibotProtocol.Event.SessionSpawned
        assertEquals("new", spawned.session.id)
        assertEquals("antigravity", spawned.session.agent)
        assertEquals("/srv/My Projects/api", spawned.session.cwd)
        assertEquals(AgentKind.ANTIGRAVITY, spawned.session.toTmuxSession("h").agent)
        assertTrue(spawned.session.toTmuxSession("h").multibotWorking)
    }

    @Test fun daemonErrorsStayDistinctFromTransportFailures() {
        val rejection = MultibotProtocol.DaemonError("send_failed", "Session is archived; unarchive it before sending")
        assertTrue(rejection is Exception)
        assertEquals("send_failed", rejection.code)
        assertEquals("Session is archived; unarchive it before sending", rejection.message)
        assertEquals("Multibot daemon: Session is archived; unarchive it before sending (send_failed)", rejection.toString())
        assertFalse(MultibotProtocol.UNKNOWN_DELIVERY == rejection.message)
    }

    @Test fun everyMultibotHarnessMapsToARustAgent() {
        assertEquals(listOf(AgentHarness.CLAUDE, AgentHarness.ANTIGRAVITY, AgentHarness.CODEX, AgentHarness.PI, AgentHarness.CURSOR, AgentHarness.SHELL),
            MultibotHarness.choices(multibot = true))
        assertEquals(AgentHarness.entries, MultibotHarness.choices(multibot = false))
        assertEquals("antigravity", MultibotHarness.wire(AgentHarness.ANTIGRAVITY))
        assertEquals("shell", MultibotHarness.wire(AgentHarness.SHELL))
        assertEquals("claude", MultibotHarness.wire(AgentHarness.CLAUDE))
        assertNull(MultibotHarness.wire(AgentHarness.HAX))
        assertNull(MultibotHarness.wire(AgentHarness.KIMI))
        assertFalse(MultibotHarness.offered(AgentHarness.HAX, multibot = true))
        assertTrue(MultibotHarness.offered(AgentHarness.CLAUDE, multibot = true))
        assertTrue(MultibotHarness.offered(AgentHarness.HAX, multibot = false))
        assertTrue(MultibotHarness.unsupported(AgentHarness.HAX).startsWith("Hax is not available on a Multibot host"))
    }

    @Test fun framesBytesNotCharactersAndBoundsIncompleteLines() {
        val bytes = "{\"event\":\"é\"}\r\n{\"event\":\"two\"}\n".toByteArray()
        val framer = LineAccumulator()
        val lines = bytes.flatMap { framer.append(byteArrayOf(it)) }
        framer.finish()
        assertEquals(listOf("{\"event\":\"é\"}", "{\"event\":\"two\"}"), lines)
        assertEquals(lines, LineAccumulator().append(bytes))
        assertThrows(IllegalArgumentException::class.java) { LineAccumulator(3).append("four".toByteArray()) }
        val incomplete = LineAccumulator()
        incomplete.append("partial".toByteArray())
        assertThrows(IllegalArgumentException::class.java) { incomplete.finish() }
    }
}
