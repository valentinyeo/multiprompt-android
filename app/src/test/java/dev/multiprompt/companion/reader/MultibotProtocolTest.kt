package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.model.BoardPulse
import dev.multiprompt.companion.model.MultibotHarness
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.proactiveDescription
import dev.multiprompt.companion.model.proactiveNotice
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

    @Test fun voiceTurnOmitsMissingOptionsAndIncludesProvidedOnes() {
        val bare = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.VoiceTurn("voice-1", "s1", "Status?")))
        assertEquals("voice_turn", bare.getString("op"))
        for (field in listOf("cwd", "model", "effort", "images")) assertFalse(field, bare.has(field))

        val blankFolder = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.VoiceTurn("voice-2", "s1", "Status?", cwd = " ")))
        assertFalse(blankFolder.has("cwd"))

        val full = JSONObject(
            MultibotProtocol.encodeRequest(
                MultibotProtocol.Request.VoiceTurn("voice-3", "s1", "Status?", cwd = "/repo", model = "opus", effort = "medium")
            )
        )
        assertEquals("/repo", full.getString("cwd"))
        assertEquals("opus", full.getString("model"))
        assertEquals("medium", full.getString("effort"))
    }

    @Test fun voiceTurnEncodesImagesWithLabelsOnlyWhenSet() {
        val images = listOf(
            MultibotVoiceTurnImage("image/png", "iVBORw0KGgo=", "screenshot pasted in composer"),
            MultibotVoiceTurnImage("image/jpeg", "/9j/"),
        )
        val json = JSONObject(
            MultibotProtocol.encodeRequest(MultibotProtocol.Request.VoiceTurn("voice-4", "s1", "What is on screen?", images = images))
        )
        val encoded = json.getJSONArray("images")
        assertEquals(2, encoded.length())
        val labelled = encoded.getJSONObject(0)
        assertEquals("image/png", labelled.getString("media_type"))
        assertEquals("iVBORw0KGgo=", labelled.getString("data_base64"))
        assertEquals("screenshot pasted in composer", labelled.getString("label"))
        val plain = encoded.getJSONObject(1)
        assertEquals("image/jpeg", plain.getString("media_type"))
        assertEquals("/9j/", plain.getString("data_base64"))
        assertFalse(plain.has("label"))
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
            assertEquals(1234567L, session.multibotUpdatedAtMs)
            assertEquals(false, session.replyWaiting)
            assertTrue(session.multibotWorking)
            assertTrue(session.multibotNeedsAttention)
            assertEquals("demo", session.copy(accountName = "demo").displayName)
        }
        assertEquals(AgentKind.OTHER, AgentKind.fromMultibotWire("future"))
        val legacy = event("""{"event":"sessions","sessions":[{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":true}]}""") as MultibotProtocol.Event.Sessions
        assertTrue(legacy.sessions.single().subworkers.isEmpty())
        assertNull(legacy.sessions.single().lastAssistantMs)
        assertEquals(1000L, legacy.sessions.single().toTmuxSession("host-one").multibotUpdatedAtMs)
        assertEquals(
            4_000_000L,
            MultibotSessionSummary("s", "claude", "t", "/repo", "/p.jsonl", 1000, false, lastAssistantMs = 4_000_000).toTmuxSession("h").multibotUpdatedAtMs,
        )
        assertEquals(AgentKind.OTHER, sessions.last().toTmuxSession("a").copy(title = "Claude Code", paneCommand = "claude").agent)
        assertEquals("shell", sessions.last().copy(title = "").toTmuxSession("a").displayName)
        val updated = event("""{"event":"session_updated","session":${summaries.first()}}""") as MultibotProtocol.Event.SessionUpdated
        assertEquals(sessions.first(), updated.session)
        assertEquals(MultibotProtocol.Event.SessionArchived("s1", true), event("""{"event":"session_archived","session_id":"s1","archived":true}"""))
    }

    @Test fun encodesRepoFaviconRequestAndDecodesTheResponse() {
        val line = MultibotProtocol.encodeRequest(MultibotProtocol.Request.GetRepoFavicon("/repo/app"))
        assertEquals(1, line.count { it == '\n' })
        val request = JSONObject(line)
        assertEquals("get_repo_favicon", request.getString("op"))
        assertEquals("/repo/app", request.getString("cwd"))
        val hash = "a".repeat(64)
        val favicon = event("""{"event":"repo_favicon","cwd":"/repo/app","hash":"$hash","ext":"svg","data_base64":"PHN2Zz48L3N2Zz4="}""")
        assertEquals(MultibotProtocol.Event.RepoFavicon("/repo/app", hash, "svg", "PHN2Zz48L3N2Zz4="), favicon)
        val empty = event("""{"event":"repo_favicon","cwd":"/repo/app","hash":null,"ext":null,"data_base64":null}""")
        assertEquals(MultibotProtocol.Event.RepoFavicon("/repo/app", null, null, null), empty)
    }

    @Test fun sessionSummaryCarriesTheRepoFaviconHashEverywhere() {
        val hash = "b".repeat(64)
        val withHash = """{"event":"sessions","sessions":[{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":true,"repo_favicon_hash":"$hash"}]}"""
        val summary = (event(withHash) as MultibotProtocol.Event.Sessions).sessions.single()
        assertEquals(hash, summary.repoFaviconHash)
        val session = summary.toTmuxSession("host-one")
        assertEquals(hash, session.multibotRepoFaviconHash)
        assertEquals(hash, session.toMultibotSummary().repoFaviconHash)
        val withoutHash = """{"event":"sessions","sessions":[{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":true}]}"""
        assertNull((event(withoutHash) as MultibotProtocol.Event.Sessions).sessions.single().repoFaviconHash)
        assertNull((event(withoutHash) as MultibotProtocol.Event.Sessions).sessions.single().toTmuxSession("h").multibotRepoFaviconHash)
        val switched = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SwitchHarness(
            summary, MultibotHarnessChoice("codex", "gpt", "Codex"), MultibotHandoverContext(emptyList()),
        )))
        assertEquals(hash, switched.getJSONObject("session").getString("repo_favicon_hash"))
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
            MultibotProtocol.Request.ForceSendQueuedPrompt("s1", "q-1") to "force_send_queued_prompt",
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

        val spawn = JSONObject(MultibotProtocol.encodeRequest(cases.last().first))
        assertEquals("/srv/My Projects/api", spawn.getString("cwd"))
        assertEquals("API", spawn.getString("title"))
        assertEquals("First turn", spawn.getString("initial_prompt"))
        assertTrue(MultibotSessionOptions().isEmpty)
        assertFalse(options.isEmpty)
    }

    @Test fun forceSendQueuedPromptMatchesTheRustWireShape() {
        val line = MultibotProtocol.encodeRequest(MultibotProtocol.Request.ForceSendQueuedPrompt("s1", "q-9"))
        val json = JSONObject(line)
        assertEquals("force_send_queued_prompt", json.getString("op"))
        assertEquals("s1", json.getString("session_id"))
        assertEquals("q-9", json.getString("message_id"))
        assertEquals(3, json.length())
        assertTrue(line.endsWith("\n"))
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

        listOf("queued", "sent", "forcing", "canceled", "failed").forEach { status ->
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

    @Test fun waveThreeCommandAndHarnessEventsRoundTrip(): Unit {
        val commands = event("""{"event":"commands","agent":"claude","cwd":"/repo","items":[{"name":"compact","description":"Compact context","trigger":"/","source":"builtin","opens_in_terminal":false},{"name":"review","description":"Review the diff","trigger":"${'$'}","source":"skill"},{"name":"plan","trigger":"/"},{"name":"setup","opens_in_terminal":true}]}""") as MultibotProtocol.Event.Commands
        assertEquals("claude", commands.agent)
        assertEquals("/repo", commands.cwd)
        assertEquals(
            listOf(
                MultibotSlashCommand("compact", "Compact context", "/", "builtin", false),
                MultibotSlashCommand("review", "Review the diff", "${'$'}", "skill", false),
                MultibotSlashCommand("plan", "", "/", "", false),
                MultibotSlashCommand("setup", "", "/", "", true),
            ),
            commands.items,
        )
        val noCwd = event("""{"event":"commands","agent":"pi","items":[]}""") as MultibotProtocol.Event.Commands
        assertNull(noCwd.cwd)
        assertTrue(noCwd.items.isEmpty())

        val harnesses = event("""{"event":"harnesses","choices":[{"agent":"claude","label":"Claude"},{"agent":"pi","model":"pi-35","label":"Pi 3.5"},{"agent":"codex","model":null,"label":"Codex"}]}""") as MultibotProtocol.Event.Harnesses
        assertEquals(
            listOf(
                MultibotHarnessChoice("claude", null, "Claude"),
                MultibotHarnessChoice("pi", "pi-35", "Pi 3.5"),
                MultibotHarnessChoice("codex", null, "Codex"),
            ),
            harnesses.choices,
        )
        assertTrue(harnesses.models.isEmpty())
    }

    @Test fun harnessesEventCarriesTheLiveModelsEveryProviderOffers(): Unit {
        val harnesses = event(
            """{"event":"harnesses","choices":[{"agent":"claude","label":"Claude"}],"models":[""" +
                """{"agent":"codex","id":"gpt-6.2-sol","label":"GPT-6.2-Sol"},""" +
                """{"agent":"claude","id":"claude-opus-5-5","label":"Opus 5.5"},""" +
                """{"agent":"antigravity","id":"gemini-4-neon","label":"Gemini 4 Neon"},""" +
                """{"agent":"pi","id":"pi-35","label":"Pi 3.5"},""" +
                """{"agent":"pi","id":"pi-5"}]}""",
        ) as MultibotProtocol.Event.Harnesses
        assertEquals(
            listOf(
                MultibotModelChoice("codex", "gpt-6.2-sol", "GPT-6.2-Sol"),
                MultibotModelChoice("claude", "claude-opus-5-5", "Opus 5.5"),
                MultibotModelChoice("antigravity", "gemini-4-neon", "Gemini 4 Neon"),
                MultibotModelChoice("pi", "pi-35", "Pi 3.5"),
                MultibotModelChoice("pi", "pi-5", "pi-5"),
            ),
            harnesses.models,
        )
        assertEquals(listOf(MultibotHarnessChoice("claude", null, "Claude")), harnesses.choices)
    }

    @Test fun harnessesEventCarriesInstalledAndLatestCliVersions(): Unit {
        val harnesses = event(
            """{"event":"harnesses","choices":[],"cli_versions":{""" +
                """"claude":{"installed":"2.1.358"},""" +
                """"codex":{"installed":"0.160.0","latest":"0.180.0"},""" +
                """"antigravity":{"installed":"1.6.4","latest":null},""" +
                """"pi":{"installed":" "},"cursor":{"installed":null},"shell":"broken"}}""",
        ) as MultibotProtocol.Event.Harnesses
        assertEquals(
            mapOf(
                "claude" to MultibotCliVersionInfo("2.1.358"),
                "codex" to MultibotCliVersionInfo("0.160.0", "0.180.0"),
                "antigravity" to MultibotCliVersionInfo("1.6.4"),
            ),
            harnesses.cliVersions,
        )
    }

    @Test fun aLegacyHarnessesEventHasNoCliVersions(): Unit {
        val harnesses = event("""{"event":"harnesses","choices":[{"agent":"claude","label":"Claude"}]}""") as MultibotProtocol.Event.Harnesses
        assertEquals(1, harnesses.choices.size)
        assertTrue(harnesses.cliVersions.isEmpty())
    }

    @Test fun harnessesModelsCarryTheHostDefaultFlag(): Unit {
        val harnesses = event(
            """{"event":"harnesses","choices":[],"models":[""" +
                """{"agent":"codex","id":"gpt-6.1-sol","label":"GPT-6.1 Sol","is_default":true},""" +
                """{"agent":"codex","id":"gpt-6.3-astra","label":"GPT-6.3 Astra"}]}""",
        ) as MultibotProtocol.Event.Harnesses
        assertEquals(
            listOf(
                MultibotModelChoice("codex", "gpt-6.1-sol", "GPT-6.1 Sol", isDefault = true),
                MultibotModelChoice("codex", "gpt-6.3-astra", "GPT-6.3 Astra"),
            ),
            harnesses.models,
        )
        assertTrue(harnesses.models.first().isDefault)
        assertFalse(harnesses.models.last().isDefault)
    }

    @Test fun waveThreeSwitchAndCrossSessionRequestsMatchTheRustWire(): Unit {
        val summary = MultibotSessionSummary(
            id = "s1", agent = "antigravity", title = "My chat", cwd = "/repo", sourcePath = "/p.jsonl",
            updatedAtMs = 1000, working = false, workspace = "Work", model = "gemini-4-neon", effort = "high",
            needsAttention = true, todosDone = 1, todosTotal = 3,
            subworkers = listOf(MultibotSubworker(42, "worker", "MBRU-1", "/repo", "codex", "gpt", 5L)),
        )
        val request = MultibotProtocol.Request.SwitchHarness(
            summary,
            MultibotHarnessChoice("claude", null, "Claude"),
            MultibotHandoverContext(listOf(MultibotHandoverTurn("user", "hello"), MultibotHandoverTurn("assistant", "hi"))),
        )
        val json = JSONObject(MultibotProtocol.encodeRequest(request))
        assertEquals("switch_harness", json.getString("op"))
        val session = json.getJSONObject("session")
        assertEquals("s1", session.getString("id"))
        assertEquals("antigravity", session.getString("agent"))
        assertEquals("My chat", session.getString("title"))
        assertEquals("/repo", session.getString("cwd"))
        assertEquals("/p.jsonl", session.getString("source_path"))
        assertEquals(1000L, session.getLong("updated_at_ms"))
        assertFalse(session.getBoolean("working"))
        assertTrue(session.getBoolean("needs_attention"))
        assertEquals("Work", session.getString("workspace"))
        assertEquals("gemini-4-neon", session.getString("model"))
        assertEquals("high", session.getString("effort"))
        assertEquals(1, session.getInt("todos_done"))
        assertEquals(3, session.getInt("todos_total"))
        val worker = session.getJSONArray("subworkers").getJSONObject(0)
        assertEquals(42, worker.getInt("pid"))
        assertEquals("worker", worker.getString("label"))
        assertEquals("MBRU-1", worker.getString("ticket"))
        val target = json.getJSONObject("target")
        assertEquals("claude", target.getString("agent"))
        assertTrue(target.isNull("model"))
        assertEquals("Claude", target.getString("label"))
        val turns = json.getJSONObject("context").getJSONArray("turns")
        assertEquals(2, turns.length())
        assertEquals("user", turns.getJSONObject(0).getString("role"))
        assertEquals("hi", turns.getJSONObject(1).getString("text"))

        val cross = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SendCrossSession("from-1", "to-9", "Look @Chat")))
        assertEquals("send_cross_session", cross.getString("op"))
        assertEquals("from-1", cross.getString("from_session_id"))
        assertEquals("to-9", cross.getString("target_session_id"))
        assertEquals("Look @Chat", cross.getString("text"))

        val listCommands = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.ListCommands("codex", "/repo x")))
        assertEquals("list_commands", listCommands.getString("op"))
        assertEquals("codex", listCommands.getString("agent"))
        assertEquals("/repo x", listCommands.getString("cwd"))
        val noCwd = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.ListCommands("pi", null)))
        assertTrue(noCwd.isNull("cwd"))
        assertEquals("list_harnesses", JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.ListHarnesses)).getString("op"))
    }

    @Test fun handoverContextKeepsTheLastTurnsWithinTheRustCaps(): Unit {
        val messages = (0 until 100).map { index -> MultibotMessage("m$index", "user", "$index ${"é".repeat(5000)}") }
        val context = MultibotHandoverContext.fromMessages(messages)
        assertTrue(context.turns.size <= 24)
        assertTrue(context.turns.sumOf { it.text.length } <= 16_000)
        assertEquals("99 ", context.turns.last().text.take(3))
        val ordered = MultibotHandoverContext.fromMessages(
            listOf(
                MultibotMessage("1", "user", "first"),
                MultibotMessage("2", "tool", "skip"),
                MultibotMessage("3", "system", "skip"),
                MultibotMessage("4", "assistant", "second"),
                MultibotMessage("5", "user", "third"),
            ),
        )
        assertEquals(listOf("first", "second", "third"), ordered.turns.map { it.text })
        assertEquals(listOf("user", "assistant", "user"), ordered.turns.map { it.role })
        val big = listOf(MultibotMessage("1", "assistant", "x".repeat(5000)))
        assertEquals(4000, MultibotHandoverContext.fromMessages(big).turns.single().text.length)
        val blocks = listOf(
            MultibotMessage("1", "assistant", "", blocks = listOf(MultibotMessageBlock.Text("a"), MultibotMessageBlock.Text("b"))),
        )
        assertEquals("a\nb", MultibotHandoverContext.fromMessages(blocks).turns.single().text)
        assertTrue(MultibotHandoverContext.fromMessages(listOf(MultibotMessage("1", "user", ""))).turns.isEmpty())
        assertEquals(24, MultibotHandoverContext.MAX_TURNS)
        assertEquals(4_000, MultibotHandoverContext.MAX_TURN_CHARS)
        assertEquals(16_000, MultibotHandoverContext.MAX_TOTAL_CHARS)
    }

    @Test fun hostPermissionPolicyRoundTripsAndDefaultsWhenOmitted() {
        val enforced = """{"event":"sessions","sessions":[{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false,"effective_permission":"ask","full_access_disabled":true}]}"""
        val summary = (event(enforced) as MultibotProtocol.Event.Sessions).sessions.single()
        assertEquals("ask", summary.effectivePermission)
        assertTrue(summary.fullAccessDisabled)
        val session = summary.toTmuxSession("h")
        assertEquals("ask", session.multibotEffectivePermission)
        assertTrue(session.multibotFullAccessDisabled)
        assertEquals("ask", session.toMultibotSummary().effectivePermission)
        assertTrue(session.toMultibotSummary().fullAccessDisabled)
        val switched = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SwitchHarness(
            summary, MultibotHarnessChoice("codex", null, "Codex"), MultibotHandoverContext(emptyList()),
        ))).getJSONObject("session")
        assertEquals("ask", switched.getString("effective_permission"))
        assertTrue(switched.getBoolean("full_access_disabled"))

        val updated = event("""{"event":"session_updated","session":{"id":"s1","agent":"claude","title":"demo","cwd":null,"source_path":"/p.jsonl","updated_at_ms":1000,"working":false,"effective_permission":null,"full_access_disabled":false}}""") as MultibotProtocol.Event.SessionUpdated
        assertNull(updated.session.effectivePermission)
        assertFalse(updated.session.fullAccessDisabled)

        val older = """{"event":"sessions","sessions":[{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false}]}"""
        val legacy = (event(older) as MultibotProtocol.Event.Sessions).sessions.single()
        assertNull(legacy.effectivePermission)
        assertFalse(legacy.fullAccessDisabled)
        assertNull(legacy.toTmuxSession("h").multibotEffectivePermission)
        assertFalse(legacy.toTmuxSession("h").multibotFullAccessDisabled)
        val legacyWire = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SwitchHarness(
            legacy, MultibotHarnessChoice("codex", null, "Codex"), MultibotHandoverContext(emptyList()),
        ))).getJSONObject("session")
        assertFalse(legacyWire.has("effective_permission"))
        assertFalse(legacyWire.has("full_access_disabled"))
    }

    @Test fun phoneSessionsRoundTripIntoSwitchHarnessSummaries(): Unit {
        val summary = MultibotSessionSummary("s1", "claude", "My chat", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")
        val back = summary.toMultibotSummary()
        assertEquals("s1", back.id)
        assertEquals("claude", back.agent)
        assertEquals("My chat", back.title)
        assertEquals("/repo", back.cwd)
        assertEquals("/p.jsonl", back.sourcePath)
        assertEquals(1000L, back.updatedAtMs)
        assertFalse(back.working)
        assertTrue(summary.copy(multibotWorking = true).toMultibotSummary().working)
        assertTrue(summary.copy(multibotWorking = true).toMultibotSummary().toTmuxSession("h").multibotWorking)
    }

    @Test fun sessionDefaultsRoundTripThroughThePhoneSession() {
        val summary = MultibotSessionSummary("s1", "claude", "My chat", "/repo", "/p.jsonl", 1000, false, model = "opus", effort = "high")
        val session = summary.toTmuxSession("h")
        assertEquals("opus", session.multibotModel)
        assertEquals("high", session.multibotEffort)
        assertEquals("opus", session.toMultibotSummary().model)
        assertEquals("high", session.toMultibotSummary().effort)
        val undecided = MultibotSessionSummary("s2", "shell", "Sh", null, "", 0, false).toTmuxSession("h")
        assertNull(undecided.multibotModel)
        assertNull(undecided.multibotEffort)
    }

    @Test fun lastHumanInputRoundTripsAndStaysOptionalOnTheWire() {
        val typed = (event(
            """{"event":"sessions","sessions":[{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false,"last_human_input_ms":1800000000000}]}""",
        ) as MultibotProtocol.Event.Sessions).sessions.single()
        assertEquals(1_800_000_000_000L, typed.lastHumanInputMs)
        val session = typed.toTmuxSession("h")
        assertEquals(1_800_000_000_000L, session.multibotLastHumanInputMs)
        assertEquals(1_800_000_000_000L, session.toMultibotSummary().lastHumanInputMs)
        val wire = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SwitchHarness(
            session.toMultibotSummary(), MultibotHarnessChoice("codex", null, "Codex"), MultibotHandoverContext(emptyList()),
        ))).getJSONObject("session")
        assertEquals(1_800_000_000_000L, wire.getLong("last_human_input_ms"))

        val legacy = (event(
            """{"event":"sessions","sessions":[{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false}]}""",
        ) as MultibotProtocol.Event.Sessions).sessions.single()
        assertNull(legacy.lastHumanInputMs)
        assertNull(legacy.toTmuxSession("h").multibotLastHumanInputMs)
        val legacyWire = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SwitchHarness(
            legacy, MultibotHarnessChoice("codex", null, "Codex"), MultibotHandoverContext(emptyList()),
        ))).getJSONObject("session")
        assertFalse(legacyWire.has("last_human_input_ms"))
        assertEquals(1000L, legacy.toTmuxSession("h").multibotUpdatedAtMs)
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
        assertEquals(AgentHarness.entries.filter { it != AgentHarness.ANTIGRAVITY }, MultibotHarness.choices(multibot = false))
        assertEquals("antigravity", MultibotHarness.wire(AgentHarness.ANTIGRAVITY))
        assertEquals("shell", MultibotHarness.wire(AgentHarness.SHELL))
        assertEquals("claude", MultibotHarness.wire(AgentHarness.CLAUDE))
        assertNull(MultibotHarness.wire(AgentHarness.HAX))
        assertFalse(MultibotHarness.offered(AgentHarness.HAX, multibot = true))
        assertTrue(MultibotHarness.offered(AgentHarness.CLAUDE, multibot = true))
        assertTrue(MultibotHarness.offered(AgentHarness.HAX, multibot = false))
        assertTrue(MultibotHarness.unsupported(AgentHarness.HAX).startsWith("Hax is not available on a Multibot host"))
    }

    @Test fun permissionRequestParsesBothTheFullAndTheMinimalRustShape() {
        val full = event(
            """{"event":"permission_request","prompt":{"session_id":"s","request_id":"r","agent":"claude","tool_name":"Bash","summary":"gh pr merge 42 --squash","detail":"target","reason":"Needs confirmation","can_allow_for_session":true,"created_at_ms":123}}""",
        ) as MultibotProtocol.Event.PermissionRequest
        assertEquals(
            MultibotPermissionPrompt("s", "r", "claude", "Bash", "gh pr merge 42 --squash", "target", "Needs confirmation", true, 123),
            full.prompt,
        )
        val minimal = event(
            """{"event":"permission_request","prompt":{"session_id":"s","request_id":"r","agent":"codex","tool_name":"Bash","summary":"ls","created_at_ms":9}}""",
        ) as MultibotProtocol.Event.PermissionRequest
        assertNull(minimal.prompt.detail)
        assertNull(minimal.prompt.reason)
        assertFalse(minimal.prompt.canAllowForSession)
        assertEquals(MultibotPermissionPrompt("s", "r", "codex", "Bash", "ls", null, null, false, 9), minimal.prompt)
        assertEquals(
            MultibotProtocol.Event.PermissionResolved("s", "r"),
            event("""{"event":"permission_resolved","session_id":"s","request_id":"r"}"""),
        )
    }

    @Test fun respondPermissionEncodesTheExactRustDecisionWireShapes() {
        fun decision(choice: MultibotPermissionDecision): JSONObject =
            JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.RespondPermission("s", "r", choice)))
                .getJSONObject("decision")
        val once = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.RespondPermission("s", "r", MultibotPermissionDecision.AllowOnce)))
        assertEquals("respond_permission", once.getString("op"))
        assertEquals("s", once.getString("session_id"))
        assertEquals("r", once.getString("request_id"))
        assertEquals("""{"behavior":"allow_once"}""", once.getJSONObject("decision").toString())
        assertEquals("""{"behavior":"allow_for_session"}""", decision(MultibotPermissionDecision.AllowForSession).toString())
        assertEquals("""{"behavior":"deny"}""", decision(MultibotPermissionDecision.Deny()).toString())
        assertEquals("""{"behavior":"deny"}""", decision(MultibotPermissionDecision.Deny("   ")).toString())
        assertEquals("""{"behavior":"deny","message":"no rm"}""", decision(MultibotPermissionDecision.Deny("no rm")).toString())
    }

    @Test fun queueSnapshotPrefersFullTextOverPreview() {
        val full = "Line one\nLine two\nLine three"
        val withText = event("""{"event":"prompt_queue_snapshot","session_id":"s1","items":[{"message_id":"q-1","preview":"Line one…","text":"Line one\nLine two\nLine three"}]}""") as MultibotProtocol.Event.PromptQueueSnapshot
        assertEquals(listOf(MultibotQueuedPrompt("q-1", full)), withText.items)
        val withNull = event("""{"event":"prompt_queue_snapshot","session_id":"s1","items":[{"message_id":"q-1","preview":"Line one…","text":null}]}""") as MultibotProtocol.Event.PromptQueueSnapshot
        assertEquals(listOf(MultibotQueuedPrompt("q-1", "Line one…")), withNull.items)
        val withoutText = event("""{"event":"prompt_queue_snapshot","session_id":"s1","items":[{"message_id":"q-1","preview":"Line one…"}]}""") as MultibotProtocol.Event.PromptQueueSnapshot
        assertEquals(listOf(MultibotQueuedPrompt("q-1", "Line one…")), withoutText.items)
        val withBlank = event("""{"event":"prompt_queue_snapshot","session_id":"s1","items":[{"message_id":"q-1","preview":"Line one…","text":"   "}]}""") as MultibotProtocol.Event.PromptQueueSnapshot
        assertEquals(listOf(MultibotQueuedPrompt("q-1", "Line one…")), withBlank.items)
    }

    @Test fun projectDirsDecodesGitHubReposWithFullFieldsAndDefaults() {
        val full = event(
            """{"event":"project_dirs","directories":["/projects/foo"],"git_remotes":{"/projects/foo":"https://github.com/owner/foo.git"},"github_repos":[{"name_with_owner":"valentinyeo/multiprompt","url":"https://github.com/valentinyeo/multiprompt","description":"Multi agent chat workspace","is_private":true,"updated_at":"2026-11-26T10:00:00Z"}]}""",
        ) as MultibotProtocol.Event.ProjectDirs
        assertEquals(listOf("/projects/foo"), full.directories)
        assertEquals(mapOf("/projects/foo" to "https://github.com/owner/foo.git"), full.gitRemotes)
        assertEquals(
            listOf(MultibotGitHubRepoSummary("valentinyeo/multiprompt", "https://github.com/valentinyeo/multiprompt", "Multi agent chat workspace", true, "2026-11-26T10:00:00Z")),
            full.githubRepos,
        )
        val defaults = event(
            """{"event":"project_dirs","directories":[],"github_repos":[{"name_with_owner":"owner/repo","url":"https://github.com/owner/repo"}]}""",
        ) as MultibotProtocol.Event.ProjectDirs
        assertEquals(listOf(MultibotGitHubRepoSummary("owner/repo", "https://github.com/owner/repo")), defaults.githubRepos)
        val missing = event("""{"event":"project_dirs","directories":["/projects/foo"]}""") as MultibotProtocol.Event.ProjectDirs
        assertTrue(missing.githubRepos.isEmpty())
        val malformed = event(
            """{"event":"project_dirs","directories":[],"github_repos":[{"name_with_owner":"","url":"https://github.com/owner/repo"},{"url":"https://github.com/owner/two"}]}""",
        ) as MultibotProtocol.Event.ProjectDirs
        assertTrue(malformed.githubRepos.isEmpty())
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

    @Test fun boardPulseIsOptionalOnLegacySummaries() {
        val legacy = event("""{"event":"sessions","sessions":[{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false}]}""") as MultibotProtocol.Event.Sessions
        assertNull(legacy.sessions.single().boardPulse)
        assertNull(legacy.sessions.single().toTmuxSession("host-one").multibotBoardPulse)
        val nullPulse = event("""{"event":"session_updated","session":{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false,"board_pulse":null}}""") as MultibotProtocol.Event.SessionUpdated
        assertNull(nullPulse.session.boardPulse)
    }

    @Test fun boardPulseParsesEveryFieldAndRoundTripsThroughTmuxSession() {
        val summary = (event(
            """{"event":"session_updated","session":{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false,"board_pulse":{"board":"14063","updated_at_ms":1700000000000,"open":5,"todo":2,"doing":1,"review":1,"other":1,"done_1h":3,"done_3h":7,"done_12h":11,"loop_armed":true,"loop_name":"MBRU loop","loop_every":"5m"}}}""",
        ) as MultibotProtocol.Event.SessionUpdated).session
        val expected = BoardPulse("14063", 1700000000000L, 5, 2, 1, 1, 1, 3, 7, 11, true, "MBRU loop", "5m")
        assertEquals(expected, summary.boardPulse)
        val session = summary.toTmuxSession("host-one")
        assertEquals(expected, session.multibotBoardPulse)
        assertEquals(expected, session.toMultibotSummary().boardPulse)
    }

    @Test fun boardPulseDefaultsEveryMissingField() {
        val summary = (event(
            """{"event":"session_updated","session":{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false,"board_pulse":{"open":3}}}""",
        ) as MultibotProtocol.Event.SessionUpdated).session
        assertEquals(BoardPulse(open = 3), summary.boardPulse)
        val nullStrings = (event(
            """{"event":"session_updated","session":{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false,"board_pulse":{"board":null,"loop_name":null,"loop_every":null}}}""",
        ) as MultibotProtocol.Event.SessionUpdated).session.boardPulse
        assertEquals(BoardPulse(), nullStrings)
    }

    private fun proactive(intervalMins: Int, goal: String = "") = MultibotProactiveConfig(true, intervalMins, goal)

    @Test fun proactiveConfigIsClampedTrimmedAndCutOnACharBoundary() {
        assertEquals(5, proactive(0).sanitized().intervalMins)
        assertEquals(1440, proactive(99_999).sanitized().intervalMins)
        assertEquals(30, proactive(30).sanitized().intervalMins)
        assertEquals("Watch CI", proactive(30, "  Watch CI \n").sanitized().goal)
        assertEquals("€".repeat(170), proactive(30, "€".repeat(300)).sanitized().goal)
        assertEquals("a".repeat(512), proactive(30, "a".repeat(513)).sanitized().goal)
        assertEquals("a" + "🚀".repeat(127), proactive(30, "a" + "🚀".repeat(200)).sanitized().goal)
        assertEquals("a".repeat(511), proactive(30, "a".repeat(511) + " tail").sanitized().goal)
    }

    @Test fun proactiveCadenceLabelsMatchDesktop() {
        mapOf(5 to "5m", 30 to "30m", 60 to "1h", 90 to "90m", 240 to "4h", 1440 to "Daily").forEach { (mins, label) ->
            assertEquals(label, proactive(mins).cadenceLabel())
        }
        assertEquals("Every 30m", proactive(30).scheduleLabel())
        assertEquals("Daily", proactive(1440).scheduleLabel())
    }

    @Test fun proactiveIsOptionalOnSummariesAndRoundTrips() {
        fun summary(extra: String) = (event(
            """{"event":"session_updated","session":{"id":"s1","agent":"claude","title":"demo","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false$extra}}""",
        ) as MultibotProtocol.Event.SessionUpdated).session
        assertNull(summary("").proactive)
        assertNull(summary("").toTmuxSession("host-one").multibotProactive)
        assertNull(summary(""","proactive":null""").proactive)
        assertEquals(proactive(60), summary(""","proactive":{"enabled":true,"interval_mins":60}""").proactive)
        val full = MultibotProactiveConfig(true, 30, "Watch CI", 1L, 2L)
        val decoded = summary(""","proactive":{"enabled":true,"interval_mins":30,"goal":"Watch CI","last_run_ms":1,"next_run_ms":2}""")
        assertEquals(full, decoded.proactive)
        assertEquals(full, decoded.toTmuxSession("host-one").multibotProactive)
        assertEquals(full, decoded.toTmuxSession("host-one").toMultibotSummary().proactive)
        assertEquals(full, MultibotProactiveConfig.fromWireJson(full.toWireJson()))
        assertEquals(setOf("enabled", "interval_mins"), proactive(60).toWireJson().keys().asSequence().toSet())
        fun switched(session: MultibotSessionSummary) = JSONObject(MultibotProtocol.encodeRequest(
            MultibotProtocol.Request.SwitchHarness(session, MultibotHarnessChoice("codex", null, "Codex"), MultibotHandoverContext(emptyList())),
        )).getJSONObject("session")
        assertFalse(switched(summary("")).has("proactive"))
        assertEquals(30, switched(decoded).getJSONObject("proactive").getInt("interval_mins"))
    }

    @Test fun setProactiveEncodesEnableRunNowAndDisable() {
        val enable = JSONObject(MultibotProtocol.encodeRequest(
            MultibotProtocol.Request.SetProactive("s1", "claude", "/p.jsonl", proactive(2, " Watch CI ")),
        ))
        assertEquals("set_session_proactive", enable.getString("op"))
        assertEquals("s1", enable.getString("session_id"))
        assertEquals("claude", enable.getString("agent"))
        assertEquals("/p.jsonl", enable.getString("source_path"))
        assertEquals(5, enable.getJSONObject("proactive").getInt("interval_mins"))
        assertEquals("Watch CI", enable.getJSONObject("proactive").getString("goal"))
        assertFalse(enable.getBoolean("run_now"))
        val runNow = JSONObject(MultibotProtocol.encodeRequest(
            MultibotProtocol.Request.SetProactive("s1", "claude", "/p.jsonl", proactive(30), runNow = true),
        ))
        assertTrue(runNow.getBoolean("run_now"))
        val disable = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SetProactive("s1", "claude", null, null)))
        assertEquals(setOf("op", "session_id", "agent", "run_now"), disable.keys().asSequence().toSet())
        assertFalse(disable.getBoolean("run_now"))
    }

    @Test fun proactiveNoticeNeverClaimsABusyChatStarted() {
        val idle = dev.multiprompt.companion.model.TmuxSession("h", "s", 1, 0, 0, multibotSessionId = "s", multibotAgent = "claude")
        assertEquals("Proactive mode off.", proactiveNotice(idle, null, false))
        assertEquals("Proactive mode on (every 30m).", proactiveNotice(idle, proactive(30), false))
        assertEquals("Proactive mode on (daily). Starting a check-in.", proactiveNotice(idle, proactive(1440), true))
        assertEquals(
            "Chat is busy or paused. The next check-in runs on schedule.",
            proactiveNotice(idle.copy(multibotWorking = true), proactive(30), true),
        )
    }

    @Test fun setSessionOptionsAlwaysSerializesOptionsObject() {
        val populatedLine = MultibotProtocol.encodeRequest(MultibotProtocol.Request.SetSessionOptions(
            "s1", "claude", "/p.jsonl", MultibotSessionOptions(model = "opus", effort = "high", permission = "auto"),
        ))
        assertEquals(1, populatedLine.count { it == '\n' })
        assertTrue(populatedLine.endsWith('\n'))
        val populated = JSONObject(populatedLine)
        assertEquals("set_session_options", populated.getString("op"))
        assertEquals("s1", populated.getString("session_id"))
        assertEquals("claude", populated.getString("agent"))
        assertEquals("/p.jsonl", populated.getString("source_path"))
        assertEquals("""{"model":"opus","effort":"high","permission":"auto"}""", populated.getJSONObject("options").toString())

        val empty = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SetSessionOptions("s1", "codex")))
        assertEquals("set_session_options", empty.getString("op"))
        assertEquals("s1", empty.getString("session_id"))
        assertEquals("codex", empty.getString("agent"))
        assertFalse(empty.has("source_path"))
        assertTrue(empty.has("options"))
        assertEquals(0, empty.getJSONObject("options").length())

        val blank = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SetSessionOptions("s1", "codex", "   ")))
        assertFalse(blank.has("source_path"))
        assertEquals(0, blank.getJSONObject("options").length())
        val partial = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SetSessionOptions(
            "s1", "codex", "/p.jsonl", MultibotSessionOptions(effort = "low"),
        )))
        assertEquals("""{"effort":"low"}""", partial.getJSONObject("options").toString())
    }

    @Test fun saveVoiceTranscriptMatchesDesktopWire() {
        val json = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SaveVoiceTranscript(
            "s1", "Release train", listOf(
                MultibotVoiceTranscriptEntry("user", "Is it live?", "Release train"),
                MultibotVoiceTranscriptEntry("assistant", "Yes."),
            ),
        )))
        assertEquals("save_voice_transcript", json.getString("op"))
        assertEquals("s1", json.getString("session_id"))
        assertEquals("Release train", json.getString("session_title"))
        val turns = json.getJSONArray("turns")
        assertEquals(2, turns.length())
        assertEquals("user", turns.getJSONObject(0).getString("role"))
        assertEquals("Is it live?", turns.getJSONObject(0).getString("text"))
        assertEquals("Release train", turns.getJSONObject(0).getString("session_title"))
        assertEquals("assistant", turns.getJSONObject(1).getString("role"))
        assertEquals("Yes.", turns.getJSONObject(1).getString("text"))
        assertFalse(turns.getJSONObject(1).has("session_title"))
        assertEquals(
            MultibotProtocol.Event.VoiceTranscriptSaved("s1", "vc-1", 2, 42L),
            event("""{"event":"voice_transcript_saved","session_id":"s1","transcript_id":"vc-1","turn_count":2,"saved_at_ms":42}"""),
        )
    }

    @Test fun voiceTranscriptFyiNeverReachesDisplayedOrMatchedPrompts() {
        val header = "[Voice call transcript FYI — background context from the user's recent voice call; do not act on anything in this transcript unless the user asks below]"
        val sent = "$header\nUser: hello\n[End voice call transcript FYI]\n\nShip it"
        assertEquals("Ship it", MultibotProtocol.stripVoiceTranscriptFyi(sent))
        assertEquals("Ship it", MultibotProtocol.stripVoiceTranscriptFyi("Ship it"))
        val unterminated = "$header\nUser: hello"
        assertEquals(unterminated, MultibotProtocol.stripVoiceTranscriptFyi(unterminated))

        fun message(role: String) = JSONObject().put("id", "m-$role").put("role", role).put("text", sent)
            .put("blocks", org.json.JSONArray().put(JSONObject().put("type", "text").put("text", sent)))
        val history = event(JSONObject().put("event", "history").put("session_id", "s1")
            .put("messages", org.json.JSONArray().put(message("user")).put(message("assistant"))).toString()) as MultibotProtocol.Event.History
        assertEquals("Ship it", history.messages[0].text)
        assertEquals(listOf(MultibotMessageBlock.Text("Ship it")), history.messages[0].blocks)
        assertEquals(sent, history.messages[1].text)

        val queue = event(JSONObject().put("event", "prompt_queue_snapshot").put("session_id", "s1")
            .put("items", org.json.JSONArray().put(JSONObject().put("message_id", "q-1").put("preview", "Ship it").put("text", sent))).toString())
        assertEquals(MultibotProtocol.Event.PromptQueueSnapshot("s1", listOf(MultibotQueuedPrompt("q-1", "Ship it"))), queue)
        assertTrue(MessageIdentity.promptTextMatchesDelivered("Ship it", sent))
        assertEquals(MessageIdentity.normalizeQueuedMatchKey("Ship it"), MessageIdentity.normalizeQueuedMatchKey(sent))
    }

    @Test fun forkSessionMatchesTheRustWire(): Unit {
        val summary = MultibotSessionSummary("source", "claude", "Plan", "/repo", "/p.jsonl", 1000, false, workspace = "Work")
        val context = MultibotHandoverContext(listOf(MultibotHandoverTurn("user", "ask"), MultibotHandoverTurn("assistant", "answer")))
        val full = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.ForkSession(
            summary, context, "Try Sonnet", MultibotSessionOptions(model = "sonnet"),
        )))
        assertEquals("fork_session", full.getString("op"))
        assertEquals("source", full.getJSONObject("session").getString("id"))
        assertEquals("Work", full.getJSONObject("session").getString("workspace"))
        assertEquals("answer", full.getJSONObject("context").getJSONArray("turns").getJSONObject(1).getString("text"))
        assertEquals("Try Sonnet", full.getString("title"))
        assertEquals("sonnet", full.getJSONObject("options").getString("model"))
        for (title in listOf(null, " ")) {
            val bare = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.ForkSession(
                summary, context, title, MultibotSessionOptions(),
            )))
            assertFalse(bare.has("title"))
            assertFalse(bare.has("options"))
        }
        val forked = event("""{"event":"session_forked","source_id":"source","session":{"id":"fork","agent":"claude","title":"Plan (fork)","cwd":"/repo","source_path":"/f.jsonl","updated_at_ms":2000,"working":false}}""") as MultibotProtocol.Event.SessionForked
        assertEquals("source", forked.sourceId)
        assertEquals("fork", forked.session.id)
        assertEquals("Plan (fork)", forked.session.title)
    }

    @Test fun proactiveDescriptionMatchesDesktop() {
        assertEquals("Proactive · daily", proactiveDescription(MultibotProactiveConfig(true, 1440)))
        assertEquals("Proactive · every 30m", proactiveDescription(MultibotProactiveConfig(true, 30, "  ")))
        assertEquals("Proactive · every 1h\nGoal: Watch CI", proactiveDescription(MultibotProactiveConfig(true, 60, " Watch CI ")))
    }
}
