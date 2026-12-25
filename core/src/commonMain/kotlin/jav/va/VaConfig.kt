package jav.va

import kotlinx.serialization.Serializable

/**
 * Runtime configuration of the voice-activation module.
 * Desktop: loaded from a JSON file. Android: stored as JSON in SharedPreferences.
 */
@Serializable
data class VaConfig(
    /** Identifies this device in events sent to the VPU. Empty = filled in by the host (hostname / model). */
    val deviceId: String = "",

    /** The VPU's WebSocket. Voice activation connects and keeps it open: events out, audio on request, the brain's
     *  session commands (extend / end) back. Empty = events are only logged. */
    val vpuUrl: String = "ws://127.0.0.1:7710/va",

    /** Default wake-word score threshold (0..1). */
    val wakeThreshold: Float = 0.5f,
    /** Per-model overrides, keyed by wake model label (file name without .onnx). See training/out/report.json. */
    val wakeThresholds: Map<String, Float> = mapOf("jav" to 0.7f),
    /** Wake words that are switched off (model labels, e.g. "jav"). Empty = every trained wake word listens. */
    val disabledWakeWords: Set<String> = emptySet(),
    /** Ignore repeated detections of the same utterance for this long. */
    val wakeCooldownMs: Long = 2_000,

    /** Voice activity probability above which a frame counts as speech. */
    val vadThreshold: Float = 0.5f,
    /** Silence needed before the user counts as "stopped talking". */
    val speechEndSilenceMs: Long = 1_200,
    /** After the user stops talking, the session stays open this long for continuations. */
    val continuationWindowMs: Long = 20_000,
    /** Hard cap on a session (e.g. a TV keeps the VAD busy) unless the brain extends it. */
    val maxSessionMs: Long = 5 * 60_000,
    /** Largest single extension the brain can ask for (through the VPU). */
    val maxExtendMs: Long = 10 * 60_000,

    /** How much recent audio is kept in memory for the VPU to ask for (pre-roll before the wake word). */
    val recentAudioSeconds: Int = 20,
) {
    fun thresholdFor(label: String): Float = wakeThresholds[label] ?: wakeThreshold
}

/** Configs saved with the old 60 s continuation default get the new 20 s one; a value the owner chose stays. */
fun VaConfig.upgraded(): VaConfig = if (continuationWindowMs == 60_000L) copy(continuationWindowMs = 20_000) else this
