package com.block.behaviortlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * End-to-end accuracy tests covering real-device gesture edge cases:
 * closed shapes vs taps, sinusoidal wrist shakes with zero-crossing dips,
 * DRAW/SWIPE stroke compatibility, steady hands, gyroless hardware, and missing pressure.
 */
class GestureAccuracyAuditTest {

    private fun closedCircleContact(
        startNs: Long = 0L,
        durationMs: Long = 220L,
        centerX: Float = 540f,
        centerY: Float = 1200f,
        radiusPx: Float = 130f,
        samples: Int = 18
    ): List<TouchPoint> {
        val dtNs = (durationMs * 1_000_000L) / samples.coerceAtLeast(2)
        return (0..samples).map { i ->
            val angle = (2.0 * PI * i) / samples
            TouchPoint(
                t = startNs + i * dtNs,
                x = centerX + (radiusPx * cos(angle)).toFloat(),
                y = centerY + (radiusPx * sin(angle)).toFloat(),
                fingers = 1,
                pressure = 0.65f,
                phase = when (i) {
                    0 -> TouchPhase.DOWN
                    samples -> TouchPhase.UP
                    else -> TouchPhase.MOVE
                },
                touchMajor = 44f,
                touchMinor = 38f
            )
        }
    }

    private fun sinusoidalShakeMotion(
        startNs: Long = 0L,
        samples: Int = 28,
        stepNs: Long = 20_000_000L
    ): List<MotionPoint> = (0 until samples).map { i ->
        // Realistic ~4.5 Hz wrist oscillation that passes through zero between peaks.
        val phase = i * 0.65
        val ax = (7.2 * sin(phase)).toFloat()
        val ay = (1.8 * cos(phase)).toFloat()
        val az = (2.4 * sin(phase * 0.9)).toFloat()
        val gx = (2.1 * sin(phase)).toFloat()
        val gy = (0.9 * cos(phase)).toFloat()
        MotionPoint(
            t = startNs + i * stepNs,
            accelX = ax,
            accelY = ay,
            accelZ = az,
            gyroX = gx,
            gyroY = gy,
            gyroZ = 0.25f * sin(phase).toFloat(),
            pitch = 30f + 4f * sin(phase).toFloat(),
            roll = -8f + 3f * cos(phase).toFloat()
        )
    }

    private fun steadyHeldMotion(
        count: Int = 55,
        stepNs: Long = 20_000_000L,
        gyroAmp: Float = 0.045f,
        pitch: Float = 28f,
        roll: Float = -6f,
        tapDownsNs: List<Long> = emptyList(),
        withGyro: Boolean = true,
        withImpact: Boolean = true
    ): List<MotionPoint> = (0 until count).map { i ->
        val t = i * stepNs
        val recoil = if (withImpact && tapDownsNs.any { td -> t in td..(td + 40_000_000L) }) 2.4f else 0f
        MotionPoint(
            t = t,
            accelX = 0.14f * sin(i * 0.6).toFloat(),
            accelY = 0.11f * cos(i * 0.5).toFloat(),
            accelZ = 0.12f * sin(i * 0.4).toFloat() - recoil,
            gyroX = if (withGyro) gyroAmp * sin(i * 0.7).toFloat() else 0f,
            gyroY = if (withGyro) gyroAmp * 0.8f * cos(i * 0.6).toFloat() else 0f,
            gyroZ = if (withGyro) gyroAmp * 0.4f * sin(i * 0.5).toFloat() else 0f,
            pitch = pitch + 0.6f * sin(i * 0.2).toFloat(),
            roll = roll + 0.5f * cos(i * 0.2).toFloat()
        )
    }

    private fun tapPoints(
        downNs: Long,
        dwellMs: Long = 80L,
        x: Float,
        y: Float,
        touchMajor: Float = 42f,
        touchMinor: Float = 38f
    ): List<TouchPoint> = listOf(
        TouchPoint(
            t = downNs,
            x = x,
            y = y,
            fingers = 1,
            pressure = 1f,
            phase = TouchPhase.DOWN,
            touchMajor = touchMajor,
            touchMinor = touchMinor
        ),
        TouchPoint(
            t = downNs + dwellMs * 1_000_000L,
            x = x + 3f,
            y = y + 2f,
            fingers = 1,
            pressure = 1f,
            phase = TouchPhase.UP,
            touchMajor = touchMajor,
            touchMinor = touchMinor
        )
    )

    @Test
    fun quickClosedCircleClassifiesAsDrawRatherThanTap() {
        val circle = closedCircleContact(durationMs = 210L, radiusPx = 135f)
        assertEquals(SegmentKind.DRAW, AutoSegmenter.classify(circle))

        val session = AutoSegmenter.segment(Trace(SegmentKind.DRAW, circle, steadyHeldMotion()))
        assertEquals(1, session.events.size)
        assertEquals(SegmentKind.DRAW, session.events.first().kind)
        assertTrue(AutoSegmenter.isUsableSession(session, stringMode = false, rawTouchCount = circle.size))
    }

    @Test
    fun sinusoidalShakeWithZeroCrossingsDetectsAsUsableShake() {
        val shakeMotion = sinusoidalShakeMotion()
        val session = AutoSegmenter.segment(Trace(SegmentKind.DRAW, emptyList(), shakeMotion))

        assertTrue(
            "Expected sinusoidal wrist shake to produce at least 1 SHAKE event, got ${session.events}",
            session.events.any { it.kind == SegmentKind.SHAKE }
        )
        assertTrue(
            "Deliberate single SHAKE routine must be accepted by isUsableSession",
            AutoSegmenter.isUsableSession(session, stringMode = false, rawTouchCount = 0)
        )
    }

    @Test
    fun drawAndSwipeVariantsOfSameStraightStrokeRemainCompatible() {
        val straightSwipe = (0..10).map { i ->
            val f = i / 10f
            TouchPoint(
                t = i * 24_000_000L,
                x = 240f + 560f * f,
                y = 1200f,
                fingers = 1,
                pressure = 0.6f,
                phase = when (i) {
                    0 -> TouchPhase.DOWN
                    10 -> TouchPhase.UP
                    else -> TouchPhase.MOVE
                },
                touchMajor = 40f,
                touchMinor = 36f
            )
        }
        val slightlyCurvedDraw = (0..10).map { i ->
            val f = i / 10f
            // Slight arc so straightness < 0.82 -> classifies as DRAW instead of SWIPE
            val arcY = (210f * sin(f * PI)).toFloat()
            TouchPoint(
                t = i * 25_000_000L,
                x = 240f + 560f * f,
                y = 1200f - arcY,
                fingers = 1,
                pressure = 0.6f,
                phase = when (i) {
                    0 -> TouchPhase.DOWN
                    10 -> TouchPhase.UP
                    else -> TouchPhase.MOVE
                },
                touchMajor = 40f,
                touchMinor = 36f
            )
        }

        val enrolled = AutoSegmenter.segment(Trace(SegmentKind.DRAW, straightSwipe, steadyHeldMotion()))
        val attempt = AutoSegmenter.segment(Trace(SegmentKind.DRAW, slightlyCurvedDraw, steadyHeldMotion()))
        assertEquals(SegmentKind.SWIPE, enrolled.events.first().kind)
        assertEquals(SegmentKind.DRAW, attempt.events.first().kind)

        val result = SessionScorer.compare(enrolled, attempt, SecurityPreset.STANDARD)
        assertTrue(
            "DRAW vs SWIPE should compare path geometry cleanly instead of hard-failing with 0%: ${result.totalScore}",
            result.totalScore > 40f && result.sequenceOk
        )
    }

    @Test
    fun steadyHumanHandAndGyrolessHardwareDoNotDropToZeroPercent() {
        val downTimes = listOf(100_000_000L, 480_000_000L, 880_000_000L)
        val taps = tapPoints(downTimes[0], 82L, 340f, 920f) +
            tapPoints(downTimes[1], 86L, 540f, 1180f) +
            tapPoints(downTimes[2], 80L, 740f, 920f)

        // Case A: Steady human hand (~0.045 rad/s amplitude -> gyro variance ~0.0020f, previously failed 0.015f cutoff).
        val enrolledSteady = AutoSegmenter.segment(
            Trace(
                SegmentKind.DRAW,
                taps,
                steadyHeldMotion(gyroAmp = 0.045f, tapDownsNs = downTimes, withGyro = true)
            )
        )
        val attemptSteady = AutoSegmenter.segment(
            Trace(
                SegmentKind.DRAW,
                taps,
                steadyHeldMotion(gyroAmp = 0.042f, tapDownsNs = downTimes, withGyro = true)
            )
        )
        val steadyRes = SessionScorer.compare(enrolledSteady, attemptSteady, SecurityPreset.STANDARD)
        assertTrue("Steady human hand gyroVar=${steadyRes.gyroscopeVariance} must pass liveness", steadyRes.livenessOk)
        assertTrue("Genuine steady hand attempt must pass, got ${steadyRes.totalScore}", steadyRes.passed)

        // Case B: Phone lacking a physical gyroscope (0 gyro during both enrollment and unlock).
        val enrolledNoGyro = AutoSegmenter.segment(
            Trace(
                SegmentKind.DRAW,
                taps,
                steadyHeldMotion(tapDownsNs = downTimes, withGyro = false)
            )
        )
        val attemptNoGyro = AutoSegmenter.segment(
            Trace(
                SegmentKind.DRAW,
                taps,
                steadyHeldMotion(tapDownsNs = downTimes, withGyro = false)
            )
        )
        val noGyroRes = SessionScorer.compare(enrolledNoGyro, attemptNoGyro, SecurityPreset.STANDARD)
        assertTrue("Gyroless hardware should not fail liveness", noGyroRes.livenessOk)
        assertTrue("Gyroless genuine attempt should pass, got ${noGyroRes.totalScore}", noGyroRes.passed)

        // Case C: Attempt where contact ellipse is unmeasured (touchMajor=0) AND IMU Z-axis
        // has no sample/impulse inside [t_down - 10ms, t_down + 45ms] should skip pressure penalty
        // rather than scoring 0% and failing pressureOk.
        val missingPressureTaps = tapPoints(downTimes[0], 82L, 340f, 920f, touchMajor = 0f, touchMinor = 0f) +
            tapPoints(downTimes[1], 86L, 540f, 1180f, touchMajor = 0f, touchMinor = 0f) +
            tapPoints(downTimes[2], 80L, 740f, 920f, touchMajor = 0f, touchMinor = 0f)
        val noImpulseMotion = steadyHeldMotion(
            gyroAmp = 0.05f,
            tapDownsNs = downTimes,
            withGyro = true,
            withImpact = false
        ).filter { m -> downTimes.none { td -> m.t in (td - 10_000_000L)..(td + 45_000_000L) } }
        val attemptMissingPressure = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, missingPressureTaps, noImpulseMotion)
        )
        val missingPressureRes = SessionScorer.compare(enrolledSteady, attemptMissingPressure, SecurityPreset.STANDARD)
        assertFalse(
            "Unmeasured attempt pressure should not mark pressureMeasured=true with a 0% score",
            missingPressureRes.pressureMeasured
        )
        assertTrue(
            "Attempt lacking attempt-side contact telemetry should still pass, got ${missingPressureRes.totalScore}",
            missingPressureRes.passed
        )
    }

    @Test
    fun pureAndMixedShakeRoutinesPassEvenWhenWristAngleVariesDuringShake() {
        val enrollShake = sinusoidalShakeMotion(startNs = 0L, samples = 30).map {
            it.copy(pitch = 20f + 12f * sin(it.t / 40_000_000.0).toFloat(), roll = -15f)
        }
        val attemptShake = sinusoidalShakeMotion(startNs = 0L, samples = 30).map {
            // 25 deg pitch swing while shaking from a slightly different wrist posture
            it.copy(pitch = 45f + 15f * cos(it.t / 40_000_000.0).toFloat(), roll = 12f)
        }
        val enrolledPureShake = AutoSegmenter.segment(Trace(SegmentKind.DRAW, emptyList(), enrollShake))
        val attemptPureShake = AutoSegmenter.segment(Trace(SegmentKind.DRAW, emptyList(), attemptShake))

        assertEquals(SegmentKind.SHAKE, enrolledPureShake.events.firstOrNull()?.kind)
        val shakeResult = SessionScorer.compare(enrolledPureShake, attemptPureShake, SecurityPreset.STANDARD)
        assertTrue(
            "Pure SHAKE routine must not be rejected for steady-hold angle: ${shakeResult.headline} (${shakeResult.totalScore})",
            shakeResult.passed && shakeResult.gripOk
        )
    }

    @Test
    fun signatureAllowsNaturalHumanSpeedVarianceWhileRejectingSlowUniformForgery() {
        val enrollStroke = closedCircleContact(durationMs = 450L, radiusPx = 150f, samples = 24)
        val fasterGenuine = closedCircleContact(durationMs = 310L, radiusPx = 150f, samples = 24)
        val slowUniformForgery = closedCircleContact(durationMs = 1200L, radiusPx = 150f, samples = 24)

        val motionEnroll = steadyHeldMotion(count = 40, tapDownsNs = listOf(0L))
        val motionFast = steadyHeldMotion(count = 30, tapDownsNs = listOf(0L))
        val motionSlow = steadyHeldMotion(count = 65, tapDownsNs = listOf(0L))

        val enrolled = AutoSegmenter.segment(Trace(SegmentKind.DRAW, enrollStroke, motionEnroll))
        val genuineAttempt = AutoSegmenter.segment(Trace(SegmentKind.DRAW, fasterGenuine, motionFast))
        val forgeryAttempt = AutoSegmenter.segment(Trace(SegmentKind.DRAW, slowUniformForgery, motionSlow))

        val genuineResult = SessionScorer.compare(enrolled, genuineAttempt, SecurityPreset.STANDARD)
        assertTrue(
            "Natural ±31% faster signature should pass: ${genuineResult.headline} (${genuineResult.totalScore})",
            genuineResult.passed
        )

        val forgeryResult = SessionScorer.compare(enrolled, forgeryAttempt, SecurityPreset.STANDARD)
        assertFalse(
            "2.6x slower forged signature must be rejected, got ${forgeryResult.totalScore}",
            forgeryResult.passed
        )
    }
}
