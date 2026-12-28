package jav.va

/**
 * Wake word training (owner: "a wizard in which you train it to hear the wake word on your voice, like in bixby … say like 10
 * phrases"): the model stays as it is; what changes is the line a score has to cross, set from how high the owner's own tries
 * scored on this device and microphone.
 */
object WakeCalibration {
    /** Below this a try wasn't heard at all (too far, the wrong word, the mic): left out of the threshold. */
    const val HEARD = 0.1f
    /** Never lower than this: random talk would wake it. */
    const val FLOOR = 0.3f
    /** Never higher than this: a stricter line than the trained one buys little. */
    const val CAP = 0.8f

    data class Result(val threshold: Float, val heard: Int, val total: Int, val wouldWake: Int, val wouldWakeBefore: Int)

    /** Below the lowest try: everyday use (music, distance, a tired voice) scores a bit lower than the training. */
    const val MARGIN = 0.07f

    /** A try far under the others (less than half their middle): worth saying again, not a line to set by. */
    fun weak(peak: Float, earlier: List<Float>): Boolean {
        if (peak < HEARD) return true
        val h = earlier.filter { it >= HEARD }.sorted()
        return h.size >= 3 && peak < h[h.size / 2] * 0.5f
    }

    /**
     * The threshold that catches every try (owner: "training still leaves a few failures, make it better"; it used to take the
     * second-lowest): the lowest heard peak less [MARGIN], between [FLOOR] and [CAP]. Null when fewer than 5 tries were heard.
     */
    fun result(peaks: List<Float>, before: Float): Result? {
        val heard = peaks.filter { it >= HEARD }.sorted()
        if (heard.size < 5) return null
        val thr = (kotlin.math.round((heard.first() - MARGIN) * 100) / 100f).coerceIn(FLOOR, CAP)
        return Result(thr, heard.size, peaks.size, peaks.count { it >= thr }, peaks.count { it >= before })
    }
}
