package dev.multiprompt.companion.voicecall

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepgramAuraTtsTest {
    private val key = "deepgram-test-key-aaaa-bbbb-cccc-dddd-eeee"

    @Test
    fun speakUrlCarriesExactQueryParamsForEverySpeed() {
        assertEquals(
            "https://api.eu.deepgram.com/v1/speak?model=aura-2-thalia-en&encoding=linear16&sample_rate=24000&container=none&speed=1.0&mip_opt_out=true",
            DeepgramAuraTts.buildSpeakUrl(VoiceSpeed.S100),
        )
        assertEquals(
            "https://api.eu.deepgram.com/v1/speak?model=aura-2-thalia-en&encoding=linear16&sample_rate=24000&container=none&speed=1.25&mip_opt_out=true",
            DeepgramAuraTts.buildSpeakUrl(VoiceSpeed.S125),
        )
        assertEquals(
            "https://api.eu.deepgram.com/v1/speak?model=aura-2-thalia-en&encoding=linear16&sample_rate=24000&container=none&speed=1.4&mip_opt_out=true",
            DeepgramAuraTts.buildSpeakUrl(VoiceSpeed.S140),
        )
        assertEquals(
            "https://api.eu.deepgram.com/v1/speak?model=aura-2-thalia-en&encoding=linear16&sample_rate=24000&container=none&speed=1.5&mip_opt_out=true",
            DeepgramAuraTts.buildSpeakUrl(VoiceSpeed.S150),
        )
        assertEquals(
            "http://127.0.0.1:1234/v1/speak?model=aura-2-thalia-en&encoding=linear16&sample_rate=24000&container=none&speed=1.25&mip_opt_out=true",
            DeepgramAuraTts.buildSpeakUrl(VoiceSpeed.S125, "http://127.0.0.1:1234/v1/speak"),
        )
    }

    @Test
    fun synthesizePostsJsonWithTokenAuthAndTrimsOddTrailingByte() {
        val server = OneShotServer(200, byteArrayOf(1, 0, 2, 0, 9)).also { it.start() }
        try {
            val result = DeepgramAuraTts.synthesize(
                OkHttpClient(),
                "  \"$key\" ",
                "**Hello** there `code`",
                baseUrl = server.baseUrl(),
            )
            server.await()
            val pcm = result.getOrThrow()
            assertArrayEquals(byteArrayOf(1, 0, 2, 0), pcm)
            assertEquals("POST", server.method)
            assertEquals("/v1/speak?${speakQuery()}", server.pathAndQuery)
            assertEquals("Token $key", server.headers["authorization"])
            assertTrue(server.headers["content-type"].orEmpty().startsWith("application/json"))
            assertEquals("Hello there code", JSONObject(server.body.toString(Charsets.UTF_8)).getString("text"))
        } finally {
            server.close()
        }
    }

    @Test
    fun synthesizeUsesSelectedSpeedInTheQuery() {
        val server = OneShotServer(200, byteArrayOf(4, 0)).also { it.start() }
        try {
            val result = DeepgramAuraTts.synthesize(OkHttpClient(), key, "Hello.", VoiceSpeed.S150, server.baseUrl())
            server.await()
            assertArrayEquals(byteArrayOf(4, 0), result.getOrThrow())
            assertTrue(server.pathAndQuery.contains("speed=1.5"))
            assertTrue(server.pathAndQuery.contains("model=aura-2-thalia-en"))
        } finally {
            server.close()
        }
    }

    @Test
    fun synthesizeMapsAuthRateLimitAndServerErrors() {
        val cases = listOf(
            401 to "Deepgram rejected the API key. Check Settings -> Voice.",
            403 to "Deepgram rejected the API key. Check Settings -> Voice.",
            429 to "Deepgram is rate limited. Try speaking again shortly.",
            500 to "Deepgram speech request failed (HTTP 500).",
        )
        for ((status, expected) in cases) {
            val server = OneShotServer(status, "denied".toByteArray()).also { it.start() }
            try {
                val error = DeepgramAuraTts.synthesize(OkHttpClient(), key, "Hello.", baseUrl = server.baseUrl()).exceptionOrNull()
                server.await()
                assertEquals(expected, error?.message)
            } finally {
                server.close()
            }
        }
    }

    @Test
    fun synthesizeRejectsMissingKeyAndUnspeakableText() {
        val missing = DeepgramAuraTts.synthesize(OkHttpClient(), "short", "Hello.").exceptionOrNull()
        assertTrue(missing?.message.orEmpty().contains("API key"))
        val empty = DeepgramAuraTts.synthesize(OkHttpClient(), key, "```code```").exceptionOrNull()
        assertTrue(empty?.message.orEmpty().contains("speakable text"))
    }

    @Test
    fun listenUrlIsExactAndTranscribePostsRawAudio() {
        assertEquals(
            "https://api.eu.deepgram.com/v1/listen?model=nova-3&smart_format=true&punctuate=true&paragraphs=true&filler_words=false&encoding=linear16&sample_rate=16000&channels=1&mip_opt_out=true&language=multi",
            DeepgramListenStt.buildListenUrl(),
        )
        val response = """{"results":{"channels":[{"alternatives":[{"transcript":" raw text ","paragraphs":{"transcript":"  Hello.\n\nGrüße!  "}}]}]}}"""
        val server = OneShotServer(200, response.toByteArray(Charsets.UTF_8), "/v1/listen").also { it.start() }
        try {
            val pcm = byteArrayOf(1, 0, 2, 0)
            val result = DeepgramListenStt.transcribe(OkHttpClient(), key, pcm, server.baseUrl())
            server.await()
            assertEquals("Hello.\n\nGrüße!", result.getOrThrow())
            assertEquals("POST", server.method)
            assertEquals(
                "/v1/listen?model=nova-3&smart_format=true&punctuate=true&paragraphs=true&filler_words=false&encoding=linear16&sample_rate=16000&channels=1&mip_opt_out=true&language=multi",
                server.pathAndQuery,
            )
            assertEquals("Token $key", server.headers["authorization"])
            assertTrue(server.headers["content-type"].orEmpty().startsWith("audio/raw"))
            assertArrayEquals(pcm, server.body)
        } finally {
            server.close()
        }
    }

    @Test
    fun listenTranscriptFallsBackToRawTextAndMapsFailures() {
        val rawOnly = """{"results":{"channels":[{"alternatives":[{"transcript":" raw text "}]}]}}"""
        assertEquals("raw text", DeepgramListenStt.parseTranscript(200, rawOnly).getOrThrow())
        assertNotNull(DeepgramListenStt.parseTranscript(200, "{}").exceptionOrNull())
        assertEquals(
            "Deepgram rejected the API key. Check Settings -> Voice.",
            DeepgramListenStt.parseTranscript(401, "").exceptionOrNull()?.message,
        )
        assertEquals(
            "Deepgram is rate limited. Try speaking again shortly.",
            DeepgramListenStt.parseTranscript(429, "").exceptionOrNull()?.message,
        )
    }

    private fun speakQuery(): String =
        "model=aura-2-thalia-en&encoding=linear16&sample_rate=24000&container=none&speed=1.0&mip_opt_out=true"

    private class OneShotServer(
        private val status: Int,
        private val responseBody: ByteArray,
        private val basePath: String = "/v1/speak",
    ) : Closeable {
        private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        @Volatile var method: String = ""
        @Volatile var pathAndQuery: String = ""
        @Volatile var headers: Map<String, String> = emptyMap()
        @Volatile var body: ByteArray = ByteArray(0)
        private val thread = Thread { acceptOnce() }.apply { isDaemon = true }

        fun start(): OneShotServer {
            thread.start()
            return this
        }

        fun baseUrl(): String = "http://127.0.0.1:${server.localPort}$basePath"

        fun await() {
            thread.join(5_000)
        }

        override fun close() {
            runCatching { server.close() }
            thread.join(2_000)
        }

        private fun acceptOnce() {
            runCatching {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val input = socket.getInputStream()
                    val headerText = readHeaders(input)
                    val lines = headerText.split("\r\n")
                    val requestLine = lines.firstOrNull().orEmpty().split(" ")
                    method = requestLine.getOrElse(0) { "" }
                    pathAndQuery = requestLine.getOrElse(1) { "" }
                    val parsed = mutableMapOf<String, String>()
                    for (line in lines.drop(1)) {
                        val colon = line.indexOf(':')
                        if (colon > 0) parsed[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                    }
                    headers = parsed
                    val length = parsed["content-length"]?.toIntOrNull() ?: 0
                    val payload = ByteArray(length)
                    var read = 0
                    while (read < length) {
                        val count = input.read(payload, read, length - read)
                        if (count < 0) break
                        read += count
                    }
                    body = payload.copyOf(read)
                    val reason = when (status) {
                        200 -> "OK"
                        401 -> "Unauthorized"
                        403 -> "Forbidden"
                        429 -> "Too Many Requests"
                        else -> "Error"
                    }
                    val out = socket.getOutputStream()
                    out.write("HTTP/1.1 $status $reason\r\nContent-Length: ${responseBody.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                    out.write(responseBody)
                    out.flush()
                }
            }
        }

        private fun readHeaders(input: InputStream): String {
            val bytes = ByteArrayOutputStream()
            val terminator = byteArrayOf(13, 10, 13, 10)
            var matched = 0
            while (true) {
                val next = input.read()
                if (next < 0) break
                bytes.write(next)
                if (next.toByte() == terminator[matched]) {
                    matched += 1
                    if (matched == terminator.size) break
                } else {
                    matched = if (next == 13) 1 else 0
                }
            }
            return bytes.toByteArray().toString(Charsets.ISO_8859_1)
        }
    }
}
