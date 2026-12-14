package com.block.behaviortlock.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KineticTouchEffectsTest {

    @Test
    fun sparkPressureScale_mapsLightToFirmIn080To135Range() {
        assertEquals(0.80f, KineticTouchMath.sparkPressureScale(0f), 0.0001f)
        assertEquals(1.075f, KineticTouchMath.sparkPressureScale(0.5f), 0.0001f)
        assertEquals(1.35f, KineticTouchMath.sparkPressureScale(1f), 0.0001f)
        // Clamping & NaN resilience
        assertEquals(0.80f, KineticTouchMath.sparkPressureScale(-2f), 0.0001f)
        assertEquals(1.35f, KineticTouchMath.sparkPressureScale(3f), 0.0001f)
        assertEquals(1.075f, KineticTouchMath.sparkPressureScale(Float.NaN), 0.0001f)
    }

    @Test
    fun onDownAndPointerDown_spawnSparksAndRipplesAndExpireOnSchedule() {
        val state = KineticTouchEffectsState()
        state.onDown(x = 120f, y = 240f, pointerId = 0, effectivePressure = 0.25f, nowMs = 1000L)
        state.onPointerDown(x = 320f, y = 440f, effectivePressure = 0.9f, nowMs = 1020L)
        assertTrue(state.hasActiveEffects)
        assertEquals(2, state.activeSparkCount())
        assertEquals(2, state.activeRippleCount())

        // Release finger; both sparks are still active at 1379ms; burst 1 expires at 1380ms
        state.onUp(nowMs = 1030L)
        state.advance(1379L)
        assertEquals(2, state.activeSparkCount())
        state.advance(1380L)
        assertEquals(1, state.activeSparkCount()) // pointer 2 (1020 + 380 = 1400ms) still alive
        assertEquals(2, state.activeRippleCount()) // ripples (650ms) still alive

        state.advance(1400L)
        assertEquals(0, state.activeSparkCount())
        assertEquals(2, state.activeRippleCount())
        assertTrue(state.hasActiveEffects)

        // Ripples expire completely at 1020 + 650 = 1670ms
        state.advance(1670L)
        assertEquals(0, state.activeRippleCount())
        assertFalse(state.hasActiveEffects)
    }

    @Test
    fun stationaryHold_emitsHarmonicWavesAfter250msEvery400msUntilRelease() {
        val state = KineticTouchEffectsState()
        state.onDown(x = 500f, y = 800f, pointerId = 0, effectivePressure = 0.6f, nowMs = 1000L)
        assertEquals(1, state.activeRippleCount())

        // At 250ms stationary, no harmonic yet
        state.advance(1250L)
        assertEquals(1, state.activeRippleCount())

        // Past 250ms stationary (at 251ms): emits first secondary harmonic shockwave
        state.advance(1251L)
        assertEquals(2, state.activeRippleCount())
        assertTrue(state.ripplePool.any { it.active && it.isHarmonic })

        // Before +400ms interval (1649ms): initial ripple + 1st harmonic both still active
        state.advance(1649L)
        assertEquals(2, state.activeRippleCount())
        // At 1650ms initial ripple (1000 + 650ms) expires cleanly; 1st harmonic remains active
        state.advance(1650L)
        assertEquals(1, state.activeRippleCount())

        // At +400ms (1651ms): initial ripple expired (650ms), 1st harmonic active, 2nd harmonic emitted
        state.advance(1651L)
        val activeHarmonics = state.ripplePool.count { it.active && it.isHarmonic }
        assertEquals(2, activeHarmonics)

        // Release finger stops further harmonics; existing harmonics fade out naturally
        state.onUp(nowMs = 1660L)
        state.advance(2051L)
        assertFalse(state.isHolding)
        // 1651ms + 650ms = 2301ms
        state.advance(2301L)
        assertFalse(state.hasActiveEffects)
    }

    @Test
    fun moveBeyondSlop_resetsStationaryHoldTimer() {
        val state = KineticTouchEffectsState()
        state.onDown(x = 100f, y = 100f, pointerId = 0, effectivePressure = 0.5f, nowMs = 1000L)
        state.advance(1200L) // 200ms stationary
        // Drag 60px (> 24px stationary slop) resets stationary clock to 1200ms
        state.onMove(x = 160f, y = 100f, effectivePressure = 0.5f, nowMs = 1200L)

        // At 1350ms (would be > 250ms since 1000ms, but only 150ms since move), no harmonic emitted
        state.advance(1350L)
        assertEquals(1, state.activeRippleCount())
        assertFalse(state.ripplePool.any { it.active && it.isHarmonic })

        // Past 250ms since move (at 1451ms): emits harmonic
        state.advance(1451L)
        assertEquals(2, state.activeRippleCount())
        assertTrue(state.ripplePool.any { it.active && it.isHarmonic })
    }

    @Test
    fun preAllocatedPool_wrapsCleanlyUnderBurstFlood() {
        val state = KineticTouchEffectsState()
        repeat(40) { i ->
            state.onDown(x = i * 10f, y = 200f, pointerId = 0, effectivePressure = 0.8f, nowMs = 1000L + i)
            state.onUp(nowMs = 1000L + i)
        }
        assertEquals(KineticTouchEffectsState.MAX_SPARK_BURSTS, state.activeSparkCount())
        assertEquals(KineticTouchEffectsState.MAX_RIPPLE_WAVES, state.activeRippleCount())

        state.clear()
        assertEquals(0, state.activeSparkCount())
        assertEquals(0, state.activeRippleCount())
        assertEquals(0, state.activeGlowCount())
        assertEquals(0, state.ribbonCount)
        assertFalse(state.hasActiveEffects)
    }

    @Test
    fun glowCursor_scalesWithPressureAndContactAreaAndFadesOutIn180ms() {
        val lightTiny = KineticTouchMath.glowIntensityNorm(effectivePressure = 0.2f, contactAreaNorm = 0.1f)
        val firmWide = KineticTouchMath.glowIntensityNorm(effectivePressure = 0.9f, contactAreaNorm = 0.85f)
        assertTrue(firmWide > lightTiny)
        assertTrue(lightTiny in 0f..1f && firmWide in 0f..1f)

        val state = KineticTouchEffectsState()
        state.onDown(x = 300f, y = 400f, pointerId = 0, effectivePressure = 0.2f, contactAreaNorm = 0.1f, nowMs = 1000L)
        state.onPointerDown(x = 500f, y = 400f, pointerId = 1, effectivePressure = 0.9f, contactAreaNorm = 0.8f, nowMs = 1005L)
        assertEquals(2, state.activeGlowCount())
        assertTrue(state.glowPool[1].intensityNorm > state.glowPool[0].intensityNorm)

        // Pressing harder on pointer 0 raises its live intensity in real time
        val initialGlow0 = state.glowPool[0].intensityNorm
        state.onMove(x = 302f, y = 401f, effectivePressure = 0.95f, contactAreaNorm = 0.90f, nowMs = 1030L)
        assertTrue(state.glowPool[0].intensityNorm > initialGlow0)

        // Release triggers 180ms smooth fade-out before slot deactivation
        state.onUp(nowMs = 1050L, releaseAllGlows = true)
        state.advance(1050L + 179L)
        assertEquals(2, state.activeGlowCount())
        state.advance(1050L + 180L)
        assertEquals(0, state.activeGlowCount())
    }

    @Test
    fun gestureRibbon_respectsPersistTrailVs220msCometTailMode() {
        // Enrollment mode (persistTrail = true): full path stays until explicit clear()
        val enrollState = KineticTouchEffectsState(persistTrail = true)
        enrollState.onDown(x = 10f, y = 10f, pointerId = 0, effectivePressure = 0.6f, nowMs = 1000L)
        enrollState.onMove(x = 40f, y = 20f, effectivePressure = 0.6f, nowMs = 1020L)
        enrollState.onMove(x = 80f, y = 35f, effectivePressure = 0.7f, nowMs = 1040L)
        enrollState.onUp(nowMs = 1060L)
        enrollState.advance(3000L) // well after sparks/ripples/glows fade
        assertEquals(3, enrollState.ribbonCount)
        assertFalse(enrollState.hasActiveEffects) // idle at 0 GPU ticks while static enrolled path stays visible

        enrollState.clear()
        assertEquals(0, enrollState.ribbonCount)

        // Live lock overlay mode (persistTrail = false): each segment vanishes strictly within 220ms
        val lockState = KineticTouchEffectsState(persistTrail = false)
        lockState.onDown(x = 10f, y = 10f, pointerId = 0, effectivePressure = 0.6f, nowMs = 1000L)
        lockState.onMove(x = 40f, y = 20f, effectivePressure = 0.6f, nowMs = 1100L)
        lockState.onUp(nowMs = 1120L)

        lockState.advance(1219L) // before 1000 + 220ms: both points still alive
        assertEquals(2, lockState.ribbonCount)

        lockState.advance(1220L) // point 1 expired at +220ms, point 2 still alive
        assertEquals(1, lockState.ribbonCount)

        lockState.advance(1320L) // point 2 expired at +220ms (1100 + 220)
        assertEquals(0, lockState.ribbonCount)
    }
}
