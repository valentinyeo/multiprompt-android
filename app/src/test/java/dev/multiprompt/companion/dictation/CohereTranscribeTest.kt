package dev.multiprompt.companion.dictation

import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class CohereTranscribeTest {
    private val opaque = "cohere-test-key-aaaa-bbbb-cccc-dddd-eeee-ffff"

    @Test
    fun normalizeKeepsAnOpaqueKeyWhole() {
        assertEquals(opaque, CohereKey.normalize(opaque))
        assertEquals(opaque, CohereKey.normalize("  $opaque  "))
        assertEquals(opaque, CohereKey.normalize("\"$opaque\""))
        assertEquals(opaque, CohereKey.normalize("'$opaque'"))
        assertEquals(opaque, CohereKey.normalize("\n\t$opaque\r\n"))
        assertEquals(opaque.length, CohereKey.normalize(opaque)?.length)
        assertNotEquals(40, CohereKey.normalize(opaque)?.length)
        val upper = "ABCDEF1234567890abcdef1234567890-_"
        assertEquals(upper, CohereKey.normalize(upper))
    }

    @Test
    fun normalizeRejectsAnythingThatIsNotTheBareKey() {
        val values = listOf(
            "",
            "   ",
            "\"\"",
            "short key",
            "Bearer $opaque",
            "Token $opaque",
            "$opaque trailing",
            "x".repeat(257),
            "kéy$opaque",
            "$opaque.$opaque",
            "$opaque/$opaque",
            "$opaque+$opaque",
            "$opaque=",
        )
        for (value in values) {
            assertNull(value, CohereKey.normalize(value))
        }
        assertEquals(256, CohereKey.normalize("k".repeat(256))?.length)
        assertNull(CohereKey.normalize("k".repeat(257)))
    }

    @Test
    fun wavHeaderIsTheExactRiffShape() {
        val pcm = byteArrayOf(1, 0, 2, 0)
        val wav = CohereTranscribe.encodePcm16Wav(pcm)
        assertEquals(48, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals(40, le32(wav, 4))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals(16, le32(wav, 16))
        assertEquals(1, le16(wav, 20))
        assertEquals(1, le16(wav, 22))
        assertEquals(16_000, le32(wav, 24))
        assertEquals(32_000, le32(wav, 28))
        assertEquals(2, le16(wav, 32))
        assertEquals(16, le16(wav, 34))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        assertEquals(4, le32(wav, 40))
        assertArrayEquals(pcm, wav.copyOfRange(44, 48))
    }

    @Test
    fun wavHeaderScalesWithRateAndChannels() {
        val wav = CohereTranscribe.encodePcm16Wav(ByteArray(64), sampleRate = 48_000, channels = 2)
        assertEquals(108, wav.size)
        assertEquals(100, le32(wav, 4))
        assertEquals(2, le16(wav, 22))
        assertEquals(48_000, le32(wav, 24))
        assertEquals(192_000, le32(wav, 28))
        assertEquals(4, le16(wav, 32))
        assertEquals(64, le32(wav, 40))
    }

    @Test
    fun wavRejectsAudioThatIsNotWholeSamples() {
        for (pcm in listOf(ByteArray(0), ByteArray(1), ByteArray(3))) {
            try {
                CohereTranscribe.encodePcm16Wav(pcm)
                fail("expected IllegalArgumentException for ${pcm.size} bytes")
            } catch (expected: IllegalArgumentException) {
                assertEquals("Microphone returned no valid 16-bit audio.", expected.message)
            }
        }
    }

    @Test
    fun multipartSendsModelAndLanguageBeforeTheFile() {
        val wav = CohereTranscribe.encodePcm16Wav(byteArrayOf(7, 0))
        val body = String(CohereTranscribe.buildMultipart(wav), Charsets.ISO_8859_1)
        val model = body.indexOf("name=\"model\"")
        val language = body.indexOf("name=\"language\"")
        val file = body.indexOf("name=\"file\"")
        assertTrue(model in 0 until language)
        assertTrue(language < file)
        assertTrue(body.contains("--${CohereTranscribe.BOUNDARY}\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\ncohere-transcribe-2.0\r\n"))
        assertTrue(body.contains("--${CohereTranscribe.BOUNDARY}\r\nContent-Disposition: form-data; name=\"language\"\r\n\r\nauto\r\n"))
        assertTrue(body.contains("filename=\"dictation.wav\""))
        assertTrue(body.contains("Content-Type: audio/wav"))
        assertTrue(body.endsWith("\r\n--${CohereTranscribe.BOUNDARY}--\r\n"))
        assertTrue(body.length > wav.size)
    }

    @Test
    fun parseReadsTheTranscript() {
        assertEquals("hello", CohereTranscribe.parseTranscript(200, """{"text":"hello"}""").getOrThrow())
        assertEquals("hello there", CohereTranscribe.parseTranscript(200, """{"text":"  hello there \n"}""").getOrThrow())
        assertEquals("", CohereTranscribe.parseTranscript(201, """{"text":""}""").getOrThrow())
    }

    @Test
    fun parseExplainsTheFailure() {
        assertEquals(
            "Cohere rejected the API key. Check Settings -> Voice.",
            CohereTranscribe.parseTranscript(401, """{"error":"unauthorized"}""").exceptionOrNull()?.message,
        )
        assertEquals(
            "Cohere rejected the API key. Check Settings -> Voice.",
            CohereTranscribe.parseTranscript(403, "").exceptionOrNull()?.message,
        )
        assertEquals(
            "Cohere is rate limited. Try again shortly or switch back to Deepgram.",
            CohereTranscribe.parseTranscript(429, "").exceptionOrNull()?.message,
        )
        assertEquals(
            "Cohere request failed (HTTP 500).",
            CohereTranscribe.parseTranscript(500, "").exceptionOrNull()?.message,
        )
        assertEquals(
            "Cohere returned an invalid response.",
            CohereTranscribe.parseTranscript(200, "<html>").exceptionOrNull()?.message,
        )
        assertEquals(
            "Cohere response contained no transcript.",
            CohereTranscribe.parseTranscript(200, """{"words":[]}""").exceptionOrNull()?.message,
        )
        assertEquals(
            "Cohere response contained no transcript.",
            CohereTranscribe.parseTranscript(200, """{"text":7}""").exceptionOrNull()?.message,
        )
    }

    @Test
    fun transcribeRefusesAudioBeforeTouchingTheNetwork() {
        try {
            CohereTranscribe.transcribe(OkHttpClient(), opaque, ByteArray(0))
            fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertEquals("Microphone returned no valid 16-bit audio.", expected.message)
        }
    }

    @Test
    fun providerIdsRoundTrip() {
        assertEquals(VoiceProvider.COHERE, VoiceProvider.fromId("cohere"))
        assertEquals(VoiceProvider.DEEPGRAM, VoiceProvider.fromId("deepgram"))
        assertEquals(VoiceProvider.DEEPGRAM, VoiceProvider.fromId(null))
        assertEquals(VoiceProvider.DEEPGRAM, VoiceProvider.fromId("other"))
        assertEquals(VoiceProvider.COHERE, VoiceProvider.fromId(VoiceProvider.COHERE.id))
        assertEquals("Cohere Transcribe 2", VoiceProvider.COHERE.label)
    }

    private companion object {
        fun le16(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

        fun le32(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xFF) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 3].toInt() and 0xFF) shl 24)
    }
}
