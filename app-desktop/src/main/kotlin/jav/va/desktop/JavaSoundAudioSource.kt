package jav.va.desktop

import jav.va.AudioSource
import jav.va.FRAME_SAMPLES
import jav.va.SAMPLE_RATE
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Mixer
import javax.sound.sampled.TargetDataLine

/**
 * Microphone via Java Sound (ALSA/PipeWire on Linux, WASAPI/DirectSound on Windows).
 * Opens 16 kHz directly; if the device refuses, opens 48 kHz and downsamples by 3.
 */
class JavaSoundAudioSource(private val deviceHint: String? = null) : AudioSource {
    private var line: TargetDataLine? = null
    private var decimation = 1
    private var bytes = ByteArray(0)
    override var name: String = "Java Sound (${deviceHint ?: "default"})"
        private set

    override fun start() {
        val mixer = deviceHint?.let { hint ->
            captureMixers().firstOrNull { it.name.contains(hint, ignoreCase = true) }
                ?: error("No capture device matching \"$hint\". Use --list-devices.")
        }
        for (rate in listOf(SAMPLE_RATE, 48_000)) {
            val format = AudioFormat(rate.toFloat(), 16, 1, true, false)
            val info = DataLine.Info(TargetDataLine::class.java, format)
            val l = try {
                (if (mixer != null) AudioSystem.getMixer(mixer).getLine(info) else AudioSystem.getLine(info)) as TargetDataLine
            } catch (_: Exception) { continue }
            try {
                l.open(format, FRAME_SAMPLES * 2 * (rate / SAMPLE_RATE) * 4)
            } catch (_: Exception) { continue }
            l.start()
            line = l
            decimation = rate / SAMPLE_RATE
            name = "${mixer?.name ?: "default mic"} @ ${rate / 1000} kHz" + if (decimation > 1) " → 16 kHz" else ""
            return
        }
        error("Could not open a microphone at 16 or 48 kHz")
    }

    override fun read(buffer: ShortArray, offset: Int, length: Int): Int {
        val l = line ?: return -1
        val need = length * 2 * decimation
        if (bytes.size < need) bytes = ByteArray(need)
        var got = 0
        while (got < need) {
            val n = l.read(bytes, got, need - got)
            if (n <= 0) return if (got == 0) -1 else break
            got += n
        }
        val frames = got / (2 * decimation)
        for (i in 0 until frames) {
            // Average `decimation` samples: crude low-pass before downsampling.
            var acc = 0
            for (k in 0 until decimation) {
                val p = (i * decimation + k) * 2
                acc += (bytes[p].toInt() and 0xff) or (bytes[p + 1].toInt() shl 8)
            }
            buffer[offset + i] = (acc / decimation).toShort()
        }
        return frames
    }

    override fun stop() {
        line?.run { stop(); close() }
        line = null
    }

    companion object {
        fun captureMixers(): List<Mixer.Info> = AudioSystem.getMixerInfo().filter { info ->
            AudioSystem.getMixer(info).targetLineInfo.any { it is DataLine.Info && TargetDataLine::class.java.isAssignableFrom(it.lineClass) }
        }
    }
}
