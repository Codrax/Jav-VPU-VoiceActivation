package jav.va

/** Scores each 80 ms frame for one or more wake words. */
interface WakeWordDetector : AutoCloseable {
    /** Model labels, e.g. "hey_jarvis", "jav". */
    val labels: List<String>
    val description: String

    /** [frame] is [FRAME_SAMPLES] samples. Returns a 0..1 score per label. */
    fun process(frame: ShortArray): Map<String, Float>
}

/** Probability (0..1) that a frame contains speech. */
interface VoiceActivityDetector : AutoCloseable {
    val description: String
    fun process(frame: ShortArray): Float
}

/** Fallback when no VAD model is available: loudness gate. Fine for testing, poor with background noise. */
class EnergyVad(private val speechDb: Float = -42f, private val rangeDb: Float = 10f) : VoiceActivityDetector {
    override val description = "energy gate (${speechDb.toInt()} dBFS)"
    override fun process(frame: ShortArray): Float {
        val db = AudioMath.dbfs(frame)
        return ((db - (speechDb - rangeDb / 2)) / rangeDb).coerceIn(0f, 1f)
    }
    override fun close() {}
}

/** Used when no wake-word model could be loaded: only manual / API wakes work. */
class NoWakeWordDetector(private val reason: String) : WakeWordDetector {
    override val labels = emptyList<String>()
    override val description = "none ($reason)"
    override fun process(frame: ShortArray) = emptyMap<String, Float>()
    override fun close() {}
}
