package jav.va.android

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import jav.va.AudioSource
import jav.va.FRAME_SAMPLES
import jav.va.SAMPLE_RATE

/** 16 kHz mono microphone. VOICE_RECOGNITION = no AGC/noise suppression tuned for calls. */
class AndroidMicSource : AudioSource {
    private var record: AudioRecord? = null
    override val name = "Android mic (VOICE_RECOGNITION, 16 kHz)"

    @SuppressLint("MissingPermission") // checked before the service starts
    override fun start() {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(min, FRAME_SAMPLES * 2 * 4),
        )
        check(r.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord failed to initialize" }
        r.startRecording()
        record = r
    }

    override fun read(buffer: ShortArray, offset: Int, length: Int): Int {
        val r = record ?: return -1
        val n = r.read(buffer, offset, length, AudioRecord.READ_BLOCKING)
        return if (n < 0) -1 else n
    }

    override fun stop() {
        record?.run { try { stop() } catch (_: IllegalStateException) {}; release() }
        record = null
    }
}
