package dev.multiprompt.companion.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import dev.multiprompt.companion.dictation.MicSource

internal class CallMicSource private constructor(
    private val recorder: AudioRecord,
    private val echoCanceler: AcousticEchoCanceler?,
    private val noiseSuppressor: NoiseSuppressor?,
) : MicSource {
    @SuppressLint("MissingPermission")
    override fun start(): Boolean {
        recorder.startRecording()
        return recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
    }

    override fun read(buffer: ByteArray): Int = recorder.read(buffer, 0, buffer.size)
    override fun stop() = recorder.stop()

    override fun release() {
        runCatching { echoCanceler?.release() }
        runCatching { noiseSuppressor?.release() }
        recorder.release()
    }

    companion object {
        const val SAMPLE_RATE = 16_000

        @SuppressLint("MissingPermission")
        fun create(): CallMicSource? {
            val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minimum <= 0) return null
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minimum, 6_400),
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return null
            }
            val session = recorder.audioSessionId
            val echo = if (AcousticEchoCanceler.isAvailable()) {
                runCatching { AcousticEchoCanceler.create(session)?.apply { enabled = true } }.getOrNull()
            } else {
                null
            }
            val noise = if (NoiseSuppressor.isAvailable()) {
                runCatching { NoiseSuppressor.create(session)?.apply { enabled = true } }.getOrNull()
            } else {
                null
            }
            return CallMicSource(recorder, echo, noise)
        }
    }
}

internal class CallAudioRoute(context: Context) {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private var previousMode: Int? = null
    private var legacySpeaker: Boolean? = null

    fun enter() {
        val manager = audio ?: return
        if (previousMode != null) return
        previousMode = manager.mode
        runCatching { manager.mode = AudioManager.MODE_IN_COMMUNICATION }
        if (headsetConnected(manager)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            manager.availableCommunicationDevices
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?.let { speaker -> runCatching { manager.setCommunicationDevice(speaker) } }
        } else {
            @Suppress("DEPRECATION")
            legacySpeaker = manager.isSpeakerphoneOn
            @Suppress("DEPRECATION")
            runCatching { manager.isSpeakerphoneOn = true }
        }
    }

    fun leave() {
        val manager = audio ?: return
        val mode = previousMode ?: return
        previousMode = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { manager.clearCommunicationDevice() }
        } else {
            legacySpeaker?.let { value ->
                @Suppress("DEPRECATION")
                runCatching { manager.isSpeakerphoneOn = value }
            }
            legacySpeaker = null
        }
        runCatching { manager.mode = mode }
    }

    private fun headsetConnected(manager: AudioManager): Boolean =
        manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
}
