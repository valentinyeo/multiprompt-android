package dev.multiprompt.companion.reader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MultibotConnectionTest {
    private class Transport(private val version: Int = 1) : MultibotTransport {
        override val stdout = Channel<ByteArray>(32)
        override val stderr = Channel<ByteArray>(32)
        val requests = Channel<JSONObject>(64)
        val sent = mutableListOf<String>()
        val lines = mutableListOf<String>()
        var closed = false
        var writesAfterFailure = 0
        override suspend fun write(bytes: ByteArray) {
            val line = bytes.toString(Charsets.UTF_8)
            lines += line
            val request = JSONObject(line)
            if (closed) writesAfterFailure++
            sent += request.getString("op")
            requests.send(request)
            if (request.getString("op") == "hello") emit("""{"event":"hello_ack","protocol_version":$version,"daemon_version":"test","hostname":"test","pid":1}""")
        }
        suspend fun emit(line: String) { stdout.send((line + "\n").toByteArray()) }
        override suspend fun exitDescription(): String = "exit 127"
        override suspend fun close() { closed = true; stdout.close(); stderr.close() }
        suspend fun next(op: String): JSONObject = withTimeout(5_000) {
            var request = requests.receive()
            while (request.getString("op") != op) request = requests.receive()
            request
        }
    }

    private val session = MultibotSessionSummary("same", "antigravity", "Demo", "/repo", "/p", 1000, false).toTmuxSession("h")

    @Test fun handshakeBeforeListingAndNoFallbackOnIncompatibleDaemon(): Unit = runBlocking {
        val transport = Transport(2)
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val outcome = runCatching { connection.listSessions() }
            assertTrue(outcome.exceptionOrNull() is MultibotProtocol.IncompatibleProtocol)
            assertTrue(transport.closed)
            assertEquals("hello", transport.requests.receive().getString("op"))
            assertTrue(transport.requests.tryReceive().isFailure)
        } finally { connection.close() }
    }

    @Test fun stderrIsDiagnosticNotJsonAndMissingDaemonFailsClosed(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val list = async { runCatching { connection.listSessions() } }
            transport.next("list_sessions")
            transport.stderr.send("not found: ~/.multibot/multibotd".toByteArray())
            transport.stderr.close()
            transport.stdout.close()
            val failure = withTimeout(5_000) { list.await().exceptionOrNull() }
            assertTrue(failure!!.message!!.contains("missing or stopped"))
            assertTrue(failure.message!!.contains("not found"))
            assertTrue(failure.message!!.contains("127"))
        } finally { connection.close() }
    }

    @Test fun interleavedAppendAndOlderHistoryReachTheRightConsumers(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val events = Channel<MultibotProtocol.Event>(8)
        val watcher = launch { connection.watchSession(session) { events.trySend(it).getOrThrow() } }
        try {
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"same","messages":[],"oldest_offset":100,"latest_offset":200,"has_more":true}""")
            assertTrue(withTimeout(5_000) { events.receive() } is MultibotProtocol.Event.History)
            val older = async { connection.readOlderHistory(session, 100, knownProbe = "probe") }
            val request = transport.next("read_history")
            assertEquals(100L, request.getLong("before_offset"))
            transport.emit("""{"event":"history_append","session_id":"same","messages":[{"id":"live","role":"assistant","text":"Live"}],"working":true,"latest_offset":300}""")
            transport.emit("""{"event":"history","session_id":"same","messages":[{"id":"old","role":"user","text":"Old"}],"oldest_offset":0,"latest_offset":100}""")
            assertEquals("Old", older.await().messages.single().text)
            assertEquals("Live", (withTimeout(5_000) { events.receive() } as MultibotProtocol.Event.HistoryAppend).messages.single().text)
            assertTrue(events.tryReceive().isFailure)
        } finally {
            watcher.cancel(); watcher.join()
            assertEquals("same", transport.next("unwatch_session").getString("session_id"))
            connection.close()
        }
    }

    @Test fun rewatchingSameSessionAfterTranscriptRotationSupersedesOldWatcherWithoutUnwatch(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val rotated = session.copy(multibotSourcePath = "/new.jsonl")
        val firstEvents = Channel<MultibotProtocol.Event>(8)
        val secondEvents = Channel<MultibotProtocol.Event>(8)
        val first = launch { connection.watchSession(session) { firstEvents.trySend(it).getOrThrow() } }
        var second: kotlinx.coroutines.Job? = null
        try {
            assertEquals("/p", transport.next("watch_session").getString("source_path"))
            transport.emit("""{"event":"history","session_id":"same","messages":[],"oldest_offset":0,"latest_offset":0}""")
            assertTrue(withTimeout(5_000) { firstEvents.receive() } is MultibotProtocol.Event.History)
            second = launch { connection.watchSession(rotated) { secondEvents.trySend(it).getOrThrow() } }
            val request = transport.next("watch_session")
            assertEquals("same", request.getString("session_id"))
            assertEquals("/new.jsonl", request.getString("source_path"))
            first.join()
            assertTrue(transport.sent.none { it == "unwatch_session" })
            transport.emit("""{"event":"history","session_id":"same","messages":[{"id":"n","role":"assistant","text":"New"}],"oldest_offset":0,"latest_offset":10}""")
            val history = withTimeout(5_000) { secondEvents.receive() } as MultibotProtocol.Event.History
            assertEquals("New", history.messages.single().text)
            assertTrue(transport.sent.none { it == "unwatch_session" })
        } finally {
            second?.cancel()
            second?.join()
            first.cancel()
            connection.close()
        }
    }

    @Test fun cancellingTheOnlyWatcherSendsUnwatchSession(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val events = Channel<MultibotProtocol.Event>(8)
        val watcher = launch { connection.watchSession(session) { events.trySend(it).getOrThrow() } }
        try {
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"same","messages":[],"oldest_offset":0,"latest_offset":0}""")
            assertTrue(withTimeout(5_000) { events.receive() } is MultibotProtocol.Event.History)
            watcher.cancel()
            watcher.join()
            assertEquals("same", transport.next("unwatch_session").getString("session_id"))
        } finally { connection.close() }
    }

    @Test fun createProjectDirRoundTripsAndSurfacesDaemonFailure(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val created = async { connection.createProjectDir("calorie-mcp") }
            val request = transport.next("create_project_dir")
            assertEquals("calorie-mcp", request.getString("name"))
            assertFalse(request.has("clone_url"))
            transport.emit("""{"event":"project_dir_ready","path":"/home/me/projects/calorie-mcp","created":true}""")
            assertEquals(MultibotProtocol.Event.ProjectDirReady("/home/me/projects/calorie-mcp", created = true), created.await())
            val clone = async { connection.createProjectDir("", "https://github.com/valentinyeo/calorie-web.git") }
            assertEquals("https://github.com/valentinyeo/calorie-web.git", transport.next("create_project_dir").getString("clone_url"))
            transport.emit("""{"event":"project_dir_ready","path":"/home/me/projects/calorie-web","created":true,"cloned":true}""")
            assertTrue(clone.await().cloned)
            val failed = async { runCatching { connection.createProjectDir("taken") } }
            transport.next("create_project_dir")
            transport.emit("""{"event":"error","code":"create_project_failed","message":"Folder already exists: /home/me/projects/taken"}""")
            val failure = failed.await().exceptionOrNull()
            assertTrue(failure is MultibotProtocol.DaemonError)
            assertEquals("create_project_failed", (failure as MultibotProtocol.DaemonError).code)
            assertTrue(failure.message.contains("already exists"))
        } finally { connection.close() }
    }

    @Test fun listProjectDirsWithRemotesKeepsGitOrigins(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val listing = async { connection.listProjectDirsWithRemotes() }
            transport.next("list_project_dirs")
            transport.emit("""{"event":"project_dirs","directories":["/home/me/projects/api","/home/me/projects/web"],"git_remotes":{"/home/me/projects/api":"https://github.com/valentinyeo/api.git"}}""")
            val result = listing.await()
            assertEquals(listOf("/home/me/projects/api", "/home/me/projects/web"), result.directories)
            assertEquals(mapOf("/home/me/projects/api" to "https://github.com/valentinyeo/api.git"), result.gitRemotes)
            val legacy = async { connection.listProjectDirs() }
            transport.next("list_project_dirs")
            transport.emit("""{"event":"project_dirs","directories":["/home/me/projects/api"]}""")
            assertEquals(listOf("/home/me/projects/api"), legacy.await())
        } finally { connection.close() }
    }

    @Test fun independentHostsAndReconnectKeepIdsScoped(): Unit = runBlocking {
        val first = Transport()
        val second = Transport()
        var opened = 0
        val connection = MultibotConnection("h", { if (opened++ == 0) first else second }, 5_000)
        try {
            val list = async { connection.listSessions() }
            first.next("list_sessions")
            first.emit("""{"event":"sessions","sessions":[]}""")
            assertTrue(list.await().isEmpty())
            connection.disconnect()
            val again = async { connection.listSessions() }
            second.next("list_sessions")
            second.emit("""{"event":"sessions","sessions":[]}""")
            assertTrue(again.await().isEmpty())
            assertEquals(2, opened)
            val mismatch = runCatching { connection.readOlderHistory(session.copy(hostId = "other"), 100) }
            assertTrue(mismatch.exceptionOrNull() is IllegalArgumentException)
        } finally { connection.close() }
    }

    @Test fun foregroundLeasesWatchOnceAndLastReleaseUnwatches(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val gate = ChatPollGate()
        val reader = MultibotHistoryReader(connection, session, gate, {}, {})
        try {
            assertTrue(transport.requests.tryReceive().isFailure)
            val first = gate.acquire()
            val second = gate.acquire()
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"same","messages":[{"id":"m","role":"assistant","text":"Initial"}]}""")
            withTimeout(5_000) { reader.state.first { it.loaded } }
            first.close()
            assertTrue(transport.requests.tryReceive().isFailure)
            second.close()
            transport.next("unwatch_session")
            val resumed = gate.acquire()
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"same","messages":[{"id":"m","role":"assistant","text":"Resumed"}]}""")
            withTimeout(5_000) { reader.state.first { it.history.messages.singleOrNull()?.text == "Resumed" } }
            resumed.close()
            transport.next("unwatch_session")
            Unit
        } finally { reader.close(); gate.close(); connection.close() }
    }

    @Test fun sendPromptReturnsQueueIdAndSurvivesADaemonRejection(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val sending = async { connection.sendPrompt(session, "Hello", clientRequestId = "c-1", options = MultibotSessionOptions(model = "opus", effort = "high")) }
            val request = transport.next("send_prompt")
            assertEquals("c-1", request.getString("client_request_id"))
            assertEquals("same", request.getString("session_id"))
            assertEquals("antigravity", request.getString("agent"))
            assertEquals("/repo", request.getString("cwd"))
            assertEquals("Hello", request.getString("text"))
            assertEquals("opus", request.getJSONObject("options").getString("model"))
            assertEquals("high", request.getJSONObject("options").getString("effort"))
            assertFalse(request.getJSONObject("options").has("permission"))
            transport.emit("""{"event":"send_accepted","queue_id":"q-1","client_request_id":"c-1","session_id":"same","detail":"queued behind active turn"}""")
            assertEquals("q-1", sending.await().queueId)
            val rejected = async { runCatching { connection.listSessions() } }
            transport.next("list_sessions")
            transport.emit("""{"event":"error","code":"send_failed","message":"Session is archived"}""")
            val failure = withTimeout(5_000) { rejected.await().exceptionOrNull() }
            assertTrue(failure is MultibotProtocol.DaemonError)
            assertEquals("send_failed", (failure as MultibotProtocol.DaemonError).code)
            assertEquals("Session is archived", failure.message)
            assertFalse(transport.closed)
            val again = async { connection.sendPrompt(session, "Still here", clientRequestId = "c-2") }
            val second = transport.next("send_prompt")
            assertEquals("c-2", second.getString("client_request_id"))
            transport.emit("""{"event":"send_accepted","session_id":"same","detail":"dispatched claude (pid 7)"}""")
            val accepted = again.await()
            assertNull(accepted.queueId)
            assertNull(accepted.clientRequestId)
        } finally { connection.close() }
    }

    @Test fun asyncPromptStatusReachesTheOpenReader(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val gate = ChatPollGate()
        val failures = Channel<String>(8)
        val reader = MultibotHistoryReader(connection, session, gate, {}, {}, onPromptFailed = { failures.trySend(it) })
        try {
            gate.acquire()
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"same","messages":[]}""")
            withTimeout(5_000) { reader.state.first { it.loaded } }
            reader.recordQueued("q-3", "Behind a turn")
            assertEquals("q-3", reader.state.value.history.multibotQueued.single().queueId)
            transport.emit("""{"event":"prompt_status","session_id":"same","message_id":"q-3","status":"queued","detail":"queued behind active turn"}""")
            transport.emit("""{"event":"prompt_status","session_id":"same","message_id":"q-3","status":"sent","detail":"dispatched agy (pid 9)"}""")
            withTimeout(5_000) { reader.state.first { it.history.multibotQueued.isEmpty() } }
            reader.recordQueued("q-4", "Doomed")
            transport.emit("""{"event":"prompt_status","session_id":"same","message_id":"q-4","status":"failed","detail":"agent exited with 1: no API key"}""")
            assertEquals("agent exited with 1: no API key", withTimeout(5_000) { failures.receive() })
            withTimeout(5_000) { reader.state.first { it.history.multibotQueued.isEmpty() } }
            reader.recordQueued("q-5", "Cancelled")
            transport.emit("""{"event":"prompt_status","session_id":"same","message_id":"q-5","status":"cancelled","detail":"removed from queue"}""")
            withTimeout(5_000) { reader.state.first { it.history.multibotQueued.isEmpty() } }
        } finally { reader.close(); gate.close(); connection.close() }
    }

    @Test fun cancelAndInterruptRouteAndInterruptReportsFailure(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val cancel = async { connection.cancelQueuedPrompt(session, "q-7") }
            val request = transport.next("cancel_queued_prompt")
            assertEquals("same", request.getString("session_id"))
            assertEquals("q-7", request.getString("message_id"))
            transport.emit("""{"event":"prompt_status","session_id":"same","message_id":"q-7","status":"cancelled","detail":"removed from queue"}""")
            assertEquals("cancelled", cancel.await().status)
            val stopped = async { connection.interruptSession(session) }
            assertEquals("antigravity", transport.next("interrupt_session").getString("agent"))
            transport.emit("""{"event":"session_interrupted","session_id":"same","ok":false,"detail":"No active turn to stop"}""")
            val result = stopped.await()
            assertEquals(false, result.ok)
            assertEquals("No active turn to stop", result.detail)
            val second = async { connection.interruptSession(session) }
            transport.next("interrupt_session")
            transport.emit("""{"event":"session_interrupted","session_id":"same","ok":true}""")
            val interrupted = second.await()
            assertTrue(interrupted.ok)
            assertEquals("", interrupted.detail)
        } finally { connection.close() }
    }

    @Test fun spawnSessionReturnsTheCreatedChatInAFolderWithSpaces(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val spawned = async { connection.spawnSession("claude", "/srv/My Projects/api", title = "API work") }
            val request = transport.next("spawn_session")
            assertEquals("claude", request.getString("agent"))
            assertEquals("/srv/My Projects/api", request.getString("cwd"))
            assertEquals("API work", request.getString("title"))
            assertFalse(request.has("initial_prompt"))
            assertFalse(request.has("options"))
            transport.emit("""{"event":"session_spawned","session":{"id":"new-one","agent":"claude","title":"API work","cwd":"/srv/My Projects/api","source_path":"/p.jsonl","updated_at_ms":1000,"working":false}}""")
            val created = spawned.await().session
            assertEquals("new-one", created.id)
            assertEquals("/srv/My Projects/api", created.cwd)
        } finally { connection.close() }
    }

    @Test fun waveThreeRoundTripsCarryCommandsHarnessesSwitchesAndCrossSends(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val commands = async { connection.listCommands("claude", "/repo") }
            val listCommands = transport.next("list_commands")
            assertEquals("claude", listCommands.getString("agent"))
            assertEquals("/repo", listCommands.getString("cwd"))
            transport.emit("""{"event":"commands","agent":"claude","cwd":"/repo","items":[{"name":"compact","description":"Compact context"},{"name":"review","trigger":"${'$'}"},{"name":"setup","opens_in_terminal":true}]}""")
            val items = commands.await()
            assertEquals("compact", items[0].name)
            assertEquals("Compact context", items[0].description)
            assertEquals("/", items[0].trigger)
            assertEquals("${'$'}", items[1].trigger)
            assertTrue(items[2].opensInTerminal)

            val harnesses = async { connection.listHarnesses() }
            transport.next("list_harnesses")
            transport.emit("""{"event":"harnesses","choices":[{"agent":"claude","label":"Claude"},{"agent":"pi","model":"pi-35","label":"Pi 3.5"}]}""")
            assertEquals(
                listOf(MultibotHarnessChoice("claude", null, "Claude"), MultibotHarnessChoice("pi", "pi-35", "Pi 3.5")),
                harnesses.await(),
            )

            val switched = async {
                connection.switchHarness(
                    MultibotSessionSummary("s1", "antigravity", "Demo", "/repo", "/p", 1000, false),
                    MultibotHarnessChoice("codex", null, "Codex"),
                    MultibotHandoverContext(listOf(MultibotHandoverTurn("user", "hello"))),
                )
            }
            val switchRequest = transport.next("switch_harness")
            assertEquals("s1", switchRequest.getJSONObject("session").getString("id"))
            assertEquals("antigravity", switchRequest.getJSONObject("session").getString("agent"))
            assertEquals("codex", switchRequest.getJSONObject("target").getString("agent"))
            assertEquals("hello", switchRequest.getJSONObject("context").getJSONArray("turns").getJSONObject(0).getString("text"))
            transport.emit("""{"event":"harness_switched","previous":{"id":"s1","agent":"antigravity","title":"Demo","cwd":"/repo","source_path":"/p","updated_at_ms":1000,"working":false},"session":{"id":"s2","agent":"codex","title":"Demo","cwd":"/repo","source_path":"/next","updated_at_ms":2000,"working":false}}""")
            val outcome = switched.await()
            assertEquals("s1", outcome.previous.id)
            assertEquals("s2", outcome.session.id)
            assertEquals("codex", outcome.session.agent)

            val cross = async { connection.sendCrossSession("from-1", "to-9", "Look here") }
            val crossRequest = transport.next("send_cross_session")
            assertEquals("from-1", crossRequest.getString("from_session_id"))
            assertEquals("to-9", crossRequest.getString("target_session_id"))
            assertEquals("Look here", crossRequest.getString("text"))
            transport.emit("""{"event":"send_accepted","session_id":"to-9","detail":"cross_session: queued"}""")
            assertEquals("to-9", cross.await().sessionId)

            val rejected = async { runCatching { connection.switchHarness(MultibotSessionSummary("s3", "claude", "T", "/repo", "/p", 0, true), MultibotHarnessChoice("codex", null, "Codex"), MultibotHandoverContext(emptyList())) } }
            transport.next("switch_harness")
            transport.emit("""{"event":"error","code":"switch_harness_failed","message":"Wait for the current turn and queued prompts before switching"}""")
            val failure = rejected.await().exceptionOrNull()
            assertTrue(failure is MultibotProtocol.DaemonError)
            assertEquals("switch_harness_failed", (failure as MultibotProtocol.DaemonError).code)
        } finally { connection.close() }
    }

    @Test fun forksReachTheDirectoryWhetherOrNotThisPhoneAsked(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val events = Channel<MultibotProtocol.Event>(8)
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            connection.directory.collect { events.trySend(it).getOrThrow() }
        }
        fun forked(source: String, id: String) =
            """{"event":"session_forked","source_id":"$source","session":{"id":"$id","agent":"antigravity","title":"Demo (fork)","cwd":"/repo","source_path":"/$id","updated_at_ms":2000,"working":false}}"""
        try {
            val context = MultibotHandoverContext(listOf(MultibotHandoverTurn("assistant", "answer")))
            val asked = async { connection.forkSession(session, context, "Second try") }
            val request = transport.next("fork_session")
            assertEquals("same", request.getJSONObject("session").getString("id"))
            assertEquals("Second try", request.getString("title"))
            transport.emit(forked("other", "theirs"))
            transport.emit(forked("same", "mine"))
            assertEquals("mine", asked.await().session.id)
            val seen = List(2) { withTimeout(5_000) { events.receive() } as MultibotProtocol.Event.SessionForked }
            assertEquals(listOf("theirs", "mine"), seen.map { it.session.id })
        } finally {
            collector.cancel()
            connection.close()
        }
    }

    @Test fun unmatchedHarnessSwitchedStillFlowsToTheDirectory(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val events = Channel<MultibotProtocol.Event>(8)
        val collector = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            connection.directory.collect { events.trySend(it).getOrThrow() }
        }
        try {
            val listing = async { connection.listSessions() }
            transport.next("list_sessions")
            transport.emit("""{"event":"sessions","sessions":[]}""")
            listing.await()
            val previous = """{"id":"s1","agent":"antigravity","title":"Demo","cwd":"/repo","source_path":"/p","updated_at_ms":1000,"working":false}"""
            val updated = """{"id":"s2","agent":"codex","title":"Demo","cwd":"/repo","source_path":"/next","updated_at_ms":2000,"working":false}"""
            transport.emit("""{"event":"harness_switched","previous":$previous,"session":$updated}""")
            val event = withTimeout(5_000) { events.receive() } as MultibotProtocol.Event.HarnessSwitched
            assertEquals("s1", event.previous.id)
            assertEquals("s2", event.session.id)
        } finally {
            collector.cancel()
            connection.close()
        }
    }

    @Test fun droppedTransportDuringSendReportsUnknownDeliveryWithoutResend(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val sending = async { runCatching { connection.sendPrompt(session, "Half sent", clientRequestId = "c-9") } }
            transport.next("send_prompt")
            transport.stdout.close()
            val failure = withTimeout(5_000) { sending.await().exceptionOrNull() }
            assertNotNull(failure)
            assertFalse(failure is MultibotProtocol.DaemonError)
            assertEquals(listOf("hello", "send_prompt"), transport.sent)
        } finally { connection.close() }
    }

    @Test fun cancellingOneRequestKeepsTheSharedDaemonLink(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val events = Channel<MultibotProtocol.Event>(8)
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                connection.directory.collect { events.trySend(it).getOrThrow() }
            }
            val abandoned = launch { connection.listSessions() }
            transport.next("list_sessions")
            abandoned.cancel()
            abandoned.join()
            assertFalse(transport.closed)
            assertTrue(transport.writesAfterFailure == 0)
            val again = async { connection.spawnSession("claude", "/repo", title = "Still alive") }
            assertEquals("spawn_session", transport.next("spawn_session").getString("op"))
            assertEquals(listOf("hello", "list_sessions", "spawn_session"), transport.sent)
            transport.emit("""{"event":"session_spawned","session":{"id":"fresh","agent":"claude","title":"Still alive","cwd":"/repo","source_path":"/p.jsonl","updated_at_ms":1000,"working":false}}""")
            assertEquals("fresh", again.await().session.id)
            val spawned = withTimeout(5_000) { events.receive() } as MultibotProtocol.Event.SessionSpawned
            assertEquals("fresh", spawned.session.id)
            collector.cancel()
        } finally { connection.close() }
    }

    @Test fun unmatchedErrorKeepsOpenSessionWatchersAlive(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val events = Channel<MultibotProtocol.Event>(8)
        val failures = Channel<Throwable>(4)
        val watcher = launch { connection.watchSession(session) { events.trySend(it).getOrThrow() } }
        val failureCollector = launch(start = CoroutineStart.UNDISPATCHED) { connection.failures.collect { failures.trySend(it) } }
        try {
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"same","messages":[],"oldest_offset":0,"latest_offset":0}""")
            assertTrue(withTimeout(5_000) { events.receive() } is MultibotProtocol.Event.History)
            transport.emit("""{"event":"error","code":"unsolicited","message":"Something else failed"}""")
            transport.emit("""{"event":"history_append","session_id":"same","messages":[{"id":"after","role":"assistant","text":"Still watching"}],"working":false,"latest_offset":10}""")
            val appended = withTimeout(5_000) { events.receive() } as MultibotProtocol.Event.HistoryAppend
            assertEquals("Still watching", appended.messages.single().text)
            assertTrue(failures.tryReceive().isFailure)
            assertFalse(transport.closed)
        } finally {
            failureCollector.cancel()
            watcher.cancel(); watcher.join()
            connection.close()
        }
    }

    @Test fun aTimedOutRequestStillDropsTheDeadLink(): Unit = runBlocking {
        val first = Transport()
        val second = Transport()
        var opened = 0
        val connection = MultibotConnection("h", { if (opened++ == 0) first else second }, 1_000)
        try {
            val silent = async { runCatching { connection.listSessions() } }
            first.next("list_sessions")
            val failure = withTimeout(10_000) { silent.await().exceptionOrNull() }
            assertTrue(failure is kotlinx.coroutines.TimeoutCancellationException)
            assertTrue(first.closed)
            val again = async { connection.listSessions() }
            second.next("list_sessions")
            second.emit("""{"event":"sessions","sessions":[]}""")
            assertTrue(again.await().isEmpty())
            assertEquals(2, opened)
        } finally { connection.close() }
    }

    @Test fun harnessSwitchedReachesTheDirectoryWhileItsWaiterCompletes(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val events = Channel<MultibotProtocol.Event>(8)
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            connection.directory.collect { events.trySend(it).getOrThrow() }
        }
        try {
            val previous = MultibotSessionSummary("s1", "antigravity", "Demo", "/repo", "/p", 1000, false)
            val switched = async {
                connection.switchHarness(previous, MultibotHarnessChoice("codex", null, "Codex"), MultibotHandoverContext(emptyList()))
            }
            transport.next("switch_harness")
            transport.emit("""{"event":"harness_switched","previous":{"id":"s1","agent":"antigravity","title":"Demo","cwd":"/repo","source_path":"/p","updated_at_ms":1000,"working":false},"session":{"id":"s2","agent":"codex","title":"Demo","cwd":"/repo","source_path":"/next","updated_at_ms":2000,"working":false}}""")
            assertEquals("s2", switched.await().session.id)
            val event = withTimeout(5_000) { events.receive() } as MultibotProtocol.Event.HarnessSwitched
            assertEquals("s1", event.previous.id)
            assertEquals("s2", event.session.id)
        } finally {
            collector.cancel()
            connection.close()
        }
    }

    @Test fun setSessionOptionsWritesTheWireLineOverTheTransport(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            connection.setSessionOptions(
                session,
                MultibotSessionOptions(model = "opus", effort = "high", permission = "auto"),
            )
            val line = transport.lines.single { it.contains("\"op\":\"set_session_options\"") }
            assertEquals(1, line.count { it == '\n' })
            assertTrue(line.endsWith('\n'))
            val request = JSONObject(line)
            assertEquals("set_session_options", request.getString("op"))
            assertEquals("same", request.getString("session_id"))
            assertEquals("antigravity", request.getString("agent"))
            assertEquals("/p", request.getString("source_path"))
            val options = request.getJSONObject("options")
            assertEquals("opus", options.getString("model"))
            assertEquals("high", options.getString("effort"))
            assertEquals("auto", options.getString("permission"))

            connection.setSessionOptions(session.copy(multibotSourcePath = "   "), MultibotSessionOptions())
            val emptyLine = transport.lines.last { it.contains("\"op\":\"set_session_options\"") }
            assertEquals(1, emptyLine.count { it == '\n' })
            assertTrue(emptyLine.endsWith('\n'))
            val empty = JSONObject(emptyLine)
            assertFalse(empty.has("source_path"))
            assertTrue(empty.has("options"))
            assertEquals(0, empty.getJSONObject("options").length())
        } finally { connection.close() }
    }

    private val secretInput = listOf(SecretInput("API_KEY", value = "plain-secret-value"))

    private suspend fun kotlinx.coroutines.CoroutineScope.stageFailure(
        transport: Transport,
        connection: MultibotConnection,
        answer: suspend (String) -> Unit,
    ): Throwable? {
        val staged = async { runCatching { connection.stageSecrets(secretInput) } }
        answer(transport.next("stage_secrets").getString("request_id"))
        return withTimeout(5_000) { staged.await() }.exceptionOrNull()
    }

    @Test fun stagedSecretsReachOnlyTheRequestThatAsked(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val staged = async { connection.stageSecrets(secretInput) }
            val requestId = transport.next("stage_secrets").getString("request_id")
            assertTrue(requestId.startsWith("secrets-"))
            transport.emit("""{"event":"secrets_staged","request_id":"other","references":[]}""")
            transport.emit("""{"event":"error","code":"stage_secrets_failed","message":"other: not yours"}""")
            transport.emit("""{"event":"secrets_staged","request_id":"$requestId","references":[{"name":"API_KEY","path":"/p","expires_at_ms":5}]}""")
            assertEquals(listOf(StagedSecretRef("API_KEY", "/p", 5)), withTimeout(5_000) { staged.await() })
        } finally { connection.close() }
    }

    @Test fun secretStageFailuresCarryAPlainReason(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000, hostLabel = "vps", appVersion = "1")
        try {
            val refused = stageFailure(transport, connection) { id ->
                transport.emit("""{"event":"error","code":"stage_secrets_failed","message":"$id: 1Password: not signed in"}""")
            }
            assertEquals("1Password: not signed in", refused?.userMessage())
            val old = stageFailure(transport, connection) {
                transport.emit("""{"event":"error","code":"bad_request","message":"unknown variant `stage_secrets`, expected one of `hello`"}""")
            }
            assertTrue(old is MultibotProtocol.DaemonError)
            assertTrue(old?.userMessage().orEmpty().startsWith("Secret handoff needs a newer vps hub"))
            val late = runCatching { connection.stageSecrets(secretInput, timeoutMs = 50) }.exceptionOrNull()
            assertEquals(SECRET_STAGE_TIMED_OUT, late?.message)
            transport.next("stage_secrets")
            val dropped = stageFailure(transport, connection) { transport.stdout.close() }
            assertEquals(SECRET_STAGE_NOT_CONNECTED, dropped?.message)
        } finally { connection.close() }
    }

    @Test fun stagingWithoutAServerSaysSo(): Unit = runBlocking {
        val connection = MultibotConnection("h", { throw java.io.IOException("offline") }, 5_000)
        try {
            val failure = runCatching { connection.stageSecrets(secretInput) }.exceptionOrNull()
            assertEquals(SECRET_STAGE_NOT_CONNECTED, failure?.message)
        } finally { connection.close() }
    }
}
