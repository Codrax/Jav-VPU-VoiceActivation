package jav.va

import kotlinx.serialization.Serializable

/**
 * LISTENING    – asleep, waiting for the wake word.
 * ACTIVE       – woken; the user is (or was just) talking.
 * CONTINUATION – the user stopped talking; the session stays open for follow-ups
 *                ([VaConfig.continuationWindowMs], or longer if the brain extended it).
 */
@Serializable
enum class VaState { LISTENING, ACTIVE, CONTINUATION }

@Serializable
enum class WakeSource { WAKEWORD, MANUAL, API }

@Serializable
enum class SleepReason { TIMEOUT, MAX_DURATION, ENDED_BY_API, ENDED_MANUALLY, STOPPED }

sealed interface SessionEvent {
    val sessionId: String
    val at: Long

    data class Woke(
        override val sessionId: String, override val at: Long,
        val source: WakeSource, val keyword: String?, val score: Float?,
        /** True when the wake word was said again inside an open session. */
        val rewake: Boolean,
    ) : SessionEvent

    data class SpeechEnded(override val sessionId: String, override val at: Long, val continuationDeadline: Long) : SessionEvent
    data class SpeechResumed(override val sessionId: String, override val at: Long) : SessionEvent
    data class Extended(override val sessionId: String, override val at: Long, val until: Long) : SessionEvent
    data class Slept(override val sessionId: String, override val at: Long, val reason: SleepReason) : SessionEvent
}

/**
 * The session state machine. Pure logic: no clocks, threads or I/O, so it is easy to test.
 * Every method takes the current time and returns the events it produced.
 */
class SessionController(var config: VaConfig, private val newId: () -> String = ::randomId) {
    var state = VaState.LISTENING; private set
    var sessionId: String? = null; private set
    var keyword: String? = null; private set
    var startedAt = 0L; private set
    var lastSpeechAt = 0L; private set
    /** Set by the brain via the control API; 0 = not extended. */
    var extendedUntil = 0L; private set
    var continuationDeadline = 0L; private set
    /** After a "done talking" tap: speech before this doesn't reopen the utterance (the tail of the last word). */
    private var holdUntil = 0L

    fun wake(now: Long, source: WakeSource, keyword: String? = null, score: Float? = null): List<SessionEvent> {
        val rewake = state != VaState.LISTENING
        if (!rewake) {
            sessionId = newId()
            startedAt = now
            extendedUntil = 0
            this.keyword = keyword
        }
        lastSpeechAt = now
        continuationDeadline = 0
        state = VaState.ACTIVE
        return listOf(SessionEvent.Woke(sessionId!!, now, source, keyword, score, rewake))
    }

    fun onAudio(now: Long, speech: Boolean): List<SessionEvent> {
        val id = sessionId ?: return emptyList()
        if (now >= maxOf(startedAt + config.maxSessionMs, extendedUntil)) return close(now, SleepReason.MAX_DURATION)
        return when (state) {
            VaState.LISTENING -> emptyList()
            VaState.ACTIVE -> when {
                speech -> { lastSpeechAt = now; emptyList() }
                now - lastSpeechAt >= config.speechEndSilenceMs -> {
                    state = VaState.CONTINUATION
                    continuationDeadline = maxOf(lastSpeechAt + config.continuationWindowMs, extendedUntil)
                    listOf(SessionEvent.SpeechEnded(id, now, continuationDeadline))
                }
                else -> emptyList()
            }
            VaState.CONTINUATION -> when {
                speech && now < holdUntil -> emptyList()
                speech -> {
                    lastSpeechAt = now
                    state = VaState.ACTIVE
                    continuationDeadline = 0
                    listOf(SessionEvent.SpeechResumed(id, now))
                }
                now >= continuationDeadline -> close(now, SleepReason.TIMEOUT)
                else -> emptyList()
            }
        }
    }

    /** The brain asks to keep the session open for at least [ms] more. No-op when asleep. */
    fun extend(now: Long, ms: Long): List<SessionEvent> {
        val id = sessionId ?: return emptyList()
        extendedUntil = maxOf(extendedUntil, now + ms.coerceIn(0, config.maxExtendMs))
        if (state == VaState.CONTINUATION) continuationDeadline = maxOf(continuationDeadline, extendedUntil)
        return listOf(SessionEvent.Extended(id, now, extendedUntil))
    }

    /**
     * The owner tapped "done talking" (Javy's orbs): what was said so far is the utterance now, without waiting for the
     * silence; the session stays open for a follow-up as after any pause. No-op unless someone is talking.
     */
    fun doneTalking(now: Long): List<SessionEvent> {
        val id = sessionId ?: return emptyList()
        if (state != VaState.ACTIVE) return emptyList()
        state = VaState.CONTINUATION
        lastSpeechAt = now
        holdUntil = now + DONE_HOLD_MS
        continuationDeadline = maxOf(now + config.continuationWindowMs, extendedUntil)
        return listOf(SessionEvent.SpeechEnded(id, now, continuationDeadline))
    }

    fun end(now: Long, reason: SleepReason): List<SessionEvent> =
        if (sessionId == null) emptyList() else close(now, reason)

    private fun close(now: Long, reason: SleepReason): List<SessionEvent> {
        val id = sessionId!!
        state = VaState.LISTENING
        sessionId = null
        keyword = null
        extendedUntil = 0
        continuationDeadline = 0
        return listOf(SessionEvent.Slept(id, now, reason))
    }

    companion object { const val DONE_HOLD_MS = 700L }
}
