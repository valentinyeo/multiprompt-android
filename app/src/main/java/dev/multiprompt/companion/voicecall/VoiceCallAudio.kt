package dev.multiprompt.companion.voicecall

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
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

interface VoiceCallAudioRouter {
    fun enterCall()
    fun leaveCall()
}

object NoOpVoiceCallAudioRouter : VoiceCallAudioRouter {
    override fun enterCall() = Unit
    override fun leaveCall() = Unit
}

internal class AndroidVoiceCallAudioRouter(private val audioManager: AudioManager?) : VoiceCallAudioRouter {
    private var previousMode: Int? = null
    private var previousSpeakerphone: Boolean? = null
    private var active = false

    @Suppress("DEPRECATION")
    override fun enterCall() {
        if (active || audioManager == null) return
        active = true
        previousMode = runCatching { audioManager.mode }.getOrNull()
        runCatching { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
        if (hasExternalHeadset(audioManager)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val speaker = runCatching {
                audioManager.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            }.getOrNull()
            if (speaker != null) runCatching { audioManager.setCommunicationDevice(speaker) }
        } else {
            previousSpeakerphone = runCatching { audioManager.isSpeakerphoneOn }.getOrNull()
            runCatching { audioManager.isSpeakerphoneOn = true }
        }
    }

    @Suppress("DEPRECATION")
    override fun leaveCall() {
        if (!active || audioManager == null) return
        active = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        } else {
            previousSpeakerphone?.let { prev -> runCatching { audioManager.isSpeakerphoneOn = prev } }
        }
        previousMode?.let { mode -> runCatching { audioManager.mode = mode } }
        previousMode = null
        previousSpeakerphone = null
    }

    private fun hasExternalHeadset(audioManager: AudioManager): Boolean {
        val devices = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: return false
        return devices.any { device ->
            val type = device.type
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
    }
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
                if (!cancelled && isActive) {
                    if (offset >= audio.size) {
                        val totalFrames = audio.size / 2
                        val expectedMs = (totalFrames * 1000L) / DEEPGRAM_TTS_SAMPLE_RATE
                        var lastHead = -1
                        var stalledMs = 0L
                        val startedWait = System.currentTimeMillis()
                        val maxWaitMs = expectedMs + 1500L
                        while (isActive && !cancelled) {
                            val head = output.playbackHeadPosition
                            if (head >= totalFrames) break
                            if (head == lastHead) stalledMs += 15L else {
                                lastHead = head
                                stalledMs = 0L
                            }
                            if (stalledMs >= 250L && head > 0) break
                            if (System.currentTimeMillis() - startedWait >= maxWaitMs) break
                            delay(15)
                        }
                    }
                    output.stop()
                    onFinished()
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
