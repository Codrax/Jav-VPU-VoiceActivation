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

    /**
     * The threshold that catches about 9 in 10 of the owner's tries: the second-lowest heard peak (of 10) less a margin of 0.05,
     * between [FLOOR] and [CAP]. Null when fewer than 5 tries were heard (nothing to go by).
     */
    fun result(peaks: List<Float>, before: Float): Result? {
        val heard = peaks.filter { it >= HEARD }.sorted()
        if (heard.size < 5) return null
        val pick = heard[(heard.size / 10).coerceAtMost(heard.size - 1).coerceAtLeast(if (heard.size >= 8) 1 else 0)]
        val thr = (kotlin.math.round((pick - 0.05f) * 100) / 100f).coerceIn(FLOOR, CAP)
        return Result(thr, heard.size, peaks.size, peaks.count { it >= thr }, peaks.count { it >= before })
    }
}
