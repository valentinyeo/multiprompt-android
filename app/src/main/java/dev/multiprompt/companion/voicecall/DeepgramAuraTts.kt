package dev.multiprompt.companion.voicecall

import dev.multiprompt.companion.dictation.DeepgramKey
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

private const val VOICE_HTTP_TIMEOUT_SECONDS = 30L
private const val VOICE_MAX_TTS_BYTES = 4 * 1024 * 1024
private const val VOICE_MAX_STT_BODY_BYTES = 512 * 1024

private fun readBounded(stream: InputStream, limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0
    while (total < limit) {
        val remaining = limit - total
        val count = stream.read(buffer, 0, minOf(buffer.size, remaining))
        if (count < 0) break
        out.write(buffer, 0, count)
        total += count
    }
    return out.toByteArray()
}

private fun keyFailure(apiKey: String): Result<ByteArray> = Result.failure(
    IllegalStateException(
        if (apiKey.isBlank()) "Add a Deepgram API key in Settings -> Voice."
        else "Deepgram rejected the API key format. Check Settings -> Voice."
    )
)

object DeepgramAuraTts {
    const val BASE_URL = "https://api.eu.deepgram.com/v1/speak"

    fun buildSpeakUrl(speed: VoiceSpeed, baseUrl: String = BASE_URL): String =
        "$baseUrl?model=$DEEPGRAM_TTS_MODEL&encoding=linear16&sample_rate=$DEEPGRAM_TTS_SAMPLE_RATE&container=none&speed=${speed.queryValue}&mip_opt_out=true"

    fun synthesize(
        client: OkHttpClient,
        apiKey: String,
        text: String,
        speed: VoiceSpeed = VoiceSpeed.S100,
        baseUrl: String = BASE_URL,
    ): Result<ByteArray> {
        val key = DeepgramKey.normalize(apiKey) ?: return keyFailure(apiKey)
        val cleaned = VoiceCallPrompt.prepareForSpeech(text)
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalStateException("No speakable text to send to Deepgram."))
        }
        val payload = JSONObject().put("text", cleaned).toString()
        val request = Request.Builder()
            .url(buildSpeakUrl(speed, baseUrl))
            .header("Authorization", "Token $key")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        val bounded = client.newBuilder()
            .callTimeout(VOICE_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        return try {
            bounded.newCall(request).execute().use { reply ->
                val status = reply.code
                when (status) {
                    in 200..299 -> {
                        val bytes = readBounded(reply.body.byteStream(), VOICE_MAX_TTS_BYTES)
                        if (bytes.isEmpty()) {
                            Result.failure(IllegalStateException("Deepgram returned no speech audio."))
                        } else {
                            val pcm = if (bytes.size % 2 != 0) bytes.copyOf(bytes.size - 1) else bytes
                            if (pcm.isEmpty()) {
                                Result.failure(IllegalStateException("Deepgram returned no valid speech audio."))
                            } else {
                                Result.success(pcm)
                            }
                        }
                    }
                    401, 403 -> Result.failure(IllegalStateException("Deepgram rejected the API key. Check Settings -> Voice."))
                    429 -> Result.failure(IllegalStateException("Deepgram is rate limited. Try speaking again shortly."))
                    else -> Result.failure(IllegalStateException("Deepgram speech request failed (HTTP $status)."))
                }
            }
        } catch (failure: java.io.IOException) {
            Result.failure(IllegalStateException("Cannot reach Deepgram. Check your connection and try again."))
        }
    }
}

object DeepgramListenStt {
    const val BASE_URL = "https://api.eu.deepgram.com/v1/listen"

    fun buildListenUrl(baseUrl: String = BASE_URL): String =
        "$baseUrl?model=nova-3&smart_format=true&punctuate=true&paragraphs=true&filler_words=false&encoding=linear16&sample_rate=16000&channels=1&mip_opt_out=true&language=multi"

    fun parseTranscript(status: Int, body: String): Result<String> = when (status) {
        in 200..299 -> {
            val json = runCatching { JSONObject(body) }.getOrNull()
                ?: return Result.failure(IllegalStateException("Deepgram returned an invalid response."))
            val alternative = json.optJSONObject("results")
                ?.optJSONArray("channels")
                ?.optJSONObject(0)
                ?.optJSONArray("alternatives")
                ?.optJSONObject(0)
                ?: return Result.failure(IllegalStateException("Deepgram response contained no transcript."))
            val paragraphs = (alternative.optJSONObject("paragraphs")?.opt("transcript") as? String)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val raw = (alternative.opt("transcript") as? String)?.trim().orEmpty()
            Result.success(paragraphs ?: raw)
        }
        401, 403 -> Result.failure(IllegalStateException("Deepgram rejected the API key. Check Settings -> Voice."))
        429 -> Result.failure(IllegalStateException("Deepgram is rate limited. Try speaking again shortly."))
        else -> Result.failure(IllegalStateException("Deepgram transcription request failed (HTTP $status)."))
    }

    fun transcribe(
        client: OkHttpClient,
        apiKey: String,
        pcm: ByteArray,
        baseUrl: String = BASE_URL,
    ): Result<String> {
        val key = DeepgramKey.normalize(apiKey)
            ?: return Result.failure(
                IllegalStateException(
                    if (apiKey.isBlank()) "Add a Deepgram API key in Settings -> Voice."
                    else "Deepgram rejected the API key format. Check Settings -> Voice."
                )
            )
        if (pcm.isEmpty()) {
            return Result.failure(IllegalStateException("Microphone returned no valid 16-bit audio."))
        }
        val audio = if (pcm.size % 2 != 0) pcm.copyOf(pcm.size - 1) else pcm
        val request = Request.Builder()
            .url(buildListenUrl(baseUrl))
            .header("Authorization", "Token $key")
            .header("Content-Type", "audio/raw")
            .post(audio.toRequestBody("audio/raw".toMediaType()))
            .build()
        val bounded = client.newBuilder()
            .callTimeout(VOICE_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        return try {
            bounded.newCall(request).execute().use { reply ->
                val status = reply.code
                when (status) {
                    in 200..299 -> parseTranscript(status, readBounded(reply.body.byteStream(), VOICE_MAX_STT_BODY_BYTES).toString(Charsets.UTF_8))
                    401, 403 -> Result.failure(IllegalStateException("Deepgram rejected the API key. Check Settings -> Voice."))
                    429 -> Result.failure(IllegalStateException("Deepgram is rate limited. Try speaking again shortly."))
                    else -> Result.failure(IllegalStateException("Deepgram transcription request failed (HTTP $status)."))
                }
            }
        } catch (failure: java.io.IOException) {
            Result.failure(IllegalStateException("Cannot reach Deepgram. Check your connection and try again."))
        }
    }
}
