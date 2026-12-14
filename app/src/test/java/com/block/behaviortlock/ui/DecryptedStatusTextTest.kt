package com.block.behaviortlock.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DecryptedStatusTextTest {

    @Test
    fun scrambledFrame_preservesSpacesAndPunctuationAndResolvesLeftToRight() {
        val target = "AES-256 ENCRYPTED"
        val step0 = DecryptedTextEngine.scrambledFrame(target, progress = 0f, frameSeed = 3)
        assertEquals(target.length, step0.length)
        assertEquals('-', step0[3])
        assertEquals(' ', step0[7])

        val stepMid = DecryptedTextEngine.scrambledFrame(target, progress = 0.5f, frameSeed = 7)
        assertEquals(target.length, stepMid.length)
        assertEquals('-', stepMid[3])
        assertEquals(' ', stepMid[7])
        assertTrue(stepMid.startsWith("AES-256 "))

        val resolved = DecryptedTextEngine.scrambledFrame(target, progress = 1f, frameSeed = 12)
        assertEquals(target, resolved)
    }

    @Test
    fun verifyingLoopPulse_keepsDotsAndLengthStableAcrossFrames() {
        val target = "VERIFYING..."
        for (tick in 0..20) {
            val frame = DecryptedTextEngine.scrambledFrame(
                target = target,
                progress = 0f,
                frameSeed = tick,
                loopPulse = true
            )
            assertEquals(target.length, frame.length)
            assertTrue("Dots must remain fixed to prevent width jitter", frame.endsWith("..."))
            frame.forEachIndexed { idx, c ->
                if (idx < target.length - 3) {
                    assertTrue(
                        "Expected resolved char or crypto glyph, got '$c'",
                        c == target[idx] || c in DecryptedTextEngine.CRYPTO_GLYPHS
                    )
                }
            }
        }
    }
}
