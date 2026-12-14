package com.block.behaviortlock.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricOrbMathTest {

    @Test
    fun listeningScale_breathesBetween094And104AndExpandsUnderPressureOrShake() {
        val trough = BiometricOrbMath.listeningScale(breathFraction = 0.75f, liveExpansion = 0f)
        val peak = BiometricOrbMath.listeningScale(breathFraction = 0.25f, liveExpansion = 0f)
        assertEquals(0.94f, trough, 0.0001f)
        assertEquals(1.04f, peak, 0.0001f)

        val expanded = BiometricOrbMath.listeningScale(breathFraction = 0.25f, liveExpansion = 1f)
        assertTrue("Firm tap or shake must expand orb beyond calm peak", expanded > peak)
        assertEquals(1.18f, expanded, 0.0001f)
    }

    @Test
    fun speedMultiplier_acceleratesSharplyDuringVerifying() {
        val calmSpeed = BiometricOrbMath.speedMultiplier(LockOverlayPhase.LISTENING, liveActivity = 0f)
        val excitedListening = BiometricOrbMath.speedMultiplier(LockOverlayPhase.LISTENING, liveActivity = 0.8f)
        val verifyingSpeed = BiometricOrbMath.speedMultiplier(LockOverlayPhase.VERIFYING, liveActivity = 0f)
        val successSpeed = BiometricOrbMath.speedMultiplier(LockOverlayPhase.SUCCESS, liveActivity = 0f)

        assertTrue(excitedListening > calmSpeed)
        assertTrue("VERIFYING should accelerate ring rotation beyond LISTENING", verifyingSpeed > excitedListening)
        assertTrue(successSpeed < calmSpeed)
    }
}
