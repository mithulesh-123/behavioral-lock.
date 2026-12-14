package com.block.behaviortlock.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KineticDockMathTest {

    @Test
    fun targetIconScale_liftsSelectedTabTo112fAndLeavesUnselectedAt10f() {
        assertEquals(1.12f, KineticDockMath.targetIconScale(true), 0.0001f)
        assertEquals(1.00f, KineticDockMath.targetIconScale(false), 0.0001f)
    }

    @Test
    fun dockDestinations_coverExactFourCoreDestinations() {
        assertEquals(4, KineticDockDestination.entries.size)
        assertEquals("Dashboard", KineticDockDestination.DASHBOARD.label)
        assertEquals("Enrollment", KineticDockDestination.ENROLLMENT.label)
        assertEquals("History", KineticDockDestination.HISTORY.label)
        assertEquals("Settings", KineticDockDestination.SETTINGS.label)
    }

    @Test
    fun shouldShowDock_hidesOnCaptureTestAndLockScreens() {
        assertFalse(KineticDockMath.shouldShowDock("RECORD"))
        assertFalse(KineticDockMath.shouldShowDock("TEST_UNLOCK"))
        assertFalse(KineticDockMath.shouldShowDock("SETUP"))
        assertFalse(KineticDockMath.shouldShowDock("LOCK_OVERLAY"))

        assertTrue(KineticDockMath.shouldShowDock("HOME"))
        assertTrue(KineticDockMath.shouldShowDock("HISTORY"))
        assertTrue(KineticDockMath.shouldShowDock("SETTINGS"))
        assertTrue(KineticDockMath.shouldShowDock("STATUS"))
        assertTrue(KineticDockMath.shouldShowDock("DIAGNOSTICS"))
    }
}
