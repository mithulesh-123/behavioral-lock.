package com.block.behaviortlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import kotlin.math.PI

class PressureFusionTest {

    @Test
    fun contactEllipseArea_matchesPiQuarterMajorMinorAndExcludesUpDropoff() {
        val touches = listOf(
            TouchPoint(
                t = 100_000_000L,
                x = 500f,
                y = 900f,
                fingers = 1,
                pressure = 0.60f,
                phase = TouchPhase.DOWN,
                size = 0.12f,
                touchMajor = 100f,
                touchMinor = 80f
            ),
            TouchPoint(
                t = 120_000_000L,
                x = 504f,
                y = 902f,
                fingers = 1,
                pressure = 0.80f,
                phase = TouchPhase.MOVE,
                size = 0.16f,
                touchMajor = 120f,
                touchMinor = 100f
            ),
            TouchPoint(
                t = 140_000_000L,
                x = 505f,
                y = 902f,
                fingers = 1,
                pressure = 0.0f, // UP drop-off must not pull down mean pressure
                phase = TouchPhase.UP,
                size = 0.01f,
                touchMajor = 10f,
                touchMinor = 10f
            )
        )

        val expectedPeakArea = (PI * (120f / 2f) * (100f / 2f)).toFloat()
        val signals = PressureFusion.extract(touches, emptyList())

        assertEquals(0.70f, signals.rawMeanPressure, 0.001f)
        assertEquals(0.80f, signals.rawPeakPressure, 0.001f)
        assertEquals(120f, signals.peakTouchMajor, 0.001f)
        assertEquals(expectedPeakArea, signals.peakContactAreaPx2, 0.5f)
        assertEquals(0.16f, signals.peakTouchSize, 0.001f)
    }

    @Test
    fun zAxisImpulseWindow_capturesOnlyWithinMinus10MsToPlus45Ms() {
        val downNs = 500_000_000L
        val touches = listOf(
            TouchPoint(t = downNs, x = 400f, y = 800f, fingers = 1, pressure = 1f, phase = TouchPhase.DOWN),
            TouchPoint(t = downNs + 50_000_000L, x = 401f, y = 801f, fingers = 1, pressure = 1f, phase = TouchPhase.UP)
        )
        val motion = listOf(
            MotionPoint(downNs - 25_000_000L, 0f, 0f, -15.0f, 0f, 0f, 0f, -40f, 5f), // outside window
            MotionPoint(downNs + 15_000_000L, 0.2f, 0.1f, -4.8f, 0.05f, 0.02f, 0.01f, -40f, 5f), // inside window
            MotionPoint(downNs + 60_000_000L, 0f, 0f, -18.0f, 0f, 0f, 0f, -40f, 5f)  // outside window
        )

        val signals = PressureFusion.extract(touches, motion)
        assertEquals(4.8f, signals.impactForceZ, 0.001f)
        assertTrue(signals.hasImpactForceZ)
    }

    @Test
    fun smartHardwareNormalization_usesLiveOrFallbackWeightsCorrectly() {
        val liveTouches = listOf(
            TouchPoint(100_000_000L, 500f, 900f, 1, pressure = 0.50f, phase = TouchPhase.DOWN, size = 0.10f, touchMajor = 80f, touchMinor = 80f),
            TouchPoint(130_000_000L, 502f, 901f, 1, pressure = 0.70f, phase = TouchPhase.MOVE, size = 0.15f, touchMajor = 100f, touchMinor = 100f)
        )
        val motion = listOf(
            MotionPoint(110_000_000L, 0.1f, 0.1f, -4.0f, 0.1f, 0.05f, 0.05f, -42f, 4f)
        )
        assertTrue(PressureFusion.hasDynamicRawPressure(liveTouches))
        val liveShape = ShapeBuilder.build(Trace(SegmentKind.TAP, liveTouches, motion))
        val expectedLive = (0.50f * liveShape.meanPressure +
            0.30f * liveShape.contactAreaNorm +
            0.20f * liveShape.impactForceZNorm).coerceIn(0f, 1f)
        assertEquals(expectedLive, liveShape.effectivePressure, 0.001f)

        // Static 1.0f digitizer must fall back cleanly to 65% contactArea + 35% impactForceZ.
        val staticTouches = liveTouches.map { it.copy(pressure = 1.0f) }
        assertFalse(PressureFusion.hasDynamicRawPressure(staticTouches))
        val staticShape = ShapeBuilder.build(Trace(SegmentKind.TAP, staticTouches, motion))
        val expectedFallback = (0.65f * staticShape.contactAreaNorm +
            0.35f * staticShape.impactForceZNorm).coerceIn(0f, 1f)
        assertEquals(expectedFallback, staticShape.effectivePressure, 0.001f)
        assertTrue(staticShape.hasPressure)
    }

    @Test
    fun scorer_rejectsWrongForceEvenWhenStaticPressureAndCoordinatesMatch() {
        fun firmStaticTake(tOffset: Long, pitch: Float = -42f): DetectedSession {
            val t1 = 100_000_000L + tOffset
            val t2 = 500_000_000L + tOffset
            val touches = listOf(
                TouchPoint(t1, 500f, 900f, 1, 1.0f, TouchPhase.DOWN, size = 0.22f, touchMajor = 140f, touchMinor = 130f),
                TouchPoint(t1 + 70_000_000L, 502f, 901f, 1, 1.0f, TouchPhase.UP, size = 0.20f, touchMajor = 135f, touchMinor = 125f),
                TouchPoint(t2, 540f, 920f, 1, 1.0f, TouchPhase.DOWN, size = 0.22f, touchMajor = 140f, touchMinor = 130f),
                TouchPoint(t2 + 70_000_000L, 541f, 921f, 1, 1.0f, TouchPhase.UP, size = 0.20f, touchMajor = 135f, touchMinor = 125f)
            )
            val motion = listOf(
                MotionPoint(t1 + 10_000_000L, 0.4f, 0.2f, -6.2f, 0.14f, 0.06f, 0.04f, pitch, 5f),
                MotionPoint(t1 + 35_000_000L, 0.2f, 0.3f, -3.5f, -0.10f, 0.08f, -0.05f, pitch + 1f, 5.5f),
                MotionPoint(t2 + 10_000_000L, 0.3f, 0.2f, -6.0f, 0.15f, -0.05f, 0.04f, pitch, 5f),
                MotionPoint(t2 + 35_000_000L, 0.1f, 0.1f, -3.2f, -0.11f, 0.07f, -0.04f, pitch + 1f, 5.4f)
            )
            return AutoSegmenter.segment(Trace(SegmentKind.DRAW, touches, motion))
        }

        val enrolled = listOf(firmStaticTake(0L), firmStaticTake(5_000_000L), firmStaticTake(10_000_000L))
        val genuine = firmStaticTake(2_000_000L)

        // Spoof copies exact (X, Y), rhythm, and posture, but uses a feather-light tap (tiny ellipse + weak Z impulse).
        val lightTouches = genuine.events.flatMap { ev ->
            ev.touches.map { it.copy(size = 0.03f, touchMajor = 36f, touchMinor = 32f) }
        }
        val lightMotion = genuine.motion.map { it.copy(accelZ = -0.5f) }
        val lightAttempt = AutoSegmenter.segment(Trace(SegmentKind.DRAW, lightTouches, lightMotion))

        val genuineResult = MultiTakeScorer.bestOf(enrolled, genuine, SecurityPreset.STANDARD)
        val spoofResult = MultiTakeScorer.bestOf(enrolled, lightAttempt, SecurityPreset.STANDARD)

        assertTrue(genuineResult.best.pressureMeasured)
        assertTrue(
            "Genuine pressure should score high (${genuineResult.best.pressureScore})",
            genuineResult.best.pressureScore >= 85f
        )
        assertTrue(
            "Light-tap spoof must score significantly lower on pressure (${spoofResult.best.pressureScore}) vs genuine (${genuineResult.best.pressureScore})",
            spoofResult.best.pressureScore + 35f < genuineResult.best.pressureScore
        )
        assertTrue(
            "Total score should drop materially when tap force diverges (${spoofResult.totalScore} vs ${genuineResult.totalScore})",
            spoofResult.totalScore + 12f < genuineResult.totalScore
        )
    }

    @Test
    fun formatEffectivePressure_labelsLightMediumFirm() {
        assertEquals("Light (0.31)", PressureFusion.formatEffectivePressure(0.31f))
        assertEquals("Medium (0.64)", PressureFusion.formatEffectivePressure(0.64f))
        assertEquals("Firm (0.82)", PressureFusion.formatEffectivePressure(0.82f))
        assertEquals("Unavailable", PressureFusion.formatEffectivePressure(Float.NaN))
    }

    @Test
    fun liveHardwarePressureMode_rejectsDifferentPressureForceWithMatchingGeometry() {
        fun enrolledTapTake(tOffset: Long, rawP: Float): DetectedSession {
            val t1 = 100_000_000L + tOffset
            val t2 = 520_000_000L + tOffset
            val touches = listOf(
                TouchPoint(t1, 500f, 900f, 1, rawP, TouchPhase.DOWN, size = 0.12f, touchMajor = 90f, touchMinor = 85f),
                TouchPoint(t1 + 40_000_000L, 501f, 901f, 1, (rawP + 0.08f).coerceAtMost(1f), TouchPhase.MOVE, size = 0.13f, touchMajor = 95f, touchMinor = 88f),
                TouchPoint(t1 + 80_000_000L, 501f, 901f, 1, 0f, TouchPhase.UP, size = 0.01f, touchMajor = 10f, touchMinor = 10f),
                TouchPoint(t2, 540f, 920f, 1, rawP, TouchPhase.DOWN, size = 0.12f, touchMajor = 90f, touchMinor = 85f),
                TouchPoint(t2 + 40_000_000L, 541f, 921f, 1, (rawP + 0.08f).coerceAtMost(1f), TouchPhase.MOVE, size = 0.13f, touchMinor = 88f, touchMajor = 95f),
                TouchPoint(t2 + 80_000_000L, 541f, 921f, 1, 0f, TouchPhase.UP, size = 0.01f, touchMajor = 10f, touchMinor = 10f)
            )
            val motion = listOf(
                MotionPoint(t1 + 12_000_000L, 0.2f, 0.1f, -4.5f, 0.12f, 0.05f, 0.04f, -40f, 5f),
                MotionPoint(t1 + 35_000_000L, 0.1f, 0.2f, -2.1f, -0.09f, 0.07f, -0.05f, -41f, 5.3f),
                MotionPoint(t2 + 12_000_000L, 0.2f, 0.1f, -4.4f, 0.13f, -0.05f, 0.03f, -40f, 5f),
                MotionPoint(t2 + 35_000_000L, 0.1f, 0.2f, -2.0f, -0.08f, 0.06f, -0.04f, -41f, 5.2f)
            )
            return AutoSegmenter.segment(Trace(SegmentKind.DRAW, touches, motion))
        }

        val enrolled = listOf(
            enrolledTapTake(0L, 0.78f),
            enrolledTapTake(4_000_000L, 0.80f),
            enrolledTapTake(8_000_000L, 0.76f)
        )
        assertTrue(PressureFusion.hasDynamicRawPressureInTakes(enrolled))

        val genuine = enrolledTapTake(2_000_000L, 0.79f)
        val softSpoof = enrolledTapTake(2_000_000L, 0.12f)

        val genuineRes = MultiTakeScorer.bestOf(enrolled, genuine, SecurityPreset.STANDARD)
        val spoofRes = MultiTakeScorer.bestOf(enrolled, softSpoof, SecurityPreset.STANDARD)

        assertTrue(genuineRes.best.pressureMeasured)
        assertTrue(genuineRes.best.pressureScore >= 90f)
        assertTrue(
            "Low raw pressure must pull down pressureScore (${spoofRes.best.pressureScore})",
            spoofRes.best.pressureScore + 25f < genuineRes.best.pressureScore
        )
    }

    @Test
    fun contactAreaFallback_flatThumbVsFingertipLowersPressureAndXRayAxis() {
        fun staticTake(touchMajor: Float, touchMinor: Float, size: Float, accelZ: Float): DetectedSession {
            val t1 = 100_000_000L
            val t2 = 520_000_000L
            val touches = listOf(
                TouchPoint(t1, 500f, 900f, 1, 1.0f, TouchPhase.DOWN, size = size, touchMajor = touchMajor, touchMinor = touchMinor),
                TouchPoint(t1 + 75_000_000L, 501f, 901f, 1, 1.0f, TouchPhase.UP, size = size, touchMajor = touchMajor, touchMinor = touchMinor),
                TouchPoint(t2, 540f, 920f, 1, 1.0f, TouchPhase.DOWN, size = size, touchMajor = touchMajor, touchMinor = touchMinor),
                TouchPoint(t2 + 75_000_000L, 541f, 921f, 1, 1.0f, TouchPhase.UP, size = size, touchMajor = touchMajor, touchMinor = touchMinor)
            )
            val motion = listOf(
                MotionPoint(t1 + 12_000_000L, 0.25f, 0.12f, accelZ, 0.22f, 0.08f, 0.06f, -40f, 5f),
                MotionPoint(t2 + 12_000_000L, 0.10f, 0.28f, accelZ * 0.65f, -0.18f, 0.10f, -0.07f, -40f, 5.2f)
            )
            return AutoSegmenter.segment(Trace(SegmentKind.DRAW, touches, motion))
        }

        // Owner uses crisp fingertip contact; impostor uses flat heavy thumb pad even with same coords & timing.
        val fingertipEnrolled = List(3) {
            staticTake(touchMajor = 48f, touchMinor = 42f, size = 0.04f, accelZ = -1.6f)
        }
        assertFalse(PressureFusion.hasDynamicRawPressureInTakes(fingertipEnrolled))

        val genuineFingertip = staticTake(touchMajor = 50f, touchMinor = 44f, size = 0.04f, accelZ = -1.7f)
        val flatThumbSpoof = staticTake(touchMajor = 185f, touchMinor = 165f, size = 0.28f, accelZ = -7.2f)

        val genuineRes = MultiTakeScorer.bestOf(fingertipEnrolled, genuineFingertip, SecurityPreset.STANDARD).best
        val spoofRes = MultiTakeScorer.bestOf(fingertipEnrolled, flatThumbSpoof, SecurityPreset.STANDARD).best

        assertTrue("Genuine fingertip should pass (${genuineRes.headline})", genuineRes.passed)
        assertTrue(genuineRes.pressureScore >= 90f)
        assertTrue("Flat thumb vs fingertip must collapse pressureScore (${spoofRes.pressureScore})", spoofRes.pressureScore <= 15f)
        assertFalse("Flat thumb spoof should fail standard preset", spoofRes.passed)
        assertTrue(spoofRes.totalScore + 20f < genuineRes.totalScore)

        val xray = EvaluatorXRay.fromSessionResult(spoofRes)
        assertEquals("Touch Pressure & Area", xray.touchPressureArea.label)
        assertTrue(xray.touchPressureArea.measured)
        assertTrue(xray.touchPressureArea.score <= 15)
    }

    @Test
    fun profileTraceSerialization_preservesContactGeometryFields() {
        val original = ProfileStore.Profile(
            enrolledTrace = Trace(
                kind = SegmentKind.DRAW,
                touches = listOf(
                    TouchPoint(
                        t = 123_000_000L,
                        x = 410f,
                        y = 820f,
                        fingers = 1,
                        pressure = 0.72f,
                        phase = TouchPhase.DOWN,
                        size = 0.14f,
                        touchMajor = 112f,
                        touchMinor = 94f
                    )
                ),
                motion = emptyList()
            ),
            enrolledSummary = "1 tap",
            lockEnabled = true
        )

        val dir = Files.createTempDirectory("pf_test").toFile()
        try {
            val cipher = object : ByteCipher {
                override fun encrypt(plaintext: ByteArray): ByteArray = plaintext
                override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext
                override fun resetKey() = Unit
            }
            ProfileStore.saveToDir(dir, original, cipher)
            val parsed = ProfileStore.loadFromDir(dir, cipher)
            val tp = parsed.enrolledTrace!!.touches.single()
            assertEquals(0.72f, tp.pressure, 0.001f)
            assertEquals(0.14f, tp.size, 0.001f)
            assertEquals(112f, tp.touchMajor, 0.001f)
            assertEquals(94f, tp.touchMinor, 0.001f)
        } finally {
            dir.deleteRecursively()
        }
    }
}
