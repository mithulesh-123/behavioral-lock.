package com.block.behaviortlock.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.block.behaviortlock.ui.theme.TapMotionColors
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// CountUpScoreText.kt — ReactBits-inspired smooth eased tabular counter
// (`0 -> targetScore` over 900ms using FastOutSlowInEasing) with dynamic
// ObsidianSlate -> BiometricEmerald / AlertCrimson color interpolation.
// ---------------------------------------------------------------------------

object CountUpMath {
    const val DEFAULT_DURATION_MS = 900
    const val DEFAULT_THRESHOLD = 85

    /** Computes current integer step along `[0, targetScore]` for progress fraction in `[0, 1]`. */
    fun displayValue(targetScore: Int, fraction: Float): Int {
        val clampedTarget = targetScore.coerceIn(0, 100)
        val f = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 1f
        return (clampedTarget * f).roundToInt().coerceIn(0, clampedTarget)
    }

    /** True when rounded score meets or exceeds [threshold]. */
    fun isMatch(targetScore: Int, threshold: Int = DEFAULT_THRESHOLD): Boolean =
        targetScore.coerceIn(0, 100) >= threshold.coerceIn(0, 100)
}

/**
 * Animated percentage counter counting smoothly from `0` to [targetScore] over `900ms`
 * (`FastOutSlowInEasing`) using tabular numerals (`tnum`) to eliminate horizontal jitter.
 * Color interpolates smoothly from [TapMotionColors.ObsidianSlate] (`#0F172A`) to
 * [TapMotionColors.BiometricEmerald] (`#10B981`) when `targetScore >= threshold`, or
 * [TapMotionColors.AlertCrimson] (`#EF4444`) otherwise.
 */
@Composable
fun CountUpScoreText(
    targetScore: Int,
    modifier: Modifier = Modifier,
    threshold: Int = CountUpMath.DEFAULT_THRESHOLD,
    prefix: String = "",
    suffix: String = "%",
    durationMs: Int = CountUpMath.DEFAULT_DURATION_MS,
    animationKey: Any? = targetScore,
    style: TextStyle = LocalTextStyle.current,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = 1
) {
    val clampedTarget = targetScore.coerceIn(0, 100)
    val progress = remember(animationKey, clampedTarget) { Animatable(0f) }

    LaunchedEffect(animationKey, clampedTarget) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing)
        )
    }

    val frac = progress.value.coerceIn(0f, 1f)
    val shownScore = CountUpMath.displayValue(clampedTarget, frac)
    val resolvedColor: Color = if (CountUpMath.isMatch(clampedTarget, threshold)) {
        TapMotionColors.BiometricEmerald
    } else {
        TapMotionColors.AlertCrimson
    }
    val interpolatedColor = lerpColor(TapMotionColors.ObsidianSlate, resolvedColor, frac)

    Text(
        text = "$prefix$shownScore$suffix",
        modifier = modifier,
        color = interpolatedColor,
        fontWeight = fontWeight,
        textAlign = textAlign,
        maxLines = maxLines,
        style = style.copy(fontFeatureSettings = "tnum")
    )
}
