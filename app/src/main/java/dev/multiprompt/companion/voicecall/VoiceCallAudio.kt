package dev.multiprompt.companion.voicecall

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

interface VoiceCallSpeaker {
    fun playPcm24k(pcm: ByteArray, onFinished: () -> Unit)
    fun stop()
    fun release()
}

interface VoiceCallRecorder {
    val aecState: AecState
    fun start(): Boolean
    fun read(buffer: ByteArray): Int
    fun stop()
    fun release()
}

internal class AndroidVoiceCallRecorder private constructor(
    private val recorder: AudioRecord,
    private val echoCanceler: AcousticEchoCanceler?,
    override val aecState: AecState,
) : VoiceCallRecorder {
    @SuppressLint("MissingPermission")
    override fun start(): Boolean {
        recorder.startRecording()
        return recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
    }

    override fun read(buffer: ByteArray): Int = recorder.read(buffer, 0, buffer.size)

    override fun stop() {
        runCatching { recorder.stop() }
    }

    override fun release() {
        runCatching { echoCanceler?.release() }
        runCatching { recorder.release() }
    }

    companion object {
        @SuppressLint("MissingPermission")
        fun create(): VoiceCallRecorder? {
            val minimum = runCatching {
                AudioRecord.getMinBufferSize(
                    CAPTURE_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
            }.getOrDefault(0)
            if (minimum <= 0) return null
            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    CAPTURE_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minimum, FRAME_BYTES * 4),
                )
            }.getOrNull() ?: return null
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder.release() }
                return null
            }
            val canceler = runCatching { AcousticEchoCanceler.create(recorder.audioSessionId) }.getOrNull()
            val enabled = canceler != null && runCatching {
                canceler.setEnabled(true)
                canceler.getEnabled()
            }.getOrDefault(false)
            if (!enabled) runCatching { canceler?.release() }
            return AndroidVoiceCallRecorder(recorder, if (enabled) canceler else null, if (enabled) AecState.ON else AecState.ABSENT)
        }
    }
}

internal class AndroidVoiceCallSpeaker : VoiceCallSpeaker {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playback: Job? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var cancelled = false

    override fun playPcm24k(pcm: ByteArray, onFinished: () -> Unit) {
        stop()
        cancelled = false
        val audio = if (pcm.size % 2 != 0) pcm.copyOf(pcm.size - 1) else pcm
        if (audio.isEmpty()) {
            onFinished()
            return
        }
        playback = scope.launch {
            val output = createTrack()
            if (output == null) {
                if (!cancelled) onFinished()
                return@launch
            }
            track = output
            try {
                output.play()
                var offset = 0
                while (isActive && offset < audio.size) {
                    if (cancelled) break
                    val end = minOf(offset + PLAY_SLICE_BYTES, audio.size)
                    val written = output.write(audio, offset, end - offset)
                    if (written < 0) break
                    if (written == 0) {
                        delay(5)
                        continue
                    }
                    offset += written
                }
                if (!cancelled && isActive && offset >= audio.size) {
                    val totalFrames = audio.size / 2
                    while (isActive && !cancelled && output.playbackHeadPosition < totalFrames) delay(15)
                    if (!cancelled && isActive) {
                        output.stop()
                        onFinished()
                    }
                }
            } catch (_: Throwable) {
                if (!cancelled && isActive) onFinished()
            } finally {
                runCatching { output.release() }
                if (track === output) track = null
            }
        }
    }

    override fun stop() {
        cancelled = true
        playback?.cancel()
        playback = null
        val output = track
        track = null
        if (output != null) {
            runCatching { output.pause() }
            runCatching { output.flush() }
        }
    }

    override fun release() {
        stop()
        scope.cancel()
    }

    private fun createTrack(): AudioTrack? {
        val minimum = runCatching {
            AudioTrack.getMinBufferSize(
                DEEPGRAM_TTS_SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        }.getOrDefault(0)
        if (minimum <= 0) return null
        val output = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(DEEPGRAM_TTS_SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minimum, PLAY_SLICE_BYTES * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return null
        if (output.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { output.release() }
            return null
        }
        return output
    }

    private companion object {
        const val PLAY_SLICE_BYTES = 4096
    }
}
