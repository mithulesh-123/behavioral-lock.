package com.block.behaviortlock.ui

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.PressureFusion
import com.block.behaviortlock.ui.theme.TapMotionColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

// ---------------------------------------------------------------------------
// KineticTouchEffectsLayer.kt — Reusable 60fps ReactBits-inspired touch overlay
// combining Click Spark, Ripple Distortion, Glow Cursor (pressure/area radial
// backlight), and Gesture Ribbon Trail (tapered Bezier Splash Ribbon) in the
// "Kinetic Prism on Porcelain" palette (#2563EB, #7C3AED, #06B6D4).
//
// Performance guarantees:
//   * Pre-allocated SparkBurstSlot, RippleWaveSlot, GlowCursorSlot, and
//     RibbonPointSlot circular/fixed pools — zero per-event heap allocations.
//   * Pre-allocated DrawScope Paths, Strokes, and Brushes inside drawWithCache.
//   * Single withFrameNanos loop runs strictly while active animations exist,
//     updating DrawScope via frameTimeMs without triggering recomposition.
// ---------------------------------------------------------------------------

@Immutable
data class KineticTouchEffectsConfig(
    val sparkCount: Int = 12,
    val sparkDurationMs: Long = 380L,
    val sparkStartDistanceDp: Dp = 8.dp,
    val sparkEndDistanceDp: Dp = 42.dp,
    val sparkStartLengthDp: Dp = 10.dp,
    val sparkEndLengthDp: Dp = 2.dp,
    val sparkStrokeWidthDp: Dp = 2.4.dp,
    val sparkMaxAlpha: Float = 0.90f,
    val rippleDurationMs: Long = 650L,
    val rippleMaxRadiusDp: Dp = 130.dp,
    val rippleMaxAlpha: Float = 0.45f,
    val holdInitialDelayMs: Long = 250L,
    val holdRepeatIntervalMs: Long = 400L,
    val stationarySlopPx: Float = 24f,
    val glowMinRadiusDp: Dp = 36.dp,
    val glowMaxRadiusDp: Dp = 84.dp,
    val glowMinAlpha: Float = 0.25f,
    val glowMaxAlpha: Float = 0.55f,
    val glowFadeOutMs: Long = 180L,
    val trailLifespanMs: Long = 220L,
    val trailMinSampleDistancePx: Float = 4f
)

/** Pre-allocated slot in the spark burst object pool. */
class SparkBurstSlot {
    var active: Boolean = false
    var x: Float = 0f
    var y: Float = 0f
    var startTimeMs: Long = 0L
    var pressureScale: Float = 1f
}

/** Pre-allocated slot in the refractive ripple object pool. */
class RippleWaveSlot {
    var active: Boolean = false
    var x: Float = 0f
    var y: Float = 0f
    var startTimeMs: Long = 0L
    var pressure: Float = 0.5f
    var isHarmonic: Boolean = false
}

/** Pre-allocated slot in the Glow Cursor pointer backlight pool. */
class GlowCursorSlot {
    var active: Boolean = false
    var releasing: Boolean = false
    var pointerId: Int = -1
    var x: Float = 0f
    var y: Float = 0f
    var intensityNorm: Float = 0.5f
    var releaseTimeMs: Long = 0L
    var releaseIntensityNorm: Float = 0.5f
}

/** Pre-allocated sample in the Gesture Ribbon Trail circular buffer. */
class RibbonPointSlot {
    var strokeId: Int = 0
    var x: Float = 0f
    var y: Float = 0f
    var timestampMs: Long = 0L
    var pressure: Float = 0.5f
}

/** Pure math helpers (exposed for unit tests & consistent scaling). */
object KineticTouchMath {
    /** Maps normalized pressure [0, 1] into spark burst scale [0.8x, 1.35x]. */
    fun sparkPressureScale(effectivePressure: Float): Float {
        val p = if (effectivePressure.isFinite()) effectivePressure.coerceIn(0f, 1f) else 0.5f
        return 0.8f + p * 0.55f
    }

    /**
     * Combines live `effectivePressure` and normalized `contactArea` (`touchMajor * touchMinor`)
     * into a unified `0.0f..1.0f` intensity factor driving Glow Cursor radius (`36.dp..84.dp`)
     * and alpha (`0.25f..0.55f`).
     */
    fun glowIntensityNorm(effectivePressure: Float, contactAreaNorm: Float): Float {
        val p = if (effectivePressure.isFinite()) effectivePressure.coerceIn(0f, 1f) else 0.45f
        val area = if (contactAreaNorm.isFinite()) contactAreaNorm.coerceIn(0f, 1f) else 0f
        return if (area > 0f) {
            (0.55f * p + 0.45f * area).coerceIn(0f, 1f)
        } else {
            p
        }
    }

    fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction
}

/**
 * State holder owning pre-allocated spark, ripple, glow cursor, and fluid ribbon pools.
 * Thread-confined to the UI/Main thread.
 *
 * @param persistTrail When `true` (Enrollment Mode), drawn ribbon paths remain visible until
 *   [clear] is called; when `false` (Live Lock Overlay Mode), each ribbon segment expires after
 *   `220ms` like a comet tail to prevent shoulder-surfing.
 */
@Stable
class KineticTouchEffectsState(
    val config: KineticTouchEffectsConfig = KineticTouchEffectsConfig(),
    persistTrail: Boolean = false
) {
    companion object {
        const val MAX_SPARK_BURSTS = 16
        const val MAX_RIPPLE_WAVES = 20
        const val MAX_GLOW_CURSORS = 10
        const val MAX_RIBBON_POINTS = 1024
    }

    var persistTrail: Boolean = persistTrail

    internal val sparkPool = Array(MAX_SPARK_BURSTS) { SparkBurstSlot() }
    internal val ripplePool = Array(MAX_RIPPLE_WAVES) { RippleWaveSlot() }
    internal val glowPool = Array(MAX_GLOW_CURSORS) { GlowCursorSlot() }
    internal val ribbonRing = Array(MAX_RIBBON_POINTS) { RibbonPointSlot() }

    private var sparkCursor = 0
    private var rippleCursor = 0
    internal var ribbonStart = 0
        private set
    internal var ribbonCount = 0
        private set
    private var currentStrokeId = 0
    private var ribbonPrimaryPointerId = -1
    private var lastRibbonX = Float.NaN
    private var lastRibbonY = Float.NaN

    // Hold tracking for stationary secondary harmonic shockwaves
    internal var isHolding: Boolean = false
        private set
    private var holdPointerId: Int = -1
    private var holdAnchorX: Float = 0f
    private var holdAnchorY: Float = 0f
    private var holdCurrentX: Float = 0f
    private var holdCurrentY: Float = 0f
    private var holdStationarySinceMs: Long = 0L
    private var lastHarmonicEmitMs: Long = 0L
    private var holdPressure: Float = 0.5f

    /** True while any spark burst, ripple ring, hold, glow fade, or transient trail needs vsync ticks. */
    var hasActiveEffects by mutableStateOf(false)
        private set

    internal val frameTimeMs = mutableLongStateOf(0L)

    /**
     * Feed a raw Android [MotionEvent] without consuming it or allocating memory.
     * Extracts per-pointer contact area (`touchMajor * touchMinor`) automatically so Glow Cursor
     * responds in real time to thumb/palm force changes.
     */
    fun onMotionEvent(event: MotionEvent, effectivePressure: Float = 0.5f) {
        val nowMs = SystemClock.uptimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val pointerId = event.getPointerId(0)
                val areaNorm = PressureFusion.contactAreaNorm(
                    touchMajor = event.touchMajor,
                    touchMinor = event.touchMinor,
                    size = event.size
                )
                onDown(
                    x = event.x,
                    y = event.y,
                    pointerId = pointerId,
                    effectivePressure = effectivePressure,
                    contactAreaNorm = areaNorm,
                    nowMs = nowMs
                )
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex.coerceIn(0, (event.pointerCount - 1).coerceAtLeast(0))
                val pointerId = event.getPointerId(idx)
                val areaNorm = PressureFusion.contactAreaNorm(
                    touchMajor = event.getTouchMajor(idx),
                    touchMinor = event.getTouchMinor(idx),
                    size = event.getSize(idx)
                )
                val rawP = event.getPressure(idx)
                val ptrPressure = if (rawP.isFinite() && rawP in 0.01f..0.95f) rawP else effectivePressure
                onPointerDown(
                    x = event.getX(idx),
                    y = event.getY(idx),
                    pointerId = pointerId,
                    effectivePressure = ptrPressure,
                    contactAreaNorm = areaNorm,
                    nowMs = nowMs
                )
            }
            MotionEvent.ACTION_MOVE -> {
                for (idx in 0 until event.pointerCount) {
                    val pid = event.getPointerId(idx)
                    val px = event.getX(idx)
                    val py = event.getY(idx)
                    val areaNorm = PressureFusion.contactAreaNorm(
                        touchMajor = event.getTouchMajor(idx),
                        touchMinor = event.getTouchMinor(idx),
                        size = event.getSize(idx)
                    )
                    val ptrPressure = if (pid == holdPointerId) {
                        effectivePressure
                    } else {
                        val rawP = event.getPressure(idx)
                        if (rawP.isFinite() && rawP in 0.01f..0.95f) rawP else effectivePressure
                    }
                    updateGlowPointer(pid, px, py, ptrPressure, areaNorm)
                    if (pid == holdPointerId) {
                        onMove(
                            x = px,
                            y = py,
                            effectivePressure = ptrPressure,
                            contactAreaNorm = areaNorm,
                            nowMs = nowMs
                        )
                    } else if (pid == ribbonPrimaryPointerId) {
                        appendRibbonSample(px, py, ptrPressure, nowMs)
                    }
                }
                frameTimeMs.longValue = nowMs
                hasActiveEffects = true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex.coerceIn(0, (event.pointerCount - 1).coerceAtLeast(0))
                val pid = event.getPointerId(idx)
                releaseGlowPointer(pid, nowMs)
                if (pid == holdPointerId) {
                    onUp(nowMs = nowMs, releaseAllGlows = false)
                }
                if (pid == ribbonPrimaryPointerId) {
                    ribbonPrimaryPointerId = -1
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onUp(nowMs = nowMs, releaseAllGlows = true)
            }
        }
    }

    /** Primary finger contact down: spawns sparks, refractive ripple, glow cursor, and starts ribbon stroke. */
    fun onDown(
        x: Float,
        y: Float,
        pointerId: Int = 0,
        effectivePressure: Float = 0.5f,
        contactAreaNorm: Float = 0f,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        isHolding = true
        holdPointerId = pointerId
        holdAnchorX = x
        holdAnchorY = y
        holdCurrentX = x
        holdCurrentY = y
        holdStationarySinceMs = nowMs
        lastHarmonicEmitMs = 0L
        holdPressure = effectivePressure.coerceIn(0f, 1f)

        currentStrokeId += 1
        ribbonPrimaryPointerId = pointerId
        lastRibbonX = Float.NaN
        lastRibbonY = Float.NaN
        appendRibbonSample(x, y, effectivePressure, nowMs)

        upsertGlowPointer(pointerId, x, y, effectivePressure, contactAreaNorm)
        spawnSparkBurst(x, y, effectivePressure, nowMs)
        spawnRippleWave(x, y, effectivePressure, isHarmonic = false, nowMs = nowMs)
        frameTimeMs.longValue = nowMs
        hasActiveEffects = true
    }

    /** Multi-touch secondary contact down: spawns click sparks, primary ripple, and pointer glow cursor. */
    fun onPointerDown(
        x: Float,
        y: Float,
        pointerId: Int = 1,
        effectivePressure: Float = 0.5f,
        contactAreaNorm: Float = 0f,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        upsertGlowPointer(pointerId, x, y, effectivePressure, contactAreaNorm)
        spawnSparkBurst(x, y, effectivePressure, nowMs)
        spawnRippleWave(x, y, effectivePressure, isHarmonic = false, nowMs = nowMs)
        frameTimeMs.longValue = nowMs
        hasActiveEffects = true
    }

    /** Updates held pointer coordinates, glow backlight, ribbon trail, and stationary hold clock. */
    fun onMove(
        x: Float,
        y: Float,
        effectivePressure: Float = holdPressure,
        contactAreaNorm: Float = 0f,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        if (holdPointerId >= 0) {
            updateGlowPointer(holdPointerId, x, y, effectivePressure, contactAreaNorm)
        }
        appendRibbonSample(x, y, effectivePressure, nowMs)
        frameTimeMs.longValue = nowMs
        hasActiveEffects = true

        if (!isHolding) return
        holdCurrentX = x
        holdCurrentY = y
        holdPressure = effectivePressure.coerceIn(0f, 1f)
        val movedPx = hypot((x - holdAnchorX).toDouble(), (y - holdAnchorY).toDouble()).toFloat()
        if (movedPx > config.stationarySlopPx) {
            holdAnchorX = x
            holdAnchorY = y
            holdStationarySinceMs = nowMs
            lastHarmonicEmitMs = 0L
        }
    }

    /** Ends active hold and starts 180ms smooth Glow Cursor fade-out on pointer release/cancel. */
    fun onUp(
        nowMs: Long = frameTimeMs.longValue,
        releaseAllGlows: Boolean = true
    ) {
        isHolding = false
        holdPointerId = -1
        ribbonPrimaryPointerId = -1
        lastHarmonicEmitMs = 0L
        if (releaseAllGlows) {
            for (i in glowPool.indices) {
                val g = glowPool[i]
                if (g.active && !g.releasing) {
                    g.releasing = true
                    g.releaseTimeMs = nowMs
                    g.releaseIntensityNorm = g.intensityNorm
                }
            }
        }
        frameTimeMs.longValue = nowMs
        if (glowPool.any { it.active } || (!persistTrail && ribbonCount > 0)) {
            hasActiveEffects = true
        }
    }

    /** Programmatic burst/ripple trigger (e.g., programmatic pulse on unlock states). */
    fun triggerBurst(
        x: Float,
        y: Float,
        effectivePressure: Float = 0.6f,
        nowMs: Long = SystemClock.uptimeMillis()
    ) {
        spawnSparkBurst(x, y, effectivePressure, nowMs)
        spawnRippleWave(x, y, effectivePressure, isHarmonic = false, nowMs = nowMs)
        frameTimeMs.longValue = nowMs
        hasActiveEffects = true
    }

    /** Immediately clears all pooled slots, active glow cursors, and persistent/transient ribbon strokes. */
    fun clear() {
        isHolding = false
        holdPointerId = -1
        ribbonPrimaryPointerId = -1
        lastHarmonicEmitMs = 0L
        ribbonStart = 0
        ribbonCount = 0
        lastRibbonX = Float.NaN
        lastRibbonY = Float.NaN
        for (i in sparkPool.indices) sparkPool[i].active = false
        for (i in ripplePool.indices) ripplePool[i].active = false
        for (i in glowPool.indices) {
            glowPool[i].active = false
            glowPool[i].releasing = false
            glowPool[i].pointerId = -1
        }
        hasActiveEffects = false
    }

    /**
     * Advances simulation clock to [nowMs], reclaims expired pool slots (380ms sparks,
     * 650ms ripples, 180ms glow fade-outs, 220ms non-persistent ribbon segments), and emits
     * stationary-hold harmonic ripples (`> 250ms`, every `400ms`).
     */
    fun advance(nowMs: Long) {
        frameTimeMs.longValue = nowMs
        var anyActive = false

        if (isHolding) {
            anyActive = true
            val heldDurationMs = nowMs - holdStationarySinceMs
            if (heldDurationMs > config.holdInitialDelayMs) {
                val shouldEmit = lastHarmonicEmitMs == 0L ||
                    (nowMs - lastHarmonicEmitMs) >= config.holdRepeatIntervalMs
                if (shouldEmit) {
                    lastHarmonicEmitMs = nowMs
                    spawnRippleWave(
                        x = holdCurrentX,
                        y = holdCurrentY,
                        pressure = holdPressure,
                        isHarmonic = true,
                        nowMs = nowMs
                    )
                }
            }
        }

        for (i in sparkPool.indices) {
            val slot = sparkPool[i]
            if (!slot.active) continue
            if ((nowMs - slot.startTimeMs) >= config.sparkDurationMs) {
                slot.active = false
            } else {
                anyActive = true
            }
        }

        for (i in ripplePool.indices) {
            val slot = ripplePool[i]
            if (!slot.active) continue
            if ((nowMs - slot.startTimeMs) >= config.rippleDurationMs) {
                slot.active = false
            } else {
                anyActive = true
            }
        }

        for (i in glowPool.indices) {
            val slot = glowPool[i]
            if (!slot.active) continue
            if (slot.releasing) {
                if ((nowMs - slot.releaseTimeMs) >= config.glowFadeOutMs) {
                    slot.active = false
                    slot.releasing = false
                    slot.pointerId = -1
                } else {
                    anyActive = true
                }
            } else {
                anyActive = true
            }
        }

        if (!persistTrail) {
            while (ribbonCount > 0) {
                val head = ribbonRing[ribbonStart]
                if ((nowMs - head.timestampMs) >= config.trailLifespanMs) {
                    ribbonStart = (ribbonStart + 1) % MAX_RIBBON_POINTS
                    ribbonCount--
                } else {
                    break
                }
            }
            if (ribbonCount > 0) {
                anyActive = true
            }
        }

        hasActiveEffects = anyActive
    }

    fun activeSparkCount(): Int = sparkPool.count { it.active }

    fun activeRippleCount(): Int = ripplePool.count { it.active }

    fun activeGlowCount(): Int = glowPool.count { it.active }

    private fun upsertGlowPointer(
        pointerId: Int,
        x: Float,
        y: Float,
        pressure: Float,
        contactAreaNorm: Float
    ) {
        var existing: GlowCursorSlot? = null
        var freeSlot: GlowCursorSlot? = null
        for (i in glowPool.indices) {
            val slot = glowPool[i]
            if (slot.active && !slot.releasing && slot.pointerId == pointerId) {
                existing = slot
                break
            }
            if (!slot.active && freeSlot == null) {
                freeSlot = slot
            }
        }
        val target = existing ?: freeSlot ?: glowPool[0]
        target.active = true
        target.releasing = false
        target.pointerId = pointerId
        target.x = x
        target.y = y
        target.intensityNorm = KineticTouchMath.glowIntensityNorm(pressure, contactAreaNorm)
    }

    private fun updateGlowPointer(
        pointerId: Int,
        x: Float,
        y: Float,
        pressure: Float,
        contactAreaNorm: Float
    ) {
        for (i in glowPool.indices) {
            val slot = glowPool[i]
            if (slot.active && !slot.releasing && slot.pointerId == pointerId) {
                slot.x = x
                slot.y = y
                slot.intensityNorm = KineticTouchMath.glowIntensityNorm(pressure, contactAreaNorm)
                return
            }
        }
    }

    private fun releaseGlowPointer(pointerId: Int, nowMs: Long) {
        for (i in glowPool.indices) {
            val slot = glowPool[i]
            if (slot.active && !slot.releasing && slot.pointerId == pointerId) {
                slot.releasing = true
                slot.releaseTimeMs = nowMs
                slot.releaseIntensityNorm = slot.intensityNorm
            }
        }
    }

    private fun appendRibbonSample(x: Float, y: Float, pressure: Float, nowMs: Long) {
        if (lastRibbonX.isFinite() && lastRibbonY.isFinite()) {
            val dist = hypot((x - lastRibbonX).toDouble(), (y - lastRibbonY).toDouble()).toFloat()
            if (dist < config.trailMinSampleDistancePx) return
        }
        lastRibbonX = x
        lastRibbonY = y

        val writeIdx = if (ribbonCount < MAX_RIBBON_POINTS) {
            val idx = (ribbonStart + ribbonCount) % MAX_RIBBON_POINTS
            ribbonCount++
            idx
        } else {
            val idx = ribbonStart
            ribbonStart = (ribbonStart + 1) % MAX_RIBBON_POINTS
            idx
        }
        val slot = ribbonRing[writeIdx]
        slot.strokeId = currentStrokeId
        slot.x = x
        slot.y = y
        slot.timestampMs = nowMs
        slot.pressure = pressure.coerceIn(0f, 1f)
    }

    private fun spawnSparkBurst(x: Float, y: Float, pressure: Float, nowMs: Long) {
        var target: SparkBurstSlot? = null
        for (offset in 0 until MAX_SPARK_BURSTS) {
            val idx = (sparkCursor + offset) % MAX_SPARK_BURSTS
            if (!sparkPool[idx].active) {
                target = sparkPool[idx]
                sparkCursor = (idx + 1) % MAX_SPARK_BURSTS
                break
            }
        }
        if (target == null) {
            target = sparkPool[sparkCursor]
            sparkCursor = (sparkCursor + 1) % MAX_SPARK_BURSTS
        }
        target.active = true
        target.x = x
        target.y = y
        target.startTimeMs = nowMs
        target.pressureScale = KineticTouchMath.sparkPressureScale(pressure)
    }

    private fun spawnRippleWave(
        x: Float,
        y: Float,
        pressure: Float,
        isHarmonic: Boolean,
        nowMs: Long
    ) {
        var target: RippleWaveSlot? = null
        for (offset in 0 until MAX_RIPPLE_WAVES) {
            val idx = (rippleCursor + offset) % MAX_RIPPLE_WAVES
            if (!ripplePool[idx].active) {
                target = ripplePool[idx]
                rippleCursor = (idx + 1) % MAX_RIPPLE_WAVES
                break
            }
        }
        if (target == null) {
            target = ripplePool[rippleCursor]
            rippleCursor = (rippleCursor + 1) % MAX_RIPPLE_WAVES
        }
        target.active = true
        target.x = x
        target.y = y
        target.startTimeMs = nowMs
        target.pressure = pressure.coerceIn(0f, 1f)
        target.isHarmonic = isHarmonic
    }
}

@Composable
fun rememberKineticTouchEffectsState(
    config: KineticTouchEffectsConfig = KineticTouchEffectsConfig(),
    persistTrail: Boolean = false
): KineticTouchEffectsState {
    val state = remember(config) {
        KineticTouchEffectsState(config = config, persistTrail = persistTrail)
    }
    state.persistTrail = persistTrail
    return state
}

/**
 * Reusable 60fps overlay rendering ReactBits-inspired:
 * - [GlowCursorEffect]: real-time `effectivePressure` + `contactArea` (`touchMajor * touchMinor`)
 *   backlight directly under active fingers (`36.dp..84.dp`, `alpha 0.25f..0.55f`, `180ms` release fade)
 * - [RippleDistortionEffect]: dual concentric chromatic shockwaves + stationary hold harmonic pulses
 * - [GestureRibbonTrail]: tapered quadratic Bezier fluid ribbon (`#2563EB -> #7C3AED -> #06B6D4`)
 *   with persistent enrollment shape (`persistTrail = true`) or `220ms` comet tail (`persistTrail = false`)
 * - [ClickSparkEffect]: `10-12` pressure-scaled radial micro-spark rays (`380ms`)
 */
@Composable
fun KineticTouchEffectsLayer(
    modifier: Modifier = Modifier,
    state: KineticTouchEffectsState = rememberKineticTouchEffectsState(),
    persistTrail: Boolean = state.persistTrail,
    observePointerEvents: Boolean = true,
    content: @Composable BoxScope.() -> Unit = {}
) {
    state.persistTrail = persistTrail

    LaunchedEffect(state.hasActiveEffects) {
        if (!state.hasActiveEffects) return@LaunchedEffect
        while (state.hasActiveEffects) {
            withFrameNanos {
                state.advance(SystemClock.uptimeMillis())
            }
        }
    }

    val touchModifier = if (observePointerEvents) {
        modifier.pointerInput(state) {
            awaitPointerEventScope {
                var primaryId = -1L
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val nowMs = SystemClock.uptimeMillis()
                    when (event.type) {
                        PointerEventType.Press -> {
                            for (i in event.changes.indices) {
                                val c = event.changes[i]
                                if (!c.previousPressed && c.pressed) {
                                    val pressure = c.pressure.takeIf { it.isFinite() && it > 0f } ?: 0.5f
                                    if (primaryId == -1L) {
                                        primaryId = c.id.value
                                        state.onDown(
                                            x = c.position.x,
                                            y = c.position.y,
                                            pointerId = c.id.value.toInt(),
                                            effectivePressure = pressure,
                                            nowMs = nowMs
                                        )
                                    } else {
                                        state.onPointerDown(
                                            x = c.position.x,
                                            y = c.position.y,
                                            pointerId = c.id.value.toInt(),
                                            effectivePressure = pressure,
                                            nowMs = nowMs
                                        )
                                    }
                                }
                            }
                        }
                        PointerEventType.Move -> {
                            for (i in event.changes.indices) {
                                val c = event.changes[i]
                                if (!c.pressed) continue
                                val pressure = c.pressure.takeIf { it.isFinite() && it > 0f } ?: 0.5f
                                if (c.id.value == primaryId) {
                                    state.onMove(
                                        x = c.position.x,
                                        y = c.position.y,
                                        effectivePressure = pressure,
                                        nowMs = nowMs
                                    )
                                } else {
                                    // Multi-touch secondary pointer GlowCursor update
                                    val idx = state.glowPool.indexOfFirst {
                                        it.active && !it.releasing && it.pointerId == c.id.value.toInt()
                                    }
                                    if (idx >= 0) {
                                        state.glowPool[idx].x = c.position.x
                                        state.glowPool[idx].y = c.position.y
                                        state.glowPool[idx].intensityNorm =
                                            KineticTouchMath.glowIntensityNorm(pressure, 0f)
                                    }
                                }
                            }
                        }
                        PointerEventType.Release -> {
                            var anyPressed = false
                            for (i in event.changes.indices) {
                                val c = event.changes[i]
                                if (c.pressed) {
                                    anyPressed = true
                                } else {
                                    if (c.id.value == primaryId) {
                                        primaryId = -1L
                                    }
                                }
                            }
                            if (!anyPressed) {
                                primaryId = -1L
                                state.onUp(nowMs = nowMs, releaseAllGlows = true)
                            }
                        }
                    }
                }
            }
        }
    } else {
        modifier
    }

    Box(modifier = touchModifier) {
        content()
        RippleDistortionEffect(state = state, modifier = Modifier.fillMaxSize())
        GestureRibbonTrail(state = state, modifier = Modifier.fillMaxSize())
        ClickSparkEffect(state = state, modifier = Modifier.fillMaxSize())
    }
}

/**
 * Glow Cursor overlay: renders a soft luminous violet-cyan `Brush.radialGradient` backlight
 * centered beneath each active pointer (`36.dp..84.dp`, `alpha 0.25f..0.55f`) bound live to
 * `effectivePressure` and `contactArea`, fading smoothly over `180ms` on `ACTION_UP`.
 */
@Composable
fun GlowCursorEffect(
    state: KineticTouchEffectsState,
    modifier: Modifier = Modifier
) {
    val config = state.config
    Box(
        modifier = modifier.drawWithCache {
            val minRadiusPx = config.glowMinRadiusDp.toPx()
            val maxRadiusPx = config.glowMaxRadiusDp.toPx()
            val glowBrush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.00f to TapMotionColors.PulseCyan.copy(alpha = 0.96f),
                    0.36f to TapMotionColors.KineticViolet.copy(alpha = 0.74f),
                    0.72f to TapMotionColors.VerityCobalt.copy(alpha = 0.26f),
                    1.00f to Color.Transparent
                ),
                center = Offset.Zero,
                radius = maxRadiusPx
            )
            onDrawBehind {
                val nowMs = state.frameTimeMs.longValue
                drawGlowCursors(
                    pool = state.glowPool,
                    nowMs = nowMs,
                    fadeOutMs = config.glowFadeOutMs,
                    minRadiusPx = minRadiusPx,
                    maxRadiusPx = maxRadiusPx,
                    minAlpha = config.glowMinAlpha,
                    maxAlpha = config.glowMaxAlpha,
                    glowBrush = glowBrush
                )
            }
        }
    )
}

private const val RIBBON_BANDS = 8

/**
 * Fluid Splash Ribbon overlay: draws a tapered, quadratic-Bezier midpoint-smoothed multi-color
 * ribbon (`VerityCobalt -> KineticViolet -> PulseCyan`). When `state.persistTrail` is `false`,
 * segments expire cleanly over `220ms` as a shoulder-surf-safe comet tail; when `true`, the
 * enrolled shape remains visible until the recording take completes.
 */
@Composable
fun GestureRibbonTrail(
    state: KineticTouchEffectsState,
    modifier: Modifier = Modifier
) {
    val config = state.config
    Box(
        modifier = modifier.drawWithCache {
            val bandPaths = Array(RIBBON_BANDS) { Path() }
            val bandCoreStrokes = Array(RIBBON_BANDS) { idx ->
                val frac = idx.toFloat() / (RIBBON_BANDS - 1).toFloat()
                val widthPx = KineticTouchMath.lerp(1.8.dp.toPx(), 7.8.dp.toPx(), frac)
                Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            }
            val bandGlowStrokes = Array(RIBBON_BANDS) { idx ->
                val frac = idx.toFloat() / (RIBBON_BANDS - 1).toFloat()
                val widthPx = KineticTouchMath.lerp(5.0.dp.toPx(), 16.0.dp.toPx(), frac)
                Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            }
            val bandCoreColors = Array(RIBBON_BANDS) { idx ->
                val frac = idx.toFloat() / (RIBBON_BANDS - 1).toFloat()
                val baseColor = if (frac < 0.5f) {
                    lerpColor(TapMotionColors.VerityCobalt, TapMotionColors.KineticViolet, frac * 2f)
                } else {
                    lerpColor(TapMotionColors.KineticViolet, TapMotionColors.PulseCyan, (frac - 0.5f) * 2f)
                }
                val alpha = KineticTouchMath.lerp(0.18f, 0.94f, frac)
                baseColor.copy(alpha = alpha)
            }
            val bandGlowColors = Array(RIBBON_BANDS) { idx ->
                val frac = idx.toFloat() / (RIBBON_BANDS - 1).toFloat()
                val baseColor = if (frac < 0.5f) {
                    lerpColor(TapMotionColors.VerityCobalt, TapMotionColors.KineticViolet, frac * 2f)
                } else {
                    lerpColor(TapMotionColors.KineticViolet, TapMotionColors.PulseCyan, (frac - 0.5f) * 2f)
                }
                val alpha = KineticTouchMath.lerp(0.04f, 0.22f, frac)
                baseColor.copy(alpha = alpha)
            }

            onDrawBehind {
                val count = state.ribbonCount
                if (count < 2) return@onDrawBehind
                val nowMs = state.frameTimeMs.longValue
                drawGestureRibbon(
                    ring = state.ribbonRing,
                    startIdx = state.ribbonStart,
                    count = count,
                    persistTrail = state.persistTrail,
                    nowMs = nowMs,
                    lifespanMs = config.trailLifespanMs,
                    bandPaths = bandPaths,
                    bandCoreStrokes = bandCoreStrokes,
                    bandGlowStrokes = bandGlowStrokes,
                    bandCoreColors = bandCoreColors,
                    bandGlowColors = bandGlowColors
                )
            }
        }
    )
}

/**
 * Click Spark overlay: emits radial micro-spark rays on `ACTION_DOWN` /
 * `ACTION_POINTER_DOWN` alternating between [TapMotionColors.PulseCyan] and
 * [TapMotionColors.KineticViolet], scaled smoothly by `effectivePressure` (`0.8x..1.35x`).
 */
@Composable
fun ClickSparkEffect(
    state: KineticTouchEffectsState,
    modifier: Modifier = Modifier
) {
    val config = state.config
    val sparkCount = config.sparkCount.coerceIn(10, 12)
    Box(
        modifier = modifier.drawWithCache {
            val startDistPx = config.sparkStartDistanceDp.toPx()
            val endDistPx = config.sparkEndDistanceDp.toPx()
            val startLenPx = config.sparkStartLengthDp.toPx()
            val endLenPx = config.sparkEndLengthDp.toPx()
            val strokeWidthPx = config.sparkStrokeWidthDp.toPx()

            val cosTable = FloatArray(sparkCount)
            val sinTable = FloatArray(sparkCount)
            val stepRad = (2.0 * PI) / sparkCount.toDouble()
            for (i in 0 until sparkCount) {
                val angle = i * stepRad
                cosTable[i] = cos(angle).toFloat()
                sinTable[i] = sin(angle).toFloat()
            }

            onDrawBehind {
                val nowMs = state.frameTimeMs.longValue
                drawClickSparks(
                    pool = state.sparkPool,
                    nowMs = nowMs,
                    durationMs = config.sparkDurationMs,
                    sparkCount = sparkCount,
                    startDistPx = startDistPx,
                    endDistPx = endDistPx,
                    startLenPx = startLenPx,
                    endLenPx = endLenPx,
                    strokeWidthPx = strokeWidthPx,
                    maxAlpha = config.sparkMaxAlpha,
                    cosTable = cosTable,
                    sinTable = sinTable
                )
            }
        }
    )
}

/**
 * Ripple Distortion overlay: renders 2 concentric, soft-blurred refractive shockwave
 * rings expanding from `(x, y)` up to `130.dp` over `650ms` with chromatic tinting
 * (`VerityCobalt` outer edge, `PulseCyan` inner wave), plus gentle harmonic waves
 * every `400ms` during stationary holds (`> 250ms`).
 */
@Composable
fun RippleDistortionEffect(
    state: KineticTouchEffectsState,
    modifier: Modifier = Modifier
) {
    val config = state.config
    Box(
        modifier = modifier.drawWithCache {
            val maxRadiusPx = config.rippleMaxRadiusDp.toPx()
            val outerChromaticBrush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.00f to Color.Transparent,
                    0.54f to Color.Transparent,
                    0.70f to TapMotionColors.PulseCyan.copy(alpha = 0.24f),
                    0.82f to TapMotionColors.PulseCyan.copy(alpha = 0.78f),
                    0.90f to TapMotionColors.VerityCobalt.copy(alpha = 0.96f),
                    0.96f to TapMotionColors.KineticViolet.copy(alpha = 0.30f),
                    1.00f to Color.Transparent
                ),
                center = Offset.Zero,
                radius = maxRadiusPx
            )
            val innerRefractiveBrush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.00f to Color.Transparent,
                    0.46f to Color.Transparent,
                    0.66f to TapMotionColors.PulseCyan.copy(alpha = 0.30f),
                    0.80f to TapMotionColors.PulseCyan.copy(alpha = 0.88f),
                    0.91f to TapMotionColors.VerityCobalt.copy(alpha = 0.50f),
                    1.00f to Color.Transparent
                ),
                center = Offset.Zero,
                radius = maxRadiusPx
            )

            onDrawBehind {
                val nowMs = state.frameTimeMs.longValue
                drawRippleDistortions(
                    pool = state.ripplePool,
                    nowMs = nowMs,
                    durationMs = config.rippleDurationMs,
                    maxRadiusPx = maxRadiusPx,
                    maxAlpha = config.rippleMaxAlpha,
                    outerBrush = outerChromaticBrush,
                    innerBrush = innerRefractiveBrush
                )
            }
        }
    )
}

private fun DrawScope.drawGlowCursors(
    pool: Array<GlowCursorSlot>,
    nowMs: Long,
    fadeOutMs: Long,
    minRadiusPx: Float,
    maxRadiusPx: Float,
    minAlpha: Float,
    maxAlpha: Float,
    glowBrush: Brush
) {
    val invFade = 1f / fadeOutMs.coerceAtLeast(1L).toFloat()
    val safeMaxRadius = maxRadiusPx.coerceAtLeast(1f)
    for (i in pool.indices) {
        val slot = pool[i]
        if (!slot.active) continue
        val intensity = if (slot.releasing) slot.releaseIntensityNorm else slot.intensityNorm
        val radiusPx = KineticTouchMath.lerp(minRadiusPx, maxRadiusPx, intensity)
        val scale = (radiusPx / safeMaxRadius).coerceIn(0.1f, 1f)
        var alpha = KineticTouchMath.lerp(minAlpha, maxAlpha, intensity)
        if (slot.releasing) {
            val elapsed = nowMs - slot.releaseTimeMs
            if (elapsed >= fadeOutMs) continue
            val t = (elapsed.toFloat() * invFade).coerceIn(0f, 1f)
            val fade = 1f - FastOutSlowInEasing.transform(t)
            alpha *= fade
        }
        if (alpha <= 0.004f) continue

        withTransform({
            translate(slot.x, slot.y)
            scale(scale, scale, Offset.Zero)
        }) {
            drawCircle(
                brush = glowBrush,
                radius = safeMaxRadius,
                center = Offset.Zero,
                alpha = alpha
            )
        }
    }
}

private fun DrawScope.drawGestureRibbon(
    ring: Array<RibbonPointSlot>,
    startIdx: Int,
    count: Int,
    persistTrail: Boolean,
    nowMs: Long,
    lifespanMs: Long,
    bandPaths: Array<Path>,
    bandCoreStrokes: Array<Stroke>,
    bandGlowStrokes: Array<Stroke>,
    bandCoreColors: Array<Color>,
    bandGlowColors: Array<Color>
) {
    for (b in 0 until RIBBON_BANDS) {
        bandPaths[b].rewind()
    }
    val capacity = ring.size
    val invLifespan = 1f / lifespanMs.coerceAtLeast(1L).toFloat()
    val denom = (count - 1).coerceAtLeast(1).toFloat()
    var anyGeometry = false

    var prevStrokeId = Int.MIN_VALUE
    var strokePointIdx = 0
    var prevX = 0f
    var prevY = 0f
    var prevMidX = 0f
    var prevMidY = 0f
    var lastBandIdx = RIBBON_BANDS - 1

    for (i in 0 until count) {
        val pt = ring[(startIdx + i) % capacity]
        if (!persistTrail && (nowMs - pt.timestampMs) >= lifespanMs) continue

        val lifeFrac = if (persistTrail) {
            (i.toFloat() / denom).coerceIn(0f, 1f)
        } else {
            (1f - ((nowMs - pt.timestampMs).toFloat() * invLifespan)).coerceIn(0f, 1f)
        }
        val bandIdx = (lifeFrac * (RIBBON_BANDS - 1)).roundToInt().coerceIn(0, RIBBON_BANDS - 1)

        if (pt.strokeId != prevStrokeId) {
            // Close off previous stroke's final segment right to the tip
            if (strokePointIdx >= 2) {
                val tailPath = bandPaths[lastBandIdx]
                tailPath.moveTo(prevMidX, prevMidY)
                tailPath.lineTo(prevX, prevY)
                anyGeometry = true
            }
            prevStrokeId = pt.strokeId
            strokePointIdx = 1
            prevX = pt.x
            prevY = pt.y
            prevMidX = pt.x
            prevMidY = pt.y
            lastBandIdx = bandIdx
        } else {
            val midX = (prevX + pt.x) * 0.5f
            val midY = (prevY + pt.y) * 0.5f
            val targetPath = bandPaths[bandIdx]
            if (strokePointIdx == 1) {
                targetPath.moveTo(prevX, prevY)
                targetPath.lineTo(midX, midY)
            } else {
                targetPath.moveTo(prevMidX, prevMidY)
                targetPath.quadraticTo(prevX, prevY, midX, midY)
            }
            anyGeometry = true
            prevX = pt.x
            prevY = pt.y
            prevMidX = midX
            prevMidY = midY
            strokePointIdx++
            lastBandIdx = bandIdx
        }
    }
    // Finish last active stroke cleanly right under the finger tip
    if (strokePointIdx >= 2) {
        val tipPath = bandPaths[lastBandIdx]
        tipPath.moveTo(prevMidX, prevMidY)
        tipPath.lineTo(prevX, prevY)
        anyGeometry = true
    }

    if (!anyGeometry) return
    for (b in 0 until RIBBON_BANDS) {
        val path = bandPaths[b]
        if (path.isEmpty) continue
        drawPath(path = path, color = bandGlowColors[b], style = bandGlowStrokes[b])
    }
    for (b in 0 until RIBBON_BANDS) {
        val path = bandPaths[b]
        if (path.isEmpty) continue
        drawPath(path = path, color = bandCoreColors[b], style = bandCoreStrokes[b])
    }
}

private fun DrawScope.drawClickSparks(
    pool: Array<SparkBurstSlot>,
    nowMs: Long,
    durationMs: Long,
    sparkCount: Int,
    startDistPx: Float,
    endDistPx: Float,
    startLenPx: Float,
    endLenPx: Float,
    strokeWidthPx: Float,
    maxAlpha: Float,
    cosTable: FloatArray,
    sinTable: FloatArray
) {
    val invDuration = 1f / durationMs.coerceAtLeast(1L).toFloat()
    for (slotIdx in pool.indices) {
        val burst = pool[slotIdx]
        if (!burst.active) continue
        val elapsed = nowMs - burst.startTimeMs
        if (elapsed < 0L || elapsed >= durationMs) continue

        val t = (elapsed.toFloat() * invDuration).coerceIn(0f, 1f)
        val eased = FastOutSlowInEasing.transform(t)
        val alpha = (maxAlpha * (1f - eased)).coerceIn(0f, 1f)
        if (alpha <= 0.004f) continue

        val pScale = burst.pressureScale
        val dist = KineticTouchMath.lerp(startDistPx, endDistPx, eased) * pScale
        val len = KineticTouchMath.lerp(startLenPx, endLenPx, eased) * pScale.coerceIn(0.85f, 1.25f)
        val outerDist = dist + len

        val cyan = TapMotionColors.PulseCyan.copy(alpha = alpha)
        val violet = TapMotionColors.KineticViolet.copy(alpha = alpha)

        for (i in 0 until sparkCount) {
            val cx = cosTable[i]
            val sy = sinTable[i]
            val color = if ((i and 1) == 0) cyan else violet
            drawLine(
                color = color,
                start = Offset(burst.x + cx * dist, burst.y + sy * dist),
                end = Offset(burst.x + cx * outerDist, burst.y + sy * outerDist),
                strokeWidth = strokeWidthPx,
                cap = StrokeCap.Round
            )
        }
    }
}

private fun DrawScope.drawRippleDistortions(
    pool: Array<RippleWaveSlot>,
    nowMs: Long,
    durationMs: Long,
    maxRadiusPx: Float,
    maxAlpha: Float,
    outerBrush: Brush,
    innerBrush: Brush
) {
    val invDuration = 1f / durationMs.coerceAtLeast(1L).toFloat()
    for (slotIdx in pool.indices) {
        val wave = pool[slotIdx]
        if (!wave.active) continue
        val elapsed = nowMs - wave.startTimeMs
        if (elapsed < 0L || elapsed >= durationMs) continue

        val t = (elapsed.toFloat() * invDuration).coerceIn(0f, 1f)
        val peakAlpha = if (wave.isHarmonic) maxAlpha * 0.68f else maxAlpha
        val fadeIn = (t / 0.08f).coerceIn(0f, 1f)
        val fadeOut = (1f - t) * (1f - t)
        val ring1Alpha = peakAlpha * fadeIn * fadeOut

        if (ring1Alpha > 0.004f) {
            val scale1 = KineticTouchMath.lerp(0.12f, 1.0f, FastOutSlowInEasing.transform(t))
            withTransform({
                translate(wave.x, wave.y)
                scale(scale1, scale1, Offset.Zero)
            }) {
                drawCircle(
                    brush = outerBrush,
                    radius = maxRadiusPx,
                    center = Offset.Zero,
                    alpha = ring1Alpha
                )
            }
        }

        // Second trailing concentric refractive ring
        if (t > 0.14f) {
            val t2 = ((t - 0.14f) / 0.86f).coerceIn(0f, 1f)
            val fadeIn2 = (t2 / 0.10f).coerceIn(0f, 1f)
            val fadeOut2 = (1f - t2) * (1f - t2)
            val ring2Alpha = (peakAlpha * 0.84f) * fadeIn2 * fadeOut2
            if (ring2Alpha > 0.004f) {
                val scale2 = KineticTouchMath.lerp(0.10f, 0.86f, FastOutSlowInEasing.transform(t2))
                withTransform({
                    translate(wave.x, wave.y)
                    scale(scale2, scale2, Offset.Zero)
                }) {
                    drawCircle(
                        brush = innerBrush,
                        radius = maxRadiusPx,
                        center = Offset.Zero,
                        alpha = ring2Alpha
                    )
                }
            }
        }
    }
}
