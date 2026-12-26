package com.block.behaviortlock

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ---------------------------------------------------------------------------
// SessionScorer.kt — compares one whole recorded session against another,
// calibrated by SecurityPreset (Relaxed / Standard / Strict).
// ---------------------------------------------------------------------------

/** Result of matching one action. */
data class EventMatch(
    val kind: SegmentKind,
    val score: Float,
    val matched: Boolean,
    val note: String,
    val spatialScore: Float = score,
    val pressureScore: Float = 100f,
    val pressureMeasured: Boolean = false
)

/** The result of comparing a whole attempt against the enrolled routine. */
data class SessionResult(
    val events: List<EventMatch>,
    val sequenceOk: Boolean,
    val rhythmScore: Float,
    val rhythmOk: Boolean = true,
    val gripOk: Boolean = true,
    val gripMeasured: Boolean = false,
    val gripScore: Float = 100f,
    val countOk: Boolean = true,
    val completed: Boolean,
    val totalScore: Float,
    val minTotalScore: Float = 0f,
    val livenessOk: Boolean = true,
    val gyroscopeVariance: Float = Float.NaN,
    val accelVariance: Float = Float.NaN,
    val recoilMeasured: Boolean = false,
    val recoilScore: Float = 100f,
    val spatialScore: Float = 100f,
    val pressureScore: Float = 100f,
    val pressureMeasured: Boolean = false,
    val pressureOk: Boolean = true,
    val inferenceLatencyMs: Float = 0f
) {
    /** Single-source-of-truth rounded integer percentage shown across headlines and X-Ray gauges. */
    val displayScorePercent: Int
        get() = if (totalScore.isFinite()) totalScore.roundToInt().coerceIn(0, 100) else 0

    val passed: Boolean
        get() = sequenceOk && countOk && rhythmOk && gripOk && pressureOk && livenessOk && completed &&
            totalScore.isFinite() && totalScore >= minTotalScore &&
            events.all { it.matched }

    val headline: String
        get() = when {
            passed -> "Unlocked"
            !countOk -> "Wrong number of actions"
            !completed -> "Routine not finished"
            !sequenceOk -> "Wrong sequence of actions"
            !livenessOk -> "Synthetic or zero-motion input rejected"
            !rhythmOk -> "Pauses between actions were too different"
            !gripOk -> "Phone held at a different angle"
            !pressureOk -> "Tap force & contact size were too different"
            totalScore < minTotalScore -> "Confidence below ${minTotalScore.toInt()}% threshold"
            else -> events.firstOrNull { !it.matched }?.let { "Mismatch: ${it.note}" }
                ?: "Did not match"
        }
}

private fun SegmentKind.isShapeBased(): Boolean =
    this == SegmentKind.DRAW || this == SegmentKind.SWIPE || this == SegmentKind.STRING

object SessionScorer {

    private const val MIN_GAP_TOLERANCE_MS = 20f
    private const val GRIP_STEADY_TOLERANCE = 0.60f
    private const val MIN_HANDHELD_GYRO_VARIANCE = 0.0010f
    private const val ZERO_VARIANCE_EPSILON = 1e-6f
    private const val RECOIL_PRE_NS = 30_000_000L
    private const val RECOIL_POST_NS = 120_000_000L

    private fun medianOf(values: List<Float>): Float {
        val finite = values.filter { it.isFinite() }
        if (finite.isEmpty()) return 0f
        val sorted = finite.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid]
        else (sorted[mid - 1] + sorted[mid]) / 2f
    }

    /**
     * True when [session] represents a continuous or multi-stroke freehand signature
     * (either `SegmentKind.STRING` or stroke-only sessions dominated by drawing paths
     * without deliberate `TAP`, `HOLD`, or `SHAKE` actions).
     */
    fun isSignatureRoutine(session: DetectedSession): Boolean {
        val events = session.events
        if (events.isEmpty()) return false
        if (events.any { it.kind == SegmentKind.STRING }) return true
        if (events.any {
                it.kind == SegmentKind.TAP || it.kind == SegmentKind.HOLD || it.kind == SegmentKind.SHAKE
            }
        ) {
            return false
        }
        return events.any { it.kind == SegmentKind.DRAW }
    }

    /**
     * Compare a completed attempt against the enrolled routine using [preset].
     */
    fun compare(
        enrolled: DetectedSession,
        attempt: DetectedSession,
        preset: SecurityPreset = SecurityPreset.STANDARD,
        liveRawPressureOverride: Boolean? = null
    ): SessionResult {
        val startNs = System.nanoTime()
        if (enrolled.isEmpty) {
            return SessionResult(
                events = emptyList(),
                sequenceOk = false,
                rhythmScore = 0f,
                rhythmOk = false,
                countOk = true,
                completed = false,
                totalScore = 0f,
                minTotalScore = preset.minTotalScore,
                spatialScore = 0f,
                inferenceLatencyMs = ((System.nanoTime() - startNs) / 1_000_000f).coerceAtLeast(0.1f)
            )
        }

        if (isSignatureRoutine(enrolled)) {
            return compareSignature(enrolled, attempt, preset, liveRawPressureOverride, startNs)
        }

        val expected = enrolled.events
        val actual = attempt.events
        val countOk = actual.size == expected.size
        val completed = actual.size >= expected.size
        val comparable = minOf(expected.size, actual.size)

        var sequenceOk = countOk
        for (i in 0 until comparable) {
            val kindOk = expected[i].kind == actual[i].kind ||
                (expected[i].kind.isShapeBased() && actual[i].kind.isShapeBased())
            if (!kindOk) {
                sequenceOk = false
                break
            }
        }
        if (actual.size < expected.size) sequenceOk = false

        val rhythm = rhythm(enrolled, attempt, preset)
        val rhythmOk = rhythm.score >= preset.rhythmMin && rhythm.tempoOk

        val grip = grip(enrolled, attempt, preset)
        val gripOk = grip.ok

        val liveness = liveness(enrolled, attempt)
        val recoil = tapRecoilFusion(enrolled, attempt)

        val digitizerLivePressure = liveRawPressureOverride
            ?: PressureFusion.hasDynamicRawPressure(enrolled.events.flatMap { it.touches })

        val matches = mutableListOf<EventMatch>()
        for (i in 0 until expected.size) {
            if (i >= actual.size) {
                matches += EventMatch(
                    expected[i].kind, 0f, false, "${expected[i].label} — missing", spatialScore = 0f
                )
            } else {
                matches += matchEvent(expected[i], actual[i], preset, digitizerLivePressure)
            }
        }

        val actionScores = matches.map { if (it.score.isFinite()) it.score else 0f }
        val actionAvg = if (actionScores.isEmpty()) 0f else actionScores.average().toFloat()
        val spatialAvg = matches
            .map { if (it.spatialScore.isFinite()) it.spatialScore else 0f }
            .let { if (it.isEmpty()) 0f else it.average().toFloat().coerceIn(0f, 100f) }

        val measuredPressures = matches.filter { it.pressureMeasured }.map {
            if (it.pressureScore.isFinite()) it.pressureScore else 0f
        }
        val pressureMeasured = measuredPressures.isNotEmpty()
        val avgPressureScore = if (pressureMeasured) {
            measuredPressures.average().toFloat().coerceIn(0f, 100f)
        } else {
            100f
        }
        val pressureOk = !pressureMeasured || avgPressureScore >= preset.pressureMin

        val rawTotal = if (!liveness.ok) {
            0f
        } else if (recoil.measured) {
            val motionBlend = if (grip.measured) {
                0.60f * recoil.score + 0.40f * grip.score
            } else {
                recoil.score
            }
            if (pressureMeasured) {
                if (enrolled.events.size > 1) {
                    actionAvg * 0.40f + rhythm.score * 0.30f + motionBlend * 0.15f + avgPressureScore * 0.15f
                } else {
                    actionAvg * 0.65f + motionBlend * 0.20f + avgPressureScore * 0.15f
                }
            } else {
                if (enrolled.events.size > 1) {
                    actionAvg * 0.50f + rhythm.score * 0.35f + motionBlend * 0.15f
                } else {
                    actionAvg * 0.80f + motionBlend * 0.20f
                }
            }
        } else {
            if (pressureMeasured) {
                if (enrolled.events.size > 1) {
                    actionAvg * 0.50f + rhythm.score * 0.38f + avgPressureScore * 0.12f
                } else {
                    actionAvg * 0.85f + avgPressureScore * 0.15f
                }
            } else {
                val rhythmWeight = if (enrolled.events.size > 1) 0.4f else 0f
                actionAvg * (1f - rhythmWeight) + rhythm.score * rhythmWeight
            }
        }
        val total = if (rawTotal.isFinite()) rawTotal.coerceIn(0f, 100f) else 0f
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000f).coerceAtLeast(0.1f)

        return SessionResult(
            events = matches,
            sequenceOk = sequenceOk,
            rhythmScore = rhythm.score,
            rhythmOk = rhythmOk,
            gripOk = gripOk,
            gripMeasured = grip.measured,
            gripScore = grip.score,
            countOk = countOk,
            completed = completed,
            totalScore = total,
            minTotalScore = preset.minTotalScore,
            livenessOk = liveness.ok,
            gyroscopeVariance = liveness.gyroVariance,
            accelVariance = liveness.accelVariance,
            recoilMeasured = recoil.measured,
            recoilScore = recoil.score,
            spatialScore = spatialAvg,
            pressureScore = avgPressureScore,
            pressureMeasured = pressureMeasured,
            pressureOk = pressureOk,
            inferenceLatencyMs = elapsedMs
        )
    }

    private data class Liveness(
        val ok: Boolean,
        val gyroVariance: Float,
        val accelVariance: Float
    )

    private fun liveness(enrolled: DetectedSession, attempt: DetectedSession): Liveness {
        val gyroVar = vectorVarianceSum(attempt.motion, useGyro = true)
        val accelVar = vectorVarianceSum(attempt.motion, useGyro = false)

        val handheldContext = enrolled.grip.hasGrip || attempt.grip.hasGrip
        if (!handheldContext) {
            return Liveness(ok = true, gyroVariance = gyroVar, accelVariance = accelVar)
        }

        if (attempt.motion.size < 2) {
            return Liveness(ok = false, gyroVariance = gyroVar, accelVariance = accelVar)
        }

        // Phones lacking a physical gyroscope emit all-zero gyro samples during enrollment;
        // only enforce gyroscope variance checks when the enrolled baseline actually had gyro data.
        val enrolledHasGyro = enrolled.motion.any {
            it.gyroX.isFinite() && it.gyroY.isFinite() && it.gyroZ.isFinite() &&
                (abs(it.gyroX) > 1e-4f || abs(it.gyroY) > 1e-4f || abs(it.gyroZ) > 1e-4f)
        }

        val accelZero = !accelVar.isFinite() || accelVar <= ZERO_VARIANCE_EPSILON
        if (accelZero) {
            return Liveness(ok = false, gyroVariance = gyroVar, accelVariance = accelVar)
        }
        if (enrolledHasGyro) {
            val gyroZero = !gyroVar.isFinite() || gyroVar <= ZERO_VARIANCE_EPSILON
            if (gyroZero) {
                return Liveness(ok = false, gyroVariance = gyroVar, accelVariance = accelVar)
            }
        }

        // During handheld unlocks (not lying flat on a desk), require natural human
        // micro-tremor gyroscope variance (> 0.0010f) when hardware gyro is present.
        val handheldTremorOk = attempt.grip.isFlat || !enrolledHasGyro || gyroVar > MIN_HANDHELD_GYRO_VARIANCE
        return Liveness(
            ok = handheldTremorOk,
            gyroVariance = gyroVar,
            accelVariance = accelVar
        )
    }

    /**
     * Combined 3-axis sample variance `Var(x) + Var(y) + Var(z)` across the
     * motion stream (`Float.NaN` if fewer than 2 finite samples exist).
     */
    internal fun vectorVarianceSum(motion: List<MotionPoint>, useGyro: Boolean): Float {
        if (motion.size < 2) return Float.NaN
        var sumX = 0.0
        var sumY = 0.0
        var sumZ = 0.0
        var n = 0
        for (m in motion) {
            val x = if (useGyro) m.gyroX else m.accelX
            val y = if (useGyro) m.gyroY else m.accelY
            val z = if (useGyro) m.gyroZ else m.accelZ
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
            sumX += x
            sumY += y
            sumZ += z
            n++
        }
        if (n < 2) return Float.NaN
        val meanX = sumX / n
        val meanY = sumY / n
        val meanZ = sumZ / n
        var varSum = 0.0
        for (m in motion) {
            val x = if (useGyro) m.gyroX else m.accelX
            val y = if (useGyro) m.gyroY else m.accelY
            val z = if (useGyro) m.gyroZ else m.accelZ
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
            val dx = x - meanX
            val dy = y - meanY
            val dz = z - meanZ
            varSum += dx * dx + dy * dy + dz * dz
        }
        return (varSum / n).toFloat()
    }

    private data class TapRecoilWindow(
        val peakAccel: Float,
        val peakGyro: Float,
        val impactMagnitude: Float,
        val gripStabilityDeg: Float,
        val hasAttitude: Boolean
    )

    private data class RecoilFusion(
        val measured: Boolean,
        val score: Float
    )

    /**
     * Extracts `[t_i - 30ms, t_i + 120ms]` around each `ACTION_DOWN` timestamp `t_i`
     * from the buffered accelerometer and gyroscope streams to compare peak
     * tap-impact recoil magnitude and grip stability.
     */
    private fun tapRecoilFusion(
        enrolled: DetectedSession,
        attempt: DetectedSession
    ): RecoilFusion {
        val comparable = minOf(enrolled.events.size, attempt.events.size)
        if (comparable == 0) return RecoilFusion(measured = false, score = 100f)

        val scores = mutableListOf<Float>()
        for (i in 0 until comparable) {
            val eEvent = enrolled.events[i]
            val aEvent = attempt.events[i]
            val eSig = extractRecoilWindow(eEvent, enrolled.motion) ?: continue
            val aSig = extractRecoilWindow(aEvent, attempt.motion) ?: continue

            if (eSig.impactMagnitude > 0.05f &&
                aSig.peakAccel <= ZERO_VARIANCE_EPSILON &&
                aSig.peakGyro <= ZERO_VARIANCE_EPSILON
            ) {
                scores += 0f
                continue
            }

            val recoilTol = maxOf(eSig.impactMagnitude * 0.85f, 0.75f)
            val impactMatch = closeness(aSig.impactMagnitude, eSig.impactMagnitude, recoilTol)

            val stabMatch = if (eSig.hasAttitude && aSig.hasAttitude) {
                val stabTol = maxOf(eSig.gripStabilityDeg, 5.0f)
                closeness(aSig.gripStabilityDeg, eSig.gripStabilityDeg, stabTol)
            } else {
                impactMatch
            }
            scores += (0.65f * impactMatch + 0.35f * stabMatch)
        }

        if (scores.isEmpty()) return RecoilFusion(measured = false, score = 100f)
        val avg = scores.average().toFloat()
        return RecoilFusion(
            measured = true,
            score = if (avg.isFinite()) avg.coerceIn(0f, 100f) else 0f
        )
    }

    private fun extractRecoilWindow(
        event: DetectedEvent,
        sessionMotion: List<MotionPoint>
    ): TapRecoilWindow? {
        val downNs = event.touches.firstOrNull { it.phase == TouchPhase.DOWN }?.t
            ?: event.touches.firstOrNull()?.t
            ?: return null
        val source = sessionMotion.ifEmpty { event.motion }
        if (source.isEmpty()) return null

        val winStart = downNs - RECOIL_PRE_NS
        val winEnd = downNs + RECOIL_POST_NS

        var peakAccel = 0f
        var peakGyro = 0f
        var sampleCount = 0
        var sumPitch = 0.0
        var sumRoll = 0.0
        var attCount = 0

        for (m in source) {
            if (m.t < winStart || m.t > winEnd) continue
            sampleCount++
            if (m.accelX.isFinite() && m.accelY.isFinite() && m.accelZ.isFinite()) {
                val aMag = sqrt(
                    (m.accelX * m.accelX + m.accelY * m.accelY + m.accelZ * m.accelZ).toDouble()
                ).toFloat()
                if (aMag > peakAccel) peakAccel = aMag
            }
            if (m.gyroX.isFinite() && m.gyroY.isFinite() && m.gyroZ.isFinite()) {
                val gMag = sqrt(
                    (m.gyroX * m.gyroX + m.gyroY * m.gyroY + m.gyroZ * m.gyroZ).toDouble()
                ).toFloat()
                if (gMag > peakGyro) peakGyro = gMag
            }
            if (m.pitch.isFinite() && m.roll.isFinite()) {
                sumPitch += m.pitch
                sumRoll += m.roll
                attCount++
            }
        }
        if (sampleCount == 0) return null

        var stabilityDeg = 0f
        val hasAttitude = attCount >= 2
        if (hasAttitude) {
            val meanP = sumPitch / attCount
            val meanR = sumRoll / attCount
            var sqSum = 0.0
            for (m in source) {
                if (m.t < winStart || m.t > winEnd) continue
                if (m.pitch.isFinite() && m.roll.isFinite()) {
                    val dp = m.pitch - meanP
                    val dr = m.roll - meanR
                    sqSum += dp * dp + dr * dr
                }
            }
            stabilityDeg = sqrt(sqSum / attCount).toFloat()
        }

        return TapRecoilWindow(
            peakAccel = peakAccel,
            peakGyro = peakGyro,
            impactMagnitude = peakAccel + peakGyro,
            gripStabilityDeg = stabilityDeg,
            hasAttitude = hasAttitude
        )
    }

    private data class Grip(val ok: Boolean, val measured: Boolean, val score: Float)

    private fun grip(
        enrolled: DetectedSession,
        attempt: DetectedSession,
        preset: SecurityPreset
    ): Grip {
        // Pure shake routines swing pitch/roll widely by design, so steady-hold angle gating is skipped.
        if (enrolled.events.isNotEmpty() && enrolled.events.all { it.kind == SegmentKind.SHAKE }) {
            return Grip(true, false, 100f)
        }
        val a = if (enrolled.events.any { it.kind == SegmentKind.SHAKE }) {
            val nonShakeMotion = enrolled.events
                .filter { it.kind != SegmentKind.SHAKE }
                .flatMap { it.motion }
            if (nonShakeMotion.size >= 2) {
                ShapeBuilder.build(Trace(SegmentKind.TAP, emptyList(), nonShakeMotion))
            } else {
                enrolled.grip
            }
        } else {
            enrolled.grip
        }
        val b = if (enrolled.events.any { it.kind == SegmentKind.SHAKE }) {
            val nonShakeAttemptMotion = attempt.events
                .filter { it.kind != SegmentKind.SHAKE }
                .flatMap { it.motion }
            if (nonShakeAttemptMotion.size >= 2) {
                ShapeBuilder.build(Trace(SegmentKind.TAP, emptyList(), nonShakeAttemptMotion))
            } else {
                attempt.grip
            }
        } else {
            attempt.grip
        }

        // Flat or attitude-less enrolments disable orientation gating cleanly.
        if (!a.hasGrip) return Grip(true, false, 100f)
        if (!b.hasAttitude) return Grip(true, false, 100f)

        val angleDiff = maxOf(
            angleBetween(a.meanPitch, b.meanPitch),
            angleBetween(a.meanRoll, b.meanRoll)
        )
        // Handheld tolerance scales gently with enrollment wobble.
        val angleTolerance = (preset.gripAngleBaseDeg +
            (a.tiltJitterDeg.coerceAtLeast(0f) * preset.gripWobbleScale)
                .coerceAtMost(preset.gripMaxExtraDeg))
            .coerceAtLeast(1f)
        val angleScore = closeness(angleDiff, 0f, angleTolerance)

        val steadyScore = closeness(
            b.tiltJitterDeg, a.tiltJitterDeg,
            (a.tiltJitterDeg * GRIP_STEADY_TOLERANCE).coerceAtLeast(4f)
        )

        val score = ((angleScore + steadyScore) / 2f).let {
            if (it.isFinite()) it.coerceIn(0f, 100f) else 0f
        }
        val ok = angleScore >= preset.gripAngleMin
        return Grip(ok, true, score)
    }

    private fun angleBetween(a: Float, b: Float): Float {
        if (!a.isFinite() || !b.isFinite()) return Float.NaN
        var d = abs(a - b) % 360f
        if (d > 180f) d = 360f - d
        return d
    }

    private data class Rhythm(val score: Float, val tempoOk: Boolean)

    private fun rhythm(
        enrolled: DetectedSession,
        attempt: DetectedSession,
        preset: SecurityPreset
    ): Rhythm {
        val a = enrolled.events.drop(1).map { it.gapBeforeMs }
        val b = attempt.events.drop(1).map { it.gapBeforeMs }
        if (a.isEmpty() || b.isEmpty()) return Rhythm(100f, true)

        val n = minOf(a.size, b.size)
        val routinePace = medianOf(a)
        if (routinePace <= 0f) return Rhythm(100f, true)

        val perGap = FloatArray(n)
        for (i in 0 until n) {
            val expectedGap = if (a[i].isFinite()) a[i] else 0f
            val actualGap = if (b[i].isFinite()) b[i] else 0f
            val tol = (expectedGap * preset.gapTolerance)
                .coerceAtLeast(routinePace * preset.sharedGapTolerance)
                .coerceAtLeast(MIN_GAP_TOLERANCE_MS)
            val diff = abs(actualGap - expectedGap)
            perGap[i] = (100f * (1f - diff / tol)).coerceIn(0f, 100f)
        }
        val score = medianOf(perGap.toList())

        val attemptPace = medianOf(b.take(n))
        val ratio = if (routinePace <= 0f) 1f else attemptPace / routinePace
        val tempoOk = ratio.isFinite() && ratio in preset.tempoMin..preset.tempoMax

        return Rhythm(score, tempoOk)
    }

    private fun matchEvent(
        enrolled: DetectedEvent,
        attempt: DetectedEvent,
        preset: SecurityPreset,
        digitizerLivePressure: Boolean
    ): EventMatch {
        val shapeCompatible = enrolled.kind == attempt.kind ||
            (enrolled.kind.isShapeBased() && attempt.kind.isShapeBased())
        if (!shapeCompatible) {
            return EventMatch(
                attempt.kind, 0f, false,
                "expected ${enrolled.label}, got ${attempt.label}",
                spatialScore = 0f
            )
        }

        if (enrolled.kind == SegmentKind.SHAKE) {
            val expectedEnergy = enrolled.shape.motionEnergy
            val actualEnergy = attempt.shape.motionEnergy
            val tol = (expectedEnergy * 0.8f).coerceAtLeast(1.5f)
            val score = closeness(actualEnergy, expectedEnergy, tol)
            return EventMatch(
                attempt.kind, score, score >= 50f,
                "shake energy ${fmt(actualEnergy)} vs ${fmt(expectedEnergy)}"
            )
        }

        val eShape = enrolled.shape
        val aShape = attempt.shape

        var shapeScore = 100f
        var positionScore = 100f
        if (enrolled.kind.isShapeBased()) {
            shapeScore = Scorer.shapeSimilarity(eShape.dots, aShape.dots)
            positionScore = Scorer.positionScore(eShape, aShape)
        } else if (enrolled.kind == SegmentKind.TAP) {
            positionScore = Scorer.positionScore(eShape, aShape, centreTol = 0.24f)
        }

        val durationMatters = when (enrolled.kind) {
            SegmentKind.HOLD,
            SegmentKind.DRAW,
            SegmentKind.SWIPE,
            SegmentKind.STRING -> true
            SegmentKind.TAP -> false
        }
        val durTol = (eShape.durationMs * preset.durationTolerance).coerceAtLeast(80f)
        val durationScore = closeness(aShape.durationMs, eShape.durationMs, durTol)

        val spdTol = (eShape.peakSpeed * preset.speedTolerance).coerceAtLeast(0.05f)
        val speedScore = closeness(aShape.peakSpeed, eShape.peakSpeed, spdTol)

        var pressureScore = 100f
        var pressureMeasured = false
        val eEffectivePressure = PressureFusion.effectivePressure(eShape, digitizerLivePressure)
        val aEffectivePressure = PressureFusion.effectivePressure(aShape, digitizerLivePressure)
        if (eEffectivePressure.isFinite() && aEffectivePressure.isFinite()) {
            pressureMeasured = true
            val pTol = (maxOf(eEffectivePressure, 0.25f) * 0.55f).coerceAtLeast(0.14f)
            pressureScore = closeness(aEffectivePressure, eEffectivePressure, pTol)
        }

        var fingerScore = 100f
        if (enrolled.maxFingers > 0 && enrolled.kind == SegmentKind.TAP) {
            fingerScore = if (attempt.maxFingers == enrolled.maxFingers) 100f else 0f
        }

        val shapeWeight: Float
        val otherWeight: Float
        when (enrolled.kind) {
            SegmentKind.DRAW -> { shapeWeight = 0.45f; otherWeight = 0.55f }
            SegmentKind.STRING -> { shapeWeight = 0.60f; otherWeight = 0.40f }
            SegmentKind.SWIPE -> { shapeWeight = 0.30f; otherWeight = 0.70f }
            SegmentKind.HOLD -> { shapeWeight = 0.0f; otherWeight = 1.0f }
            else -> { shapeWeight = 0.15f; otherWeight = 0.85f }
        }

        val other = if (enrolled.kind.isShapeBased())
            (durationScore + speedScore + pressureScore + fingerScore) / 4f
        else
            (durationScore + speedScore + pressureScore + fingerScore + positionScore) / 5f
        val total = (shapeScore * shapeWeight + other * otherWeight).let {
            if (it.isFinite()) it.coerceIn(0f, 100f) else 0f
        }

        val shapeOk = if (enrolled.kind.isShapeBased()) {
            shapeScore >= preset.shapeMin && positionScore >= preset.positionMin
        } else true

        val timingOk = !durationMatters || durationScore >= 45f
        val matched = shapeOk && timingOk && fingerScore >= 80f

        val note = when {
            shapeOk.not() && shapeScore < preset.shapeMin -> "shape too different"
            shapeOk.not() -> "drawn in a different place or size"
            !timingOk -> "too fast or too slow"
            fingerScore < 80f -> "wrong number of fingers"
            else -> "${attempt.label} matched"
        }

        val spatial = when {
            enrolled.kind.isShapeBased() -> (shapeScore + positionScore) * 0.5f
            else -> positionScore
        }.let { if (it.isFinite()) it.coerceIn(0f, 100f) else 0f }

        return EventMatch(
            kind = attempt.kind,
            score = total,
            matched = matched,
            note = note,
            spatialScore = spatial,
            pressureScore = pressureScore,
            pressureMeasured = pressureMeasured
        )
    }

    private fun compareSignature(
        enrolled: DetectedSession,
        attempt: DetectedSession,
        preset: SecurityPreset,
        liveRawPressureOverride: Boolean?,
        startNs: Long
    ): SessionResult {
        val enrolledTouches = enrolled.events.flatMap { it.touches }.sortedBy { it.t }
        val attemptTouches = attempt.events.flatMap { it.touches }.sortedBy { it.t }
        val digitizerLivePressure = liveRawPressureOverride
            ?: PressureFusion.hasDynamicRawPressure(enrolledTouches)

        val refSig = SignatureAnalyzer.extract(enrolledTouches, enrolled.motion, digitizerLivePressure)
        val attSig = SignatureAnalyzer.extract(attemptTouches, attempt.motion, digitizerLivePressure)
        val sigComp = SignatureAnalyzer.compare(refSig, attSig, preset)

        val liveness = liveness(enrolled, attempt)
        val grip = grip(enrolled, attempt, preset)
        val recoil = tapRecoilFusion(enrolled, attempt)

        val hasNonStrokeAction = attempt.events.any {
            it.kind == SegmentKind.SHAKE || it.kind == SegmentKind.HOLD
        }
        val countOk = sigComp.strokeCountOk
        val completed = attSig.strokeCount >= refSig.strokeCount.coerceAtLeast(1)
        val sequenceOk = !hasNonStrokeAction && countOk
        val pressureOk = !sigComp.pressureMeasured || sigComp.pressureScore >= preset.pressureMin

        val motionBlend = when {
            recoil.measured && grip.measured -> 0.60f * recoil.score + 0.40f * grip.score
            recoil.measured -> recoil.score
            grip.measured -> grip.score
            else -> 100f
        }
        val rawTotal = when {
            !liveness.ok -> 0f
            recoil.measured -> sigComp.combinedSignatureScore * 0.80f + motionBlend * 0.20f
            grip.measured -> sigComp.combinedSignatureScore * 0.86f + grip.score * 0.14f
            else -> sigComp.combinedSignatureScore
        }
        val total = if (rawTotal.isFinite()) rawTotal.coerceIn(0f, 100f) else 0f

        val matchKind = enrolled.events.firstOrNull()?.kind ?: SegmentKind.DRAW
        val eventMatch = EventMatch(
            kind = matchKind,
            score = sigComp.combinedSignatureScore,
            matched = sigComp.matched,
            note = sigComp.note,
            spatialScore = sigComp.spatialPathScore,
            pressureScore = sigComp.pressureScore,
            pressureMeasured = sigComp.pressureMeasured
        )
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000f).coerceAtLeast(0.1f)

        return SessionResult(
            events = listOf(eventMatch),
            sequenceOk = sequenceOk,
            rhythmScore = sigComp.velocityRhythmScore,
            rhythmOk = sigComp.timingOk,
            gripOk = grip.ok,
            gripMeasured = grip.measured,
            gripScore = grip.score,
            countOk = countOk,
            completed = completed,
            totalScore = total,
            minTotalScore = preset.minTotalScore,
            livenessOk = liveness.ok,
            gyroscopeVariance = liveness.gyroVariance,
            accelVariance = liveness.accelVariance,
            recoilMeasured = recoil.measured,
            recoilScore = recoil.score,
            spatialScore = sigComp.spatialPathScore,
            pressureScore = sigComp.pressureScore,
            pressureMeasured = sigComp.pressureMeasured,
            pressureOk = pressureOk,
            inferenceLatencyMs = elapsedMs
        )
    }

    private fun closeness(value: Float, target: Float, tolerance: Float): Float {
        if (!target.isFinite() || !value.isFinite() || !tolerance.isFinite()) return 0f
        val t = if (tolerance <= 0f) 0.0001f else tolerance
        return (100f * (1f - abs(value - target) / t)).coerceIn(0f, 100f)
    }

    private fun fmt(v: Float): String =
        if (!v.isFinite()) "n/a" else String.format("%.1f", v)
}
