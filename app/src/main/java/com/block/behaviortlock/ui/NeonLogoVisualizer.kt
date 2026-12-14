package com.block.behaviortlock.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// NeonLogoVisualizer.kt — Animated TapMotion Lock Padlock 'T' splash visualizer:
//   * Pulsing emerald green ambient halo (alpha 0.28f <-> 0.52f)
//   * PathMeasure contour trace (0ms -> 850ms) across shackle + padlock body
//   * Solid green padlock (#5CB82C -> #4AA61B), white/silver shackle, and black 'T'
//     core springing in cleanly at 650ms (0.7f -> 1.0f), with zero sparkle icons.
// ---------------------------------------------------------------------------

object NeonLogoMath {
    const val HALO_MIN_ALPHA = 0.28f
    const val HALO_MAX_ALPHA = 0.52f
    const val TRACE_DURATION_MS = 850
    const val CORE_DELAY_MS = 650L
    const val CORE_START_SCALE = 0.7f

    /** Computes halo alpha inside [0.28f, 0.52f] from normalized breath cycle [0..1]. */
    fun haloAlpha(breathFraction: Float): Float {
        val f = if (breathFraction.isFinite()) breathFraction.coerceIn(0f, 1f) else 0f
        return HALO_MIN_ALPHA + (HALO_MAX_ALPHA - HALO_MIN_ALPHA) * f
    }

    /** Computes traced segment distance `[0, length]` along a contour. */
    fun segmentStop(length: Float, traceFraction: Float): Float {
        if (!length.isFinite() || length <= 0f) return 0f
        val t = if (traceFraction.isFinite()) traceFraction.coerceIn(0f, 1f) else 1f
        return length * t
    }
}

private class TracedContour(
    val fullPath: Path,
    val measure: PathMeasure,
    val segmentPath: Path
) {
    val totalLength: Float = measure.length
}

/**
 * Animated `116.dp` green padlock `'T'` splash emblem with pulsing `#5CB82C` ambient halo,
 * `PathMeasure` contour stroke reveal (`0ms -> 850ms`), and filled padlock + centered black `'T'`
 * spring reveal (`650ms`, `0.7f -> 1.0f`). Zero per-frame `onDraw` heap allocations.
 */
@Composable
fun NeonLogoVisualizer(
    modifier: Modifier = Modifier,
    logoSize: Dp = 116.dp
) {
    val traceProgress = remember { Animatable(0f) }
    val coreAlpha = remember { Animatable(0f) }
    val coreScale = remember { Animatable(NeonLogoMath.CORE_START_SCALE) }

    val infinite = rememberInfiniteTransition(label = "neonLogoHalo")
    val haloBreath = infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "haloPulse"
    )

    LaunchedEffect(Unit) {
        launch {
            traceProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = NeonLogoMath.TRACE_DURATION_MS,
                    easing = FastOutSlowInEasing
                )
            )
        }
        launch {
            delay(NeonLogoMath.CORE_DELAY_MS)
            launch {
                coreAlpha.animateTo(1f, tween(durationMillis = 240, easing = FastOutSlowInEasing))
            }
            coreScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.62f,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }
    }

    Box(
        modifier = modifier
            .size(logoSize)
            .semantics { contentDescription = "TapMotion Lock green padlock T emblem" },
        contentAlignment = Alignment.Center
    ) {
        // Layer 1 & 2: Emerald ambient halo + PathMeasure padlock contour reveal
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val scale = (size.minDimension / 100f).coerceAtLeast(0.1f)
                    fun s(v: Float) = v * scale

                    val haloCenter = Offset(s(50f), s(58f))
                    val haloRadius = s(50f).coerceAtLeast(1f)
                    val greenHalo = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to TapMotionLogoPalette.BodyTopGreen.copy(alpha = 0.72f),
                            0.48f to TapMotionLogoPalette.BodyBottomGreen.copy(alpha = 0.30f),
                            1.00f to Color.Transparent
                        ),
                        center = haloCenter,
                        radius = haloRadius
                    )

                    val contourBrush = Brush.linearGradient(
                        colors = listOf(
                            TapMotionLogoPalette.BodyCenterHighlight,
                            TapMotionLogoPalette.BodyTopGreen,
                            TapMotionLogoPalette.BodyBottomGreen
                        ),
                        start = Offset(s(22f), s(8f)),
                        end = Offset(s(78f), s(92f))
                    )
                    val coreStroke = Stroke(
                        width = 2.6.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                    val bloomStroke = Stroke(
                        width = 6.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )

                    val shacklePath = buildPadlockShacklePath(scale)
                    val bodyPath = buildPadlockBodyPath(scale)
                    val rawPaths = arrayOf(shacklePath, bodyPath)
                    val contours = Array(rawPaths.size) { idx ->
                        val p = rawPaths[idx]
                        val m = PathMeasure().apply { setPath(p, forceClosed = false) }
                        TracedContour(fullPath = p, measure = m, segmentPath = Path())
                    }

                    onDrawBehind {
                        val hAlpha = NeonLogoMath.haloAlpha(haloBreath.value)
                        drawCircle(
                            brush = greenHalo,
                            radius = haloRadius,
                            center = haloCenter,
                            alpha = hAlpha
                        )

                        val traceFrac = traceProgress.value.coerceIn(0f, 1f)
                        val outlineFade = (1f - coreAlpha.value * 0.75f).coerceIn(0.25f, 1f)
                        if (traceFrac <= 0.002f) return@onDrawBehind

                        for (i in contours.indices) {
                            val contour = contours[i]
                            if (traceFrac >= 0.999f) {
                                drawPath(
                                    path = contour.fullPath,
                                    brush = contourBrush,
                                    alpha = 0.22f * outlineFade,
                                    style = bloomStroke
                                )
                                drawPath(
                                    path = contour.fullPath,
                                    brush = contourBrush,
                                    alpha = 0.86f * outlineFade,
                                    style = coreStroke
                                )
                            } else {
                                val stop = NeonLogoMath.segmentStop(contour.totalLength, traceFrac)
                                if (stop > 0.5f) {
                                    contour.segmentPath.rewind()
                                    contour.measure.getSegment(
                                        startDistance = 0f,
                                        stopDistance = stop,
                                        destination = contour.segmentPath,
                                        startWithMoveTo = true
                                    )
                                    drawPath(
                                        path = contour.segmentPath,
                                        brush = contourBrush,
                                        alpha = 0.22f,
                                        style = bloomStroke
                                    )
                                    drawPath(
                                        path = contour.segmentPath,
                                        brush = contourBrush,
                                        alpha = 0.92f,
                                        style = coreStroke
                                    )
                                }
                            }
                        }
                    }
                }
        )

        // Layer 3: Full green padlock body + white/silver shackle + black 'T' springing in smoothly
        TapMotionPadlockLogo(
            size = logoSize,
            modifier = Modifier.graphicsLayer {
                val sc = coreScale.value
                scaleX = sc
                scaleY = sc
                alpha = coreAlpha.value
            }
        )
    }
}
