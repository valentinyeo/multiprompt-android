package dev.multiprompt.companion.reader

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

class MultibotVoiceTurnProtocolTest {
    private class Transport : MultibotTransport {
        override val stdout = Channel<ByteArray>(32)
        override val stderr = Channel<ByteArray>(32)
        private val requests = Channel<JSONObject>(64)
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

    @Test fun voiceTurnEncodesTheDaemonWireShape() {
        val line = MultibotProtocol.encodeRequest(MultibotProtocol.Request.VoiceTurn("voice-1", "s-1", "Is option two ready?"))
        assertTrue(line.endsWith("\n"))
        val json = JSONObject(line)
        assertEquals("voice_turn", json.getString("op"))
        assertEquals("voice-1", json.getString("request_id"))
        assertEquals("s-1", json.getString("target_session_id"))
        assertEquals("Is option two ready?", json.getString("prompt"))
    }

    @Test fun voiceTurnReplyDecodesASuccessfulAnswer() {
        val event = MultibotProtocol.decodeEvent("""{"event":"voice_turn_reply","request_id":"voice-1","reply":"All set, option two is sent."}""")
        assertEquals(MultibotProtocol.Event.VoiceTurnReply("voice-1", "All set, option two is sent.", null), event)
    }

    @Test fun voiceTurnReplyDecodesAnError() {
        val event = MultibotProtocol.decodeEvent(
            """{"event":"voice_turn_reply","request_id":"voice-2","reply":"","error":"No supported voice turn agent (claude or codex) is installed on this host."}""",
        ) as MultibotProtocol.Event.VoiceTurnReply
        assertEquals("voice-2", event.requestId)
        assertEquals("", event.reply)
        assertEquals("No supported voice turn agent (claude or codex) is installed on this host.", event.error)
    }

    @Test fun voiceTurnReplyWithoutReplyFieldIsEmpty() {
        val event = MultibotProtocol.decodeEvent("""{"event":"voice_turn_reply","request_id":"voice-3","error":null}""") as MultibotProtocol.Event.VoiceTurnReply
        assertEquals("", event.reply)
        assertNull(event.error)
    }

    @Test fun slowVoiceTurnNeverBlocksOtherRequests() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val voice = async { connection.voiceTurn("s-1", "What is the build status?", requestId = "voice-1") }
            val sent = transport.next("voice_turn")
            assertEquals("voice-1", sent.getString("request_id"))
            assertEquals("s-1", sent.getString("target_session_id"))
            val rooms = async { connection.listRooms() }
            transport.next("list_rooms")
            transport.emit("""{"event":"rooms","rooms":[]}""")
            assertEquals(emptyList<RoomSummary>(), withTimeout(5_000) { rooms.await() })
            assertFalse(voice.isCompleted)
            transport.emit("""{"event":"voice_turn_reply","request_id":"voice-1","reply":"The build is green."}""")
            assertEquals("The build is green.", withTimeout(5_000) { voice.await() }.getOrThrow())
        } finally { connection.close() }
    }

    @Test fun voiceTurnRepliesRouteByRequestId() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val first = async { connection.voiceTurn("s-1", "First question", requestId = "voice-a") }
            transport.next("voice_turn")
            val second = async { connection.voiceTurn("s-1", "Second question", requestId = "voice-b") }
            transport.next("voice_turn")
            transport.emit("""{"event":"voice_turn_reply","request_id":"voice-b","reply":"Second answer"}""")
            assertEquals("Second answer", withTimeout(5_000) { second.await() }.getOrThrow())
            assertFalse(first.isCompleted)
            transport.emit("""{"event":"voice_turn_reply","request_id":"voice-a","reply":"First answer"}""")
            assertEquals("First answer", withTimeout(5_000) { first.await() }.getOrThrow())
        } finally { connection.close() }
    }

    @Test fun voiceTurnErrorReplyFailsWithTheDaemonMessage() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val voice = async { connection.voiceTurn("s-1", "Hello?", requestId = "voice-1") }
            transport.next("voice_turn")
            transport.emit("""{"event":"voice_turn_reply","request_id":"voice-1","reply":"","error":"Voice turn timed out"}""")
            val result = withTimeout(5_000) { voice.await() }
            assertTrue(result.isFailure)
            assertEquals("Voice turn timed out", result.exceptionOrNull()?.message)
        } finally { connection.close() }
    }

    @Test fun voiceTurnTimesOutWithoutDroppingTheConnection() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val voice = async { connection.voiceTurn("s-1", "Hello?", requestId = "voice-1", timeoutMs = 200) }
            transport.next("voice_turn")
            val result = withTimeout(5_000) { voice.await() }
            assertTrue(result.isFailure)
            val rooms = async { connection.listRooms() }
            transport.next("list_rooms")
            transport.emit("""{"event":"rooms","rooms":[]}""")
            assertEquals(emptyList<RoomSummary>(), withTimeout(5_000) { rooms.await() })
        } finally { connection.close() }
    }

    @Test fun droppedConnectionFailsAPendingVoiceTurn() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val voice = async { connection.voiceTurn("s-1", "Hello?", requestId = "voice-1") }
            transport.next("voice_turn")
            transport.stdout.close()
            val result = withTimeout(5_000) { voice.await() }
            assertTrue(result.isFailure)
        } finally { connection.close() }
    }
}
