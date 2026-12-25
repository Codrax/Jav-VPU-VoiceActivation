package jav.va

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Wire format. Keep in sync with PROTOCOL.md. */
val VaJson = Json {
    encodeDefaults = true
    explicitNulls = false
    ignoreUnknownKeys = true
    prettyPrint = false
}

/** POSTed to [VaConfig.vpuEventUrl] for every session change. */
@Serializable
data class VaEventPayload(
    /** wake | speech_end | speech_resume | extended | sleep */
    val event: String,
    val sessionId: String,
    val deviceId: String,
    val timestamp: Long,
    val state: VaState,
    val source: WakeSource? = null,
    val keyword: String? = null,
    val score: Float? = null,
    val rewake: Boolean? = null,
    val continuationDeadline: Long? = null,
    val extendedUntil: Long? = null,
    val reason: SleepReason? = null,
    /** Where the VPU / brain can reach this module's control API. */
    val controlUrl: String? = null,
    /** How many ms of audio before `timestamp` are available from GET /audio/recent. */
    val recentAudioMs: Long? = null,
)

@Serializable
data class StatusDto(
    val module: String = "jav-vpu-voiceactivation",
    val version: String = VERSION,
    val deviceId: String,
    val running: Boolean,
    val state: VaState,
    val sessionId: String?,
    val keyword: String?,
    val now: Long,
    val sessionStartedAt: Long?,
    val lastSpeechAt: Long?,
    val continuationDeadline: Long?,
    val extendedUntil: Long?,
    val wakeModels: List<String>,
    val vad: String,
)

@Serializable
data class ExtendRequest(val ms: Long)

const val VERSION = "0.1.0"
