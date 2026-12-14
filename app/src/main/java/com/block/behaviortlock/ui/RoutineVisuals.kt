package com.block.behaviortlock.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Swipe
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.DetectedEvent
import com.block.behaviortlock.PressureFusion
import com.block.behaviortlock.SegmentKind
import com.block.behaviortlock.ui.theme.TapMotionColors
import java.text.NumberFormat
import java.util.Locale

// ---------------------------------------------------------------------------
// RoutineVisuals.kt — minimalist 1.5dp stroke icons, dwell/gap metric rows,
// and timeline visualisations for detected routine actions.
// ---------------------------------------------------------------------------

/** Format milliseconds with thousands separator, e.g. `1,420ms`. */
fun formatMs(ms: Float): String {
    val rounded = ms.toInt().coerceAtLeast(0)
    return "${NumberFormat.getIntegerInstance(Locale.US).format(rounded)}ms"
}

/** Format clear dwell and gap metrics, e.g. `Dwell: 95ms • Gap: 1,420ms`. */
fun formatDwellGap(dwellMs: Float, gapMs: Float): String =
    "Dwell: ${formatMs(dwellMs)} • Gap: ${formatMs(gapMs)}"

/** Format dwell, gap, and optional effective pressure intensity for enrollment summary rows. */
fun formatDwellGapPressure(dwellMs: Float, gapMs: Float, effectivePressure: Float): String {
    val base = formatDwellGap(dwellMs, gapMs)
    return if (effectivePressure.isFinite()) {
        "$base • Pressure: ${PressureFusion.formatEffectivePressure(effectivePressure)}"
    } else {
        base
    }
}

/** The outlined icon that represents each kind of action. */
fun SegmentKind.icon(): ImageVector = when (this) {
    SegmentKind.TAP -> Icons.Outlined.TouchApp
    SegmentKind.HOLD -> Icons.Outlined.PanTool
    SegmentKind.SWIPE -> Icons.Outlined.Swipe
    SegmentKind.DRAW -> Icons.Outlined.Brush
    SegmentKind.SHAKE -> Icons.Outlined.Vibration
    SegmentKind.STRING -> Icons.Outlined.Timeline
}

/** The accent colour used for each kind of action on the timeline. */
fun SegmentKind.tint(): Color = when (this) {
    SegmentKind.TAP -> TapMotionColors.VerityCobalt
    SegmentKind.HOLD -> TapMotionColors.KineticViolet
    SegmentKind.SWIPE -> TapMotionColors.BiometricEmerald
    SegmentKind.DRAW -> TapMotionColors.KineticAmber
    SegmentKind.SHAKE -> TapMotionColors.AlertCrimson
    SegmentKind.STRING -> TapMotionColors.PulseCyan
}

/**
 * Minimalist `1.5dp` stroke icon rendered in `#1F1F1F` (or muted when dimmed)
 * for clean Gemini-style list rows and icon badges.
 */
@Composable
fun MinimalActionStrokeIcon(
    kind: SegmentKind,
    modifier: Modifier = Modifier,
    tint: Color = GeminiColors.TextPrimary,
    size: Dp = 18.dp
) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(
            width = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
        when (kind) {
            SegmentKind.TAP -> {
                drawCircle(
                    color = tint,
                    radius = w * 0.34f,
                    center = Offset(w * 0.5f, h * 0.5f),
                    style = stroke
                )
                drawCircle(
                    color = tint,
                    radius = w * 0.11f,
                    center = Offset(w * 0.5f, h * 0.5f)
                )
            }

            SegmentKind.HOLD -> {
                drawCircle(
                    color = tint,
                    radius = w * 0.38f,
                    center = Offset(w * 0.5f, h * 0.5f),
                    style = stroke
                )
                drawCircle(
                    color = tint,
                    radius = w * 0.18f,
                    center = Offset(w * 0.5f, h * 0.5f),
                    style = stroke
                )
            }

            SegmentKind.SWIPE -> {
                drawLine(
                    color = tint,
                    start = Offset(w * 0.16f, h * 0.5f),
                    end = Offset(w * 0.84f, h * 0.5f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round
                )
                val head = Path().apply {
                    moveTo(w * 0.58f, h * 0.26f)
                    lineTo(w * 0.84f, h * 0.5f)
                    lineTo(w * 0.58f, h * 0.74f)
                }
                drawPath(head, tint, style = stroke)
            }

            SegmentKind.DRAW -> {
                val wave = Path().apply {
                    moveTo(w * 0.14f, h * 0.66f)
                    cubicTo(
                        w * 0.34f, h * 0.14f,
                        w * 0.58f, h * 0.86f,
                        w * 0.86f, h * 0.34f
                    )
                }
                drawPath(wave, tint, style = stroke)
            }

            SegmentKind.SHAKE -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.34f, h * 0.16f),
                    size = Size(w * 0.32f, h * 0.68f),
                    cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.16f, h * 0.34f),
                    end = Offset(w * 0.16f, h * 0.66f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.84f, h * 0.34f),
                    end = Offset(w * 0.84f, h * 0.66f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round
                )
            }

            SegmentKind.STRING -> {
                val path = Path().apply {
                    moveTo(w * 0.14f, h * 0.72f)
                    lineTo(w * 0.42f, h * 0.28f)
                    lineTo(w * 0.64f, h * 0.66f)
                    lineTo(w * 0.86f, h * 0.26f)
                }
                drawPath(path, tint, style = stroke)
            }
        }
    }
}

/** A single minimalist circular icon badge for one action. */
@Composable
fun SegmentIconBadge(
    kind: SegmentKind,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false
) {
    val tint = if (dimmed) GeminiColors.TextSecondary.copy(alpha = 0.4f) else GeminiColors.TextPrimary
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(GeminiColors.SurfacePill),
        contentAlignment = Alignment.Center
    ) {
        MinimalActionStrokeIcon(
            kind = kind,
            tint = tint,
            size = size * 0.52f
        )
    }
}

/** A horizontal row of minimalist circular icon badges — one per action, in order. */
@Composable
fun SegmentIconRow(
    events: List<DetectedEvent>,
    modifier: Modifier = Modifier,
    iconSize: Dp = 36.dp
) {
    if (events.isEmpty()) return
    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        events.forEach { event ->
            SegmentIconBadge(event.kind, iconSize)
        }
    }
}

/**
 * Clean borderless list of detected actions with `#F0F4F9` circular badges,
 * `1.5dp` stroke `#1F1F1F` icons, and clear dwell/gap millisecond metrics.
 */
@Composable
fun RoutineMetricsList(
    events: List<DetectedEvent>,
    modifier: Modifier = Modifier
) {
    val liveRawPressure = remember(events) {
        PressureFusion.hasDynamicRawPressure(events.flatMap { it.touches })
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        events.forEachIndexed { index, event ->
            val effectivePressure = remember(event, liveRawPressure) {
                if (event.kind == SegmentKind.SHAKE) Float.NaN
                else PressureFusion.effectivePressure(event.shape, liveRawPressure)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SegmentIconBadge(event.kind, size = 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "${index + 1}. ${event.label}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = GeminiColors.TextPrimary
                    )
                    Text(
                        text = formatDwellGapPressure(
                            dwellMs = event.durationMs,
                            gapMs = event.gapBeforeMs,
                            effectivePressure = effectivePressure
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = GeminiColors.TextSecondary
                    )
                }
            }
        }
    }
}

/**
 * A timeline strip of the routine showing relative action durations and pauses.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoutineTimeline(
    events: List<DetectedEvent>,
    modifier: Modifier = Modifier
) {
    if (events.isEmpty()) return
    val total = remember_total(events)
    if (total <= 0f) return

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
        ) {
            events.forEachIndexed { index, event ->
                val gapFraction = (event.gapBeforeMs / total).coerceIn(0f, 1f)
                val actionFraction = (event.durationMs / total).coerceAtLeast(0.02f)

                if (index > 0 && gapFraction > 0.01f) {
                    Box(
                        Modifier
                            .weight(gapFraction)
                            .fillMaxHeight()
                            .padding(vertical = 4.dp)
                            .clip(CircleShape)
                            .background(GeminiColors.SurfacePill)
                    )
                }

                Box(
                    Modifier
                        .weight(actionFraction)
                        .fillMaxHeight()
                        .padding(vertical = 4.dp)
                        .clip(CircleShape)
                        .background(event.kind.tint().copy(alpha = 0.80f))
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            events.forEach { event ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(event.kind.tint())
                    )
                    Text(
                        " ${event.label} · ${formatMs(event.gapBeforeMs)}",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        color = GeminiColors.TextSecondary
                    )
                }
            }
        }
    }
}

private fun remember_total(events: List<DetectedEvent>): Float {
    val gaps = events.drop(1).sumOf { it.gapBeforeMs.toDouble() }.toFloat()
    val actions = events.sumOf { it.durationMs.toDouble() }.toFloat()
    return gaps + actions
}
