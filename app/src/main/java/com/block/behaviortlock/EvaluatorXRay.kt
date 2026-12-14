package com.block.behaviortlock

import kotlin.math.roundToInt

/** One diagnostic axis displayed inside the Evaluator X-Ray Breakdown card. */
data class XRayAxis(
    val label: String,
    val phrase: String,
    val score: Int,
    val measured: Boolean = true
)

/**
 * 4-axis diagnostic summary pairing normalized scores for Spatial Path, Tap Rhythm,
 * Grip Orientation, and Impact Recoil with a concise explanation sentence driven
 * by the weakest factor(s).
 */
data class EvaluatorXRay(
    val overallScore: Int,
    val passed: Boolean,
    val spatialPath: XRayAxis,
    val tapRhythm: XRayAxis,
    val gripOrientation: XRayAxis,
    val impactRecoil: XRayAxis,
    val touchPressureArea: XRayAxis,
    val livenessOk: Boolean,
    val explanation: String,
    val inferenceLatencyMs: Float = 0f
) {
    val axes: List<XRayAxis>
        get() = listOf(spatialPath, tapRhythm, gripOrientation, impactRecoil, touchPressureArea)

    companion object {

        fun fromSessionResult(
            result: SessionResult,
            displayScorePercent: Int = result.displayScorePercent
        ): EvaluatorXRay = build(
            overall = displayScorePercent.toFloat(),
            passed = result.passed,
            spatial = result.spatialScore,
            rhythm = result.rhythmScore,
            grip = result.gripScore,
            gripMeasured = result.gripMeasured,
            recoil = result.recoilScore,
            recoilMeasured = result.recoilMeasured,
            pressure = result.pressureScore,
            pressureMeasured = result.pressureMeasured,
            livenessOk = result.livenessOk,
            inferenceLatencyMs = result.inferenceLatencyMs
        )

        fun fromLogEntry(entry: UnlockLogEntry): EvaluatorXRay? {
            if (!entry.hasXRay) return null
            return build(
                overall = entry.score,
                passed = entry.passed,
                spatial = entry.spatialScore,
                rhythm = entry.rhythmScore,
                grip = entry.gripScore,
                gripMeasured = entry.gripMeasured,
                recoil = entry.recoilScore,
                recoilMeasured = entry.recoilMeasured,
                pressure = entry.pressureScore,
                pressureMeasured = entry.pressureMeasured,
                livenessOk = entry.livenessOk
            )
        }

        internal fun build(
            overall: Float,
            passed: Boolean,
            spatial: Float,
            rhythm: Float,
            grip: Float,
            gripMeasured: Boolean,
            recoil: Float,
            recoilMeasured: Boolean,
            pressure: Float = 100f,
            pressureMeasured: Boolean = false,
            livenessOk: Boolean,
            inferenceLatencyMs: Float = 0f
        ): EvaluatorXRay {
            val overallInt = roundPct(overall)
            val spatialAxis = XRayAxis("Spatial Path", "spatial path", roundPct(spatial), measured = true)
            val rhythmAxis = XRayAxis("Tap Rhythm", "tap cadence", roundPct(rhythm), measured = true)
            val gripAxis = XRayAxis(
                label = "Grip Orientation",
                phrase = "grip orientation",
                score = if (gripMeasured) roundPct(grip) else 100,
                measured = gripMeasured
            )
            val recoilAxis = XRayAxis(
                label = "Impact Recoil",
                phrase = "grip recoil",
                score = if (recoilMeasured) roundPct(recoil) else 100,
                measured = recoilMeasured
            )
            val pressureAxis = XRayAxis(
                label = "Touch Pressure & Area",
                phrase = "touch pressure & area",
                score = if (pressureMeasured) roundPct(pressure) else 100,
                measured = pressureMeasured
            )

            val explanation = explain(
                overallInt = overallInt,
                passed = passed,
                livenessOk = livenessOk,
                axes = listOf(spatialAxis, rhythmAxis, gripAxis, recoilAxis, pressureAxis),
                recoilAxis = recoilAxis
            )

            return EvaluatorXRay(
                overallScore = overallInt,
                passed = passed,
                spatialPath = spatialAxis,
                tapRhythm = rhythmAxis,
                gripOrientation = gripAxis,
                impactRecoil = recoilAxis,
                touchPressureArea = pressureAxis,
                livenessOk = livenessOk,
                explanation = explanation,
                inferenceLatencyMs = inferenceLatencyMs
            )
        }

        private fun explain(
            overallInt: Int,
            passed: Boolean,
            livenessOk: Boolean,
            axes: List<XRayAxis>,
            recoilAxis: XRayAxis
        ): String {
            val measured = axes.filter { it.measured }
            val strongest = measured.maxByOrNull { it.score }
            val sortedAsc = measured.sortedBy { it.score }
            val lowest = sortedAsc.firstOrNull() ?: return "Overall confidence: $overallInt%."
            val secondLowest = sortedAsc.getOrNull(1)

            if (!livenessOk) {
                return if (strongest != null && strongest.score >= 70 && strongest.phrase != recoilAxis.phrase) {
                    "Matched ${strongest.phrase} (${strongest.score}%), rejected due to zero-motion liveness & ${recoilAxis.phrase} (${recoilAxis.score}%)."
                } else {
                    "Rejected due to zero-motion synthetic input (${recoilAxis.score}% ${recoilAxis.phrase})."
                }
            }

            if (passed) {
                if (lowest.score >= 85) {
                    return "Strong alignment across spatial path, tap cadence, grip, and recoil ($overallInt% overall)."
                }
                return if (strongest != null && strongest.phrase != lowest.phrase) {
                    "Matched ${strongest.phrase} (${strongest.score}%), with minor variance in ${lowest.phrase} (${lowest.score}%)."
                } else {
                    "Verified within active threshold ($overallInt% overall)."
                }
            }

            if (strongest != null && strongest.score >= 75 && strongest.phrase != lowest.phrase) {
                return if (secondLowest != null &&
                    secondLowest.phrase != strongest.phrase &&
                    secondLowest.score < 70
                ) {
                    "Matched ${strongest.phrase} (${strongest.score}%), rejected due to abnormal ${lowest.phrase} (${lowest.score}%) and ${secondLowest.phrase} (${secondLowest.score}%)."
                } else {
                    "Matched ${strongest.phrase} (${strongest.score}%), rejected due to abnormal ${lowest.phrase} (${lowest.score}%)."
                }
            }

            return if (secondLowest != null && secondLowest.phrase != lowest.phrase) {
                "Rejected due to low ${lowest.phrase} (${lowest.score}%) and ${secondLowest.phrase} (${secondLowest.score}%)."
            } else {
                "Rejected due to low ${lowest.phrase} (${lowest.score}%)."
            }
        }

        private fun roundPct(value: Float): Int =
            if (value.isFinite()) value.roundToInt().coerceIn(0, 100) else 0
    }
}
