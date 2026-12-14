package com.block.behaviortlock.ui

import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.ui.theme.TapMotionColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// ---------------------------------------------------------------------------
// KineticBorders.kt — ReactBits-inspired ElectricBorderCard (2800ms rotating
// SweepGradient border + 6dp outer glow) and StarBorderButton (3200ms
// opposing PulseCyan / CyberElectricPurple stadium-perimeter comets).
//
// Zero per-frame heap allocations inside onDrawBehind.
// ---------------------------------------------------------------------------

private val ElectricSweepArgb = intArrayOf(
    Color.Transparent.toArgb(),
    TapMotionColors.CyberElectricPurple.toArgb(),
    TapMotionColors.PulseCyan.toArgb(),
    TapMotionColors.KineticViolet.toArgb(),
    Color.Transparent.toArgb()
)

object StarPerimeterMath {
    /**
     * Maps normalized perimeter fraction `t in [0, 1)` onto a stadium capsule outline of
     * outer dimensions `[width, height]` inset by [insetPx].
     */
    fun pointOnStadium(
        width: Float,
        height: Float,
        insetPx: Float,
        fraction: Float
    ): Offset {
        val w = (width - insetPx * 2f).coerceAtLeast(2f)
        val h = (height - insetPx * 2f).coerceAtLeast(2f)
        val r = (minOf(w, h) * 0.5f).coerceAtLeast(1f)
        val straight = (w - 2f * r).coerceAtLeast(0f)
        val arcLen = (PI * r).toFloat()
        val total = 2f * straight + 2f * arcLen
        if (total <= 0f) return Offset(insetPx, insetPx)

        val norm = ((fraction % 1f) + 1f) % 1f
        var d = norm * total

        // Top edge (left -> right)
        if (d <= straight) {
            return Offset(insetPx + r + d, insetPx)
        }
        d -= straight

        // Right semicircle (-PI/2 -> +PI/2)
        if (d <= arcLen) {
            val theta = (-PI * 0.5) + (d / r)
            val cx = insetPx + w - r
            val cy = insetPx + r
            return Offset(cx + (r * cos(theta)).toFloat(), cy + (r * sin(theta)).toFloat())
        }
        d -= arcLen

        // Bottom edge (right -> left)
        if (d <= straight) {
            return Offset(insetPx + w - r - d, insetPx + h)
        }
        d -= straight

        // Left semicircle (+PI/2 -> +3*PI/2)
        val theta = (PI * 0.5) + (d / r)
        val cx = insetPx + r
        val cy = insetPx + r
        return Offset(cx + (r * cos(theta)).toFloat(), cy + (r * sin(theta)).toFloat())
    }
}

/**
 * Rounded-rectangle card wrapper with an animated `2.dp` rotating `SweepGradient` border
 * (`#5227FF -> #06B6D4 -> #7C3AED`) every `2800ms` plus a soft `6.dp` outer neon glow when [active].
 */
@Composable
fun ElectricBorderCard(
    modifier: Modifier = Modifier,
    active: Boolean = true,
    cornerRadius: Dp = 24.dp,
    containerColor: Color = TapMotionColors.FrostMist,
    cycleDurationMs: Int = 2800,
    content: @Composable BoxScope.() -> Unit
) {
    val shape: Shape = RoundedCornerShape(cornerRadius)
    val rotationState: State<Float>? = if (active) {
        val infinite = rememberInfiniteTransition(label = "electricBorder")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = cycleDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "electricSweepAngle"
        )
    } else {
        null
    }

    Box(
        modifier = modifier
            .then(
                if (active) {
                    Modifier.drawWithCache {
                        val w = size.width
                        val h = size.height
                        val cx = w * 0.5f
                        val cy = h * 0.5f
                        val cornerPx = cornerRadius.toPx()
                        val borderPx = 2.dp.toPx()
                        val glowPx = 6.dp.toPx()
                        val inset = borderPx * 0.5f
                        val rect = RectF(
                            inset,
                            inset,
                            (w - inset).coerceAtLeast(inset + 1f),
                            (h - inset).coerceAtLeast(inset + 1f)
                        )
                        val shaderMatrix = Matrix()
                        val sweepShader = SweepGradient(cx, cy, ElectricSweepArgb, null)
                        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = glowPx
                            alpha = 150
                            maskFilter = BlurMaskFilter(glowPx, BlurMaskFilter.Blur.NORMAL)
                        }
                        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = borderPx
                            alpha = 242
                        }

                        onDrawBehind {
                            if (w <= 2f || h <= 2f) return@onDrawBehind
                            val angle = rotationState?.value ?: 0f
                            shaderMatrix.setRotate(angle, cx, cy)
                            sweepShader.setLocalMatrix(shaderMatrix)
                            glowPaint.shader = sweepShader
                            corePaint.shader = sweepShader
                            drawIntoCanvas { canvas ->
                                val nc = canvas.nativeCanvas
                                nc.drawRoundRect(rect, cornerPx, cornerPx, glowPaint)
                                nc.drawRoundRect(rect, cornerPx, cornerPx, corePaint)
                            }
                        }
                    }
                } else {
                    Modifier.border(BorderStroke(1.dp, TapMotionColors.HairlineBorder), shape)
                }
            )
            .clip(shape)
            .background(containerColor),
        content = content
    )
}

private const val STAR_TRAIL_STEPS = 8

/**
 * Primary pill action button (`CircleShape`, `height = 58.dp`) traced along its perimeter by two
 * opposing comet-star nodes ([TapMotionColors.PulseCyan] clockwise &
 * [TapMotionColors.CyberElectricPurple] counter-clockwise over a `3200ms` loop).
 */
@Composable
fun StarBorderButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    badgeTint: Color = TapMotionColors.VerityCobalt,
    trailingIcon: ImageVector? = Icons.AutoMirrored.Outlined.ArrowForward,
    loopDurationMs: Int = 3200
) {
    val phaseState: State<Float>? = if (enabled) {
        val infinite = rememberInfiniteTransition(label = "starBorderComets")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = loopDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "starPhase"
        )
    } else {
        null
    }
    val contentAlpha = if (enabled) 1f else 0.48f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(58.dp)
            .shadow(
                elevation = if (enabled) 4.dp else 1.dp,
                shape = CircleShape,
                ambientColor = TapMotionColors.CyberElectricPurple.copy(alpha = 0.22f),
                spotColor = Color.Black.copy(alpha = 0.12f)
            )
            .clip(CircleShape)
            .background(
                if (enabled) TapMotionColors.PorcelainWhite
                else TapMotionColors.FrostMist.copy(alpha = 0.88f)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val inset = 1.5.dp.toPx()
                val trailStroke = 2.0.dp.toPx()
                val haloRadius = 8.5.dp.toPx()
                val coreRadius = 3.0.dp.toPx()
                val rimTopLeft = Offset(inset, inset)
                val rimSize = Size((w - inset * 2f).coerceAtLeast(1f), (h - inset * 2f).coerceAtLeast(1f))
                val rimCorner = CornerRadius((h - inset * 2f).coerceAtLeast(1f) * 0.5f)
                val rimStroke = Stroke(width = 1.dp.toPx())

                val baseTrack = TapMotionColors.HairlineBorder.copy(alpha = 0.70f)
                val cyanHalo = Brush.radialGradient(
                    colors = listOf(
                        TapMotionColors.PulseCyan.copy(alpha = 0.90f),
                        TapMotionColors.PulseCyan.copy(alpha = 0.25f),
                        Color.Transparent
                    ),
                    center = Offset.Zero,
                    radius = haloRadius
                )
                val purpleHalo = Brush.radialGradient(
                    colors = listOf(
                        TapMotionColors.CyberElectricPurple.copy(alpha = 0.90f),
                        TapMotionColors.KineticViolet.copy(alpha = 0.28f),
                        Color.Transparent
                    ),
                    center = Offset.Zero,
                    radius = haloRadius
                )

                onDrawWithContent {
                    drawContent()
                    if (!enabled || w <= 4f || h <= 4f) return@onDrawWithContent

                    // Subtle static pill rim (cached geometry + Stroke; zero onDraw allocs)
                    drawRoundRect(
                        color = baseTrack,
                        topLeft = rimTopLeft,
                        size = rimSize,
                        cornerRadius = rimCorner,
                        style = rimStroke
                    )

                    val phase = phaseState?.value ?: 0f
                    // Comet 1: PulseCyan gliding clockwise
                    var prevPt = StarPerimeterMath.pointOnStadium(w, h, inset, phase)
                    for (k in 1..STAR_TRAIL_STEPS) {
                        val pt = StarPerimeterMath.pointOnStadium(w, h, inset, phase - k * 0.015f)
                        val fade = 1f - k.toFloat() / (STAR_TRAIL_STEPS + 1)
                        drawLine(
                            color = TapMotionColors.PulseCyan.copy(alpha = 0.80f * fade * fade),
                            start = prevPt,
                            end = pt,
                            strokeWidth = trailStroke * fade.coerceAtLeast(0.35f),
                            cap = StrokeCap.Round
                        )
                        prevPt = pt
                    }
                    val cyanHead = StarPerimeterMath.pointOnStadium(w, h, inset, phase)
                    withTransform({ translate(cyanHead.x, cyanHead.y) }) {
                        drawCircle(brush = cyanHalo, radius = haloRadius, center = Offset.Zero)
                    }
                    drawCircle(color = TapMotionColors.PorcelainWhite, radius = coreRadius * 0.65f, center = cyanHead)

                    // Comet 2: Cyber-Violet gliding counter-clockwise from the opposite pole
                    val oppPhase = 0.5f - phase
                    var prevOpp = StarPerimeterMath.pointOnStadium(w, h, inset, oppPhase)
                    for (k in 1..STAR_TRAIL_STEPS) {
                        val pt = StarPerimeterMath.pointOnStadium(w, h, inset, oppPhase + k * 0.015f)
                        val fade = 1f - k.toFloat() / (STAR_TRAIL_STEPS + 1)
                        drawLine(
                            color = TapMotionColors.CyberElectricPurple.copy(alpha = 0.80f * fade * fade),
                            start = prevOpp,
                            end = pt,
                            strokeWidth = trailStroke * fade.coerceAtLeast(0.35f),
                            cap = StrokeCap.Round
                        )
                        prevOpp = pt
                    }
                    val purpleHead = StarPerimeterMath.pointOnStadium(w, h, inset, oppPhase)
                    withTransform({ translate(purpleHead.x, purpleHead.y) }) {
                        drawCircle(brush = purpleHalo, radius = haloRadius, center = Offset.Zero)
                    }
                    drawCircle(color = TapMotionColors.PorcelainWhite, radius = coreRadius * 0.65f, center = purpleHead)
                }
            }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(TapMotionColors.FrostMist),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = badgeTint.copy(alpha = contentAlpha),
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = TapMotionColors.ObsidianSlate.copy(alpha = contentAlpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = TapMotionColors.GraphiteMute.copy(alpha = contentAlpha),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (trailingIcon != null) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(TapMotionColors.FrostMist),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = trailingIcon,
                        contentDescription = null,
                        tint = TapMotionColors.ObsidianSlate.copy(alpha = contentAlpha),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
