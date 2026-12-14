package com.block.behaviortlock.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class GlitchAlertTextTest {

    @Test
    fun foregroundShiftDp_producesThreeRapid4DpStepsThenSettlesBy450ms() {
        assertEquals(-4f, GlitchMath.foregroundShiftDp(0L), 0.0001f)
        assertEquals(4f, GlitchMath.foregroundShiftDp(40L), 0.0001f)
        assertEquals(-4f, GlitchMath.foregroundShiftDp(80L), 0.0001f)
        // Settles completely after 450ms
        assertEquals(0f, GlitchMath.foregroundShiftDp(450L), 0.0001f)
        assertEquals(0f, GlitchMath.foregroundShiftDp(1000L), 0.0001f)
    }

    @Test
    fun aberrationAlpha_peaksAt55PercentAndDropsToZeroAfter450ms() {
        assertEquals(0.55f, GlitchMath.aberrationAlpha(0L), 0.0001f)
        assertEquals(0.55f, GlitchMath.aberrationAlpha(200L), 0.0001f)
        assertEquals(0f, GlitchMath.aberrationAlpha(450L), 0.0001f)
        assertEquals(0f, GlitchMath.chromaticOffsetScale(450L), 0.0001f)
    }
}
