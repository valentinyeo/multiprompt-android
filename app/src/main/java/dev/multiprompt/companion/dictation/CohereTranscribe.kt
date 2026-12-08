package dev.multiprompt.companion.dictation

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

enum class VoiceProvider(val id: String, val label: String) {
    DEEPGRAM("deepgram", "Deepgram"),
    COHERE("cohere", "Cohere Transcribe 2"),
    ;

    companion object {
        fun fromId(raw: String?): VoiceProvider = entries.firstOrNull { it.id == raw } ?: DEEPGRAM
    }
}

object CohereKey {
    private const val MAX_CHARACTERS = 256
    private val KEY_BODY = Regex("[A-Za-z0-9_-]+")

    fun normalize(raw: String): String? {
        val cleaned = raw.trim { it !in '!'..'~' || it == '\'' || it == '"' }
        if (cleaned.isEmpty() || cleaned.length > MAX_CHARACTERS) return null
        if (!KEY_BODY.matches(cleaned)) return null
        return cleaned
    }
}

object CohereTranscribe {
    const val URL = "https://api.cohere.com/v2/audio/transcriptions"
    const val MODEL = "cohere-transcribe-2.0"
    const val BOUNDARY = "multibot-cohere-boundary-7d3f1a9b"

    private const val MAX_BODY_BYTES = 512 * 1024
    private const val TIMEOUT_SECONDS = 30L
    private const val NO_AUDIO = "Microphone returned no valid 16-bit audio."
    private const val UNREACHABLE = "Cannot reach Cohere. Check your connection and try again."

    fun encodePcm16Wav(pcm: ByteArray, sampleRate: Int = 16_000, channels: Int = 1): ByteArray {
        require(pcm.isNotEmpty() && pcm.size % 2 == 0) { NO_AUDIO }
        val dataLength = pcm.size
        val blockAlign = channels * 2
        val byteRate = sampleRate * blockAlign
        val out = ByteArrayOutputStream(dataLength + 44)
        out.ascii("RIFF")
        out.le32(dataLength + 36)
        out.ascii("WAVE")
        out.ascii("fmt ")
        out.le32(16)
        out.le16(1)
        out.le16(channels)
        out.le32(sampleRate)
        out.le32(byteRate)
        out.le16(blockAlign)
        out.le16(16)
        out.ascii("data")
        out.le32(dataLength)
        out.write(pcm)
        return out.toByteArray()
    }

    fun buildMultipart(
        wav: ByteArray,
        model: String = MODEL,
        language: String = "auto",
        boundary: String = BOUNDARY,
    ): ByteArray {
        val out = ByteArrayOutputStream(wav.size + 512)
        listOf("model" to model, "language" to language).forEach { (name, value) ->
            out.ascii("--$boundary\r\n")
            out.ascii("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
            out.ascii("$value\r\n")
        }
        out.ascii("--$boundary\r\n")
        out.ascii("Content-Disposition: form-data; name=\"file\"; filename=\"dictation.wav\"\r\n")
        out.ascii("Content-Type: audio/wav\r\n\r\n")
        out.write(wav)
        out.ascii("\r\n--$boundary--\r\n")
        return out.toByteArray()
    }

    fun parseTranscript(status: Int, body: String): Result<String> = when (status) {
        in 200..299 -> {
            val json = runCatching { JSONObject(body) }.getOrNull()
            when (val text = json?.opt("text") as? String) {
                null -> Result.failure(IllegalStateException(if (json == null) "Cohere returned an invalid response." else "Cohere response contained no transcript."))
                else -> Result.success(text.trim())
            }
        }
        401, 403 -> failure("Cohere rejected the API key. Check Settings -> Voice.")
        429 -> failure("Cohere is rate limited. Try again shortly or switch back to Deepgram.")
        else -> failure("Cohere request failed (HTTP $status).")
    }

    fun transcribe(
        client: OkHttpClient,
        apiKey: String,
        pcm: ByteArray,
        url: String = URL,
        language: String = "auto",
    ): Result<String> {
        val wav = encodePcm16Wav(pcm)
        val body = buildMultipart(wav, MODEL, language, BOUNDARY)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${apiKey.trim()}")
            .header("Content-Type", "multipart/form-data; boundary=$BOUNDARY")
            .header("Accept", "application/json")
            .post(body.toRequestBody("multipart/form-data; boundary=$BOUNDARY".toMediaType()))
            .build()
        val bounded = client.newBuilder().callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
        val reply = runCatching {
            bounded.newCall(request).execute().use { response ->
                response.code to readBody(response.body.byteStream())
            }
        }.getOrElse { return failure(UNREACHABLE) }
        return parseTranscript(reply.first, reply.second)
    }

    private fun readBody(stream: java.io.InputStream): String {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (bytes.size() <= MAX_BODY_BYTES) {
            val count = stream.read(buffer)
            if (count < 0) break
            bytes.write(buffer, 0, count)
        }
        return bytes.toByteArray().toString(Charsets.UTF_8)
    }

    private fun failure(message: String): Result<String> = Result.failure(IllegalStateException(message))

    private fun ByteArrayOutputStream.ascii(text: String) = write(text.toByteArray(Charsets.US_ASCII))

    private fun ByteArrayOutputStream.le16(value: Int) {
        write(value and 0xFF)
        write((value shr 8) and 0xFF)
    }

    private fun ByteArrayOutputStream.le32(value: Int) {
        write(value and 0xFF)
        write((value shr 8) and 0xFF)
        write((value shr 16) and 0xFF)
        write((value shr 24) and 0xFF)
    }
}
