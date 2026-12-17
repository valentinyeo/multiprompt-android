package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.TmuxSession
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotRewindTest {
    private val baseSession: TmuxSession =
        MultibotSessionSummary("s1", "claude", "Demo", "/repo", "/p.jsonl", 1000, false).toTmuxSession("h")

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

    private fun message(
        role: String = "user",
        pending: Boolean = false,
        requestId: String = "m1",
        delivery: String? = null,
        multibot: MultibotMessage? = MultibotMessage("m1", "user", "hello"),
    ) = ChatHistoryMessage(
        key = "k1",
        role = role,
        text = "hello",
        timestamp = "2026-01-01T00:00:00Z",
        offset = 0,
        end = 5,
        requestId = requestId,
        pending = pending,
        delivery = delivery,
        multibot = multibot,
    )

    @Test fun rewindRequestEncodesWireShape() {
        val line = MultibotProtocol.encodeRequest(
            MultibotProtocol.Request.RewindSession("s1", "claude", "/p.jsonl", "m-9"),
        )
        assertEquals(1, line.count { it == '\n' })
        assertTrue(line.endsWith('\n'))
        val json = JSONObject(line)
        assertEquals("rewind_session", json.getString("op"))
        assertEquals("s1", json.getString("session_id"))
        assertEquals("claude", json.getString("agent"))
        assertEquals("/p.jsonl", json.getString("source_path"))
        assertEquals("m-9", json.getString("message_id"))
    }

    @Test fun sessionRewoundDecodesInPlaceAndMoved() {
        val inPlace = MultibotProtocol.decodeEvent(
            """{"event":"session_rewound","session_id":"s1","agent":"claude","source_path":"/p.jsonl","restored_text":"try again"}""",
        )
        assertEquals(
            MultibotProtocol.Event.SessionRewound("s1", "claude", "/p.jsonl", "try again", null, null),
            inPlace,
        )
        val moved = MultibotProtocol.decodeEvent(
            """{"event":"session_rewound","session_id":"s1","agent":"codex","source_path":"/p.jsonl","restored_text":"try again","new_session_id":"s2","new_source_path":"/q.jsonl"}""",
        ) as MultibotProtocol.Event.SessionRewound
        assertEquals("s2", moved.newSessionId)
        assertEquals("/q.jsonl", moved.newSourcePath)
        assertEquals("try again", moved.restoredText)
        val missingText = MultibotProtocol.decodeEvent(
            """{"event":"session_rewound","session_id":"s1","agent":"antigravity","source_path":"/p.jsonl"}""",
        ) as MultibotProtocol.Event.SessionRewound
        assertEquals("", missingText.restoredText)
        assertNull(missingText.newSessionId)
        assertNull(missingText.newSourcePath)
    }

    @Test fun supportsOnlyClaudeAntigravityAndCodex() {
        listOf("claude", "antigravity", "codex", "Claude").forEach { agent ->
            assertTrue(agent, MultibotRewind.supports(agent))
        }
        listOf("shell", "pi", "cursor").forEach { agent ->
            assertFalse(agent, MultibotRewind.supports(agent))
        }
    }

    @Test fun canRewindAllowsSavedUserMultibotMessagesOnSupportedHarnesses() {
        listOf("claude", "antigravity", "codex").forEach { agent ->
            val session = baseSession.copy(multibotAgent = agent)
            assertTrue(agent, MultibotRewind.canRewind(session, message()))
        }
    }

    @Test fun canRewindRejectsUnsupportedOrUnsavedMessages() {
        assertFalse(MultibotRewind.canRewind(null, message()))
        assertFalse(MultibotRewind.canRewind(baseSession.copy(multibotSessionId = ""), message()))
        listOf("pi", "shell", "cursor").forEach { agent ->
            assertFalse(agent, MultibotRewind.canRewind(baseSession.copy(multibotAgent = agent), message()))
        }
        assertFalse(MultibotRewind.canRewind(baseSession, message(role = "assistant")))
        assertFalse(MultibotRewind.canRewind(baseSession, message(pending = true)))
        assertFalse(MultibotRewind.canRewind(baseSession, message(delivery = "Queued")))
        assertFalse(MultibotRewind.canRewind(baseSession, message(requestId = "")))
        assertFalse(MultibotRewind.canRewind(baseSession, message(requestId = "  ")))
        assertFalse(MultibotRewind.canRewind(baseSession, message(multibot = null)))
    }

    @Test fun applyRewoundSessionMovesOrKeepsTheChatIdentity() {
        val moved = MultibotRewind.applyRewoundSession(
            baseSession,
            MultibotProtocol.Event.SessionRewound("s1", "claude", "/p.jsonl", "hello", "s2", "/q.jsonl"),
        )
        assertEquals("s2", moved.name)
        assertEquals("s2", moved.multibotSessionId)
        assertEquals("/q.jsonl", moved.multibotSourcePath)
        val inPlace = MultibotRewind.applyRewoundSession(
            baseSession,
            MultibotProtocol.Event.SessionRewound("s1", "claude", "/p.jsonl", "hello"),
        )
        assertEquals(baseSession.name, inPlace.name)
        assertEquals(baseSession.multibotSessionId, inPlace.multibotSessionId)
        assertEquals(baseSession.multibotSourcePath, inPlace.multibotSourcePath)
        val blank = MultibotRewind.applyRewoundSession(
            baseSession,
            MultibotProtocol.Event.SessionRewound("s1", "claude", "/p.jsonl", "hello", "  ", " "),
        )
        assertEquals(baseSession.name, blank.name)
        assertEquals(baseSession.multibotSourcePath, blank.multibotSourcePath)
    }

    @Test fun rewindSessionSendsRequestAndResolvesSessionRewound(): Unit = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val result = async { connection.rewindSession(baseSession, "m-9") }
            val request = transport.next("rewind_session")
            assertEquals("s1", request.getString("session_id"))
            assertEquals("claude", request.getString("agent"))
            assertEquals("/p.jsonl", request.getString("source_path"))
            assertEquals("m-9", request.getString("message_id"))
            transport.emit(
                """{"event":"session_rewound","session_id":"s1","agent":"claude","source_path":"/p.jsonl","restored_text":"try again","new_session_id":"s2","new_source_path":"/q.jsonl"}""",
            )
            val rewound = withTimeout(5_000) { result.await() }
            assertEquals("s2", rewound.newSessionId)
            assertEquals("/q.jsonl", rewound.newSourcePath)
            assertEquals("try again", rewound.restoredText)
        } finally {
            connection.close()
        }
    }
}
