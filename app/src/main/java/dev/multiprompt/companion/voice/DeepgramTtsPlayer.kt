package dev.multiprompt.companion.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

interface VoiceSpeaker {
    suspend fun speak(text: String, voiceId: String, speed: Float)
    fun stop()
}

class DeepgramTtsPlayer(
    private val client: OkHttpClient,
    private val apiKey: () -> String?,
) : VoiceSpeaker {
    @Volatile private var call: Call? = null
    @Volatile private var track: AudioTrack? = null

    override suspend fun speak(text: String, voiceId: String, speed: Float) = withContext(Dispatchers.IO) {
        val spoken = text.trim()
        if (spoken.isEmpty()) return@withContext
        val key = apiKey() ?: throw IOException("Add a Deepgram API key to hear replies")
        val request = Request.Builder()
            .url(speakUrl(voiceId))
            .header("Authorization", "Token $key")
            .post(JSONObject().put("text", spoken).toString().toRequestBody(JSON))
            .build()
        val active = client.newCall(request)
        call = active
        val output = openTrack(speed)
        track = output
        var framesWritten = 0L
        try {
            active.execute().use { response ->
                if (!response.isSuccessful) throw IOException(failureMessage(response.code))
                val source = response.body.source()
                val buffer = ByteArray(CHUNK_BYTES)
                var carry = -1
                output.play()
                while (true) {
                    ensureActive()
                    val offset = if (carry >= 0) 1 else 0
                    if (carry >= 0) buffer[0] = carry.toByte()
                    val read = source.read(buffer, offset, buffer.size - offset)
                    if (read < 0) break
                    val available = offset + read
                    val even = available - available % 2
                    carry = if (even < available) buffer[available - 1].toInt() and 0xFF else -1
                    var written = 0
                    while (written < even) {
                        val result = output.write(buffer, written, even - written)
                        if (result <= 0) throw IOException("Speaker playback stopped")
                        written += result
                    }
                    framesWritten += even / 2
                }
            }
            drain(output, framesWritten, speed)
        } finally {
            if (call === active) call = null
            if (track === output) track = null
            runCatching { output.pause() }
            runCatching { output.flush() }
            runCatching { output.release() }
        }
    }

    override fun stop() {
        call?.cancel()
        track?.let { active ->
            runCatching { active.pause() }
            runCatching { active.flush() }
        }
    }

    private suspend fun drain(output: AudioTrack, frames: Long, speed: Float) {
        if (frames <= 0) return
        val limitMs = (frames * 1_000L / SAMPLE_RATE / speed.coerceAtLeast(0.5f)).toLong() + DRAIN_SLACK_MS
        val startedAt = System.currentTimeMillis()
        while (System.currentTimeMillis() - startedAt < limitMs) {
            val head = runCatching { output.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(frames)
            if (head >= frames) break
            delay(DRAIN_POLL_MS)
        }
        runCatching { output.stop() }
    }

    private fun openTrack(speed: Float): AudioTrack {
        val minimum = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val output = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(minimum, SAMPLE_RATE * 2 / 5))
            .build()
        if (speed != 1f) {
            runCatching { output.playbackParams = PlaybackParams().setSpeed(speed.coerceIn(0.5f, 2f)).setPitch(1f) }
        }
        return output
    }

    companion object {
        const val SAMPLE_RATE = 24_000
        private const val CHUNK_BYTES = 4_096
        private const val DRAIN_POLL_MS = 30L
        private const val DRAIN_SLACK_MS = 1_500L
        private val JSON = "application/json".toMediaType()

        fun speakUrl(voiceId: String): String =
            "https://api.deepgram.com/v1/speak?model=${VoiceCallVoice.fromId(voiceId).id}&encoding=linear16&sample_rate=$SAMPLE_RATE&container=none"

        fun failureMessage(code: Int): String = when (code) {
            401, 403 -> "Deepgram rejected the API key"
            402 -> "Deepgram account has no credit left"
            429 -> "Deepgram is rate limiting this key, try again shortly"
            else -> "Deepgram voice failed (HTTP $code)"
        }
    }
}
