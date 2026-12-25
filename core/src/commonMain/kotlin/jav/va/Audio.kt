package jav.va

import kotlin.math.log10
import kotlin.math.sqrt

/** Everything in this module works on 16 kHz, mono, 16-bit PCM. */
const val SAMPLE_RATE = 16_000

/** 80 ms: the frame size openWakeWord is built around. */
const val FRAME_SAMPLES = 1_280
const val FRAME_MS = 80L

/** A microphone (or file, or test signal). Implementations block in [read]. */
interface AudioSource {
    val name: String

    /** Opens the device. Throws if it cannot. */
    fun start()

    /** Blocking read of up to [length] samples into [buffer]; returns the count, or -1 at end of stream. */
    fun read(buffer: ShortArray, offset: Int, length: Int): Int

    fun stop()
}

/** Fills the whole buffer. Returns false at end of stream. */
fun AudioSource.readFully(buffer: ShortArray): Boolean {
    var filled = 0
    while (filled < buffer.size) {
        val n = read(buffer, filled, buffer.size - filled)
        if (n < 0) return false
        filled += n
    }
    return true
}

object AudioMath {
    /** RMS level in dBFS, floored at -100. */
    fun dbfs(frame: ShortArray): Float {
        if (frame.isEmpty()) return -100f
        var sum = 0.0
        for (s in frame) sum += s.toDouble() * s
        val rms = sqrt(sum / frame.size)
        if (rms < 1e-3) return -100f
        return (20 * log10(rms / 32768.0)).toFloat().coerceAtLeast(-100f)
    }
}

/**
 * The last N seconds of audio, kept in memory only. Never written to disk.
 * Not thread-safe by itself: the engine guards it with a mutex.
 */
class RingAudioBuffer(val capacity: Int) {
    private val data = ShortArray(capacity)
    private var writePos = 0
    var size = 0
        private set

    fun write(samples: ShortArray) {
        for (s in samples) {
            data[writePos] = s
            writePos = (writePos + 1) % capacity
        }
        size = minOf(capacity, size + samples.size)
    }

    /** The most recent [count] samples, oldest first. */
    fun latest(count: Int): ShortArray {
        val n = count.coerceIn(0, size)
        val out = ShortArray(n)
        val start = (writePos - n + capacity) % capacity
        for (i in 0 until n) out[i] = data[(start + i) % capacity]
        return out
    }
}

object Wav {
    /** 16-bit mono PCM WAV. */
    fun encode(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataLen = samples.size * 2
        val out = ByteArray(44 + dataLen)
        fun str(at: Int, s: String) = s.forEachIndexed { i, c -> out[at + i] = c.code.toByte() }
        fun i32(at: Int, v: Int) { for (b in 0 until 4) out[at + b] = (v shr (8 * b)).toByte() }
        fun i16(at: Int, v: Int) { out[at] = v.toByte(); out[at + 1] = (v shr 8).toByte() }
        str(0, "RIFF"); i32(4, 36 + dataLen); str(8, "WAVE")
        str(12, "fmt "); i32(16, 16); i16(20, 1); i16(22, 1)
        i32(24, sampleRate); i32(28, sampleRate * 2); i16(32, 2); i16(34, 16)
        str(36, "data"); i32(40, dataLen)
        var p = 44
        for (s in samples) { out[p++] = s.toInt().toByte(); out[p++] = (s.toInt() shr 8).toByte() }
        return out
    }
}
