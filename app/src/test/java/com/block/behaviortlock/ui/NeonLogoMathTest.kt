package com.block.behaviortlock.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class NeonLogoMathTest {

    @Test
    fun haloAlpha_pulsesWithin028To052Range() {
        assertEquals(0.28f, NeonLogoMath.haloAlpha(0f), 0.0001f)
        assertEquals(0.40f, NeonLogoMath.haloAlpha(0.5f), 0.0001f)
        assertEquals(0.52f, NeonLogoMath.haloAlpha(1f), 0.0001f)
    }

    @Test
    fun segmentStop_scalesLinearlyWithTraceFractionAndClampsSafely() {
        assertEquals(0f, NeonLogoMath.segmentStop(200f, 0f), 0.0001f)
        assertEquals(100f, NeonLogoMath.segmentStop(200f, 0.5f), 0.0001f)
        assertEquals(200f, NeonLogoMath.segmentStop(200f, 1.4f), 0.0001f)
        assertEquals(0f, NeonLogoMath.segmentStop(Float.NaN, 0.5f), 0.0001f)
    }
}
