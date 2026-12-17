package dev.multiprompt.companion.reader

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotHistoryPagingTest {
    private class Transport : MultibotTransport {
        override val stdout = Channel<ByteArray>(32)
        override val stderr = Channel<ByteArray>(32)
        val requests = Channel<JSONObject>(64)
        override suspend fun write(bytes: ByteArray) {
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            requests.send(request)
            if (request.getString("op") == "hello") {
                emit("""{"event":"hello_ack","protocol_version":1,"daemon_version":"test","hostname":"test","pid":1}""")
            }
        }
        suspend fun emit(line: String) { stdout.send((line + "\n").toByteArray()) }
        override suspend fun exitDescription(): String = "exit 0"
        override suspend fun close() { stdout.close(); stderr.close() }
        suspend fun next(op: String): JSONObject = withTimeout(5_000) {
            var request = requests.receive()
            while (request.getString("op") != op) request = requests.receive()
            request
        }
    }

    private val session = MultibotSessionSummary("same", "antigravity", "Demo", "/repo", "/p", 1000, false).toTmuxSession("h")

    @Test fun stayingAtTheTopLoadsPageAfterPageUntilTheFileStart(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val gate = ChatPollGate()
        val reader = MultibotHistoryReader(connection, session, gate, {}, {})
        try {
            gate.acquire()
            transport.next("watch_session")
            transport.emit(
                """{"event":"history","session_id":"same","messages":[{"id":"t1","role":"user","text":"Tail one"}],""" +
                    """"oldest_offset":900,"latest_offset":1000,"has_more":true,"probe_sha256":"probe"}""",
            )
            withTimeout(5_000) { reader.state.first { it.loaded } }
            reader.nearTop(true)
            transport.next("read_history")
            transport.emit(
                """{"event":"history","session_id":"same","messages":[{"id":"a1","role":"user","text":"Page one"}],""" +
                    """"oldest_offset":800,"latest_offset":900,"has_more":true,"probe_sha256":"probe"}""",
            )
            transport.next("read_history")
            transport.emit(
                """{"event":"history","session_id":"same","messages":[{"id":"a2","role":"user","text":"Page two"}],""" +
                    """"oldest_offset":700,"latest_offset":800,"has_more":true,"probe_sha256":"probe"}""",
            )
            transport.next("read_history")
            transport.emit(
                """{"event":"history","session_id":"same","messages":[{"id":"a3","role":"user","text":"Page three"}],""" +
                    """"oldest_offset":0,"latest_offset":700,"has_more":false,"probe_sha256":"probe"}""",
            )
            withTimeout(5_000) { reader.state.first { it.history.start == 0L && !it.history.more } }
            val history = reader.state.value.history
            assertEquals(
                listOf("Page three", "Page two", "Page one", "Tail one"),
                history.messages.map { it.text },
            )
            assertEquals(1000L, history.offset)
            assertTrue(transport.requests.tryReceive().isFailure)
        } finally {
            reader.close()
            gate.close()
            connection.close()
        }
    }

    @Test fun olderPagesSendTheTailOffsetWithoutTheEofProbeAndKeepTheTailProbe(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val gate = ChatPollGate()
        val reader = MultibotHistoryReader(connection, session, gate, {}, {})
        try {
            gate.acquire()
            transport.next("watch_session")
            transport.emit(
                """{"event":"history","session_id":"same","messages":[{"id":"t1","role":"user","text":"Tail"}],""" +
                    """"oldest_offset":1000,"latest_offset":2000,"has_more":true,"probe_sha256":"eof-probe"}""",
            )
            withTimeout(5_000) { reader.state.first { it.loaded } }
            reader.nearTop(true)
            val first = transport.next("read_history")
            assertEquals(1000L, first.getLong("before_offset"))
            assertTrue(first.isNull("known_probe"))
            transport.emit(
                """{"event":"history","session_id":"same","messages":[{"id":"m1","role":"user","text":"Middle page"}],""" +
                    """"oldest_offset":500,"latest_offset":1000,"has_more":true,"probe_sha256":"mid-probe"}""",
            )
            withTimeout(5_000) { reader.state.first { it.history.start == 500L } }
            assertEquals("eof-probe", reader.state.value.history.probe)
            val second = transport.next("read_history")
            assertEquals(500L, second.getLong("before_offset"))
            assertTrue(second.isNull("known_probe"))
            transport.emit(
                """{"event":"history","session_id":"same","messages":[{"id":"m0","role":"user","text":"First page"}],""" +
                    """"oldest_offset":0,"latest_offset":500,"has_more":false,"probe_sha256":"start-probe"}""",
            )
            withTimeout(5_000) { reader.state.first { it.history.start == 0L && !it.history.more } }
            val history = reader.state.value.history
            assertEquals(listOf("First page", "Middle page", "Tail"), history.messages.map { it.text })
            assertEquals("eof-probe", history.probe)
            assertEquals(2000L, history.offset)
            assertTrue(transport.requests.tryReceive().isFailure)
        } finally {
            reader.close()
            gate.close()
            connection.close()
        }
    }

    @Test fun aPageThatDoesNotAdvanceTheStartStopsTheLoop(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val gate = ChatPollGate()
        val reader = MultibotHistoryReader(connection, session, gate, {}, {})
        try {
            gate.acquire()
            transport.next("watch_session")
            transport.emit("""{"event":"history","session_id":"same","messages":[],"oldest_offset":900,"latest_offset":1000,"has_more":true}""")
            withTimeout(5_000) { reader.state.first { it.loaded } }
            reader.nearTop(true)
            transport.next("read_history")
            transport.emit(
                """{"event":"history","session_id":"same","messages":[{"id":"stuck","role":"user","text":"Stuck page"}],""" +
                    """"oldest_offset":900,"latest_offset":900,"has_more":true}""",
            )
            withTimeout(5_000) { reader.state.first { current -> current.history.messages.any { it.text == "Stuck page" } } }
            assertEquals(900L, reader.state.value.history.start)
            Thread.sleep(200)
            assertTrue(transport.requests.tryReceive().isFailure)
        } finally {
            reader.close()
            gate.close()
            connection.close()
        }
    }

    @Test fun aReconnectKeepsTheOlderPagesAlreadyLoaded() {
        val tail = MultibotProtocol.Event.History(
            "same",
            listOf(MultibotMessage("t1", "user", "Tail one", sourceByteRange = 900L to 1000L)),
            900, 1000, true, probeSha256 = "probe",
        )
        val older = MultibotProtocol.Event.History(
            "same",
            listOf(MultibotMessage("a1", "user", "Older page", sourceByteRange = 800L to 900L)),
            800, 900, true, probeSha256 = "probe",
        )
        var history = ChatHistory().applyMultibot("h", tail, keepOlder = true)
        history = history.applyMultibot("h", older, older = true)
        assertEquals(listOf("Older page", "Tail one"), history.messages.map { it.text })
        assertEquals(800L, history.start)

        val moverTail = tail.copy(latestOffset = 1200)
        val reconnect = history.applyMultibot("h", moverTail, keepOlder = true)
        assertEquals(listOf("Older page", "Tail one"), reconnect.messages.map { it.text })
        assertEquals(800L, reconnect.start)
        assertTrue(reconnect.more)

        val rewritten = history.applyMultibot("h", tail.copy(latestOffset = 1200, probeSha256 = "other"), keepOlder = true)
        assertEquals(listOf("Tail one"), rewritten.messages.map { it.text })
        assertEquals(900L, rewritten.start)
    }

    @Test fun aSlidingTailReloadKeepsThePrefixFromStartZeroAndPreservesNoMore() {
        val tail = MultibotProtocol.Event.History(
            "same",
            listOf(MultibotMessage("m3", "assistant", "Third", sourceByteRange = 700L to 800L)),
            700, 800, true, probeSha256 = "probe",
        )
        val middle = MultibotProtocol.Event.History(
            "same",
            listOf(MultibotMessage("m2", "assistant", "Second", sourceByteRange = 400L to 700L)),
            400, 700, true, probeSha256 = "probe",
        )
        val first = MultibotProtocol.Event.History(
            "same",
            listOf(MultibotMessage("m1", "user", "First", sourceByteRange = 0L to 400L)),
            0, 400, false, probeSha256 = "probe",
        )
        var history = ChatHistory().applyMultibot("h", tail, keepOlder = true)
        history = history.applyMultibot("h", middle, older = true)
        history = history.applyMultibot("h", first, older = true)
        assertEquals(0L, history.start)
        assertFalse(history.more)

        val reloaded = history.applyMultibot(
            "h",
            MultibotProtocol.Event.History(
                "same",
                listOf(MultibotMessage("m4", "assistant", "Fourth", sourceByteRange = 800L to 1000L)),
                800, 1000, true, probeSha256 = "probe",
            ),
            keepOlder = true,
        )
        assertEquals(listOf("First", "Second", "Third", "Fourth"), reloaded.messages.map { it.text })
        assertEquals(0L, reloaded.start)
        assertFalse(reloaded.more)
        assertEquals(1000L, reloaded.offset)
    }

    @Test fun aSmallFileThatGrewAndChangedProbeKeepsTheOlderPrefix() {
        val history = ChatHistory(
            sid = "same", start = 0L, probe = "probe-a", multibotHostId = "h",
            multibotMessages = listOf(
                MultibotMessage("m1", "user", "First", sourceByteRange = 0L to 300L),
                MultibotMessage("m2", "assistant", "Second", sourceByteRange = 300L to 600L),
            ),
            multibotFileSize = 3200L,
        )
        val reloaded = history.applyMultibot(
            "h",
            MultibotProtocol.Event.History(
                "same",
                listOf(MultibotMessage("m3", "assistant", "Third", sourceByteRange = 600L to 800L)),
                600, 800, true, fileSize = 3400L, probeSha256 = "probe-b",
            ),
            keepOlder = true,
        )
        assertEquals(listOf("First", "Second", "Third"), reloaded.messages.map { it.text })
        assertEquals(0L, reloaded.start)
        assertEquals(3400L, reloaded.multibotFileSize)
        assertEquals("probe-b", reloaded.probe)
    }

    @Test fun aTruncatedTranscriptReplacesTheLoadedHistory() {
        val history = ChatHistory(
            sid = "same", start = 0L, probe = "probe-a", multibotHostId = "h",
            multibotMessages = listOf(
                MultibotMessage("m1", "user", "First", sourceByteRange = 0L to 300L),
                MultibotMessage("m2", "assistant", "Second", sourceByteRange = 300L to 600L),
            ),
            multibotFileSize = 3400L,
        )
        val incoming = MultibotProtocol.Event.History(
            "same",
            listOf(MultibotMessage("m3", "assistant", "Third", sourceByteRange = 600L to 800L)),
            600, 800, true, fileSize = 3200L, probeSha256 = "probe-a",
        )
        val replaced = history.applyMultibot("h", incoming, keepOlder = true)
        assertEquals(listOf("Third"), replaced.messages.map { it.text })
        assertEquals(600L, replaced.start)

        val nullProbe = history.applyMultibot("h", incoming.copy(probeSha256 = null), keepOlder = true)
        assertEquals(listOf("Third"), nullProbe.messages.map { it.text })
    }

    @Test fun aGapBeforeTheIncomingTailReplacesTheLoadedHistory() {
        val history = ChatHistory(
            sid = "same", start = 0L, probe = "probe", multibotHostId = "h",
            multibotMessages = listOf(
                MultibotMessage("m1", "user", "First", sourceByteRange = 0L to 300L),
            ),
        )
        val incoming = MultibotProtocol.Event.History(
            "same",
            listOf(MultibotMessage("m2", "assistant", "Second", sourceByteRange = 600L to 800L)),
            600, 800, true, probeSha256 = "probe",
        )
        val replaced = history.applyMultibot("h", incoming, keepOlder = true)
        assertEquals(listOf("Second"), replaced.messages.map { it.text })
        assertEquals(600L, replaced.start)
    }
}
