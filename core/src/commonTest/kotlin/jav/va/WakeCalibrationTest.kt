package jav.va

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WakeCalibrationTest {
    @Test fun nineInTen() {
        // The owner's "Jay": most tries just under the trained 0.6.
        val r = WakeCalibration.result(listOf(0.52f, 0.45f, 0.70f, 0.58f, 0.38f, 0.66f, 0.55f, 0.49f, 0.61f, 0.57f), before = 0.6f)!!
        assertEquals(0.31f, r.threshold)   // lowest 0.38 − 0.07
        assertEquals(10, r.wouldWake); assertEquals(3, r.wouldWakeBefore); assertEquals(10, r.heard)
    }

    @Test fun limits() {
        assertEquals(WakeCalibration.FLOOR, WakeCalibration.result(List(10) { 0.2f + it * 0.01f }, 0.6f)!!.threshold)
        assertEquals(WakeCalibration.CAP, WakeCalibration.result(List(10) { 0.99f }, 0.6f)!!.threshold)
        // Tries that weren't heard don't drag it down; fewer than 5 heard = nothing to go by.
        assertEquals(0.58f, WakeCalibration.result(listOf(0f, 0.02f, 0.7f, 0.72f, 0.65f, 0.8f, 0.9f, 0.75f), 0.6f)!!.threshold)
        assertNull(WakeCalibration.result(listOf(0f, 0f, 0f, 0.5f, 0.6f, 0.7f, 0.05f, 0f, 0f, 0f), 0.6f))
    }

    @Test fun weakTries() {
        assertEquals(true, WakeCalibration.weak(0.05f, emptyList()))
        assertEquals(false, WakeCalibration.weak(0.4f, listOf(0.6f, 0.7f)))
        assertEquals(true, WakeCalibration.weak(0.25f, listOf(0.6f, 0.7f, 0.65f)))
        assertEquals(false, WakeCalibration.weak(0.45f, listOf(0.6f, 0.7f, 0.65f)))
    }
}
