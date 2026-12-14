package com.block.behaviortlock.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CountUpScoreMathTest {

    @Test
    fun displayValue_countsSmoothlyFromZeroToExactTargetWithoutRoundingDrift() {
        assertEquals(0, CountUpMath.displayValue(94, 0f))
        assertEquals(47, CountUpMath.displayValue(94, 0.5f))
        assertEquals(94, CountUpMath.displayValue(94, 1f))
        assertEquals(28, CountUpMath.displayValue(28, 1f))
        // Bounds clamping & NaN resilience
        assertEquals(100, CountUpMath.displayValue(140, 1.5f))
        assertEquals(0, CountUpMath.displayValue(-5, 1f))
    }

    @Test
    fun isMatch_resolvesThresholdBoundaryCleanly() {
        assertTrue(CountUpMath.isMatch(targetScore = 85, threshold = 85))
        assertTrue(CountUpMath.isMatch(targetScore = 94, threshold = 85))
        assertFalse(CountUpMath.isMatch(targetScore = 84, threshold = 85))
        assertTrue(CountUpMath.isMatch(targetScore = 92, threshold = 92))
        assertFalse(CountUpMath.isMatch(targetScore = 91, threshold = 92))
    }
}
