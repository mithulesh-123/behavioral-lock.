package com.block.behaviortlock.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ---------------------------------------------------------------------------
// TapMotionPadlockLogo.kt — Brand padlock emblem featuring a white/silver
// shackle arc, #5CB82C -> #4AA61B green body, and prominent centered black 'T'.
// Zero heap allocations inside onDrawBehind (all geometry/brushes cached).
// ---------------------------------------------------------------------------

internal object TapMotionLogoPalette {
    val BodyTopGreen = Color(0xFF5CB82C)
    val BodyMidGreen = Color(0xFF56B126)
    val BodyBottomGreen = Color(0xFF4AA61B)
    val BodyCenterHighlight = Color(0xFFA3E635)
    val BodyEdgeStroke = Color(0xFF3B8714)
    val ShackleWhite = Color(0xFFFFFFFF)
    val ShackleSilver = Color(0xFFDCE2EA)
    val ShackleRim = Color(0xFF94A3B8)
    val LetterTopBlack = Color(0xFF1A1D20)
    val LetterBottomBlack = Color(0xFF070809)
    val LetterOutline = Color(0xFFECFCCB)
}

internal fun buildPadlockShacklePath(scale: Float): Path {
    fun s(v: Float) = v * scale
    return Path().apply {
        moveTo(s(32f), s(42f))
        lineTo(s(32f), s(26f))
        arcTo(
            rect = Rect(s(32f), s(8f), s(68f), s(44f)),
            startAngleDegrees = 180f,
            sweepAngleDegrees = 180f,
            forceMoveTo = false
        )
        lineTo(s(68f), s(42f))
    }
}

internal fun buildPadlockBodyPath(scale: Float): Path {
    fun s(v: Float) = v * scale
    return Path().apply {
        moveTo(s(22f), s(45f))
        cubicTo(s(22f), s(41.5f), s(24.5f), s(39.5f), s(28f), s(39.5f))
        lineTo(s(72f), s(39.5f))
        cubicTo(s(75.5f), s(39.5f), s(78f), s(41.5f), s(78f), s(45f))
        lineTo(s(78f), s(82f))
        cubicTo(s(78f), s(87.2f), s(64.5f), s(91.5f), s(50f), s(91.5f))
        cubicTo(s(35.5f), s(91.5f), s(22f), s(87.2f), s(22f), s(82f))
        close()
    }
}

internal fun buildPadlockLetterTPath(scale: Float): Path {
    fun s(v: Float) = v * scale
    val r = s(1.4f)
    return Path().apply {
        // Bold centered 'T' inside the padlock body
        moveTo(s(35f) + r, s(49f))
        lineTo(s(65f) - r, s(49f))
        quadraticTo(s(65f), s(49f), s(65f), s(49f) + r)
        lineTo(s(65f), s(57f) - r)
        quadraticTo(s(65f), s(57f), s(65f) - r, s(57f))
        lineTo(s(54.8f), s(57f))
        lineTo(s(54.8f), s(81f) - r)
        quadraticTo(s(54.8f), s(81f), s(54.8f) - r, s(81f))
        lineTo(s(45.2f) + r, s(81f))
        quadraticTo(s(45.2f), s(81f), s(45.2f), s(81f) - r)
        lineTo(s(45.2f), s(57f))
        lineTo(s(35f) + r, s(57f))
        quadraticTo(s(35f), s(57f), s(35f), s(57f) - r)
        lineTo(s(35f), s(49f) + r)
        quadraticTo(s(35f), s(49f), s(35f) + r, s(49f))
        close()
    }
}

/**
 * Reusable vector Compose brand logo for TapMotion Lock matching the green padlock (`#5CB82C` ->
 * `#4AA61B`) with white/silver rounded shackle and prominent centered black `'T'`.
 */
@Composable
fun TapMotionPadlockLogo(
    size: Dp = 24.dp,
    modifier: Modifier = Modifier,
    contentDescriptionText: String? = null
) {
    val semMod = if (contentDescriptionText != null) {
        modifier.semantics { contentDescription = contentDescriptionText }
    } else {
        modifier
    }
    Box(
        modifier = semMod
            .size(size)
            .drawWithCache {
                val scale = (this.size.minDimension / 100f).coerceAtLeast(0.05f)
                fun s(v: Float) = v * scale

                val shacklePath = buildPadlockShacklePath(scale)
                val bodyPath = buildPadlockBodyPath(scale)
                val letterPath = buildPadlockLetterTPath(scale)

                val shackleRimStroke = Stroke(
                    width = s(9.4f),
                    cap = StrokeCap.Butt,
                    join = StrokeJoin.Round
                )
                val shackleCoreStroke = Stroke(
                    width = s(7.2f),
                    cap = StrokeCap.Butt,
                    join = StrokeJoin.Round
                )
                val bodyRimStroke = Stroke(width = s(1.1f))
                val letterOutlineStroke = Stroke(
                    width = s(2.0f),
                    join = StrokeJoin.Round
                )

                val shackleBrush = Brush.linearGradient(
                    colors = listOf(
                        TapMotionLogoPalette.ShackleWhite,
                        Color(0xFFF1F5F9),
                        TapMotionLogoPalette.ShackleSilver
                    ),
                    start = Offset(s(32f), s(8f)),
                    end = Offset(s(68f), s(42f))
                )
                val bodyBrush = Brush.linearGradient(
                    colorStops = arrayOf(
                        0.00f to TapMotionLogoPalette.BodyTopGreen,
                        0.45f to TapMotionLogoPalette.BodyMidGreen,
                        1.00f to TapMotionLogoPalette.BodyBottomGreen
                    ),
                    start = Offset(s(22f), s(39.5f)),
                    end = Offset(s(78f), s(91.5f))
                )
                val sheenBrush = Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0.00f to Color.Transparent,
                        0.50f to TapMotionLogoPalette.BodyCenterHighlight.copy(alpha = 0.28f),
                        1.00f to Color.Transparent
                    ),
                    startX = s(34f),
                    endX = s(66f)
                )
                val letterBrush = Brush.verticalGradient(
                    colors = listOf(
                        TapMotionLogoPalette.LetterTopBlack,
                        TapMotionLogoPalette.LetterBottomBlack
                    ),
                    startY = s(49f),
                    endY = s(81f)
                )
                val sheenTopLeft = Offset(s(34f), s(40f))
                val sheenSize = Size(s(32f), s(49f))
                val sheenCorner = CornerRadius(s(4f))

                onDrawBehind {
                    drawPath(
                        path = shacklePath,
                        color = TapMotionLogoPalette.ShackleRim.copy(alpha = 0.45f),
                        style = shackleRimStroke
                    )
                    drawPath(
                        path = shacklePath,
                        brush = shackleBrush,
                        style = shackleCoreStroke
                    )
                    drawPath(
                        path = bodyPath,
                        brush = bodyBrush
                    )
                    drawRoundRect(
                        brush = sheenBrush,
                        topLeft = sheenTopLeft,
                        size = sheenSize,
                        cornerRadius = sheenCorner
                    )
                    drawPath(
                        path = bodyPath,
                        color = TapMotionLogoPalette.BodyEdgeStroke.copy(alpha = 0.35f),
                        style = bodyRimStroke
                    )
                    drawPath(
                        path = letterPath,
                        color = TapMotionLogoPalette.LetterOutline.copy(alpha = 0.52f),
                        style = letterOutlineStroke
                    )
                    drawPath(
                        path = letterPath,
                        brush = letterBrush
                    )
                }
            }
    )
}
