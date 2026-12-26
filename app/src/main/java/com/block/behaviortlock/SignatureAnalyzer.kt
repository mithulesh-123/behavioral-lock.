package com.block.behaviortlock

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

// ---------------------------------------------------------------------------
// SignatureAnalyzer.kt — Multi-stroke scale-invariant freehand signature
// extractor & kinematic verifier.
//
// Pipeline:
//   1. Split raw TouchPoints into strokes (`DOWN..MOVE..UP`) preserving exact
//      inter-stroke air-gap timings without bridging across pen lifts.
//   2. Normalize the full multi-stroke bounding box into `[0f..1f]` while
//      preserving aspect ratio (`scale = max(w, h)`), making spatial matching
//      resilient to slight shifts and uniform scaling.
//   3. Resample across all strokes by arc length into `64` equidistant samples:
//      normalized XY path, relative velocity contour, discrete curvature
//      rhythm, and per-sample `effectivePressure` curve.
//   4. Score Spatial Path (DTW + RMS), Stroke Velocity & Curvature + Air-Gap
//      rhythm, Dynamic Pressure Curve, and Scale-Tolerant Bounds.
// ---------------------------------------------------------------------------

object SignatureAnalyzer {

    const val TRAJECTORY_POINTS = SHAPE_POINTS // 64
    private const val DTW_BAND = 5
    private const val NOMINAL_SCREEN_W = 1080f

    data class SignatureProfile(
        val strokeCount: Int,
        val totalArcLengthPx: Float,
        val normalizedArcLength: Float,
        val durationMs: Float,
        val activeDrawingMs: Float,
        val airGapsMs: List<Float>,
        val strokeDurationsMs: List<Float>,
        val meanBoxSpeed: Float,
        val peakSpeedScreenPerSec: Float,
        val normalizedPoints: List<Pair<Float, Float>>,
        val normalizedVelocityProfile: FloatArray,
        val curvatureProfile: FloatArray,
        val pressureProfile: FloatArray,
        val hasDynamicPressure: Boolean,
        val meanEffectivePressure: Float,
        val centreX: Float,
        val centreY: Float,
        val widthFraction: Float,
        val heightFraction: Float
    )

    data class SignatureComparison(
        val spatialPathScore: Float,
        val scaleInvariantPositionScore: Float,
        val velocityRhythmScore: Float,
        val tempoScore: Float,
        val velocityContourScore: Float,
        val curvatureScore: Float,
        val airGapScore: Float,
        val strokeCountScore: Float,
        val pressureScore: Float,
        val pressureMeasured: Boolean,
        val combinedSignatureScore: Float,
        val strokeCountOk: Boolean,
        val shapeOk: Boolean,
        val timingOk: Boolean,
        val note: String
    ) {
        val matched: Boolean get() = strokeCountOk && shapeOk && timingOk
    }

    /**
     * Aspect-ratio-preserving bounding-box normalization into `[0f..1f]`.
     * Uniform scale = `max(width, height)` centered in `[0f..1f]`.
     */
    fun normalizePointsPreservingAspectRatio(
        points: List<Pair<Float, Float>>
    ): List<Pair<Float, Float>> {
        if (points.isEmpty()) return List(TRAJECTORY_POINTS) { 0.5f to 0.5f }
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for ((x, y) in points) {
            if (!x.isFinite() || !y.isFinite()) continue
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        if (minX > maxX || minY > maxY) return List(TRAJECTORY_POINTS) { 0.5f to 0.5f }

        val w = (maxX - minX).coerceAtLeast(0f)
        val h = (maxY - minY).coerceAtLeast(0f)
        val scale = max(w, h).coerceAtLeast(1f)
        val padX = (scale - w) * 0.5f
        val padY = (scale - h) * 0.5f

        return points.map { (x, y) ->
            if (!x.isFinite() || !y.isFinite()) 0.5f to 0.5f
            else {
                (((x - minX) + padX) / scale).coerceIn(0f, 1f) to
                    (((y - minY) + padY) / scale).coerceIn(0f, 1f)
            }
        }
    }

    /** Extract scale-invariant multi-stroke signature trajectory and kinematic profiles. */
    fun extract(
        touches: List<TouchPoint>,
        motion: List<MotionPoint>,
        liveRawPressureOverride: Boolean? = null
    ): SignatureProfile {
        val strokes = AutoSegmenter.splitIntoContacts(touches)
            .map { stroke -> stroke.filter { it.x.isFinite() && it.y.isFinite() } }
            .filter { it.isNotEmpty() }

        if (strokes.isEmpty()) {
            return emptyProfile()
        }

        val liveRawPressure = liveRawPressureOverride ?: PressureFusion.hasDynamicRawPressure(touches)

        // 1. Global multi-stroke bounding box.
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxSpeedScreen = 0f
        for (stroke in strokes) {
            for (i in stroke.indices) {
                val p = stroke[i]
                if (p.x < minX) minX = p.x
                if (p.x > maxX) maxX = p.x
                if (p.y < minY) minY = p.y
                if (p.y > maxY) maxY = p.y
                if (i > 0) {
                    val prev = stroke[i - 1]
                    val dtSec = (p.t - prev.t) / 1_000_000_000f
                    if (dtSec > 0.0005f) {
                        val dPx = hypot2(p.x - prev.x, p.y - prev.y)
                        val spd = (dPx / NOMINAL_SCREEN_W) / dtSec
                        if (spd.isFinite() && spd > maxSpeedScreen) maxSpeedScreen = spd
                    }
                }
            }
        }
        val boxW = (maxX - minX).coerceAtLeast(0f)
        val boxH = (maxY - minY).coerceAtLeast(0f)
        val scale = max(boxW, boxH).coerceAtLeast(1f)
        val padX = (scale - boxW) * 0.5f
        val padY = (scale - boxH) * 0.5f

        val centreX = ((minX + maxX) * 0.5f / ShapeBuilder.SCREEN_W).coerceIn(0f, 1f)
        val centreY = ((minY + maxY) * 0.5f / ShapeBuilder.SCREEN_H).coerceIn(0f, 1f)
        val widthFraction = (boxW / ShapeBuilder.SCREEN_W).coerceIn(0f, 1f)
        val heightFraction = (boxH / ShapeBuilder.SCREEN_H).coerceIn(0f, 1f)

        // 2. Inter-stroke timings & active drawing time.
        val airGaps = ArrayList<Float>((strokes.size - 1).coerceAtLeast(0))
        val strokeDurations = ArrayList<Float>(strokes.size)
        var activeMs = 0f
        for (k in strokes.indices) {
            val s = strokes[k]
            val dur = ((s.last().t - s.first().t).coerceAtLeast(1_000_000L)) / 1_000_000f
            strokeDurations += dur
            activeMs += dur
            if (k > 0) {
                val gap = ((s.first().t - strokes[k - 1].last().t).coerceAtLeast(0L)) / 1_000_000f
                airGaps += gap
            }
        }
        val totalSpanMs = ((strokes.last().last().t - strokes.first().first().t).coerceAtLeast(1_000_000L)) / 1_000_000f

        // 3. Build normalized polyline nodes per stroke with instant box-speed and effective pressure.
        data class Node(
            val nx: Float,
            val ny: Float,
            val boxSpeed: Float,
            val pressure: Float,
            val hasPressure: Boolean,
            val strokeIdx: Int
        )

        val normStrokes = ArrayList<List<Node>>(strokes.size)
        var totalArcPx = 0f
        var totalNormArc = 0f
        var anyDynamicPressure = false
        var pressureSum = 0f
        var pressureCount = 0

        for (k in strokes.indices) {
            val s = strokes[k]
            val nodes = ArrayList<Node>(s.size)
            for (i in s.indices) {
                val p = s[i]
                val nx = (((p.x - minX) + padX) / scale).coerceIn(0f, 1f)
                val ny = (((p.y - minY) + padY) / scale).coerceIn(0f, 1f)

                val accelZ = nearestAccelZ(motion, p.t)
                val pSignal = if (liveRawPressure ||
                    p.touchMajor > 0f ||
                    p.touchMinor > 0f ||
                    p.size > 0f ||
                    accelZ != 0f
                ) {
                    anyDynamicPressure = true
                    PressureFusion.instantEffectivePressure(
                        rawPressure = p.pressure,
                        size = p.size,
                        touchMajor = p.touchMajor,
                        touchMinor = p.touchMinor,
                        accelZ = accelZ,
                        rawPressureIsLive = liveRawPressure
                    )
                } else {
                    Float.NaN
                }

                if (pSignal.isFinite()) {
                    pressureSum += pSignal
                    pressureCount++
                }

                val spd = if (i > 0) {
                    val prev = s[i - 1]
                    val pnx = (((prev.x - minX) + padX) / scale).coerceIn(0f, 1f)
                    val pny = (((prev.y - minY) + padY) / scale).coerceIn(0f, 1f)
                    val segPx = hypot2(p.x - prev.x, p.y - prev.y)
                    val segNorm = hypot2(nx - pnx, ny - pny)
                    totalArcPx += segPx
                    totalNormArc += segNorm
                    val dtSec = ((p.t - prev.t).coerceAtLeast(1_000_000L)) / 1_000_000_000f
                    (segNorm / dtSec).coerceIn(0f, 30f)
                } else {
                    0f
                }

                nodes += Node(
                    nx = nx,
                    ny = ny,
                    boxSpeed = spd,
                    pressure = if (pSignal.isFinite()) pSignal else 0.5f,
                    hasPressure = pSignal.isFinite(),
                    strokeIdx = k
                )
            }
            if (nodes.size >= 2 && nodes[0].boxSpeed == 0f) {
                nodes[0] = nodes[0].copy(boxSpeed = nodes[1].boxSpeed)
            }
            normStrokes += nodes
        }

        val activeSec = (activeMs / 1000f).coerceAtLeast(0.01f)
        val meanBoxSpeed = (totalNormArc / activeSec).coerceAtLeast(0f)

        // 4. Resample proportionally across strokes to exactly TRAJECTORY_POINTS (64).
        val strokeNormLengths = normStrokes.map { st ->
            var len = 0f
            for (i in 1 until st.size) {
                len += hypot2(st[i].nx - st[i - 1].nx, st[i].ny - st[i - 1].ny)
            }
            len
        }
        val totalLen = strokeNormLengths.sum()

        val sampledPts = ArrayList<Pair<Float, Float>>(TRAJECTORY_POINTS)
        val rawSpeeds = FloatArray(TRAJECTORY_POINTS)
        val pressureArr = FloatArray(TRAJECTORY_POINTS)
        val strokeIds = IntArray(TRAJECTORY_POINTS)

        if (totalLen <= 0.0005f) {
            val first = normStrokes[0][0]
            for (i in 0 until TRAJECTORY_POINTS) {
                sampledPts += first.nx to first.ny
                rawSpeeds[i] = 0f
                pressureArr[i] = first.pressure
                strokeIds[i] = 0
            }
        } else {
            // Allocate sample counts proportionally so non-empty strokes never connect across air gaps.
            val counts = IntArray(normStrokes.size)
            var assigned = 0
            for (k in normStrokes.indices) {
                val quota = ((strokeNormLengths[k] / totalLen) * TRAJECTORY_POINTS).toInt().coerceAtLeast(2)
                counts[k] = quota
                assigned += quota
            }
            // Adjust rounding error on longest stroke.
            val longestIdx = strokeNormLengths.indices.maxByOrNull { strokeNormLengths[it] } ?: 0
            counts[longestIdx] = (counts[longestIdx] + (TRAJECTORY_POINTS - assigned)).coerceAtLeast(2)
            // Trim overflow if many short strokes caused assigned > 64.
            var totalAssigned = counts.sum()
            while (totalAssigned > TRAJECTORY_POINTS) {
                val maxIdx = counts.indices.maxByOrNull { counts[it] } ?: break
                if (counts[maxIdx] <= 1) break
                counts[maxIdx]--
                totalAssigned--
            }
            while (totalAssigned < TRAJECTORY_POINTS) {
                counts[longestIdx]++
                totalAssigned++
            }

            var outIdx = 0
            for (k in normStrokes.indices) {
                val st = normStrokes[k]
                val targetN = counts[k]
                val stLen = strokeNormLengths[k]
                if (targetN <= 1 || stLen <= 0.0001f || st.size < 2) {
                    repeat(targetN) {
                        if (outIdx < TRAJECTORY_POINTS) {
                            sampledPts += st.first().nx to st.first().ny
                            rawSpeeds[outIdx] = st.first().boxSpeed
                            pressureArr[outIdx] = st.first().pressure
                            strokeIds[outIdx] = k
                            outIdx++
                        }
                    }
                    continue
                }
                val step = stLen / (targetN - 1).coerceAtLeast(1)
                // Build cumulative arc length along this stroke.
                val cum = FloatArray(st.size)
                for (i in 1 until st.size) {
                    cum[i] = cum[i - 1] + hypot2(st[i].nx - st[i - 1].nx, st[i].ny - st[i - 1].ny)
                }
                for (m in 0 until targetN) {
                    if (outIdx >= TRAJECTORY_POINTS) break
                    val dist = (m * step).coerceIn(0f, stLen)
                    var seg = 0
                    while (seg + 1 < st.size && cum[seg + 1] < dist) seg++
                    val a = st[seg]
                    val b = st[(seg + 1).coerceAtMost(st.lastIndex)]
                    val segSpan = (cum[(seg + 1).coerceAtMost(st.lastIndex)] - cum[seg])
                    val frac = if (segSpan <= 1e-5f) 0f else ((dist - cum[seg]) / segSpan).coerceIn(0f, 1f)
                    sampledPts += (a.nx + (b.nx - a.nx) * frac) to (a.ny + (b.ny - a.ny) * frac)
                    rawSpeeds[outIdx] = a.boxSpeed + (b.boxSpeed - a.boxSpeed) * frac
                    pressureArr[outIdx] = a.pressure + (b.pressure - a.pressure) * frac
                    strokeIds[outIdx] = k
                    outIdx++
                }
            }
            while (sampledPts.size < TRAJECTORY_POINTS) {
                val last = normStrokes.last().last()
                val idx = sampledPts.size
                sampledPts += last.nx to last.ny
                rawSpeeds[idx] = last.boxSpeed
                pressureArr[idx] = last.pressure
                strokeIds[idx] = normStrokes.lastIndex
            }
        }

        // 5. Relative velocity contour (speed / meanSpeed) + curvature profile.
        val avgV = rawSpeeds.average().toFloat().takeIf { it.isFinite() && it > 0.01f } ?: meanBoxSpeed.coerceAtLeast(0.01f)
        val normVel = FloatArray(TRAJECTORY_POINTS) { i ->
            (rawSpeeds[i] / avgV).coerceIn(0f, 3f)
        }
        val curvature = FloatArray(TRAJECTORY_POINTS)
        for (i in 1 until TRAJECTORY_POINTS - 1) {
            if (strokeIds[i - 1] != strokeIds[i] || strokeIds[i] != strokeIds[i + 1]) continue
            val ax = sampledPts[i].first - sampledPts[i - 1].first
            val ay = sampledPts[i].second - sampledPts[i - 1].second
            val bx = sampledPts[i + 1].first - sampledPts[i].first
            val by = sampledPts[i + 1].second - sampledPts[i].second
            val magA = hypot2(ax, ay)
            val magB = hypot2(bx, by)
            if (magA > 1e-4f && magB > 1e-4f) {
                val cross = ax * by - ay * bx
                val dot = ax * bx + ay * by
                val angle = abs(atan2(cross.toDouble(), dot.toDouble())).toFloat()
                curvature[i] = (angle / PI.toFloat()).coerceIn(0f, 1f)
            }
        }

        val meanEffPressure = if (anyDynamicPressure && pressureCount > 0) {
            (pressureSum / pressureCount).coerceIn(0f, 1f)
        } else {
            Float.NaN
        }

        return SignatureProfile(
            strokeCount = strokes.size,
            totalArcLengthPx = totalArcPx,
            normalizedArcLength = totalNormArc,
            durationMs = totalSpanMs,
            activeDrawingMs = activeMs,
            airGapsMs = airGaps,
            strokeDurationsMs = strokeDurations,
            meanBoxSpeed = meanBoxSpeed,
            peakSpeedScreenPerSec = maxSpeedScreen,
            normalizedPoints = sampledPts,
            normalizedVelocityProfile = normVel,
            curvatureProfile = curvature,
            pressureProfile = pressureArr,
            hasDynamicPressure = anyDynamicPressure,
            meanEffectivePressure = meanEffPressure,
            centreX = centreX,
            centreY = centreY,
            widthFraction = widthFraction,
            heightFraction = heightFraction
        )
    }

    /** Score attempt signature against enrolled signature reference with preset tolerances. */
    fun compare(
        reference: SignatureProfile,
        attempt: SignatureProfile,
        preset: SecurityPreset = SecurityPreset.STANDARD
    ): SignatureComparison {
        if (reference.strokeCount == 0 || attempt.strokeCount == 0) {
            return SignatureComparison(
                spatialPathScore = 0f,
                scaleInvariantPositionScore = 0f,
                velocityRhythmScore = 0f,
                tempoScore = 0f,
                velocityContourScore = 0f,
                curvatureScore = 0f,
                airGapScore = 0f,
                strokeCountScore = 0f,
                pressureScore = 0f,
                pressureMeasured = false,
                combinedSignatureScore = 0f,
                strokeCountOk = false,
                shapeOk = false,
                timingOk = false,
                note = "empty signature"
            )
        }

        // 1. Stroke count check (allow ±1 stroke tolerance on complex ≥4-stroke signatures outside Strict).
        val countDiff = abs(reference.strokeCount - attempt.strokeCount)
        val strokeCountOk = countDiff == 0 ||
            (reference.strokeCount >= 4 && countDiff <= 1 && preset != SecurityPreset.STRICT)
        val strokeCountScore = when (countDiff) {
            0 -> 100f
            1 -> if (reference.strokeCount >= 4) 80f else 35f
            else -> 0f
        }

        // 2. Spatial Path Similarity: blend aligned Euclidean RMS + constrained DTW (±5).
        val dtwMean = dtwMeanDistance(reference.normalizedPoints, attempt.normalizedPoints, DTW_BAND)
        val rmsMean = rmsDistance(reference.normalizedPoints, attempt.normalizedPoints)
        val dtwScore = distanceToScore(dtwMean, perfectCutoff = 0.03f, zeroCutoff = 0.28f)
        val rmsScore = distanceToScore(rmsMean, perfectCutoff = 0.04f, zeroCutoff = 0.34f)
        val spatialPathScore = (0.65f * dtwScore + 0.35f * rmsScore) *
            if (strokeCountOk) 1f else (strokeCountScore / 100f).coerceAtLeast(0.45f)

        // 3. Scale-invariant & shift-tolerant position/size sanity bounds.
        val dx = reference.centreX - attempt.centreX
        val dy = reference.centreY - attempt.centreY
        val centreDiff = hypot2(dx, dy)
        val centreScore = (100f * (1f - (centreDiff - 0.14f).coerceAtLeast(0f) / 0.48f)).coerceIn(0f, 100f)

        val refSize = max(reference.widthFraction, reference.heightFraction).coerceAtLeast(0.05f)
        val attSize = max(attempt.widthFraction, attempt.heightFraction).coerceAtLeast(0.01f)
        val sizeRatio = max(refSize / attSize, attSize / refSize)
        val sizeScore = when {
            sizeRatio <= 1.55f -> 100f - ((sizeRatio - 1f) / 0.55f) * 8f // >= 92f for 0.65x..1.55x!
            else -> (92f * (1f - (sizeRatio - 1.55f) / 1.45f)).coerceIn(0f, 92f)
        }
        val positionScore = (centreScore * 0.50f + sizeScore * 0.50f).coerceIn(0f, 100f)

        // 4. Velocity & curvature rhythm + inter-stroke air-gap timing.
        val durTol = max(120f, reference.activeDrawingMs * preset.durationTolerance)
        val durationScore = closeness(attempt.activeDrawingMs, reference.activeDrawingMs, durTol)

        val spdTol = max(0.35f, reference.meanBoxSpeed * preset.speedTolerance)
        val boxSpeedScore = closeness(attempt.meanBoxSpeed, reference.meanBoxSpeed, spdTol)
        val tempoScore = ((durationScore + boxSpeedScore) * 0.5f).coerceIn(0f, 100f)

        val velMae = meanAbsDiff(reference.normalizedVelocityProfile, attempt.normalizedVelocityProfile)
        val velContourScore = (100f * (1f - velMae / 0.80f)).coerceIn(0f, 100f)

        val curvMae = meanAbsDiff(reference.curvatureProfile, attempt.curvatureProfile)
        val curvScore = (100f * (1f - curvMae / 0.25f)).coerceIn(0f, 100f)

        val hasAirGaps = reference.airGapsMs.isNotEmpty()
        val airGapScore: Float
        if (!hasAirGaps) {
            airGapScore = 100f
        } else if (attempt.airGapsMs.size != reference.airGapsMs.size) {
            airGapScore = 25f
        } else {
            var sum = 0f
            for (k in reference.airGapsMs.indices) {
                val refG = reference.airGapsMs[k]
                val tol = max(110f, max(refG, 120f) * preset.gapTolerance)
                sum += closeness(attempt.airGapsMs[k], refG, tol)
            }
            airGapScore = (sum / reference.airGapsMs.size).coerceIn(0f, 100f)
        }

        val velocityRhythmScore = if (hasAirGaps) {
            (0.42f * tempoScore + 0.25f * velContourScore + 0.13f * curvScore + 0.20f * airGapScore)
        } else {
            (0.50f * tempoScore + 0.32f * velContourScore + 0.18f * curvScore)
        }.coerceIn(0f, 100f)

        // 5. Dynamic Pressure Curve contour & level (skip if attempt sensor lacked pressure telemetry).
        val pressureMeasured = reference.hasDynamicPressure &&
            reference.meanEffectivePressure.isFinite() &&
            attempt.hasDynamicPressure &&
            attempt.meanEffectivePressure.isFinite()
        val pressureScore = if (!pressureMeasured) {
            100f
        } else {
            val pTol = max(0.14f, max(reference.meanEffectivePressure, 0.25f) * 0.55f)
            val levelScore = closeness(attempt.meanEffectivePressure, reference.meanEffectivePressure, pTol)
            val contourMae = meanAbsDiff(reference.pressureProfile, attempt.pressureProfile)
            val contourScore = (100f * (1f - contourMae / 0.35f)).coerceIn(0f, 100f)
            (0.55f * levelScore + 0.45f * contourScore).coerceIn(0f, 100f)
        }

        val shapeOk = spatialPathScore >= preset.shapeMin && positionScore >= (preset.positionMin - 8f).coerceAtLeast(35f)
        val timingOk = tempoScore >= 32f &&
            velocityRhythmScore >= preset.rhythmMin.coerceAtLeast(42f) &&
            (!hasAirGaps || airGapScore >= 40f)

        val combined = if (pressureMeasured) {
            (0.46f * spatialPathScore + 0.34f * velocityRhythmScore + 0.08f * positionScore + 0.12f * pressureScore)
        } else {
            (0.52f * spatialPathScore + 0.38f * velocityRhythmScore + 0.10f * positionScore)
        }.coerceIn(0f, 100f)

        val note = when {
            !strokeCountOk -> "wrong number of strokes (${attempt.strokeCount} vs ${reference.strokeCount})"
            !shapeOk && spatialPathScore < preset.shapeMin -> "signature path too different"
            !shapeOk -> "signature scale or placement out of bounds"
            !timingOk -> "drawing speed or stroke rhythm too different"
            else -> "signature matched"
        }

        return SignatureComparison(
            spatialPathScore = spatialPathScore,
            scaleInvariantPositionScore = positionScore,
            velocityRhythmScore = velocityRhythmScore,
            tempoScore = tempoScore,
            velocityContourScore = velContourScore,
            curvatureScore = curvScore,
            airGapScore = airGapScore,
            strokeCountScore = strokeCountScore,
            pressureScore = pressureScore,
            pressureMeasured = pressureMeasured,
            combinedSignatureScore = combined,
            strokeCountOk = strokeCountOk,
            shapeOk = shapeOk,
            timingOk = timingOk,
            note = note
        )
    }

    private fun dtwMeanDistance(
        a: List<Pair<Float, Float>>,
        b: List<Pair<Float, Float>>,
        band: Int
    ): Float {
        val n = a.size
        val m = b.size
        if (n == 0 || m == 0) return 1f
        val inf = 1e9f
        val dp = Array(n) { FloatArray(m) { inf } }
        val steps = Array(n) { IntArray(m) { 1 } }

        for (i in 0 until n) {
            val jStart = max(0, i - band)
            val jEnd = minOf(m - 1, i + band)
            for (j in jStart..jEnd) {
                val dist = hypot2(a[i].first - b[j].first, a[i].second - b[j].second)
                if (i == 0 && j == 0) {
                    dp[0][0] = dist
                    steps[0][0] = 1
                } else {
                    var bestCost = inf
                    var bestStep = 1
                    if (i > 0 && dp[i - 1][j] < bestCost) {
                        bestCost = dp[i - 1][j]
                        bestStep = steps[i - 1][j] + 1
                    }
                    if (j > 0 && dp[i][j - 1] < bestCost) {
                        bestCost = dp[i][j - 1]
                        bestStep = steps[i][j - 1] + 1
                    }
                    if (i > 0 && j > 0 && dp[i - 1][j - 1] < bestCost) {
                        bestCost = dp[i - 1][j - 1]
                        bestStep = steps[i - 1][j - 1] + 1
                    }
                    if (bestCost < inf * 0.5f) {
                        dp[i][j] = dist + bestCost
                        steps[i][j] = bestStep
                    }
                }
            }
        }
        val finalCost = dp[n - 1][m - 1]
        val finalSteps = steps[n - 1][m - 1].coerceAtLeast(1)
        return if (finalCost >= inf * 0.5f) 1f else (finalCost / finalSteps)
    }

    private fun rmsDistance(a: List<Pair<Float, Float>>, b: List<Pair<Float, Float>>): Float {
        val n = minOf(a.size, b.size)
        if (n == 0) return 1f
        var sumSq = 0.0
        for (i in 0 until n) {
            val dx = (a[i].first - b[i].first).toDouble()
            val dy = (a[i].second - b[i].second).toDouble()
            sumSq += dx * dx + dy * dy
        }
        return sqrt(sumSq / n).toFloat()
    }

    private fun distanceToScore(dist: Float, perfectCutoff: Float, zeroCutoff: Float): Float {
        if (!dist.isFinite()) return 0f
        return when {
            dist <= perfectCutoff -> 100f - (dist / perfectCutoff.coerceAtLeast(0.001f)) * 4f
            dist <= 0.11f -> 96f - ((dist - perfectCutoff) / (0.11f - perfectCutoff).coerceAtLeast(0.001f)) * 18f
            else -> (78f * (1f - (dist - 0.11f) / (zeroCutoff - 0.11f).coerceAtLeast(0.001f))).coerceIn(0f, 78f)
        }.coerceIn(0f, 100f)
    }

    private fun meanAbsDiff(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        if (n == 0) return 1f
        var sum = 0f
        var count = 0
        for (i in 0 until n) {
            val va = a[i]
            val vb = b[i]
            if (!va.isFinite() || !vb.isFinite()) continue
            sum += abs(va - vb)
            count++
        }
        return if (count == 0) 1f else sum / count
    }

    private fun nearestAccelZ(motion: List<MotionPoint>, tNs: Long): Float {
        if (motion.isEmpty()) return 0f
        var bestAz = 0f
        var bestDt = Long.MAX_VALUE
        for (m in motion) {
            if (!m.accelZ.isFinite()) continue
            val dt = abs(m.t - tNs)
            if (dt <= PressureFusion.IMPULSE_POST_NS && dt < bestDt) {
                bestDt = dt
                bestAz = m.accelZ
            }
        }
        return bestAz
    }

    private fun closeness(value: Float, target: Float, tolerance: Float): Float {
        if (!value.isFinite() || !target.isFinite() || !tolerance.isFinite()) return 0f
        val t = if (tolerance <= 0f) 0.0001f else tolerance
        return (100f * (1f - abs(value - target) / t)).coerceIn(0f, 100f)
    }

    private fun hypot2(dx: Float, dy: Float): Float =
        if (!dx.isFinite() || !dy.isFinite()) 0f else sqrt(dx * dx + dy * dy)

    private fun emptyProfile() = SignatureProfile(
        strokeCount = 0,
        totalArcLengthPx = 0f,
        normalizedArcLength = 0f,
        durationMs = 0f,
        activeDrawingMs = 0f,
        airGapsMs = emptyList(),
        strokeDurationsMs = emptyList(),
        meanBoxSpeed = 0f,
        peakSpeedScreenPerSec = 0f,
        normalizedPoints = List(TRAJECTORY_POINTS) { 0.5f to 0.5f },
        normalizedVelocityProfile = FloatArray(TRAJECTORY_POINTS),
        curvatureProfile = FloatArray(TRAJECTORY_POINTS),
        pressureProfile = FloatArray(TRAJECTORY_POINTS) { 0.5f },
        hasDynamicPressure = false,
        meanEffectivePressure = Float.NaN,
        centreX = 0.5f,
        centreY = 0.5f,
        widthFraction = 0f,
        heightFraction = 0f
    )
}
