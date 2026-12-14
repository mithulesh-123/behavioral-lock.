package com.block.behaviortlock.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuroraKineticsTest {

    @Test
    fun onDownVelocity_boostsForRapidCadenceAndHighPressure() {
        val slowLight = AuroraKinetics.onDownVelocity(nowMs = 2000L, lastDownMs = 500L, pressure = 0.2f)
        val rapidFirm = AuroraKinetics.onDownVelocity(nowMs = 1120L, lastDownMs = 1000L, pressure = 0.9f)

        assertTrue("Rapid cadence should exceed slow tap", rapidFirm > slowLight)
        assertTrue(rapidFirm in 0f..1f)
        assertTrue(slowLight in 0f..1f)
    }

    @Test
    fun onMoveVelocity_increasesWithFastSwipeSpeed() {
        val gentle = AuroraKinetics.onMoveVelocity(dx = 2f, dy = 1f, dtMs = 40L, pressure = 0.2f, current = 0f)
        val fastSwipe = AuroraKinetics.onMoveVelocity(dx = 120f, dy = 80f, dtMs = 16L, pressure = 0.8f, current = 0f)

        assertTrue("Fast swipe must normalize higher than gentle move", fastSwipe > gentle)
        assertTrue(fastSwipe in 0f..1f)
    }

    @Test
    fun decay_tapersCleanlyToZero() {
        var v = 1f
        repeat(30) {
            v = AuroraKinetics.decay(v)
        }
        assertEquals(0f, v, 0.0001f)
    }
}
