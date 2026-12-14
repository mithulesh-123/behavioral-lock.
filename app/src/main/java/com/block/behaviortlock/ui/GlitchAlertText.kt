package com.block.behaviortlock.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.LockHaptics
import com.block.behaviortlock.ui.theme.TapMotionColors

// ---------------------------------------------------------------------------
// GlitchAlertText.kt — Controlled ReactBits-inspired 450ms chromatic RGB
// split & micro-jitter burst that settles cleanly into crisp readable text.
// ---------------------------------------------------------------------------

object GlitchMath {
    const val BURST_DURATION_MS = 450L
    const val STEP_INTERVAL_MS = 40L
    const val ABERRATION_ALPHA = 0.55f
    const val CYAN_SHIFT_X_DP = -3f
    const val CYAN_SHIFT_Y_DP = 1f
    const val CRIMSON_SHIFT_X_DP = 3f
    const val CRIMSON_SHIFT_Y_DP = -1f
    const val FOREGROUND_JITTER_DP = 4f

    /**
     * Computes foreground horizontal micro-jitter (in `dp`) at [elapsedMs]:
     * fires 3 rapid `±4.dp` steps at `40ms` intervals (`0ms`, `40ms`, `80ms`), decays smoothly,
     * and settles strictly to `0f` by [BURST_DURATION_MS] (`450ms`).
     */
    fun foregroundShiftDp(elapsedMs: Long): Float {
        if (elapsedMs < 0L || elapsedMs >= BURST_DURATION_MS) return 0f
        return when ((elapsedMs / STEP_INTERVAL_MS).toInt()) {
            0 -> -FOREGROUND_JITTER_DP
            1 -> FOREGROUND_JITTER_DP
            2 -> -FOREGROUND_JITTER_DP
            3 -> 2.0f
            4 -> -1.0f
            else -> 0f
        }
    }

    /**
     * Computes chromatic aberration layer alpha (`0f..0.55f`), holding full `55%` intensity
     * during the glitch window and fading cleanly to `0f` by `450ms`.
     */
    fun aberrationAlpha(elapsedMs: Long): Float {
        if (elapsedMs < 0L || elapsedMs >= BURST_DURATION_MS) return 0f
        val fadeStartMs = 250L
        if (elapsedMs <= fadeStartMs) return ABERRATION_ALPHA
        val frac = ((elapsedMs - fadeStartMs).toFloat() / (BURST_DURATION_MS - fadeStartMs).toFloat())
            .coerceIn(0f, 1f)
        return ABERRATION_ALPHA * (1f - frac)
    }

    /** Chromatic RGB offset multiplier (`1f` -> `0f`) settling layers cleanly back to alignment. */
    fun chromaticOffsetScale(elapsedMs: Long): Float {
        if (elapsedMs < 0L || elapsedMs >= BURST_DURATION_MS) return 0f
        val t = (elapsedMs.toFloat() / BURST_DURATION_MS.toFloat()).coerceIn(0f, 1f)
        return (1f - t * t).coerceIn(0f, 1f)
    }
}

/**
 * Controlled `450ms` 3-layer chromatic aberration glitch burst:
 * - Layer 1: [TapMotionColors.PulseCyan] (`#06B6D4`) shifted `(-3.dp, +1.dp)` at `55%` alpha
 * - Layer 2: [TapMotionColors.AlertCrimson] (`#EF4444`) shifted `(+3.dp, -1.dp)` at `55%` alpha
 * - Layer 3: Sharp foreground text executing 3 rapid `±4.dp` steps at `40ms` before settling static
 */
@Composable
fun GlitchAlertText(
    text: String,
    modifier: Modifier = Modifier,
    foregroundColor: Color = TapMotionColors.AlertCrimson,
    style: TextStyle = LocalTextStyle.current,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    animationKey: Any? = text,
    triggerHaptic: Boolean = true
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val cyanX = with(density) { GlitchMath.CYAN_SHIFT_X_DP.dp.toPx() }
    val cyanY = with(density) { GlitchMath.CYAN_SHIFT_Y_DP.dp.toPx() }
    val crimsonX = with(density) { GlitchMath.CRIMSON_SHIFT_X_DP.dp.toPx() }
    val crimsonY = with(density) { GlitchMath.CRIMSON_SHIFT_Y_DP.dp.toPx() }

    val elapsedMsState = remember(animationKey) { mutableLongStateOf(0L) }

    LaunchedEffect(animationKey) {
        if (triggerHaptic) {
            LockHaptics.rejectDoubleBuzz(view)
        }
        elapsedMsState.longValue = 0L
        var startNanos = 0L
        while (true) {
            var finished = false
            withFrameNanos { nowNanos ->
                if (startNanos == 0L) startNanos = nowNanos
                val ms = ((nowNanos - startNanos) / 1_000_000L).coerceAtLeast(0L)
                elapsedMsState.longValue = ms
                if (ms >= GlitchMath.BURST_DURATION_MS) {
                    finished = true
                }
            }
            if (finished) break
        }
    }

    Box(
        modifier = modifier.semantics { contentDescription = text },
        contentAlignment = Alignment.Center
    ) {
        // Layer 1: Cyan chromatic split (-3.dp X, +1.dp Y @ 55% alpha during burst)
        Text(
            text = text,
            color = TapMotionColors.PulseCyan,
            style = style,
            fontWeight = fontWeight,
            textAlign = textAlign,
            modifier = Modifier
                .clearAndSetSemantics {}
                .graphicsLayer {
                    val ms = elapsedMsState.longValue
                    val a = GlitchMath.aberrationAlpha(ms)
                    val sc = GlitchMath.chromaticOffsetScale(ms)
                    alpha = a
                    translationX = cyanX * sc
                    translationY = cyanY * sc
                }
        )

        // Layer 2: Crimson chromatic split (+3.dp X, -1.dp Y @ 55% alpha during burst)
        Text(
            text = text,
            color = TapMotionColors.AlertCrimson,
            style = style,
            fontWeight = fontWeight,
            textAlign = textAlign,
            modifier = Modifier
                .clearAndSetSemantics {}
                .graphicsLayer {
                    val ms = elapsedMsState.longValue
                    val a = GlitchMath.aberrationAlpha(ms)
                    val sc = GlitchMath.chromaticOffsetScale(ms)
                    alpha = a
                    translationX = crimsonX * sc
                    translationY = crimsonY * sc
                }
        )

        // Layer 3: Sharp foreground with ±4.dp 40ms micro-jitter settling crisp after 450ms
        Text(
            text = text,
            color = foregroundColor,
            style = style,
            fontWeight = fontWeight,
            textAlign = textAlign,
            modifier = Modifier
                .clearAndSetSemantics {}
                .graphicsLayer {
                    val shiftDp = GlitchMath.foregroundShiftDp(elapsedMsState.longValue)
                    translationX = shiftDp * this.density
                }
        )
    }
}
