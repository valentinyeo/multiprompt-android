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

class MultibotVoiceTurnTest {
    private class Transport : MultibotTransport {
        override val stdout = Channel<ByteArray>(32)
        override val stderr = Channel<ByteArray>(32)
        val requests = Channel<JSONObject>(64)
        val sent = mutableListOf<String>()

        override suspend fun write(bytes: ByteArray) {
            val line = bytes.toString(Charsets.UTF_8)
            val request = JSONObject(line)
            sent += request.getString("op")
            requests.send(request)
            if (request.getString("op") == "hello") {
                emit("""{"event":"hello_ack","protocol_version":1,"daemon_version":"test","hostname":"test","pid":1}""")
            }
        }

        suspend fun emit(line: String) {
            stdout.send((line + "\n").toByteArray())
        }

        override suspend fun exitDescription(): String = "exit 0"

        override suspend fun close() {
            stdout.close()
            stderr.close()
        }

        suspend fun next(op: String): JSONObject = withTimeout(5_000) {
            var request = requests.receive()
            while (request.getString("op") != op) request = requests.receive()
            request
        }
    }

    @Test
    fun encodesVoiceTurnRequest() {
        val line = MultibotProtocol.encodeRequest(
            MultibotProtocol.Request.VoiceTurn("voice-1", "s1", "Is option two ready?")
        )
        assertTrue(line.endsWith("\n"))
        val json = JSONObject(line)
        assertEquals("voice_turn", json.getString("op"))
        assertEquals("voice-1", json.getString("request_id"))
        assertEquals("s1", json.getString("target_session_id"))
        assertEquals("Is option two ready?", json.getString("prompt"))
    }

    @Test
    fun decodesVoiceTurnReplyWithAndWithoutError() {
        val ok = MultibotProtocol.decodeEvent(
            """{"event":"voice_turn_reply","request_id":"voice-9","reply":"All set."}"""
        )
        assertEquals(MultibotProtocol.Event.VoiceTurnReply("voice-9", "All set.", null), ok)

        val nullError = MultibotProtocol.decodeEvent(
            """{"event":"voice_turn_reply","request_id":"v","reply":"hi","error":null}"""
        ) as MultibotProtocol.Event.VoiceTurnReply
        assertEquals("hi", nullError.reply)
        assertNull(nullError.error)

        val blankError = MultibotProtocol.decodeEvent(
            """{"event":"voice_turn_reply","request_id":"v","reply":"","error":"   "}"""
        ) as MultibotProtocol.Event.VoiceTurnReply
        assertNull(blankError.error)

        val failed = MultibotProtocol.decodeEvent(
            """{"event":"voice_turn_reply","request_id":"voice-10","reply":"","error":"No supported voice turn agent (claude or codex) is installed on this host."}"""
        ) as MultibotProtocol.Event.VoiceTurnReply
        assertEquals("No supported voice turn agent (claude or codex) is installed on this host.", failed.error)
    }

    @Test
    fun voiceTurnResolvesConcurrentlyWithoutBlockingAnotherRequest() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val voice = async { connection.voiceTurn("voice-1", "s1", "hello", 5_000, "/repo", "sonnet", "low") }
            val request = transport.next("voice_turn")
            assertEquals("voice-1", request.getString("request_id"))
            assertEquals("s1", request.getString("target_session_id"))
            assertEquals("hello", request.getString("prompt"))
            assertEquals("/repo", request.getString("cwd"))
            assertEquals("sonnet", request.getString("model"))
            assertEquals("low", request.getString("effort"))

            val harnesses = async { connection.listHarnesses() }
            transport.next("list_harnesses")
            transport.emit("""{"event":"harnesses","choices":[]}""")
            assertEquals(emptyList<MultibotHarnessChoice>(), withTimeout(2_000) { harnesses.await() })
            assertFalse(voice.isCompleted)

            transport.emit("""{"event":"voice_turn_reply","request_id":"voice-1","reply":"Ready."}""")
            val reply = withTimeout(2_000) { voice.await() }
            assertEquals("Ready.", reply.reply)
            assertNull(reply.error)
        } finally {
            connection.close()
        }
    }

    @Test
    fun savingTranscriptSendsNoPromptAndOnlyAcceptedPromptsNotify() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        val accepted = mutableListOf<String>()
        connection.onPromptAccepted = { accepted += it }
        try {
            val save = async {
                connection.saveVoiceTranscript("s1", "Release train", listOf(MultibotVoiceTranscriptEntry("user", "Is it live?")))
            }
            transport.next("save_voice_transcript")
            transport.emit("""{"event":"voice_transcript_saved","session_id":"s1","transcript_id":"vc-1","turn_count":1,"saved_at_ms":42}""")
            assertEquals(MultibotProtocol.Event.VoiceTranscriptSaved("s1", "vc-1", 1, 42L), withTimeout(2_000) { save.await() })
            assertEquals(listOf("hello", "save_voice_transcript"), transport.sent)
            assertTrue(accepted.isEmpty())

            val session = TmuxSession("h", "s1", 1, 0, 1, multibotSessionId = "s1", multibotAgent = "claude")
            val prompt = async { connection.sendPrompt(session, "Ship it", "c1") }
            transport.next("send_prompt")
            transport.emit("""{"event":"send_accepted","client_request_id":"c1","session_id":"s1","detail":"ok"}""")
            withTimeout(2_000) { prompt.await() }
            assertEquals(listOf("s1"), accepted)
        } finally {
            connection.close()
        }
    }

    @Test
    fun disconnectFailsPendingVoiceTurn() = runBlocking {
        val transport = Transport()
        val connection = MultibotConnection("h", { transport }, 5_000)
        try {
            val voice = async { runCatching { connection.voiceTurn("voice-2", "s1", "hello", 30_000) } }
            transport.next("voice_turn")
            transport.stdout.close()
            transport.stderr.send("daemon gone".toByteArray())
            transport.stderr.close()
            val failure = withTimeout(5_000) { voice.await().exceptionOrNull() }
            assertTrue(failure is MultibotDisconnected)
        } finally {
            connection.close()
        }
    }
}
