package jav.va

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.random.Random

/**
 * Compiled into both the desktop JVM and the Android target (same ONNX Runtime Java API).
 *
 * Model files (see models/README.md):
 *   openwakeword/melspectrogram.onnx, openwakeword/embedding_model.onnx – shared feature models
 *   wakewords/<label>.onnx – one classifier per wake word ("Jav", "Jarvis", …)
 *   vad/silero_vad.onnx – Silero VAD v5
 */
object OnnxModels {
    val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    internal fun session(bytes: ByteArray): OrtSession =
        env.createSession(bytes, OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(1)
            setInterOpNumThreads(1)
        })
}

/**
 * Port of openWakeWord's streaming pipeline:
 * raw audio → melspectrogram (32 bins) → embedding (96-d per 80 ms) → per-wake-word classifier.
 */
class OnnxWakeWordDetector(
    melModel: ByteArray,
    embeddingModel: ByteArray,
    wakeModels: Map<String, ByteArray>,
) : WakeWordDetector {
    private val env = OnnxModels.env
    private val mel = OnnxModels.session(melModel)
    private val embedding = OnnxModels.session(embeddingModel)
    private val classifiers: Map<String, Pair<OrtSession, Int>> = wakeModels.mapValues { (_, bytes) ->
        val s = OnnxModels.session(bytes)
        val shape = (s.inputInfo.values.first().info as TensorInfo).shape
        s to shape.getOrNull(1)?.toInt()?.takeIf { it > 0 }.let { it ?: 16 }
    }

    override val labels = classifiers.keys.sorted()
    override val description = "openWakeWord [${labels.joinToString()}]"

    private val melInput = mel.inputNames.first()
    private val embInput = embedding.inputNames.first()

    /** openWakeWord recomputes the mel frames using 3 hops (480 samples) of context. */
    private val contextSamples = 160 * 3
    private var tail = FloatArray(contextSamples)
    private val melFrames = ArrayDeque<FloatArray>()
    private val features = ArrayDeque<FloatArray>()
    private val maxFeatures = classifiers.values.maxOfOrNull { it.second }?.coerceAtLeast(16) ?: 16

    init {
        // Same start state as openWakeWord: mel buffer of ones, features from random noise.
        repeat(76) { melFrames.addLast(FloatArray(32) { 1f }) }
        val rnd = Random(42)
        val noise = ShortArray(FRAME_SAMPLES)
        repeat(maxFeatures + 4) {
            for (i in noise.indices) noise[i] = rnd.nextInt(-1000, 1000).toShort()
            pushFrame(noise)
        }
    }

    override fun process(frame: ShortArray): Map<String, Float> {
        pushFrame(frame)
        val out = HashMap<String, Float>(classifiers.size)
        for ((label, pair) in classifiers) {
            val (session, n) = pair
            val input = FloatArray(n * 96)
            val start = features.size - n
            for (i in 0 until n) features[start + i].copyInto(input, i * 96)
            OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, n.toLong(), 96)).use { t ->
                session.run(mapOf(session.inputNames.first() to t)).use { r ->
                    out[label] = (r[0] as OnnxTensor).floatBuffer.get(0)
                }
            }
        }
        return out
    }

    private fun pushFrame(frame: ShortArray) {
        // 1. Mel spectrogram of context + new frame. Input is raw int16 values as float.
        val audio = FloatArray(contextSamples + frame.size)
        tail.copyInto(audio)
        for (i in frame.indices) audio[contextSamples + i] = frame[i].toFloat()
        tail = audio.copyOfRange(audio.size - contextSamples, audio.size)

        OnnxTensor.createTensor(env, FloatBuffer.wrap(audio), longArrayOf(1, audio.size.toLong())).use { t ->
            mel.run(mapOf(melInput to t)).use { r ->
                val tensor = r[0] as OnnxTensor
                val buf = tensor.floatBuffer
                val rows = buf.remaining() / 32
                for (row in 0 until rows) {
                    // openWakeWord's transform: x / 10 + 2
                    melFrames.addLast(FloatArray(32) { buf.get() / 10f + 2f })
                }
            }
        }
        while (melFrames.size > 200) melFrames.removeFirst()

        // 2. One embedding from the last 76 mel frames (~775 ms).
        val embIn = FloatArray(76 * 32)
        val first = melFrames.size - 76
        for (i in 0 until 76) melFrames[first + i].copyInto(embIn, i * 32)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(embIn), longArrayOf(1, 76, 32, 1)).use { t ->
            embedding.run(mapOf(embInput to t)).use { r ->
                val buf = (r[0] as OnnxTensor).floatBuffer
                features.addLast(FloatArray(96) { buf.get() })
            }
        }
        while (features.size > maxFeatures) features.removeFirst()
    }

    override fun close() {
        classifiers.values.forEach { it.first.close() }
        embedding.close()
        mel.close()
    }
}

/** Silero VAD v5 (16 kHz: 512-sample windows plus 64 samples of context). */
class SileroVad(model: ByteArray) : VoiceActivityDetector {
    private val env = OnnxModels.env
    private val session = OnnxModels.session(model)
    override val description = "Silero VAD v5"

    private val window = 512
    private val contextSize = 64
    private var state = FloatArray(2 * 1 * 128)
    private var context = FloatArray(contextSize)
    private val pending = FloatArray(window + FRAME_SAMPLES)
    private var pendingCount = 0
    private var lastProb = 0f

    init {
        require("state" in session.inputNames) { "Expected Silero VAD v5 (inputs: input, state, sr); got ${session.inputNames}" }
    }

    override fun process(frame: ShortArray): Float {
        for (s in frame) pending[pendingCount++] = s / 32768f
        var maxProb = -1f
        var offset = 0
        while (pendingCount - offset >= window) {
            val x = FloatArray(contextSize + window)
            context.copyInto(x)
            pending.copyInto(x, contextSize, offset, offset + window)
            offset += window
            context = x.copyOfRange(x.size - contextSize, x.size)
            val p = runWindow(x)
            if (p > maxProb) maxProb = p
        }
        pending.copyInto(pending, 0, offset, pendingCount)
        pendingCount -= offset
        if (maxProb >= 0) lastProb = maxProb
        return lastProb
    }

    private fun runWindow(x: FloatArray): Float {
        val input = OnnxTensor.createTensor(env, FloatBuffer.wrap(x), longArrayOf(1, x.size.toLong()))
        val st = OnnxTensor.createTensor(env, FloatBuffer.wrap(state), longArrayOf(2, 1, 128))
        val sr = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(SAMPLE_RATE.toLong())), longArrayOf())
        try {
            session.run(mapOf("input" to input, "state" to st, "sr" to sr)).use { r ->
                val prob = (r[0] as OnnxTensor).floatBuffer.get(0)
                val newState = (r[1] as OnnxTensor).floatBuffer
                state = FloatArray(newState.remaining()).also { newState.get(it) }
                return prob
            }
        } finally {
            input.close(); st.close(); sr.close()
        }
    }

    override fun close() = session.close()
}

/**
 * Builds detectors from model files, whatever the storage (desktop folder, Android assets).
 * [read] returns null when a file does not exist; [list] lists file names in a folder.
 */
class ModelLoader(
    private val read: (path: String) -> ByteArray?,
    private val list: (dir: String) -> List<String>,
    private val log: (String) -> Unit = {},
) {
    fun wakeWordDetector(): WakeWordDetector {
        val mel = read("openwakeword/melspectrogram.onnx")
        val emb = read("openwakeword/embedding_model.onnx")
        val wakeFiles = list("wakewords").filter { it.endsWith(".onnx") }.sorted()
        if (mel == null || emb == null) return NoWakeWordDetector("feature models missing – run scripts/fetch-models.sh")
        if (wakeFiles.isEmpty()) return NoWakeWordDetector("no models in wakewords/")
        val models = wakeFiles.associate { f -> labelOf(f) to read("wakewords/$f")!! }
        return try {
            OnnxWakeWordDetector(mel, emb, models)
        } catch (e: Exception) {
            log("Wake word models failed to load: $e")
            NoWakeWordDetector("load error: ${e.message}")
        }
    }

    fun vad(): VoiceActivityDetector {
        val bytes = read("vad/silero_vad.onnx") ?: return EnergyVad().also { log("Silero VAD missing, using energy gate") }
        return try {
            SileroVad(bytes)
        } catch (e: Exception) {
            log("Silero VAD failed to load ($e), using energy gate")
            EnergyVad()
        }
    }

    /** "hey_jarvis_v0.1.onnx" → "hey_jarvis" */
    private fun labelOf(file: String) = file.removeSuffix(".onnx").replace(Regex("_v\\d+(\\.\\d+)*$"), "")
}
