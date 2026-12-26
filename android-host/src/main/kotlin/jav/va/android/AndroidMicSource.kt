package jav.va.android

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import jav.va.AudioSource
import jav.va.FRAME_SAMPLES
import jav.va.SAMPLE_RATE

/**
 * 16 kHz mono microphone with echo cancellation (owner: on speaker Jav heard itself and answered itself, forever).
 * VOICE_COMMUNICATION is the source the phone cancels its own playback on (the call path; Samsung does it in hardware),
 * plus Android's AcousticEchoCanceler where the device has one. Falls back to VOICE_RECOGNITION (no cancelling).
 */
class AndroidMicSource : AudioSource {
    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    @Volatile override var name = "Android mic (16 kHz)"
        private set

    @SuppressLint("MissingPermission") // checked before the service starts
    override fun start() {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        fun open(src: Int) = runCatching {
            AudioRecord(src, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME_SAMPLES * 2 * 4))
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }.getOrNull()
        val comm = open(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
        val r = comm ?: open(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        check(r != null) { "AudioRecord failed to initialize" }
        aec = if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(r.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
        name = "Android mic (${if (comm != null) "VOICE_COMMUNICATION" else "VOICE_RECOGNITION"}${if (aec?.enabled == true) " + AEC" else ""}, 16 kHz)"
        r.startRecording()
        record = r
    }

    override fun read(buffer: ShortArray, offset: Int, length: Int): Int {
        val r = record ?: return -1
        val n = r.read(buffer, offset, length, AudioRecord.READ_BLOCKING)
        return if (n < 0) -1 else n
    }

    override fun stop() {
        aec?.release(); aec = null
        record?.run { try { stop() } catch (_: IllegalStateException) {}; release() }
        record = null
    }
}
