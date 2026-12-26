package com.block.behaviortlock.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.block.behaviortlock.PressureFusion

// ---------------------------------------------------------------------------
// DiagnosticsBus.kt — a tiny bridge that lets the Diagnostics screen show live
// sensor values without owning the sensor registration itself.
//
// MainActivity registers a lightweight SensorProbe (always-on while the
// Diagnostics screen is open). The probe writes the latest values here; the
// Compose screen just reads them each frame.
// ---------------------------------------------------------------------------

object DiagnosticsBus {
    /** Scrolling buffer for the waveform (normalised -1..1). */
    val samples = mutableStateListOf<Float>().apply {
        repeat(64) { add(0f) }
    }

    var magAccel by mutableFloatStateOf(0f)
    var magGyro by mutableFloatStateOf(0f)
    var pitch by mutableFloatStateOf(0f)
    var roll by mutableFloatStateOf(0f)
    var tilt by mutableFloatStateOf(0f)

    // Live Touch Pressure & Contact Test Pad telemetry
    var rawPressure by mutableFloatStateOf(0f)
    var touchMajorPx by mutableFloatStateOf(0f)
    var touchMinorPx by mutableFloatStateOf(0f)
    var contactAreaPx2 by mutableFloatStateOf(0f)
    var touchSize by mutableFloatStateOf(0f)
    var liveAccelZ by mutableFloatStateOf(0f)
    var peakAccelZ by mutableFloatStateOf(0f)
    var effectivePressure by mutableFloatStateOf(0f)
    var hasTouchSample by mutableStateOf(false)
    var isLiveRawDigitizer by mutableStateOf(false)

    private var observedMinRaw = Float.POSITIVE_INFINITY
    private var observedMaxRaw = Float.NEGATIVE_INFINITY

    /** Record one raw touch sample from the Diagnostics pressure test pad. */
    fun recordTouchSample(
        pressure: Float,
        size: Float,
        majorPx: Float,
        minorPx: Float,
        accelZ: Float
    ) {
        val safeRaw = if (pressure.isFinite() && pressure >= 0f) pressure else 1f
        val safeSize = if (size.isFinite() && size >= 0f) size else 0f
        val safeMajor = if (majorPx.isFinite() && majorPx >= 0f) majorPx else 0f
        val safeMinor = if (minorPx.isFinite() && minorPx >= 0f) minorPx else 0f
        val effMinor = if (safeMinor > 0f) safeMinor else safeMajor
        val areaPx2 = if (safeMajor > 0f) {
            (Math.PI * (safeMajor * 0.5) * (effMinor * 0.5)).toFloat()
        } else {
            0f
        }
        val absZ = if (accelZ.isFinite()) kotlin.math.abs(accelZ) else 0f

        if (safeRaw < observedMinRaw) observedMinRaw = safeRaw
        if (safeRaw > observedMaxRaw) observedMaxRaw = safeRaw
        val spread = (observedMaxRaw - observedMinRaw).coerceAtLeast(0f)
        val rawLive = spread > PressureFusion.DYNAMIC_PRESSURE_SPREAD_THRESHOLD ||
            safeRaw < 0.95f || safeRaw > 1.05f

        rawPressure = safeRaw
        touchSize = safeSize
        touchMajorPx = safeMajor
        touchMinorPx = safeMinor
        contactAreaPx2 = areaPx2
        if (absZ > peakAccelZ) peakAccelZ = absZ
        isLiveRawDigitizer = rawLive
        effectivePressure = PressureFusion.instantEffectivePressure(
            rawPressure = safeRaw,
            size = safeSize,
            touchMajor = safeMajor,
            touchMinor = safeMinor,
            accelZ = maxOf(absZ, peakAccelZ),
            rawPressureIsLive = rawLive
        )
        hasTouchSample = true
    }

    fun resetTouchTest() {
        rawPressure = 0f
        touchMajorPx = 0f
        touchMinorPx = 0f
        contactAreaPx2 = 0f
        touchSize = 0f
        peakAccelZ = 0f
        effectivePressure = 0f
        hasTouchSample = false
        isLiveRawDigitizer = false
        observedMinRaw = Float.POSITIVE_INFINITY
        observedMaxRaw = Float.NEGATIVE_INFINITY
    }

    /** Push a new normalised sample onto the scrolling waveform. */
    fun push(value: Float) {
        samples.removeAt(0)
        samples.add(value.coerceIn(-1f, 1f))
    }

    fun reset() {
        for (i in samples.indices) samples[i] = 0f
        magAccel = 0f; magGyro = 0f; pitch = 0f; roll = 0f; tilt = 0f
        liveAccelZ = 0f
        resetTouchTest()
    }
}