package com.block.behaviortlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EvaluatorXRayTest {

    @Test
    fun explanation_callsOutWeakestFactorsWhenSpatialMatched() {
        val xray = EvaluatorXRay.build(
            overall = 64f,
            passed = false,
            spatial = 95f,
            rhythm = 42f,
            grip = 84f,
            gripMeasured = true,
            recoil = 39f,
            recoilMeasured = true,
            livenessOk = true
        )

        assertEquals(64, xray.overallScore)
        assertEquals(95, xray.spatialPath.score)
        assertEquals(42, xray.tapRhythm.score)
        assertEquals(84, xray.gripOrientation.score)
        assertEquals(39, xray.impactRecoil.score)
        assertTrue(xray.explanation.contains("spatial path (95%)"))
        assertTrue(xray.explanation.contains("grip recoil (39%)"))
        assertTrue(xray.explanation.contains("tap cadence (42%)"))
    }

    @Test
    fun explanation_identifiesZeroMotionLivenessRejection() {
        val xray = EvaluatorXRay.build(
            overall = 0f,
            passed = false,
            spatial = 94f,
            rhythm = 88f,
            grip = 100f,
            gripMeasured = false,
            recoil = 0f,
            recoilMeasured = true,
            livenessOk = false
        )

        assertTrue(xray.explanation.contains("zero-motion"))
        assertTrue(xray.explanation.contains("0%"))
    }

    @Test
    fun binaryHistorySerialization_roundTripsXRayMetrics() {
        val sampleResult = SessionResult(
            events = listOf(EventMatch(SegmentKind.TAP, 78f, true, "Tap matched", spatialScore = 92f)),
            sequenceOk = true,
            rhythmScore = 44f,
            rhythmOk = false,
            gripOk = true,
            gripMeasured = true,
            gripScore = 88f,
            countOk = true,
            completed = true,
            totalScore = 62f,
            minTotalScore = 85f,
            livenessOk = true,
            recoilMeasured = true,
            recoilScore = 41f,
            spatialScore = 92f,
            pressureScore = 27f,
            pressureMeasured = true
        )

        val behavioralEntry = sampleResult.toUnlockLogEntry(
            timestampMs = 1_733_700_000_000L,
            method = "Behavioral",
            preset = "Standard"
        )
        val pinEntry = UnlockLogEntry(
            timestampMs = 1_733_700_005_000L,
            score = 100f,
            passed = true,
            method = "Fallback PIN",
            detail = "Emergency PIN verified",
            preset = "Standard"
        )

        val encoded = DashboardPreferences.encodeBinaryLogs(listOf(behavioralEntry, pinEntry))
        val decoded = DashboardPreferences.decodeBinaryLogs(encoded)

        assertEquals(2, decoded.size)
        val decodedXRay = EvaluatorXRay.fromLogEntry(decoded[0])
        assertNotNull(decodedXRay)
        assertEquals(92, decodedXRay!!.spatialPath.score)
        assertEquals(44, decodedXRay.tapRhythm.score)
        assertEquals(88, decodedXRay.gripOrientation.score)
        assertEquals(41, decodedXRay.impactRecoil.score)
        assertEquals(27, decodedXRay.touchPressureArea.score)
        assertTrue(decodedXRay.touchPressureArea.measured)
        assertEquals("Touch Pressure & Area", decodedXRay.touchPressureArea.label)

        assertNull(EvaluatorXRay.fromLogEntry(decoded[1]))
    }

    @Test
    fun displayScorePercent_andXRayOverallScoreAlwaysAgree() {
        val fractional = SessionResult(
            events = listOf(EventMatch(SegmentKind.TAP, 84.7f, true, "Tap matched", spatialScore = 90f)),
            sequenceOk = true,
            rhythmScore = 84f,
            countOk = true,
            completed = true,
            totalScore = 84.7f,
            minTotalScore = 85f
        )

        val singleSourceInt = fractional.displayScorePercent
        val xray = EvaluatorXRay.fromSessionResult(fractional, displayScorePercent = singleSourceInt)
        assertEquals(85, singleSourceInt)
        assertEquals(singleSourceInt, xray.overallScore)
    }

    @Test
    fun presetHoldAngleTolerance_reflectsRealGatePerPreset() {
        assertEquals(15, SecurityPreset.RELAXED.holdAngleToleranceDeg)
        assertEquals(9, SecurityPreset.STANDARD.holdAngleToleranceDeg)
        assertEquals(5, SecurityPreset.STRICT.holdAngleToleranceDeg)
    }

    @Test
    fun sessionScorer_measuresPositiveInferenceLatencyAndFlowsIntoXRay() {
        val t1 = TouchPoint(0L, 400f, 800f, 1, 0.5f, TouchPhase.DOWN)
        val t2 = TouchPoint(45_000_000L, 402f, 802f, 1, 0.5f, TouchPhase.UP)
        val session = AutoSegmenter.segment(Trace(SegmentKind.DRAW, listOf(t1, t2), emptyList()))
        val scored = SessionScorer.compare(session, session, SecurityPreset.STANDARD)
        assertTrue(scored.inferenceLatencyMs > 0f)
        val xray = EvaluatorXRay.fromSessionResult(scored)
        assertEquals(scored.inferenceLatencyMs, xray.inferenceLatencyMs, 0.0001f)
    }
}
