package com.block.behaviortlock.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.vector.ImageVector
import java.util.Locale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.block.behaviortlock.EvaluatorXRay
import com.block.behaviortlock.XRayAxis
import com.block.behaviortlock.ui.theme.TapMotionColors

// ---------------------------------------------------------------------------
// EvaluatorXRayCard.kt — animated 5-axis diagnostic card styled in Kinetic
// Prism on Porcelain (Spatial Path, Tap Rhythm, Grip Orientation, Impact
// Recoil, Touch Pressure & Area).
// ---------------------------------------------------------------------------

private val AxisBlue = TapMotionColors.VerityCobalt
private val AxisViolet = TapMotionColors.KineticViolet
private val AxisCyan = TapMotionColors.PulseCyan
private val AxisEmerald = TapMotionColors.BiometricEmerald
private val AxisRose = TapMotionColors.AuroraRose
private val AxisAmber = TapMotionColors.KineticAmber
private val AxisCrimson = TapMotionColors.AlertCrimson
private val MintBadgeBg = TapMotionColors.EmeraldTint
private val MintBadgeFg = TapMotionColors.EmeraldDeepText
private val WarnBadgeBg = TapMotionColors.CrimsonTint
private val WarnBadgeFg = TapMotionColors.AlertCrimson

/**
 * Displays an animated 4-axis radar arc + individual percentage breakdown
 * alongside the overall match score and human-readable failure/match explanation.
 */
@Composable
fun EvaluatorXRayCard(
    xray: EvaluatorXRay,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    threshold: Int = CountUpMath.DEFAULT_THRESHOLD
) {
    var revealed by remember(xray) { mutableStateOf(false) }
    LaunchedEffect(xray) { revealed = true }

    val animSpec = tween<Float>(durationMillis = 680, easing = FastOutSlowInEasing)
    val spatialFrac by animateFloatAsState(
        targetValue = if (revealed) xray.spatialPath.score / 100f else 0f,
        animationSpec = animSpec,
        label = "xraySpatial"
    )
    val rhythmFrac by animateFloatAsState(
        targetValue = if (revealed) xray.tapRhythm.score / 100f else 0f,
        animationSpec = animSpec,
        label = "xrayRhythm"
    )
    val gripFrac by animateFloatAsState(
        targetValue = if (revealed) xray.gripOrientation.score / 100f else 0f,
        animationSpec = animSpec,
        label = "xrayGrip"
    )
    val recoilFrac by animateFloatAsState(
        targetValue = if (revealed) xray.impactRecoil.score / 100f else 0f,
        animationSpec = animSpec,
        label = "xrayRecoil"
    )
    val pressureFrac by animateFloatAsState(
        targetValue = if (revealed) xray.touchPressureArea.score / 100f else 0f,
        animationSpec = animSpec,
        label = "xrayPressure"
    )

    val spatialColor = axisColor(xray.spatialPath, AxisBlue)
    val rhythmColor = axisColor(xray.tapRhythm, AxisViolet)
    val gripColor = axisColor(xray.gripOrientation, AxisCyan)
    val recoilColor = axisColor(xray.impactRecoil, AxisEmerald)
    val pressureColor = axisColor(xray.touchPressureArea, AxisRose)

    val containerBg = if (compact) TapMotionColors.FrostMist else TapMotionColors.PorcelainWhite.copy(alpha = 0.94f)
    val cardShape = RoundedCornerShape(if (compact) 18.dp else 24.dp)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (compact) {
                    Modifier
                } else {
                    Modifier.shadow(
                        elevation = 3.dp,
                        shape = cardShape,
                        ambientColor = AxisBlue.copy(alpha = 0.10f),
                        spotColor = Color.Black.copy(alpha = 0.06f)
                    )
                }
            ),
        shape = cardShape,
        color = containerBg,
        border = BorderStroke(1.dp, TapMotionColors.HairlineBorder)
    ) {
        Column(
            modifier = Modifier.padding(if (compact) 14.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 14.dp)
        ) {
            // Card header + overall match score chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    TapMotionPadlockLogo(size = if (compact) 18.dp else 20.dp)
                    val telemetrySubtitle = if (xray.inferenceLatencyMs > 0f) {
                        "5-Axis Telemetry • Edge Scorer ${String.format(Locale.US, "%.1f", xray.inferenceLatencyMs)}ms"
                    } else {
                        "5-Axis Behavioral Telemetry"
                    }
                    TechSectionHeader(
                        title = "EVALUATOR X-RAY BREAKDOWN",
                        subtitle = telemetrySubtitle,
                        compact = compact
                    )
                }

                Spacer(Modifier.width(8.dp))

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (xray.passed) MintBadgeBg else WarnBadgeBg)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    CountUpScoreText(
                        targetScore = xray.overallScore,
                        threshold = threshold,
                        suffix = "% overall",
                        animationKey = xray,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // 5-axis animated radar arc gauge + individual percentage bars
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp)
            ) {
                RadarArcRing(
                    overallScore = xray.overallScore,
                    threshold = threshold,
                    passed = xray.passed,
                    animationKey = xray,
                    fractions = listOf(spatialFrac, rhythmFrac, gripFrac, recoilFrac, pressureFrac),
                    colors = listOf(spatialColor, rhythmColor, gripColor, recoilColor, pressureColor),
                    compact = compact
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 9.dp)
                ) {
                    XRayAxisBarRow(xray.spatialPath, spatialFrac, spatialColor, compact)
                    XRayAxisBarRow(xray.tapRhythm, rhythmFrac, rhythmColor, compact)
                    XRayAxisBarRow(xray.gripOrientation, gripFrac, gripColor, compact)
                    XRayAxisBarRow(xray.impactRecoil, recoilFrac, recoilColor, compact)
                    XRayAxisBarRow(xray.touchPressureArea, pressureFrac, pressureColor, compact)
                }
            }

            // Concise explanation sentence generated from weakest scoring factor(s)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (xray.passed) TapMotionColors.FrostMist else TapMotionColors.AmberTint)
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Text(
                    text = xray.explanation,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (xray.passed) TapMotionColors.ObsidianSlate else TapMotionColors.AmberDeepText,
                    lineHeight = 17.sp
                )
            }
        }
    }
}

@Composable
private fun RadarArcRing(
    overallScore: Int,
    threshold: Int,
    passed: Boolean,
    animationKey: Any?,
    fractions: List<Float>,
    colors: List<Color>,
    compact: Boolean
) {
    val ringSize = if (compact) 86.dp else 102.dp
    var ringRevealed by remember(animationKey, overallScore) { mutableStateOf(false) }
    LaunchedEffect(animationKey, overallScore) { ringRevealed = true }
    val animatedOverall by animateFloatAsState(
        targetValue = if (ringRevealed) (overallScore / 100f).coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = CountUpMath.DEFAULT_DURATION_MS, easing = FastOutSlowInEasing),
        label = "xrayOverallRing"
    )
    val verityPrismBrush = remember {
        Brush.sweepGradient(
            listOf(
                TapMotionColors.VerityCobalt,
                TapMotionColors.KineticViolet,
                TapMotionColors.PulseCyan,
                TapMotionColors.VerityCobalt
            )
        )
    }
    val mismatchPrismBrush = remember {
        Brush.sweepGradient(
            listOf(
                TapMotionColors.AlertCrimson,
                TapMotionColors.KineticAmber,
                TapMotionColors.AlertCrimson
            )
        )
    }

    Box(
        modifier = Modifier.size(ringSize),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(ringSize)) {
            val count = fractions.size.coerceAtLeast(1)
            val outerStrokePx = if (compact) 4.5.dp.toPx() else 5.5.dp.toPx()
            val innerStrokePx = if (compact) 3.dp.toPx() else 3.5.dp.toPx()
            val gapDeg = 12f
            val stepDeg = 360f / count.toFloat()
            val sectorDeg = stepDeg - gapDeg
            val pad = outerStrokePx * 0.7f
            val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)
            val topLeft = Offset(pad, pad)
            val outerStroke = Stroke(width = outerStrokePx, cap = StrokeCap.Round)
            val innerStroke = Stroke(width = innerStrokePx, cap = StrokeCap.Round)
            val trackColor = TapMotionColors.HairlineBorder

            // Outer 5-axis Verity Prism & semantic radar sectors
            for (i in 0 until count) {
                val startAngle = -90f + i * stepDeg + gapDeg * 0.5f
                val frac = fractions[i].coerceIn(0f, 1f)
                drawArc(
                    color = trackColor,
                    startAngle = startAngle,
                    sweepAngle = sectorDeg,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = outerStroke
                )
                if (frac > 0.01f) {
                    val isNominal = colors[i] != AxisAmber && colors[i] != AxisCrimson
                    if (isNominal) {
                        drawArc(
                            brush = verityPrismBrush,
                            startAngle = startAngle,
                            sweepAngle = sectorDeg * frac,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = outerStroke
                        )
                    } else {
                        drawArc(
                            color = colors[i],
                            startAngle = startAngle,
                            sweepAngle = sectorDeg * frac,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = outerStroke
                        )
                    }
                }
            }

            // Inner overall Verity Prism match score ring
            val innerPad = pad + outerStrokePx + 4.dp.toPx()
            val innerSize = Size(
                (size.width - innerPad * 2f).coerceAtLeast(1f),
                (size.height - innerPad * 2f).coerceAtLeast(1f)
            )
            val innerTopLeft = Offset(innerPad, innerPad)
            drawArc(
                color = trackColor.copy(alpha = 0.65f),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = innerTopLeft,
                size = innerSize,
                style = innerStroke
            )
            if (animatedOverall > 0.01f) {
                drawArc(
                    brush = if (passed) verityPrismBrush else mismatchPrismBrush,
                    startAngle = -90f,
                    sweepAngle = 360f * animatedOverall,
                    useCenter = false,
                    topLeft = innerTopLeft,
                    size = innerSize,
                    style = innerStroke
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CountUpScoreText(
                targetScore = overallScore,
                threshold = threshold,
                suffix = "%",
                animationKey = animationKey,
                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Score",
                style = MaterialTheme.typography.labelSmall,
                color = TapMotionColors.GraphiteMute
            )
        }
    }
}

@Composable
private fun XRayAxisBarRow(
    axis: XRayAxis,
    animatedFraction: Float,
    color: Color,
    compact: Boolean
) {
    val valueText = if (axis.measured) "${axis.score}%" else "Desk"
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = axisIcon(axis.label),
                    contentDescription = null,
                    tint = if (axis.measured) color else TapMotionColors.MutedIndicator,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = axis.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = TapMotionColors.ObsidianSlate,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (axis.measured) TapMotionColors.ObsidianSlate else TapMotionColors.GraphiteMute
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compact) 5.dp else 6.dp)
                .clip(CircleShape)
                .background(TapMotionColors.FrostMist)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(
                        fraction = if (axis.measured) animatedFraction.coerceIn(0.02f, 1f) else 1f
                    )
                    .height(if (compact) 5.dp else 6.dp)
                    .clip(CircleShape)
                    .background(if (axis.measured) color else TapMotionColors.NeutralTrack)
            )
        }
    }
}

private fun axisIcon(label: String): ImageVector = when {
    label.contains("Rhythm", ignoreCase = true) -> Icons.Rounded.Timer
    label.contains("Spatial", ignoreCase = true) -> Icons.Rounded.Gesture
    label.contains("Grip", ignoreCase = true) -> Icons.Rounded.ScreenRotation
    label.contains("Recoil", ignoreCase = true) -> Icons.Rounded.Vibration
    else -> Icons.Rounded.TouchApp
}

private fun axisColor(axis: XRayAxis, nominalColor: Color): Color {
    if (!axis.measured) return TapMotionColors.MutedIndicator
    return when {
        axis.score < 50 -> AxisCrimson
        axis.score < 70 -> AxisAmber
        else -> nominalColor
    }
}
