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

    /** The VPU endpoint that receives wake/sleep events (HTTP POST, JSON). Empty = events are only logged. */
    val vpuEventUrl: String = "http://127.0.0.1:7710/vpu/events",
    /** Optional bearer token sent with events to the VPU. */
    val vpuAuthToken: String = "",

    /** Control API bind address. Keep 127.0.0.1 unless the VPU / brain runs on another machine. */
    val controlHost: String = "127.0.0.1",
    val controlPort: Int = 7701,
    /** If non-empty, the control API requires `Authorization: Bearer <token>` (except /health). */
    val controlToken: String = "",

    /** Default wake-word score threshold (0..1). */
    val wakeThreshold: Float = 0.5f,
    /** Per-model overrides, keyed by wake model label (file name without .onnx). See training/out/report.json. */
    val wakeThresholds: Map<String, Float> = mapOf("jav" to 0.8f),
    /** Ignore repeated detections of the same utterance for this long. */
    val wakeCooldownMs: Long = 2_000,

    /** Voice activity probability above which a frame counts as speech. */
    val vadThreshold: Float = 0.5f,
    /** Silence needed before the user counts as "stopped talking". */
    val speechEndSilenceMs: Long = 1_200,
    /** After the user stops talking, the session stays open this long for continuations. */
    val continuationWindowMs: Long = 60_000,
    /** Hard cap on a session (e.g. a TV keeps the VAD busy) unless the brain extends it. */
    val maxSessionMs: Long = 5 * 60_000,
    /** Largest single extension the control API accepts. */
    val maxExtendMs: Long = 10 * 60_000,

    /** How much recent audio is kept in memory for the VPU (pre-roll before the wake word). */
    val recentAudioSeconds: Int = 20,
) {
    fun thresholdFor(label: String): Float = wakeThresholds[label] ?: wakeThreshold
}
