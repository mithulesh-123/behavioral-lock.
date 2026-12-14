package com.block.behaviortlock

import java.util.Locale
import kotlin.math.abs

/**
 * Hardware-adaptive touch pressure & contact-force fusion engine.
 *
 * Combines three physical signals per tap/gesture into a normalized `0.0f..1.0f`
 * [effectivePressure]:
 *  1. Raw digitizer pressure (`MotionEvent.getPressure`) sampled on `DOWN` & `MOVE`
 *  2. Contact patch ellipse area (`PI * (touchMajor / 2) * (touchMinor / 2)`) & `getSize`
 *  3. Linear Z-axis tap impulse (`peak abs(accelZ)` within `[t_down - 10ms, t_down + 45ms]`)
 *
 * When 3-take enrollment detects dynamic raw pressure (`max - min > 0.02f`),
 * `effectivePressure = 0.50 * rawPressure + 0.30 * contactAreaNorm + 0.20 * impactForceZNorm`.
 * When the digitizer reports a static `1.0f`, it automatically falls back to
 * `effectivePressure = 0.65 * contactAreaNorm + 0.35 * impactForceZNorm`.
 */
object PressureFusion {

    const val DYNAMIC_PRESSURE_SPREAD_THRESHOLD = 0.02f
    const val IMPULSE_PRE_NS = 10_000_000L
    const val IMPULSE_POST_NS = 45_000_000L

    private const val REF_CONTACT_AREA_PX2 = 16_000f
    private const val REF_TOUCH_MAJOR_PX = 160f
    private const val REF_TOUCH_SIZE = 0.25f
    private const val REF_IMPULSE_Z_MS2 = 8.0f

    data class ContactSignals(
        val rawMeanPressure: Float,
        val rawPeakPressure: Float,
        val rawPressureSpread: Float,
        val peakTouchMajor: Float,
        val peakContactAreaPx2: Float,
        val peakTouchSize: Float,
        val contactAreaNorm: Float,
        val hasContactArea: Boolean,
        val impactForceZ: Float,
        val impactForceZNorm: Float,
        val hasImpactForceZ: Boolean
    )

    /** Filter out finger-lift (`UP`) samples when at least one `DOWN`/`MOVE` sample exists. */
    fun activeContactSamples(touches: List<TouchPoint>): List<TouchPoint> {
        val nonUp = touches.filter { it.phase != TouchPhase.UP }
        return nonUp.ifEmpty { touches }
    }

    /**
     * Checks whether raw digitizer pressure varies meaningfully across a collection of
     * enrollment takes (`max - min > 0.02f`), or clearly deviates from static `1.0f`.
     */
    fun hasDynamicRawPressure(touches: List<TouchPoint>): Boolean {
        val samples = activeContactSamples(touches)
        var minP = Float.POSITIVE_INFINITY
        var maxP = Float.NEGATIVE_INFINITY
        var count = 0
        for (t in samples) {
            if (t.pressure.isFinite() && t.pressure >= 0f) {
                if (t.pressure < minP) minP = t.pressure
                if (t.pressure > maxP) maxP = t.pressure
                count++
            }
        }
        if (count == 0) return false
        if ((maxP - minP) > DYNAMIC_PRESSURE_SPREAD_THRESHOLD) return true
        // Fallback check for a single non-varying non-1.0 synthetic baseline (e.g. 0.45f).
        return maxP > 1.05f || minP < 0.95f
    }

    fun hasDynamicRawPressureInTakes(sessions: List<DetectedSession>): Boolean {
        val allTouches = sessions.flatMap { session -> session.events.flatMap { it.touches } }
        return hasDynamicRawPressure(allTouches)
    }

    /** Extract the three raw pressure/force/contact signals for one gesture or tap. */
    fun extract(
        touches: List<TouchPoint>,
        motion: List<MotionPoint>
    ): ContactSignals {
        val active = activeContactSamples(touches)

        var pSum = 0.0
        var pCount = 0
        var pMin = Float.POSITIVE_INFINITY
        var pMax = Float.NEGATIVE_INFINITY
        var pPeak = Float.NaN

        var maxMajor = 0f
        var maxArea = 0f
        var maxSize = 0f

        for (t in active) {
            if (t.pressure.isFinite() && t.pressure >= 0f) {
                pSum += t.pressure
                pCount++
                if (t.pressure < pMin) pMin = t.pressure
                if (t.pressure > pMax) pMax = t.pressure
                if (pPeak.isNaN() || t.pressure > pPeak) pPeak = t.pressure
            }
            if (t.touchMajor.isFinite() && t.touchMajor > maxMajor) {
                maxMajor = t.touchMajor
            }
            val area = t.contactEllipseAreaPx2
            if (area.isFinite() && area > maxArea) {
                maxArea = area
            }
            if (t.size.isFinite() && t.size > maxSize) {
                maxSize = t.size
            }
        }

        val rawMean = if (pCount == 0) Float.NaN else (pSum / pCount).toFloat()
        val spread = if (pCount >= 2) (pMax - pMin).coerceAtLeast(0f) else 0f

        val contactAreaNorm = when {
            maxArea > 0f -> (maxArea / REF_CONTACT_AREA_PX2).coerceIn(0f, 1f)
            maxMajor > 0f -> (maxMajor / REF_TOUCH_MAJOR_PX).coerceIn(0f, 1f)
            maxSize > 0f -> (maxSize / REF_TOUCH_SIZE).coerceIn(0f, 1f)
            else -> 0f
        }
        val hasContactArea = maxArea > 0f || maxMajor > 0f || maxSize > 0f

        val downNs = touches.firstOrNull { it.phase == TouchPhase.DOWN }?.t
            ?: touches.firstOrNull()?.t
        var peakAbsAccelZ = 0f
        var zSamples = 0
        if (downNs != null && motion.isNotEmpty()) {
            val winStart = downNs - IMPULSE_PRE_NS
            val winEnd = downNs + IMPULSE_POST_NS
            for (m in motion) {
                if (m.t < winStart || m.t > winEnd) continue
                if (!m.accelZ.isFinite()) continue
                val az = abs(m.accelZ)
                if (az > peakAbsAccelZ) peakAbsAccelZ = az
                zSamples++
            }
        }
        val impactZNorm = (peakAbsAccelZ / REF_IMPULSE_Z_MS2).coerceIn(0f, 1f)
        val hasImpactZ = zSamples > 0 && peakAbsAccelZ > 0f

        return ContactSignals(
            rawMeanPressure = rawMean,
            rawPeakPressure = pPeak,
            rawPressureSpread = spread,
            peakTouchMajor = maxMajor,
            peakContactAreaPx2 = maxArea,
            peakTouchSize = maxSize,
            contactAreaNorm = contactAreaNorm,
            hasContactArea = hasContactArea,
            impactForceZ = peakAbsAccelZ,
            impactForceZNorm = impactZNorm,
            hasImpactForceZ = hasImpactZ
        )
    }

    /**
     * Compute unified `effectivePressure` (`0.0f..1.0f`) from a [Shape], selecting either
     * full digitizer fusion (`50% / 30% / 20%`) or static-`1.0f` hardware fallback (`65% / 35%`).
     */
    fun effectivePressure(shape: Shape, digitizerLivePressure: Boolean): Float {
        if (digitizerLivePressure) {
            if (!shape.meanPressure.isFinite()) return Float.NaN
            val rawNorm = shape.meanPressure.coerceIn(0f, 1f)
            return (0.50f * rawNorm +
                0.30f * shape.contactAreaNorm +
                0.20f * shape.impactForceZNorm).coerceIn(0f, 1f)
        }

        val hasFallbackSignals = shape.contactAreaNorm > 0f || shape.impactForceZNorm > 0f
        if (!hasFallbackSignals) return Float.NaN
        return (0.65f * shape.contactAreaNorm +
            0.35f * shape.impactForceZNorm).coerceIn(0f, 1f)
    }

    /** Normalize hardware contact ellipse geometry (`touchMajor * touchMinor` or `size`) into `0.0f..1.0f`. */
    fun contactAreaNorm(
        touchMajor: Float,
        touchMinor: Float,
        size: Float = 0f
    ): Float {
        val safeMajor = if (touchMajor.isFinite() && touchMajor > 0f) touchMajor else 0f
        val safeMinor = if (touchMinor.isFinite() && touchMinor > 0f) touchMinor else safeMajor
        val areaPx2 = if (safeMajor > 0f) {
            (Math.PI * (safeMajor * 0.5) * (safeMinor * 0.5)).toFloat()
        } else {
            0f
        }
        val safeSize = if (size.isFinite() && size > 0f) size else 0f
        return when {
            areaPx2 > 0f -> (areaPx2 / REF_CONTACT_AREA_PX2).coerceIn(0f, 1f)
            safeMajor > 0f -> (safeMajor / REF_TOUCH_MAJOR_PX).coerceIn(0f, 1f)
            safeSize > 0f -> (safeSize / REF_TOUCH_SIZE).coerceIn(0f, 1f)
            else -> 0f
        }
    }

    /**
     * Real-time instantaneous effective pressure (`0.0f..1.0f`) computed directly from an
     * incoming [android.view.MotionEvent] sample + current linear Z acceleration, driving live
     * aurora glow depth and ripple radius.
     */
    fun instantEffectivePressure(
        rawPressure: Float,
        size: Float,
        touchMajor: Float,
        touchMinor: Float,
        accelZ: Float,
        rawPressureIsLive: Boolean = false
    ): Float {
        val areaNorm = contactAreaNorm(touchMajor = touchMajor, touchMinor = touchMinor, size = size)
        val zNorm = if (accelZ.isFinite()) (abs(accelZ) / REF_IMPULSE_Z_MS2).coerceIn(0f, 1f) else 0f
        val safeRaw = if (rawPressure.isFinite() && rawPressure >= 0f) rawPressure.coerceIn(0f, 1f) else 1f
        val treatRawAsLive = rawPressureIsLive || rawPressure < 0.96f || rawPressure > 1.04f
        return when {
            treatRawAsLive -> (0.50f * safeRaw + 0.30f * areaNorm + 0.20f * zNorm).coerceIn(0f, 1f)
            areaNorm > 0f || zNorm > 0f -> (0.65f * areaNorm + 0.35f * zNorm).coerceIn(0f, 1f)
            else -> 0.45f
        }
    }

    /** Human-readable intensity label + metric, e.g. `Medium (0.64)` / `Firm (0.82)`. */
    fun formatEffectivePressure(effective: Float): String {
        if (!effective.isFinite()) return "Unavailable"
        val clamped = effective.coerceIn(0f, 1f)
        val band = when {
            clamped < 0.40f -> "Light"
            clamped < 0.72f -> "Medium"
            else -> "Firm"
        }
        return String.format(Locale.US, "%s (%.2f)", band, clamped)
    }
}
