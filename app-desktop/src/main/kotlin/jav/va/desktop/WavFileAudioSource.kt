package jav.va.desktop

import jav.va.AudioSource
import jav.va.SAMPLE_RATE
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Plays a 16 kHz mono 16-bit WAV in real time, then silence forever (so session timers keep running).
 * For testing wake words without a microphone: `--wav clip.wav`.
 */
class WavFileAudioSource(private val file: File, private val leadInMs: Long = 1_000) : AudioSource {
    override val name = "WAV ${file.name}"
    private lateinit var samples: ShortArray
    private var pos = 0
    private var startNanos = 0L
    private var delivered = 0L

    override fun start() {
        val buf = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        require(String(buf.array(), 0, 4) == "RIFF") { "${file.name} is not a WAV file" }
        buf.position(12)
        var rate = 0; var channels = 0; var bits = 0
        while (buf.remaining() >= 8) {
            val id = String(ByteArray(4).also { buf.get(it) })
            val size = buf.int
            when (id) {
                "fmt " -> {
                    val p = buf.position()
                    buf.short; channels = buf.short.toInt(); rate = buf.int
                    buf.position(p + 14); bits = buf.short.toInt()
                    buf.position(p + size)
                }
                "data" -> {
                    require(rate == SAMPLE_RATE && channels == 1 && bits == 16) {
                        "Need 16 kHz mono 16-bit (got $rate Hz, $channels ch, $bits bit). Convert: ffmpeg -i in -ar 16000 -ac 1 -sample_fmt s16 out.wav"
                    }
                    val lead = (leadInMs * SAMPLE_RATE / 1000).toInt()
                    samples = ShortArray(lead + size / 2)
                    for (i in 0 until size / 2) samples[lead + i] = buf.short
                    break
                }
                else -> buf.position(buf.position() + size)
            }
        }
        check(::samples.isInitialized) { "No data chunk in ${file.name}" }
        startNanos = System.nanoTime()
    }

    override fun read(buffer: ShortArray, offset: Int, length: Int): Int {
        // Pace to real time.
        val dueNanos = startNanos + (delivered + length) * 1_000_000_000L / SAMPLE_RATE
        val wait = dueNanos - System.nanoTime()
        if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
        for (i in 0 until length) buffer[offset + i] = if (pos < samples.size) samples[pos++] else 0
        delivered += length
        return length
    }

    override fun stop() {}
}
