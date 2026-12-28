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
    /** Thresholds the owner's own voice set (Javy's wake word training: say it 10 times). They win over everything else, the
     *  sensitivity slider included. */
    val trainedThresholds: Map<String, Float> = emptyMap(),
    /** Wake words that are switched off (model labels, e.g. "jav"). Empty = every trained wake word listens. */
    val disabledWakeWords: Set<String> = emptySet(),
    /** Opt-in wake words ([OPT_IN_WAKE_WORDS]) the owner switched on. */
    val enabledWakeWords: Set<String> = emptySet(),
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

    /** Which microphone (Android): "auto" = a wired / USB headset's when one is plugged in, else the phone's; "headset" =
     *  Bluetooth earbuds too (owner: "work with headphones/earbuds microphone?"; the earbuds switch to their call mode while Jav
     *  listens, so music on them sounds worse); "phone" = always the phone's own. */
    val mic: String = "auto",

    /** How much recent audio is kept in memory for the VPU to ask for (pre-roll before the wake word). */
    val recentAudioSeconds: Int = 20,
) {
    fun wakeWordOn(label: String) = label !in disabledWakeWords && (label !in OPT_IN_WAKE_WORDS || label in enabledWakeWords)

    fun withWakeWord(label: String, on: Boolean) = if (on) copy(disabledWakeWords = disabledWakeWords - label, enabledWakeWords = enabledWakeWords + label)
        else copy(disabledWakeWords = disabledWakeWords + label, enabledWakeWords = enabledWakeWords - label)

    fun thresholdFor(label: String): Float = trainedThresholds[label] ?: wakeThresholds[label] ?: TRAINED_THRESHOLDS[label] ?: wakeThreshold
}

/** Configs saved with the old 60 s continuation default get the new 20 s one; a value the owner chose stays. */
fun VaConfig.upgraded(): VaConfig = if (continuationWindowMs == 60_000L) copy(continuationWindowMs = 20_000) else this

/** Thresholds picked by training (report.json) for models added later, so saved configs get them too. */
val TRAINED_THRESHOLDS = mapOf("janette" to 0.5f, "youdevice" to 0.7f, "jamey" to 0.6f)

/** Off until switched on: "jamey" (Jamey, Jamy, Jay) catches 77 % with 6.8 % look-alikes and ~4.4 false wakes/h
 *  (short "Jay" sounds like "J", "okay"). "janette" catches fewer real wakes (79 %) and more look-alikes (Jen, Janet: 7 %); it woke on
 *  background talk right after it was added. */
val OPT_IN_WAKE_WORDS = setOf("janette", "jamey")
