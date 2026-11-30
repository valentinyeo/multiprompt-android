package dev.multiprompt.companion.reader

import kotlinx.coroutines.CompletableDeferred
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
        val requests = Channel<JSONObject>(32)
        var closed = false
        override suspend fun write(bytes: ByteArray) {
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            requests.send(request)
            if (request.getString("op") == "hello") emit("""{"event":"hello_ack","protocol_version":$version,"daemon_version":"test","hostname":"test","pid":1}""")
        }
        suspend fun emit(line: String) { stdout.send((line + "\n").toByteArray()) }
        override suspend fun exitDescription(): String = "exit 127"
        override suspend fun close() { closed = true; stdout.close(); stderr.close() }
        suspend fun next(op: String): JSONObject = withTimeout(5_000) {
            var request = requests.receive()
            if (request.getString("op") == "hello") request = requests.receive()
            assertEquals(op, request.getString("op"))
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
}
