package com.block.behaviortlock.ui

import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.PressureFusion
import com.block.behaviortlock.ui.theme.TapMotionColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

// ---------------------------------------------------------------------------
// GeminiAuroraWashBackground.kt — calm, Gemini Live-inspired drifting
// rainbow aurora wash & soft 4dp–6dp SweepGradient edge-glow ribbon.
//
// Cycle speeds (phase-continuous via withFrameNanos delta integration):
//   * IDLE (Dashboard / Settings): calm 16,000ms drift, 12,000ms ribbon glide
//   * WARNING / MISMATCH: 14,000ms cycle, 12,000ms ribbon glide
//   * LISTENING / RECORDING / VERIFYING / SUCCESS: fluid 8,000ms flow
//     that subtly pulses only when touch or device tilt is active
//
// Performance guarantees:
//   * Zero object allocations inside onDrawBehind at 60fps.
//   * Cosine-eased interpolation eliminates abrupt color-wrap seams.
// ---------------------------------------------------------------------------

/** Backdrop canvas surface for [GeminiAuroraWashBackground] and [CyberBiometricAurora]. */
enum class AuroraSurface(val backgroundColor: Color) {
    /** High-contrast soft porcelain (#F8FAFC) preserving clean legibility for dark ink & white pills. */
    PORCELAIN(TapMotionColors.SoftPorcelain),

    /** Deep cyber obsidian (#06080F) for dark biometric lock/splash themes. */
    OBSIDIAN(TapMotionColors.DeepObsidian)
}

/** Visual state driving the aurora speed, intensity, and semantic tint bias. */
enum class AuroraState {
    /** Calm 16,000ms rainbow drift for Dashboard & Settings. */
    IDLE,

    /** Cyber-biometric 13,000ms breathing perimeter (#5227FF + #06B6D4) for Splash screen. */
    SPLASH,

    /** Cyber-biometric 13,000ms breathing perimeter (#5227FF + #06B6D4) for locked idle state. */
    LOCKED_IDLE,

    /** Fluid 8,000ms rainbow flow responsive to live touch and phone tilt. */
    LISTENING,

    /** Fluid 8,000ms rainbow flow responsive to live touch and phone tilt. */
    RECORDING,

    /** Fluid 8,000ms wave shifting toward mint-emerald & cyan. */
    VERIFYING,

    /** Luminous emerald-cyan surge before unlocking. */
    SUCCESS,

    /** Smooth Cyber-Biometric transition into BiometricEmerald (#10B981) + PulseCyan (#06B6D4). */
    VERIFIED,

    /** Calm 14,000ms drift shifting toward warm golden-amber & coral. */
    WARNING,

    /** Warm golden-amber & coral-magenta warning wash. */
    MISMATCH,

    /** Warm AlertCrimson (#EF4444) + KineticAmber (#F59E0B) pulse that settles back to #5227FF. */
    REJECTED
}

private const val BASE_HUE_CYCLE_MS = 14_000f
private const val CYBER_HUE_CYCLE_MS = 13_000f
private const val IDLE_HUE_CYCLE_MS = 16_000f
private const val ACTIVE_HUE_CYCLE_MS = 8_000f

private const val BASE_RIBBON_CYCLE_MS = 12_000f
private const val CYBER_RIBBON_CYCLE_MS = 12_500f
private const val ACTIVE_RIBBON_CYCLE_MS = 8_000f

private val RainbowWheelColors = arrayOf(
    TapMotionColors.AuroraBlue,
    TapMotionColors.AuroraViolet,
    TapMotionColors.AuroraRose,
    TapMotionColors.AuroraMint
)

private val CyberWheelColors = arrayOf(
    TapMotionColors.CyberElectricPurple,
    TapMotionColors.PulseCyan,
    TapMotionColors.KineticViolet,
    TapMotionColors.VerityCobalt
)

// Smooth cosine-eased stops through the Kinetic Prism pastel aurora palette (zero wrap seam).
private val SweepRibbonArgb = intArrayOf(
    TapMotionColors.AuroraBlue.toArgb(),
    TapMotionColors.AuroraViolet.toArgb(),
    TapMotionColors.AuroraRose.toArgb(),
    TapMotionColors.AuroraMint.toArgb(),
    TapMotionColors.PulseCyan.toArgb(),
    TapMotionColors.VerityCobalt.toArgb(),
    TapMotionColors.AuroraBlue.toArgb()
)

// Cyber-Biometric SweepGradient perimeter stops (#5227FF -> #7C3AED -> #06B6D4 -> #2563EB -> #5227FF).
private val CyberSweepArgb = intArrayOf(
    TapMotionColors.CyberElectricPurple.toArgb(),
    TapMotionColors.KineticViolet.toArgb(),
    TapMotionColors.PulseCyan.toArgb(),
    TapMotionColors.VerityCobalt.toArgb(),
    TapMotionColors.CyberElectricPurple.toArgb()
)

/** Shared velocity & pressure normalization helpers for sensor-reactive aurora modulation. */
object AuroraKinetics {
    fun onDownVelocity(nowMs: Long, lastDownMs: Long, pressure: Float): Float {
        val dt = nowMs - lastDownMs
        val cadence = if (lastDownMs > 0L && dt in 1L..550L) {
            (1f - dt / 550f).coerceIn(0.25f, 1f)
        } else {
            0.42f
        }
        val pressNorm = (pressure * 0.75f).coerceIn(0.20f, 1f)
        return maxOf(cadence, pressNorm).coerceIn(0f, 1f)
    }

    fun onMoveVelocity(dx: Float, dy: Float, dtMs: Long, pressure: Float, current: Float): Float {
        val speedNorm = if (dtMs > 0L) {
            val pxPerSec = hypot(dx, dy) / (dtMs / 1000f)
            (pxPerSec / 2200f).coerceIn(0f, 1f)
        } else {
            0f
        }
        val pressNorm = (pressure * 0.70f).coerceIn(0f, 1f)
        return maxOf(speedNorm, pressNorm, current * 0.85f).coerceIn(0f, 1f)
    }

    fun decay(current: Float): Float {
        val next = current * 0.80f
        return if (next < 0.02f) 0f else next
    }
}

/**
 * Shared MotionEvent -> Aurora UI kinetic state updater used across LockOverlay,
 * LockActivity, RecorderScreen, and SettingsAuthGate so there is zero duplicated
 * touch velocity, ripple throttling, or haptic logic.
 */
class AuroraMotionVisualTracker {
    var lastDownUptimeMs: Long = 0L
    var lastMoveUptimeMs: Long = 0L
    var lastMoveX: Float = 0f
    var lastMoveY: Float = 0f
    var lastHoldRippleAtMs: Long = 0L
    var lastPressure: Float = 0f

    fun reset() {
        lastDownUptimeMs = 0L
        lastMoveUptimeMs = 0L
        lastMoveX = 0f
        lastMoveY = 0f
        lastHoldRippleAtMs = 0L
        lastPressure = 0f
    }

    inline fun process(
        event: MotionEvent,
        widthPx: Float,
        heightPx: Float,
        hapticView: View?,
        liveAccelZ: Float = 0f,
        onActiveChange: (Boolean) -> Unit,
        onVelocityChange: (Float) -> Unit,
        currentVelocity: () -> Float,
        onPressureChange: (Float) -> Unit = {},
        onFocusChange: (Offset) -> Unit,
        onRipple: (Offset) -> Unit
    ) {
        val now = SystemClock.uptimeMillis()
        val w = widthPx.coerceAtLeast(1f)
        val h = heightPx.coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex.coerceIn(0, (event.pointerCount - 1).coerceAtLeast(0))
                val px = event.getX(idx)
                val py = event.getY(idx)
                val effP = PressureFusion.instantEffectivePressure(
                    rawPressure = event.getPressure(idx),
                    size = event.getSize(idx),
                    touchMajor = event.getTouchMajor(idx),
                    touchMinor = event.getTouchMinor(idx),
                    accelZ = liveAccelZ
                )
                lastPressure = effP
                onActiveChange(true)
                onPressureChange(effP)
                onVelocityChange(
                    AuroraKinetics.onDownVelocity(
                        nowMs = now,
                        lastDownMs = lastDownUptimeMs,
                        pressure = effP
                    )
                )
                lastDownUptimeMs = now
                lastMoveUptimeMs = now
                lastMoveX = px
                lastMoveY = py
                onFocusChange(Offset((px / w).coerceIn(0f, 1f), (py / h).coerceIn(0f, 1f)))
                lastHoldRippleAtMs = now
                if (hapticView != null) {
                    hapticView.performHapticFeedback(
                        android.view.HapticFeedbackConstants.CLOCK_TICK,
                        android.view.HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
                    )
                }
                onRipple(Offset(px, py))
            }
            MotionEvent.ACTION_MOVE -> {
                val px = event.x
                val py = event.y
                val effP = PressureFusion.instantEffectivePressure(
                    rawPressure = event.pressure,
                    size = event.size,
                    touchMajor = event.touchMajor,
                    touchMinor = event.touchMinor,
                    accelZ = liveAccelZ
                )
                lastPressure = effP
                onPressureChange(effP)
                onVelocityChange(
                    AuroraKinetics.onMoveVelocity(
                        dx = px - lastMoveX,
                        dy = py - lastMoveY,
                        dtMs = (now - lastMoveUptimeMs).coerceAtLeast(1L),
                        pressure = effP,
                        current = currentVelocity()
                    )
                )
                lastMoveUptimeMs = now
                lastMoveX = px
                lastMoveY = py
                onFocusChange(Offset((px / w).coerceIn(0f, 1f), (py / h).coerceIn(0f, 1f)))
                if (now - lastHoldRippleAtMs >= 210L) {
                    lastHoldRippleAtMs = now
                    onRipple(Offset(px, py))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onActiveChange(false)
            }
        }
    }
}

/**
 * Cyber-Biometric aurora backdrop wrapper anchored around deep electric purple (`#5227FF`),
 * neon cyan (`#06B6D4`), kinetic violet (`#7C3AED`), and prism cobalt (`#2563EB`) over a
 * soft-porcelain (`#F8FAFC`) or deep-obsidian (`#06080F`) toggleable surface.
 */
@Composable
fun CyberBiometricAurora(
    state: AuroraState = AuroraState.LOCKED_IDLE,
    modifier: Modifier = Modifier,
    surface: AuroraSurface = AuroraSurface.PORCELAIN,
    pitchDeg: Float = 0f,
    rollDeg: Float = 0f,
    touchIntensity: Float = 0f,
    touchFocus: Offset? = null,
    gyroRotationNorm: Float = 0f,
    touchVelocityNorm: Float = 0f,
    effectivePressureNorm: Float = 0f,
    content: @Composable BoxScope.() -> Unit = {}
) {
    GeminiAuroraWashBackground(
        state = state,
        modifier = modifier,
        surface = surface,
        cyberBiometric = true,
        pitchDeg = pitchDeg,
        rollDeg = rollDeg,
        touchIntensity = touchIntensity,
        touchFocus = touchFocus,
        gyroRotationNorm = gyroRotationNorm,
        touchVelocityNorm = touchVelocityNorm,
        effectivePressureNorm = effectivePressureNorm,
        content = content
    )
}

/**
 * Reusable, hardware-accelerated multi-color aurora background with a calm, organic
 * `SweepGradient` edge-glow ribbon supporting both Kinetic Prism Porcelain and
 * Cyber-Biometric (`#5227FF` + `#06B6D4`) modes.
 */
@Composable
fun GeminiAuroraWashBackground(
    state: AuroraState = AuroraState.IDLE,
    modifier: Modifier = Modifier,
    surface: AuroraSurface = AuroraSurface.PORCELAIN,
    cyberBiometric: Boolean = false,
    pitchDeg: Float = 0f,
    rollDeg: Float = 0f,
    touchIntensity: Float = 0f,
    touchFocus: Offset? = null,
    gyroRotationNorm: Float = 0f,
    touchVelocityNorm: Float = 0f,
    effectivePressureNorm: Float = 0f,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val useCyberPalette = cyberBiometric ||
        state == AuroraState.SPLASH ||
        state == AuroraState.LOCKED_IDLE ||
        state == AuroraState.VERIFIED ||
        state == AuroraState.REJECTED
    val isObsidian = surface == AuroraSurface.OBSIDIAN

    val interactive = state == AuroraState.LISTENING ||
        state == AuroraState.RECORDING ||
        state == AuroraState.VERIFYING ||
        state == AuroraState.LOCKED_IDLE
    val targetPitch = if (interactive) (pitchDeg / 35f).coerceIn(-1f, 1f) else 0f
    val targetRoll = if (interactive) (rollDeg / 35f).coerceIn(-1f, 1f) else 0f
    val targetTouch = if (interactive) touchIntensity.coerceIn(0f, 1f) else 0f
    val targetTouchX = if (interactive && touchFocus != null) touchFocus.x.coerceIn(0f, 1f) else 0.5f
    val targetTouchY = if (interactive && touchFocus != null) touchFocus.y.coerceIn(0f, 1f) else 0.5f
    val targetGyro = if (interactive) gyroRotationNorm.coerceIn(0f, 1f) else 0f
    val targetTouchVel = if (interactive) touchVelocityNorm.coerceIn(0f, 1f) else 0f
    val targetPressure = if (interactive) effectivePressureNorm.coerceIn(0f, 1f) else 0f

    val sensorSpec = tween<Float>(durationMillis = 280, easing = FastOutSlowInEasing)
    val kineticSpec = tween<Float>(durationMillis = 180, easing = FastOutSlowInEasing)
    val smoothPitch = animateFloatAsState(targetPitch, sensorSpec, label = "smoothPitch")
    val smoothRoll = animateFloatAsState(targetRoll, sensorSpec, label = "smoothRoll")
    val smoothTouch = animateFloatAsState(targetTouch, sensorSpec, label = "smoothTouch")
    val smoothTouchX = animateFloatAsState(targetTouchX, sensorSpec, label = "smoothTouchX")
    val smoothTouchY = animateFloatAsState(targetTouchY, sensorSpec, label = "smoothTouchY")
    val smoothGyro = animateFloatAsState(targetGyro, kineticSpec, label = "smoothGyro")
    val smoothTouchVel = animateFloatAsState(targetTouchVel, kineticSpec, label = "smoothTouchVel")
    val smoothPressure = animateFloatAsState(targetPressure, kineticSpec, label = "smoothPressure")

    // Calm organic 13,000ms infiniteRepeatable perimeter breathing cycle (no strobing).
    val infinite = rememberInfiniteTransition(label = "auroraPerimeterBreath")
    val calmBreath = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 13_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "calmBreath"
    )

    val stateSpec = tween<Float>(durationMillis = 650, easing = FastOutSlowInEasing)
    val targetHueCycleMs = when (state) {
        AuroraState.IDLE -> IDLE_HUE_CYCLE_MS
        AuroraState.SPLASH,
        AuroraState.LOCKED_IDLE,
        AuroraState.VERIFIED,
        AuroraState.REJECTED -> CYBER_HUE_CYCLE_MS
        AuroraState.LISTENING,
        AuroraState.RECORDING,
        AuroraState.VERIFYING,
        AuroraState.SUCCESS -> if (useCyberPalette) CYBER_HUE_CYCLE_MS else ACTIVE_HUE_CYCLE_MS
        AuroraState.WARNING,
        AuroraState.MISMATCH -> BASE_HUE_CYCLE_MS
    }
    val targetRibbonCycleMs = when (state) {
        AuroraState.SPLASH,
        AuroraState.LOCKED_IDLE,
        AuroraState.VERIFIED,
        AuroraState.REJECTED -> CYBER_RIBBON_CYCLE_MS
        AuroraState.LISTENING,
        AuroraState.RECORDING,
        AuroraState.VERIFYING,
        AuroraState.SUCCESS -> if (useCyberPalette) CYBER_RIBBON_CYCLE_MS else ACTIVE_RIBBON_CYCLE_MS
        AuroraState.IDLE,
        AuroraState.WARNING,
        AuroraState.MISMATCH -> BASE_RIBBON_CYCLE_MS
    }
    val smoothHuePeriodMs = animateFloatAsState(targetHueCycleMs, stateSpec, label = "huePeriodMs")
    val smoothRibbonPeriodMs = animateFloatAsState(targetRibbonCycleMs, stateSpec, label = "ribbonPeriodMs")

    val emeraldMix = animateFloatAsState(
        targetValue = when (state) {
            AuroraState.VERIFYING -> 0.55f
            AuroraState.SUCCESS -> 0.88f
            AuroraState.VERIFIED -> 0.94f
            else -> 0f
        },
        animationSpec = stateSpec,
        label = "emeraldMix"
    )
    val amberMix = animateFloatAsState(
        targetValue = if (state == AuroraState.WARNING) 0.72f else 0f,
        animationSpec = stateSpec,
        label = "amberMix"
    )

    // REJECTED pulses warmly with AlertCrimson + KineticAmber before settling calmly back to #5227FF.
    val rejectedPulse = remember { Animatable(0f) }
    LaunchedEffect(state) {
        if (state == AuroraState.REJECTED) {
            rejectedPulse.snapTo(0.20f)
            rejectedPulse.animateTo(
                targetValue = 0.94f,
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
            )
            delay(380L)
            rejectedPulse.animateTo(
                targetValue = 0.0f,
                animationSpec = tween(durationMillis = 1100, easing = FastOutSlowInEasing)
            )
        } else {
            rejectedPulse.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
            )
        }
    }
    val staticCrimsonMix = animateFloatAsState(
        targetValue = if (state == AuroraState.MISMATCH) 0.82f else 0f,
        animationSpec = stateSpec,
        label = "crimsonMix"
    )
    val effectiveCrimsonMix = remember { mutableFloatStateOf(0f) }
    effectiveCrimsonMix.floatValue = maxOf(staticCrimsonMix.value, rejectedPulse.value)

    val stateAlphaGain = animateFloatAsState(
        targetValue = when (state) {
            AuroraState.SUCCESS, AuroraState.VERIFIED -> 1.10f
            AuroraState.SPLASH, AuroraState.LOCKED_IDLE -> 0.94f
            AuroraState.LISTENING, AuroraState.RECORDING -> 1.02f
            else -> 0.96f
        },
        animationSpec = stateSpec,
        label = "stateAlphaGain"
    )

    val baseCanvasColor = if (!useCyberPalette && surface == AuroraSurface.PORCELAIN) {
        GeminiColors.CanvasWhite
    } else {
        surface.backgroundColor
    }
    val animatedSurfaceColor = animateColorAsState(
        targetValue = baseCanvasColor,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "auroraSurfaceColor"
    )

    // Phase-continuous frame integrator: smoothly changes speed across states
    // with zero phase jump and stays active in IDLE.
    val huePhase = remember { mutableFloatStateOf(0f) }
    val ribbonAngle = remember { mutableFloatStateOf(0f) }
    val breathPhase = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dtMs = ((frameNanos - lastNanos) / 1_000_000f).coerceIn(0f, 50f)
                    val huePeriod = smoothHuePeriodMs.value.coerceAtLeast(1000f)
                    val ribbonPeriod = smoothRibbonPeriodMs.value.coerceAtLeast(1000f)
                    val kineticDrive = (smoothGyro.value * 0.65f + smoothTouchVel.value * 0.85f)
                        .coerceIn(0f, 1f)
                    val hueSpeedBoost = 1f + kineticDrive * 1.45f
                    val ribbonSpeedBoost = 1f + kineticDrive * 1.85f
                    huePhase.floatValue = (huePhase.floatValue + (dtMs * hueSpeedBoost) / huePeriod) % 1f
                    ribbonAngle.floatValue =
                        (ribbonAngle.floatValue + 360f * (dtMs * ribbonSpeedBoost) / ribbonPeriod) % 360f
                    breathPhase.floatValue =
                        (breathPhase.floatValue + (dtMs * (1f + kineticDrive * 0.5f)) / BASE_HUE_CYCLE_MS) % 1f
                }
                lastNanos = frameNanos
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(animatedSurfaceColor.value)
            .clipToBounds()
    ) {
        // 4 orbiting, cosine-eased aurora clouds anchored around #5227FF/#06B6D4/#7C3AED/#2563EB
        // (cyber mode) or pastel rainbow stops, keeping center clear for high contrast.
        RainbowOrbitBlob(
            phaseOffset = 0.00f,
            useCyberPalette = useCyberPalette,
            isObsidian = isObsidian,
            huePhase = huePhase,
            breathPhase = calmBreath,
            emeraldMix = emeraldMix,
            amberMix = amberMix,
            crimsonMix = effectiveCrimsonMix,
            stateAlphaGain = stateAlphaGain,
            smoothPitch = smoothPitch,
            smoothRoll = smoothRoll,
            smoothTouch = smoothTouch,
            smoothTouchX = smoothTouchX,
            smoothTouchY = smoothTouchY,
            smoothGyro = smoothGyro,
            smoothTouchVel = smoothTouchVel,
            smoothPressure = smoothPressure
        )
        RainbowOrbitBlob(
            phaseOffset = 0.25f,
            useCyberPalette = useCyberPalette,
            isObsidian = isObsidian,
            huePhase = huePhase,
            breathPhase = calmBreath,
            emeraldMix = emeraldMix,
            amberMix = amberMix,
            crimsonMix = effectiveCrimsonMix,
            stateAlphaGain = stateAlphaGain,
            smoothPitch = smoothPitch,
            smoothRoll = smoothRoll,
            smoothTouch = smoothTouch,
            smoothTouchX = smoothTouchX,
            smoothTouchY = smoothTouchY,
            smoothGyro = smoothGyro,
            smoothTouchVel = smoothTouchVel,
            smoothPressure = smoothPressure
        )
        RainbowOrbitBlob(
            phaseOffset = 0.50f,
            useCyberPalette = useCyberPalette,
            isObsidian = isObsidian,
            huePhase = huePhase,
            breathPhase = calmBreath,
            emeraldMix = emeraldMix,
            amberMix = amberMix,
            crimsonMix = effectiveCrimsonMix,
            stateAlphaGain = stateAlphaGain,
            smoothPitch = smoothPitch,
            smoothRoll = smoothRoll,
            smoothTouch = smoothTouch,
            smoothTouchX = smoothTouchX,
            smoothTouchY = smoothTouchY,
            smoothGyro = smoothGyro,
            smoothTouchVel = smoothTouchVel,
            smoothPressure = smoothPressure
        )
        RainbowOrbitBlob(
            phaseOffset = 0.75f,
            useCyberPalette = useCyberPalette,
            isObsidian = isObsidian,
            huePhase = huePhase,
            breathPhase = calmBreath,
            emeraldMix = emeraldMix,
            amberMix = amberMix,
            crimsonMix = effectiveCrimsonMix,
            stateAlphaGain = stateAlphaGain,
            smoothPitch = smoothPitch,
            smoothRoll = smoothRoll,
            smoothTouch = smoothTouch,
            smoothTouchX = smoothTouchX,
            smoothTouchY = smoothTouchY,
            smoothGyro = smoothGyro,
            smoothTouchVel = smoothTouchVel,
            smoothPressure = smoothPressure
        )

        // Soft 4dp-6dp glowing SweepGradient perimeter edge-bleed ribbon
        RainbowEdgeGlowRibbon(
            useCyberPalette = useCyberPalette,
            ribbonAngle = ribbonAngle,
            emeraldMix = emeraldMix,
            amberMix = amberMix,
            crimsonMix = effectiveCrimsonMix,
            stateAlphaGain = stateAlphaGain,
            smoothTouch = smoothTouch,
            smoothPitch = smoothPitch,
            smoothRoll = smoothRoll,
            smoothGyro = smoothGyro,
            smoothTouchVel = smoothTouchVel,
            smoothPressure = smoothPressure
        )

        content()
    }
}

/**
 * Orbiting radial gradient cloud with smooth cosine-eased rainbow transitions
 * and zero object allocations inside `onDrawBehind`.
 */
@Composable
private fun RainbowOrbitBlob(
    phaseOffset: Float,
    useCyberPalette: Boolean,
    isObsidian: Boolean,
    huePhase: State<Float>,
    breathPhase: State<Float>,
    emeraldMix: State<Float>,
    amberMix: State<Float>,
    crimsonMix: State<Float>,
    stateAlphaGain: State<Float>,
    smoothPitch: State<Float>,
    smoothRoll: State<Float>,
    smoothTouch: State<Float>,
    smoothTouchX: State<Float>,
    smoothTouchY: State<Float>,
    smoothGyro: State<Float>,
    smoothTouchVel: State<Float>,
    smoothPressure: State<Float>
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.ModulateAlpha
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) {
                    alpha = 0f
                    return@graphicsLayer
                }

                val p = (huePhase.value + phaseOffset) % 1f
                val angleRad = p * 2.0 * PI
                val brAngle = breathPhase.value * 2.0 * PI

                val rollShift = smoothRoll.value
                val pitchShift = smoothPitch.value
                val touchBoost = smoothTouch.value
                val touchPullX = (smoothTouchX.value - 0.5f) * touchBoost
                val touchPullY = (smoothTouchY.value - 0.5f) * touchBoost

                // Push cyber clouds slightly closer to the perimeter so center text remains ultra crisp.
                val orbitRx = if (useCyberPalette) 0.48f else 0.45f
                val orbitRy = if (useCyberPalette) 0.50f else 0.48f
                val orbitX = 0.5f + orbitRx * cos(angleRad).toFloat()
                val orbitY = 0.5f + orbitRy * sin(angleRad).toFloat()
                val targetCenterX = w * orbitX + rollShift * w * 0.08f + touchPullX * w * 0.12f
                val targetCenterY = h * orbitY + pitchShift * h * 0.05f + touchPullY * h * 0.08f

                translationX = targetCenterX - w * 0.5f
                translationY = targetCenterY - h * 0.5f

                // Calm perimeter breathing modulated smoothly on active touch or tilt.
                val pressureGlow = smoothPressure.value
                val dynamicEnergy = (smoothGyro.value * 0.70f + smoothTouchVel.value * 0.85f)
                    .coerceIn(0f, 1f)
                val interactionActivity = (touchBoost + dynamicEnergy * 0.75f + pressureGlow * 0.65f + (abs(rollShift) + abs(pitchShift)) * 0.35f)
                    .coerceIn(0f, 1f)
                val breathWave = ((sin(brAngle + phaseOffset * 2.0 * PI) + 1.0) * 0.5).toFloat()
                val scale = 0.94f + breathWave * 0.08f + interactionActivity * 0.14f + pressureGlow * 0.12f
                scaleX = scale
                scaleY = scale

                val baseAlpha = when {
                    useCyberPalette && isObsidian -> 0.58f
                    useCyberPalette -> 0.38f
                    else -> 0.50f
                }
                alpha = ((baseAlpha + interactionActivity * 0.14f + pressureGlow * 0.14f) * stateAlphaGain.value)
                    .coerceIn(0.32f, 0.82f)
            }
            .drawWithCache {
                val radius = min(size.width * 0.70f, size.height * 0.38f).coerceAtLeast(1f)
                val center = Offset(size.width * 0.5f, size.height * 0.5f)

                fun makeBrush(color: Color): Brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.00f to color.copy(alpha = 1.00f),
                        0.26f to color.copy(alpha = 0.64f),
                        0.52f to color.copy(alpha = 0.24f),
                        0.78f to color.copy(alpha = 0.05f),
                        1.00f to color.copy(alpha = 0.00f)
                    ),
                    center = center,
                    radius = radius
                )

                val palette = if (useCyberPalette) CyberWheelColors else RainbowWheelColors
                val wheelBrushes = Array(palette.size) { idx ->
                    makeBrush(palette[idx])
                }
                val isAlternatingNode = (phaseOffset > 0.15f && phaseOffset < 0.35f) ||
                    (phaseOffset > 0.65f && phaseOffset < 0.85f)
                // VERIFIED pairs BiometricEmerald (#10B981) with PulseCyan (#06B6D4)
                val emeraldBrush = makeBrush(
                    if (useCyberPalette && isAlternatingNode) TapMotionColors.PulseCyan
                    else TapMotionColors.BiometricEmerald
                )
                val amberBrush = makeBrush(TapMotionColors.KineticAmber)
                // REJECTED pulses AlertCrimson (#EF4444) paired with KineticAmber (#F59E0B)
                val crimsonBrush = makeBrush(
                    if (useCyberPalette && isAlternatingNode) TapMotionColors.KineticAmber
                    else TapMotionColors.AlertCrimson
                )

                onDrawBehind {
                    val p = ((huePhase.value + phaseOffset) % 1f + 1f) % 1f
                    val count = wheelBrushes.size
                    val scaled = p * count
                    val idxA = scaled.toInt().coerceIn(0, count - 1)
                    val idxB = (idxA + 1) % count
                    val linearFrac = scaled - idxA
                    // Cosine ease gives C1-smooth color transitions with zero abrupt wrap jumps.
                    val smoothFrac = ((1.0 - cos(linearFrac * PI)) * 0.5).toFloat()

                    val emeraldW = emeraldMix.value
                    val amberW = amberMix.value
                    val crimsonW = crimsonMix.value
                    val rainbowW = (1f - maxOf(emeraldW, amberW, crimsonW)).coerceIn(0f, 1f)

                    if (rainbowW > 0.01f) {
                        val wA = rainbowW * (1f - smoothFrac)
                        val wB = rainbowW * smoothFrac
                        if (wA > 0.01f) {
                            drawCircle(brush = wheelBrushes[idxA], radius = radius, center = center, alpha = wA)
                        }
                        if (wB > 0.01f) {
                            drawCircle(brush = wheelBrushes[idxB], radius = radius, center = center, alpha = wB)
                        }
                    }
                    if (emeraldW > 0.01f) {
                        drawCircle(brush = emeraldBrush, radius = radius, center = center, alpha = emeraldW)
                    }
                    if (amberW > 0.01f) {
                        drawCircle(brush = amberBrush, radius = radius, center = center, alpha = amberW)
                    }
                    if (crimsonW > 0.01f) {
                        drawCircle(brush = crimsonBrush, radius = radius, center = center, alpha = crimsonW)
                    }
                }
            }
    )
}

/**
 * Soft `4.dp`–`6.dp` blurred `SweepGradient` perimeter ribbon gliding smoothly
 * around the screen (`12,000ms`–`14,000ms` calm, `8,000ms` active) with zero
 * per-frame allocations inside `onDrawBehind`.
 */
@Composable
private fun RainbowEdgeGlowRibbon(
    useCyberPalette: Boolean,
    ribbonAngle: State<Float>,
    emeraldMix: State<Float>,
    amberMix: State<Float>,
    crimsonMix: State<Float>,
    stateAlphaGain: State<Float>,
    smoothTouch: State<Float>,
    smoothPitch: State<Float>,
    smoothRoll: State<Float>,
    smoothGyro: State<Float>,
    smoothTouchVel: State<Float>,
    smoothPressure: State<Float>
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawWithCache {
                val w = size.width
                val h = size.height
                val cx = w * 0.5f
                val cy = h * 0.5f
                val cornerPx = 28.dp.toPx()

                val outerStrokePx = if (useCyberPalette) 7.dp.toPx() else 6.dp.toPx()
                val coreStrokePx = if (useCyberPalette) 4.dp.toPx() else 4.dp.toPx()

                val inset = 2.dp.toPx()
                val rect = RectF(
                    inset,
                    inset,
                    (w - inset).coerceAtLeast(inset + 1f),
                    (h - inset).coerceAtLeast(inset + 1f)
                )
                val shaderMatrix = Matrix()

                val rainbowSweep = SweepGradient(
                    cx,
                    cy,
                    if (useCyberPalette) CyberSweepArgb else SweepRibbonArgb,
                    null
                )
                val emeraldSweep = SweepGradient(
                    cx, cy,
                    intArrayOf(
                        TapMotionColors.BiometricEmerald.toArgb(),
                        TapMotionColors.PulseCyan.toArgb(),
                        TapMotionColors.BiometricEmerald.toArgb()
                    ),
                    null
                )
                val amberSweep = SweepGradient(
                    cx, cy,
                    intArrayOf(
                        TapMotionColors.KineticAmber.toArgb(),
                        TapMotionColors.AuroraRose.toArgb(),
                        TapMotionColors.KineticAmber.toArgb()
                    ),
                    null
                )
                val crimsonSweep = SweepGradient(
                    cx, cy,
                    intArrayOf(
                        TapMotionColors.AlertCrimson.toArgb(),
                        TapMotionColors.KineticAmber.toArgb(),
                        TapMotionColors.AlertCrimson.toArgb()
                    ),
                    null
                )

                val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = outerStrokePx
                    maskFilter = BlurMaskFilter(6.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
                }
                val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = coreStrokePx
                    maskFilter = BlurMaskFilter(2.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
                }

                onDrawBehind {
                    if (w <= 2f || h <= 2f) return@onDrawBehind

                    val angle = ribbonAngle.value
                    shaderMatrix.setRotate(angle, cx, cy)

                    val emeraldW = emeraldMix.value
                    val amberW = amberMix.value
                    val crimsonW = crimsonMix.value
                    val activeSweep = when {
                        emeraldW >= 0.5f -> emeraldSweep
                        crimsonW >= 0.5f -> crimsonSweep
                        amberW >= 0.5f -> amberSweep
                        else -> rainbowSweep
                    }
                    activeSweep.setLocalMatrix(shaderMatrix)

                    haloPaint.shader = activeSweep
                    corePaint.shader = activeSweep

                    val pressureSwell = smoothPressure.value
                    val kineticSwell = (smoothGyro.value * 0.75f + smoothTouchVel.value * 0.90f + pressureSwell * 0.55f)
                        .coerceIn(0f, 1.35f)
                    haloPaint.strokeWidth = outerStrokePx * (1f + kineticSwell * 0.85f)
                    corePaint.strokeWidth = coreStrokePx * (1f + kineticSwell * 0.55f)

                    val tiltPulse = (abs(smoothRoll.value) + abs(smoothPitch.value)) * 0.08f
                    val boost = ((0.88f + smoothTouch.value * 0.16f + kineticSwell * 0.28f + pressureSwell * 0.22f + tiltPulse) * stateAlphaGain.value)
                        .coerceIn(0.80f, 1.48f)
                    haloPaint.alpha = (96f * boost).toInt().coerceIn(0, 255)
                    corePaint.alpha = (135f * boost).toInt().coerceIn(0, 255)

                    drawIntoCanvas { canvas ->
                        val nc = canvas.nativeCanvas
                        nc.drawRoundRect(rect, cornerPx, cornerPx, haloPaint)
                        nc.drawRoundRect(rect, cornerPx, cornerPx, corePaint)
                    }
                }
            }
    )
}
