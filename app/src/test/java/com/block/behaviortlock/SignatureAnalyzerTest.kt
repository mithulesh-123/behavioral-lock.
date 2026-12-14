package com.block.behaviortlock

import com.block.behaviortlock.ui.KineticTouchEffectsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Unit tests verifying multi-stroke freehand signature capture, aspect-preserving
 * scale-invariant `[0..1]` 64-point normalization, velocity/curvature/pressure curves,
 * 750ms post-ACTION_UP idle auto-verification, and 220ms lock-overlay comet trail rules.
 */
class SignatureAnalyzerTest {

    private fun buildHandheldMotion(
        totalDurationMs: Long,
        touchDownsNs: List<Long> = emptyList(),
        stepMs: Long = 16L,
        pitchDeg: Float = -34f,
        rollDeg: Float = 9f
    ): List<MotionPoint> {
        val count = (totalDurationMs / stepMs).toInt().coerceAtLeast(10)
        return (0..count).map { i ->
            val tNs = i * stepMs * 1_000_000L
            val recoilPeak = touchDownsNs.any { td -> tNs in td..(td + 55_000_000L) }
            MotionPoint(
                t = tNs,
                accelX = 0.28f * sin(i * 0.7f),
                accelY = 0.22f * cos(i * 0.5f),
                accelZ = if (recoilPeak) 2.4f else 0.16f * sin(i * 0.9f),
                gyroX = 0.24f * sin(i * 0.65f) + if (recoilPeak) 0.18f else 0f,
                gyroY = 0.19f * cos(i * 0.45f),
                gyroZ = 0.15f * sin(i * 0.85f),
                pitch = pitchDeg + 1.2f * sin(i * 0.25f),
                roll = rollDeg + 1.1f * cos(i * 0.2f)
            )
        }
    }

    /**
     * Generates a realistic single-stroke cursive signature ("M-loop" curve) with
     * natural acceleration/deceleration speed profile and non-constant contact pressure.
     */
    private fun cursiveSignatureTouches(
        startNs: Long = 0L,
        offsetX: Float = 260f,
        offsetY: Float = 950f,
        scale: Float = 1f,
        speedMultiplier: Float = 1f,
        uniformSpeed: Boolean = false,
        sampleCount: Int = 54
    ): List<TouchPoint> {
        val baseDurationMs = 820f / speedMultiplier
        val pts = ArrayList<TouchPoint>(sampleCount + 1)
        var tCursorMs = 0.0
        val stepMs = baseDurationMs / sampleCount

        for (i in 0..sampleCount) {
            val uLinear = i.toFloat() / sampleCount
            // Natural ease-in/mid-accent/ease-out phase mapping vs constant robotic velocity.
            val uPath = if (uniformSpeed) {
                uLinear
            } else {
                (uLinear + 0.08f * sin(2.0 * PI * uLinear).toFloat()).coerceIn(0f, 1f)
            }
            val x = offsetX + scale * (420f * uPath)
            val y = offsetY + scale * (
                -150f * sin(PI * uPath).toFloat() +
                    65f * sin(3.0 * PI * uPath).toFloat()
                )
            val phase = when (i) {
                0 -> TouchPhase.DOWN
                sampleCount -> TouchPhase.UP
                else -> TouchPhase.MOVE
            }
            val major = 46f + 16f * sin(PI * uPath).toFloat()
            val minor = 38f + 12f * sin(PI * uPath).toFloat()
            val pressure = (0.45f + 0.28f * sin(PI * uPath).toFloat()).coerceIn(0.15f, 0.95f)
            pts += TouchPoint(
                t = startNs + (tCursorMs * 1_000_000.0).toLong(),
                x = x,
                y = y,
                fingers = 1,
                pressure = pressure,
                phase = phase,
                size = 0.08f,
                touchMajor = major,
                touchMinor = minor
            )
            tCursorMs += stepMs
        }
        return pts
    }

    /**
     * Generates a 2-stroke "T"-like signature (vertical stem + lifted horizontal crossbar).
     */
    private fun twoStrokeSignatureTouches(
        offsetX: Float = 360f,
        offsetY: Float = 860f,
        scale: Float = 1f,
        strokeSpeedMult: Float = 1f,
        airGapMs: Long = 190L
    ): List<TouchPoint> {
        val out = mutableListOf<TouchPoint>()
        // Stroke 1: vertical downward sweep with natural speed bell.
        val s1Steps = 26
        val s1DurMs = 340f / strokeSpeedMult
        for (i in 0..s1Steps) {
            val u = i.toFloat() / s1Steps
            val warped = (u + 0.06f * sin(2.0 * PI * u).toFloat()).coerceIn(0f, 1f)
            val phase = when (i) {
                0 -> TouchPhase.DOWN
                s1Steps -> TouchPhase.UP
                else -> TouchPhase.MOVE
            }
            out += TouchPoint(
                t = ((u * s1DurMs) * 1_000_000.0).toLong(),
                x = offsetX + scale * (160f + 18f * sin(PI * warped).toFloat()),
                y = offsetY + scale * (340f * warped),
                fingers = 1,
                pressure = 0.50f + 0.20f * sin(PI * warped).toFloat(),
                phase = phase,
                size = 0.08f,
                touchMajor = 48f,
                touchMinor = 40f
            )
        }
        val s2StartNs = out.last().t + airGapMs * 1_000_000L
        // Stroke 2: arched horizontal crossbar.
        val s2Steps = 26
        val s2DurMs = 310f / strokeSpeedMult
        for (i in 0..s2Steps) {
            val u = i.toFloat() / s2Steps
            val warped = (u + 0.06f * sin(2.0 * PI * u).toFloat()).coerceIn(0f, 1f)
            val phase = when (i) {
                0 -> TouchPhase.DOWN
                s2Steps -> TouchPhase.UP
                else -> TouchPhase.MOVE
            }
            out += TouchPoint(
                t = s2StartNs + ((u * s2DurMs) * 1_000_000.0).toLong(),
                x = offsetX + scale * (340f * warped),
                y = offsetY + scale * (30f - 28f * sin(PI * warped).toFloat()),
                fingers = 1,
                pressure = 0.48f + 0.22f * sin(PI * warped).toFloat(),
                phase = phase,
                size = 0.08f,
                touchMajor = 48f,
                touchMinor = 40f
            )
        }
        return out
    }

    @Test
    fun `normalization preserves aspect ratio into unit box and allocates 64 points across strokes without bridging`() {
        // Wide aspect ratio 400 x 100
        val widePts = listOf(100f to 200f, 300f to 300f, 500f to 200f)
        val norm = SignatureAnalyzer.normalizePointsPreservingAspectRatio(widePts)
        val xs = norm.map { it.first }
        val ys = norm.map { it.second }
        val normW = (xs.maxOrNull()!! - xs.minOrNull()!!)
        val normH = (ys.maxOrNull()!! - ys.minOrNull()!!)
        assertEquals(1f, normW, 0.01f)
        assertEquals(0.25f, normH, 0.01f)

        val multi = twoStrokeSignatureTouches()
        val sig = SignatureAnalyzer.extract(multi, emptyList())
        assertEquals(2, sig.strokeCount)
        assertEquals(64, sig.normalizedPoints.size)
        assertEquals(1, sig.airGapsMs.size)
        assertTrue("air gap should reflect ~190ms pen lift, was ${sig.airGapsMs[0]}", sig.airGapsMs[0] in 175f..205f)
        // Confirm normalized points span [0..1] safely.
        assertTrue(sig.normalizedPoints.all { (x, y) -> x in 0f..1f && y in 0f..1f })
    }

    @Test
    fun `shifted and uniformly scaled genuine signature still unlocks above 85 percent`() {
        val enrolledTouches = cursiveSignatureTouches(offsetX = 250f, offsetY = 920f, scale = 1.0f)
        val enrolledMotion = buildHandheldMotion(totalDurationMs = 950L, touchDownsNs = listOf(0L))
        val enrolled = AutoSegmenter.segment(Trace(SegmentKind.DRAW, enrolledTouches, enrolledMotion))
        assertTrue("expected DRAW event", SessionScorer.isSignatureRoutine(enrolled))

        // Attempt drawn 1.28x larger and shifted (+140px X, -105px Y) off-center.
        val scaledShiftedTouches = cursiveSignatureTouches(
            offsetX = 390f,
            offsetY = 815f,
            scale = 1.28f,
            speedMultiplier = 0.94f
        )
        val attemptMotion = buildHandheldMotion(totalDurationMs = 1000L, touchDownsNs = listOf(0L))
        val attempt = AutoSegmenter.segment(Trace(SegmentKind.DRAW, scaledShiftedTouches, attemptMotion))

        val result = SessionScorer.compare(enrolled, attempt, SecurityPreset.STANDARD)
        assertTrue(
            "Shifted + scaled signature should pass Standard threshold (>=85%), got ${result.totalScore} (${result.headline})",
            result.passed && result.totalScore >= 85f
        )
    }

    @Test
    fun `multi-stroke freehand signature shifted and scaled smaller passes while missing stroke fails`() {
        val enrolledTouches = twoStrokeSignatureTouches(offsetX = 360f, offsetY = 860f, scale = 1.0f, airGapMs = 190L)
        val downs = enrolledTouches.filter { it.phase == TouchPhase.DOWN }.map { it.t }
        val enrolledMotion = buildHandheldMotion(totalDurationMs = 950L, touchDownsNs = downs)
        val enrolled = AutoSegmenter.segment(Trace(SegmentKind.DRAW, enrolledTouches, enrolledMotion), stringMode = true)

        // Attempt 0.80x smaller, shifted (-115px X, +90px Y), natural slight gap variation (210ms vs 190ms).
        val attemptTouches = twoStrokeSignatureTouches(offsetX = 245f, offsetY = 950f, scale = 0.80f, airGapMs = 210L)
        val attDowns = attemptTouches.filter { it.phase == TouchPhase.DOWN }.map { it.t }
        val attemptMotion = buildHandheldMotion(totalDurationMs = 980L, touchDownsNs = attDowns)
        val attempt = AutoSegmenter.segment(Trace(SegmentKind.DRAW, attemptTouches, attemptMotion), stringMode = true)

        val goodResult = SessionScorer.compare(enrolled, attempt, SecurityPreset.STANDARD)
        assertTrue(
            "Shifted + scaled 2-stroke signature should pass (>=85%), got ${goodResult.totalScore} (${goodResult.headline})",
            goodResult.passed && goodResult.totalScore >= 85f
        )

        // Incomplete single-stroke subset must fail.
        val firstStrokeOnly = enrolledTouches.take(27)
        val incomplete = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, firstStrokeOnly, enrolledMotion),
            stringMode = true
        )
        val incompleteResult = SessionScorer.compare(enrolled, incomplete, SecurityPreset.STANDARD)
        assertFalse("Incomplete 1-of-2 stroke signature must fail", incompleteResult.passed)
    }

    @Test
    fun `traced signature with exact spatial path drawn at wrong speed or air-gap rhythm is rejected`() {
        val enrolledTouches = twoStrokeSignatureTouches(offsetX = 360f, offsetY = 860f, scale = 1.0f, airGapMs = 180L)
        val downs = enrolledTouches.filter { it.phase == TouchPhase.DOWN }.map { it.t }
        val enrolledMotion = buildHandheldMotion(totalDurationMs = 950L, touchDownsNs = downs)
        val enrolled = AutoSegmenter.segment(Trace(SegmentKind.DRAW, enrolledTouches, enrolledMotion))

        // Exact spatial copy, but forged slowly (2.4x slower) and huge inter-stroke pause (720ms).
        val slowForgedTouches = twoStrokeSignatureTouches(
            offsetX = 360f,
            offsetY = 860f,
            scale = 1.0f,
            strokeSpeedMult = 0.42f,
            airGapMs = 720L
        )
        val slowDowns = slowForgedTouches.filter { it.phase == TouchPhase.DOWN }.map { it.t }
        val slowMotion = buildHandheldMotion(totalDurationMs = 2400L, touchDownsNs = slowDowns)
        val slowAttempt = AutoSegmenter.segment(Trace(SegmentKind.DRAW, slowForgedTouches, slowMotion))

        val slowResult = SessionScorer.compare(enrolled, slowAttempt, SecurityPreset.STANDARD)
        assertFalse(
            "Slowly traced signature with wrong speed/rhythm must be rejected, got ${slowResult.totalScore}",
            slowResult.passed
        )

        // Also test single-stroke traced path at wrong uniform speed (2.5x slower).
        val enrolledSingle = AutoSegmenter.segment(
            Trace(
                SegmentKind.DRAW,
                cursiveSignatureTouches(speedMultiplier = 1.0f),
                buildHandheldMotion(950L, listOf(0L))
            )
        )
        val tracedSlowSingle = AutoSegmenter.segment(
            Trace(
                SegmentKind.DRAW,
                cursiveSignatureTouches(speedMultiplier = 0.38f, uniformSpeed = true),
                buildHandheldMotion(2300L, listOf(0L))
            )
        )
        val singleForgery = SessionScorer.compare(enrolledSingle, tracedSlowSingle, SecurityPreset.STANDARD)
        assertFalse(
            "Single-stroke traced signature at wrong speed must be rejected, got ${singleForgery.totalScore}",
            singleForgery.passed
        )
    }

    @Test
    fun `lock overlay 750ms idle trigger stays open across multi-stroke pen lifts and fires after idle`() {
        val enrolled = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, twoStrokeSignatureTouches(), emptyList()),
            stringMode = true
        )
        val stroke1 = twoStrokeSignatureTouches().take(27)
        val detected = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, stroke1, emptyList()),
            stringMode = true
        ).events

        // Finger still touching -> must not verify.
        assertFalse(
            AutoSegmenter.shouldTriggerAutoVerify(
                enrolled = enrolled,
                detected = detected,
                isPointerDown = true,
                lastActionUpElapsedMs = 1000L,
                nowElapsedMs = 2000L,
                settleAtElapsedMs = 0L
            )
        )
        // Finger lifted for 350ms (< 750ms) between strokes -> must stay active.
        assertFalse(
            AutoSegmenter.shouldTriggerAutoVerify(
                enrolled = enrolled,
                detected = detected,
                isPointerDown = false,
                lastActionUpElapsedMs = 1000L,
                nowElapsedMs = 1350L,
                settleAtElapsedMs = 0L
            )
        )
        // 750ms idle after last ACTION_UP -> triggers automatic verification.
        assertTrue(
            AutoSegmenter.shouldTriggerAutoVerify(
                enrolled = enrolled,
                detected = detected,
                isPointerDown = false,
                lastActionUpElapsedMs = 1000L,
                nowElapsedMs = 1750L,
                settleAtElapsedMs = 0L
            )
        )
    }

    @Test
    fun `kinetic ribbon enforces persistent enrollment mode vs 220ms shoulder-surf-safe lock comet trail`() {
        val enrollState = KineticTouchEffectsState(persistTrail = true)
        enrollState.onDown(100f, 100f, nowMs = 10L)
        enrollState.onMove(180f, 180f, nowMs = 40L)
        enrollState.onUp(nowMs = 60L)
        enrollState.advance(1200L)
        assertTrue("Enrollment ribbon must persist beyond 220ms", enrollState.ribbonCount >= 2)

        val lockState = KineticTouchEffectsState(persistTrail = false)
        lockState.onDown(100f, 100f, nowMs = 10L)
        lockState.onMove(180f, 180f, nowMs = 40L)
        lockState.onUp(nowMs = 60L)
        lockState.advance(180L)
        assertTrue("Comet trail must remain briefly visible under 220ms", lockState.ribbonCount >= 2)
        lockState.advance(1000L)
        assertEquals("Lock comet trail must decay completely past 220ms", 0, lockState.ribbonCount)
    }
}
