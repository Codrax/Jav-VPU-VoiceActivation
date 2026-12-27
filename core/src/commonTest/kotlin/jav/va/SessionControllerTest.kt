package jav.va

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SessionControllerTest {
    private val cfg = VaConfig(speechEndSilenceMs = 1_000, continuationWindowMs = 60_000, maxSessionMs = 300_000)
    private fun controller() = SessionController(cfg) { "s1" }

    @Test
    fun wakeStartsActiveSession() {
        val c = controller()
        val ev = c.wake(0, WakeSource.WAKEWORD, "jav", 0.9f).single()
        assertIs<SessionEvent.Woke>(ev)
        assertEquals(false, ev.rewake)
        assertEquals(VaState.ACTIVE, c.state)
    }

    @Test
    fun staysActiveWhileTalkingThenOpensContinuationWindow() {
        val c = controller()
        c.wake(0, WakeSource.WAKEWORD)
        for (t in 80L..5_000L step 80) assertTrue(c.onAudio(t, speech = true).isEmpty())
        assertEquals(VaState.ACTIVE, c.state)
        assertTrue(c.onAudio(5_500, speech = false).isEmpty()) // 500 ms of silence: still talking
        val ended = c.onAudio(6_100, speech = false).single()
        assertIs<SessionEvent.SpeechEnded>(ended)
        assertEquals(VaState.CONTINUATION, c.state)
        assertEquals(4_960L + 60_000, ended.continuationDeadline) // 60 s after the last speech
    }

    @Test
    fun speechDuringContinuationResumes() {
        val c = controller()
        c.wake(0, WakeSource.WAKEWORD)
        c.onAudio(2_000, false)
        assertEquals(VaState.CONTINUATION, c.state)
        assertIs<SessionEvent.SpeechResumed>(c.onAudio(30_000, true).single())
        assertEquals(VaState.ACTIVE, c.state)
    }

    @Test
    fun sleepsAfterContinuationWindow() {
        val c = controller()
        c.wake(0, WakeSource.WAKEWORD)
        c.onAudio(2_000, false)
        assertTrue(c.onAudio(59_000, false).isEmpty())
        val slept = c.onAudio(60_000, false).single()
        assertIs<SessionEvent.Slept>(slept)
        assertEquals(SleepReason.TIMEOUT, slept.reason)
        assertEquals(VaState.LISTENING, c.state)
    }

    @Test
    fun brainCanExtendTheWindow() {
        val c = controller()
        c.wake(0, WakeSource.WAKEWORD)
        c.onAudio(2_000, false)                 // deadline 60 s
        c.extend(10_000, 120_000)               // keep open until 130 s
        assertTrue(c.onAudio(100_000, false).isEmpty())
        assertIs<SessionEvent.Slept>(c.onAudio(130_000, false).single())
    }

    @Test
    fun extendBeforeSpeechEndsAppliesLater() {
        val c = controller()
        c.wake(0, WakeSource.WAKEWORD)
        c.extend(500, 200_000)
        val ended = c.onAudio(2_000, false).single()
        assertIs<SessionEvent.SpeechEnded>(ended)
        assertEquals(200_500L, ended.continuationDeadline)
    }

    @Test
    fun extendIsClampedAndIgnoredWhenAsleep() {
        val c = controller()
        assertTrue(c.extend(0, 10_000).isEmpty())
        c.wake(0, WakeSource.WAKEWORD)
        c.extend(0, Long.MAX_VALUE / 4)
        assertEquals(cfg.maxExtendMs, c.extendedUntil)
    }

    @Test
    fun wakeInsideSessionIsRewake() {
        val c = controller()
        c.wake(0, WakeSource.WAKEWORD)
        c.onAudio(2_000, false)
        val ev = c.wake(10_000, WakeSource.WAKEWORD, "jav", 0.8f).single()
        assertIs<SessionEvent.Woke>(ev)
        assertTrue(ev.rewake)
        assertEquals(VaState.ACTIVE, c.state)
    }

    @Test
    fun endlessSpeechHitsMaxDuration() {
        val c = controller()
        c.wake(0, WakeSource.WAKEWORD)
        val slept = c.onAudio(300_000, true).single()
        assertIs<SessionEvent.Slept>(slept)
        assertEquals(SleepReason.MAX_DURATION, slept.reason)
    }

    @Test
    fun ringBufferKeepsLatest() {
        val r = RingAudioBuffer(5)
        r.write(shortArrayOf(1, 2, 3))
        r.write(shortArrayOf(4, 5, 6, 7))
        assertEquals(listOf<Short>(3, 4, 5, 6, 7), r.latest(10).toList())
        assertEquals(listOf<Short>(6, 7), r.latest(2).toList())
    }

    @Test
    fun formatsNumbers() {
        assertEquals("0.50", 0.5f.fmt(2))
        assertEquals("-1.5", (-1.5).fmt(1))
        assertEquals("12", 12.4.fmt(0))
    }

    @Test
    fun doneTalkingEndsTheUtteranceAtOnce() {
        val c = controller()
        c.wake(0, WakeSource.MANUAL)
        c.onAudio(80, speech = true)
        assertIs<SessionEvent.SpeechEnded>(c.doneTalking(200).single())
        assertEquals(VaState.CONTINUATION, c.state)
        assertTrue(c.onAudio(400, speech = true).isEmpty())          // the last word's tail: still done
        assertIs<SessionEvent.SpeechResumed>(c.onAudio(1_000, speech = true).single())   // a follow-up
        assertTrue(controller().doneTalking(0).isEmpty())            // nobody talking: nothing
    }
}
