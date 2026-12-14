package com.block.behaviortlock.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.block.behaviortlock.ui.theme.TapMotionColors
import kotlin.math.PI
import kotlin.math.sin

// ---------------------------------------------------------------------------
// BiometricOrbVisualizer.kt — Fluid multi-layered ReactBits-inspired Orb
// built from 3 counter-rotating SweepGradient energy rings around a crisp core.
//
// States:
//   * LISTENING: calm 2400ms breathing pulse (0.94f <-> 1.04f) expanding live
//     on tap pressure, hold contact, or gyroscope shake.
//   * VERIFYING: accelerates ring rotation and tightens to #06B6D4 -> #5227FF.
//   * SUCCESS (>= 85%): morphs to BiometricEmerald (#10B981) displaying score%.
//   * MISMATCH (< 85%): pulses AlertCrimson (#EF4444) displaying failed score%.
//
// Zero per-frame object allocations inside onDrawBehind.
// ---------------------------------------------------------------------------

object BiometricOrbMath {
    const val LISTENING_BREATH_PERIOD_MS = 2400f
    const val MIN_BREATH_SCALE = 0.94f
    const val MAX_BREATH_SCALE = 1.04f

    /** Calm breathing curve in [0.94f, 1.04f] plus bounded live touch/shake expansion. */
    fun listeningScale(breathFraction: Float, liveExpansion: Float): Float {
        val f = if (breathFraction.isFinite()) breathFraction else 0f
        val sine = ((sin(f * 2.0 * PI) + 1.0) * 0.5).toFloat()
        val base = MIN_BREATH_SCALE + (MAX_BREATH_SCALE - MIN_BREATH_SCALE) * sine
        val extra = if (liveExpansion.isFinite()) liveExpansion.coerceIn(0f, 1f) * 0.14f else 0f
        return base + extra
    }

    /** Normalized live activity factor [0..1] combining pressure, active touch, and gyro rate. */
    fun liveActivityFactor(
        effectivePressure: Float,
        touchIntensity: Float,
        gyroRotationNorm: Float,
        touchVelocityNorm: Float
    ): Float {
        val p = if (effectivePressure.isFinite()) effectivePressure.coerceIn(0f, 1f) else 0f
        val t = if (touchIntensity.isFinite()) touchIntensity.coerceIn(0f, 1f) else 0f
        val g = if (gyroRotationNorm.isFinite()) gyroRotationNorm.coerceIn(0f, 1f) else 0f
        val v = if (touchVelocityNorm.isFinite()) touchVelocityNorm.coerceIn(0f, 1f) else 0f
        return maxOf(p * 0.92f, t * 0.55f, g * 0.88f, v * 0.65f).coerceIn(0f, 1f)
    }

    /** Smooth speed multiplier applied to ring angular velocity per phase. */
    fun speedMultiplier(phase: LockOverlayPhase, liveActivity: Float): Float {
        val act = if (liveActivity.isFinite()) liveActivity.coerceIn(0f, 1f) else 0f
        return when (phase) {
            LockOverlayPhase.LISTENING -> 1.0f + act * 2.1f
            LockOverlayPhase.VERIFYING -> 5.4f + act * 1.4f
            LockOverlayPhase.SUCCESS -> 0.85f
            LockOverlayPhase.MISMATCH -> 1.35f
        }
    }
}

/**
 * Centered `140.dp` luminous biometric visualizer driven by [phase], live sensor/touch
 * telemetry, and rounded match [scorePercent].
 */
@Composable
fun BiometricOrbVisualizer(
    phase: LockOverlayPhase,
    modifier: Modifier = Modifier,
    orbSize: Dp = 140.dp,
    surface: AuroraSurface = AuroraSurface.PORCELAIN,
    scorePercent: Int? = null,
    effectivePressure: Float = 0f,
    touchIntensity: Float = 0f,
    gyroRotationNorm: Float = 0f,
    touchVelocityNorm: Float = 0f
) {
    val isObsidian = surface == AuroraSurface.OBSIDIAN
    val liveActivity = BiometricOrbMath.liveActivityFactor(
        effectivePressure = effectivePressure,
        touchIntensity = touchIntensity,
        gyroRotationNorm = gyroRotationNorm,
        touchVelocityNorm = touchVelocityNorm
    )

    val kineticSpec = tween<Float>(durationMillis = 160, easing = FastOutSlowInEasing)
    val smoothActivity by animateFloatAsState(liveActivity, kineticSpec, label = "orbActivity")

    val stateSpec = tween<Float>(durationMillis = 480, easing = FastOutSlowInEasing)
    val verifyingMix by animateFloatAsState(
        targetValue = if (phase == LockOverlayPhase.VERIFYING) 1f else 0f,
        animationSpec = stateSpec,
        label = "orbVerifyingMix"
    )
    val emeraldMix by animateFloatAsState(
        targetValue = if (phase == LockOverlayPhase.SUCCESS) 1f else 0f,
        animationSpec = stateSpec,
        label = "orbEmeraldMix"
    )
    val crimsonMix by animateFloatAsState(
        targetValue = if (phase == LockOverlayPhase.MISMATCH) 1f else 0f,
        animationSpec = stateSpec,
        label = "orbCrimsonMix"
    )
    val targetSpeed by animateFloatAsState(
        targetValue = BiometricOrbMath.speedMultiplier(phase, liveActivity),
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "orbSpeed"
    )
    val tightenScale by animateFloatAsState(
        targetValue = when (phase) {
            LockOverlayPhase.VERIFYING -> 0.88f
            LockOverlayPhase.SUCCESS -> 1.04f
            else -> 1.0f
        },
        animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing),
        label = "orbPhaseScale"
    )

    // Phase-continuous withFrameNanos integrator: zero jump across phase/speed shifts.
    val ring1Angle = remember { mutableFloatStateOf(0f) }
    val ring2Angle = remember { mutableFloatStateOf(115f) }
    val ring3Angle = remember { mutableFloatStateOf(230f) }
    val breathFraction = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dtMs = ((frameNanos - lastNanos) / 1_000_000f).coerceIn(0f, 50f)
                    val dtSec = dtMs / 1000f
                    val mult = targetSpeed
                    ring1Angle.floatValue = (ring1Angle.floatValue + 28f * mult * dtSec) % 360f
                    ring2Angle.floatValue = (ring2Angle.floatValue - 38f * mult * dtSec + 360f) % 360f
                    ring3Angle.floatValue = (ring3Angle.floatValue + 52f * mult * dtSec) % 360f
                    val breathPeriod = if (phase == LockOverlayPhase.MISMATCH) 900f else BiometricOrbMath.LISTENING_BREATH_PERIOD_MS
                    breathFraction.floatValue = (breathFraction.floatValue + dtMs / breathPeriod) % 1f
                }
                lastNanos = frameNanos
            }
        }
    }

    Box(
        modifier = modifier.size(orbSize),
        contentAlignment = Alignment.Center
    ) {
        // Counter-rotating SweepGradient energy rings & radial glow core
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val dynamicScale = when (phase) {
                        LockOverlayPhase.LISTENING ->
                            BiometricOrbMath.listeningScale(breathFraction.floatValue, smoothActivity)
                        LockOverlayPhase.MISMATCH -> {
                            val pulse = sin(breathFraction.floatValue * 2.0 * PI).toFloat()
                            1.00f + 0.045f * pulse
                        }
                        LockOverlayPhase.VERIFYING -> {
                            val pulse = sin(breathFraction.floatValue * 2.0 * PI).toFloat()
                            tightenScale + 0.02f * pulse
                        }
                        LockOverlayPhase.SUCCESS -> tightenScale
                    }
                    scaleX = dynamicScale
                    scaleY = dynamicScale
                }
                .drawWithCache {
                    val center = Offset(size.width * 0.5f, size.height * 0.5f)
                    val maxR = (size.minDimension * 0.5f).coerceAtLeast(1f)
                    val ring1R = maxR * 0.90f
                    val ring2R = maxR * 0.77f
                    val ring3R = maxR * 0.64f

                    val ringCoreWidth = 3.2.dp.toPx()
                    val ringHaloWidth = 9.0.dp.toPx()

                    val coreStroke = Stroke(width = ringCoreWidth, cap = StrokeCap.Round)
                    val haloStroke = Stroke(width = ringHaloWidth, cap = StrokeCap.Round)
                    val ringBlend = if (isObsidian) BlendMode.Screen else BlendMode.SrcOver

                    // Primary cyber sweep: #5227FF -> #7C3AED -> #06B6D4 -> #5227FF
                    val cyberSweepOuter = Brush.sweepGradient(
                        0.00f to TapMotionColors.CyberElectricPurple,
                        0.32f to TapMotionColors.KineticViolet,
                        0.66f to TapMotionColors.PulseCyan,
                        1.00f to TapMotionColors.CyberElectricPurple,
                        center = center
                    )
                    val cyberSweepMid = Brush.sweepGradient(
                        0.00f to TapMotionColors.PulseCyan,
                        0.36f to TapMotionColors.CyberElectricPurple,
                        0.72f to TapMotionColors.KineticViolet,
                        1.00f to TapMotionColors.PulseCyan,
                        center = center
                    )
                    val cyberSweepInner = Brush.sweepGradient(
                        0.00f to TapMotionColors.KineticViolet,
                        0.40f to TapMotionColors.PulseCyan,
                        0.78f to TapMotionColors.CyberElectricPurple,
                        1.00f to TapMotionColors.KineticViolet,
                        center = center
                    )

                    // Analytical verifying sweep: #06B6D4 -> #5227FF -> #06B6D4
                    val verifyingSweep = Brush.sweepGradient(
                        0.00f to TapMotionColors.PulseCyan,
                        0.45f to TapMotionColors.CyberElectricPurple,
                        0.85f to TapMotionColors.PulseCyan,
                        1.00f to TapMotionColors.PulseCyan,
                        center = center
                    )

                    // Success emerald sweep: BiometricEmerald (#10B981) + PulseCyan glow
                    val emeraldSweep = Brush.sweepGradient(
                        0.00f to TapMotionColors.BiometricEmerald,
                        0.45f to TapMotionColors.PulseCyan,
                        0.75f to TapMotionColors.BiometricEmerald,
                        1.00f to TapMotionColors.BiometricEmerald,
                        center = center
                    )

                    // Mismatch crimson sweep: AlertCrimson (#EF4444) + KineticAmber
                    val crimsonSweep = Brush.sweepGradient(
                        0.00f to TapMotionColors.AlertCrimson,
                        0.50f to TapMotionColors.KineticAmber,
                        0.80f to TapMotionColors.AlertCrimson,
                        1.00f to TapMotionColors.AlertCrimson,
                        center = center
                    )

                    // Luminous core radial glows & crisp frosted core surface
                    val cyberCoreGlow = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to TapMotionColors.PulseCyan.copy(alpha = 0.24f),
                            0.42f to TapMotionColors.CyberElectricPurple.copy(alpha = 0.16f),
                            0.78f to TapMotionColors.KineticViolet.copy(alpha = 0.06f),
                            1.00f to Color.Transparent
                        ),
                        center = center,
                        radius = maxR
                    )
                    val emeraldCoreGlow = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to TapMotionColors.BiometricEmerald.copy(alpha = 0.30f),
                            0.55f to TapMotionColors.PulseCyan.copy(alpha = 0.14f),
                            1.00f to Color.Transparent
                        ),
                        center = center,
                        radius = maxR
                    )
                    val crimsonCoreGlow = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to TapMotionColors.AlertCrimson.copy(alpha = 0.28f),
                            0.55f to TapMotionColors.KineticAmber.copy(alpha = 0.12f),
                            1.00f to Color.Transparent
                        ),
                        center = center,
                        radius = maxR
                    )
                    val innerCoreFill = if (isObsidian) {
                        TapMotionColors.DeepObsidian.copy(alpha = 0.78f)
                    } else {
                        TapMotionColors.PorcelainWhite.copy(alpha = 0.88f)
                    }

                    onDrawBehind {
                        val emW = emeraldMix
                        val crW = crimsonMix
                        val verW = verifyingMix * (1f - maxOf(emW, crW)).coerceIn(0f, 1f)
                        val cybW = (1f - maxOf(emW, crW, verW)).coerceIn(0f, 1f)

                        // Soft radial ambient glow behind orb rings
                        if (cybW + verW > 0.01f) {
                            drawCircle(
                                brush = cyberCoreGlow,
                                radius = maxR,
                                center = center,
                                alpha = (cybW + verW).coerceIn(0f, 1f) * (0.78f + smoothActivity * 0.22f)
                            )
                        }
                        if (emW > 0.01f) {
                            drawCircle(brush = emeraldCoreGlow, radius = maxR, center = center, alpha = emW)
                        }
                        if (crW > 0.01f) {
                            drawCircle(brush = crimsonCoreGlow, radius = maxR, center = center, alpha = crW)
                        }

                        // 3 overlapping counter-rotating SweepGradient energy rings (zero-allocation helper)
                        drawOrbEnergyRing(
                            angle = ring1Angle.floatValue,
                            radius = ring1R,
                            center = center,
                            baseBrush = cyberSweepOuter,
                            verifyingSweep = verifyingSweep,
                            emeraldSweep = emeraldSweep,
                            crimsonSweep = crimsonSweep,
                            cybW = cybW,
                            verW = verW,
                            emW = emW,
                            crW = crW,
                            coreAlpha = 0.88f,
                            haloStroke = haloStroke,
                            coreStroke = coreStroke,
                            ringBlend = ringBlend
                        )
                        drawOrbEnergyRing(
                            angle = ring2Angle.floatValue,
                            radius = ring2R,
                            center = center,
                            baseBrush = cyberSweepMid,
                            verifyingSweep = verifyingSweep,
                            emeraldSweep = emeraldSweep,
                            crimsonSweep = crimsonSweep,
                            cybW = cybW,
                            verW = verW,
                            emW = emW,
                            crW = crW,
                            coreAlpha = 0.80f,
                            haloStroke = haloStroke,
                            coreStroke = coreStroke,
                            ringBlend = ringBlend
                        )
                        drawOrbEnergyRing(
                            angle = ring3Angle.floatValue,
                            radius = ring3R,
                            center = center,
                            baseBrush = cyberSweepInner,
                            verifyingSweep = verifyingSweep,
                            emeraldSweep = emeraldSweep,
                            crimsonSweep = crimsonSweep,
                            cybW = cybW,
                            verW = verW,
                            emW = emW,
                            crW = crW,
                            coreAlpha = 0.92f,
                            haloStroke = haloStroke,
                            coreStroke = coreStroke,
                            ringBlend = ringBlend
                        )

                        // Crisp inner core backdrop for high-contrast match score / emblem legibility
                        drawCircle(
                            color = innerCoreFill,
                            radius = maxR * 0.50f,
                            center = center
                        )
                    }
                }
        )

        // Core focal indicator: rounded match score on SUCCESS / MISMATCH, or Verity sparkle on LISTENING / VERIFYING
        AnimatedContent(
            targetState = when (phase) {
                LockOverlayPhase.SUCCESS -> if (scorePercent != null) "S_$scorePercent" else "S"
                LockOverlayPhase.MISMATCH -> if (scorePercent != null) "M_$scorePercent" else "M"
                LockOverlayPhase.VERIFYING -> "V"
                LockOverlayPhase.LISTENING -> "L"
            },
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
            label = "orbCoreContent"
        ) { coreKey ->
            when {
                coreKey.startsWith("S") -> {
                    val label = scorePercent?.let { "$it%" } ?: "✓"
                    Text(
                        text = label,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = TapMotionColors.BiometricEmerald
                    )
                }
                coreKey.startsWith("M") -> {
                    val label = scorePercent?.let { "$it%" } ?: "!"
                    Text(
                        text = label,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = TapMotionColors.AlertCrimson
                    )
                }
                else -> {
                    TapMotionPadlockLogo(size = 32.dp)
                }
            }
        }
    }
}

private fun DrawScope.drawOrbEnergyRing(
    angle: Float,
    radius: Float,
    center: Offset,
    baseBrush: Brush,
    verifyingSweep: Brush,
    emeraldSweep: Brush,
    crimsonSweep: Brush,
    cybW: Float,
    verW: Float,
    emW: Float,
    crW: Float,
    coreAlpha: Float,
    haloStroke: Stroke,
    coreStroke: Stroke,
    ringBlend: BlendMode
) {
    withTransform({ rotate(angle, center) }) {
        if (cybW > 0.01f) {
            drawCircle(baseBrush, radius, center, alpha = cybW * 0.22f, style = haloStroke, blendMode = ringBlend)
            drawCircle(baseBrush, radius, center, alpha = cybW * coreAlpha, style = coreStroke, blendMode = ringBlend)
        }
        if (verW > 0.01f) {
            drawCircle(verifyingSweep, radius, center, alpha = verW * 0.26f, style = haloStroke, blendMode = ringBlend)
            drawCircle(verifyingSweep, radius, center, alpha = verW * 0.96f, style = coreStroke, blendMode = ringBlend)
        }
        if (emW > 0.01f) {
            drawCircle(emeraldSweep, radius, center, alpha = emW * 0.28f, style = haloStroke, blendMode = ringBlend)
            drawCircle(emeraldSweep, radius, center, alpha = emW * 0.98f, style = coreStroke, blendMode = ringBlend)
        }
        if (crW > 0.01f) {
            drawCircle(crimsonSweep, radius, center, alpha = crW * 0.28f, style = haloStroke, blendMode = ringBlend)
            drawCircle(crimsonSweep, radius, center, alpha = crW * 0.98f, style = coreStroke, blendMode = ringBlend)
        }
    }
}
