package com.block.behaviortlock.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StarPerimeterMathTest {

    @Test
    fun pointOnStadium_staysOnCapsuleBoundaryAndWrapsSeamlessly() {
        val w = 600f
        val h = 120f
        val inset = 4f
        val p0 = StarPerimeterMath.pointOnStadium(w, h, inset, 0f)
        val p1 = StarPerimeterMath.pointOnStadium(w, h, inset, 1f)
        assertEquals(p0.x, p1.x, 0.01f)
        assertEquals(p0.y, p1.y, 0.01f)

        // All samples around perimeter stay strictly within [inset, w - inset] x [inset, h - inset]
        for (i in 0..40) {
            val pt = StarPerimeterMath.pointOnStadium(w, h, inset, i / 40f)
            assertTrue("x=${pt.x} out of bounds", pt.x in (inset - 0.01f)..(w - inset + 0.01f))
            assertTrue("y=${pt.y} out of bounds", pt.y in (inset - 0.01f)..(h - inset + 0.01f))
        }
    }
}
