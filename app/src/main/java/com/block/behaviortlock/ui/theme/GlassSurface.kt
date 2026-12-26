package com.block.behaviortlock.ui.theme

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ---------------------------------------------------------------------------
// GlassSurface.kt — High-contrast frosted-porcelain glassmorphism helpers for
// TapMotion Lock ("Kinetic Prism on Porcelain").
// ---------------------------------------------------------------------------

private val SpecularGlassBorderBrush = Brush.linearGradient(
    colors = listOf(
        Color.White.copy(alpha = 0.85f),
        TapMotionColors.HairlineBorder.copy(alpha = 0.35f)
    )
)

/**
 * Applies translucent frosted-porcelain glassmorphism (`Color.White @ fillAlpha`),
 * a crisp `1.dp` top-left-to-bottom-right specular border, and a soft ambient shadow
 * without blurring child text/icons.
 */
fun Modifier.glassSurface(
    cornerRadius: Dp = 24.dp,
    shape: Shape = RoundedCornerShape(cornerRadius),
    fillAlpha: Float = 0.62f,
    elevation: Dp = 8.dp,
    shadowTint: Color = TapMotionColors.VerityCobalt,
    tintColor: Color = TapMotionColors.PorcelainWhite
): Modifier = this
    .shadow(
        elevation = elevation,
        shape = shape,
        ambientColor = shadowTint.copy(alpha = 0.14f),
        spotColor = Color.Black.copy(alpha = 0.08f)
    )
    .clip(shape)
    .background(tintColor.copy(alpha = fillAlpha))
    .border(width = 1.dp, brush = SpecularGlassBorderBrush, shape = shape)

/**
 * Reusable layered frosted-glass card container. On Android 12+ (API 31+), applies
 * hardware-accelerated `RenderEffect.createBlurEffect` strictly to an isolated background
 * sheen layer behind [content] (never blurring foreground text), with a clean
 * translucent gradient fallback on older API levels.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    shape: Shape = RoundedCornerShape(cornerRadius),
    fillAlpha: Float = 0.62f,
    elevation: Dp = 8.dp,
    blurRadius: Dp = 14.dp,
    shadowTint: Color = TapMotionColors.VerityCobalt,
    content: @Composable BoxScope.() -> Unit
) {
    val blurPx = with(LocalDensity.current) { blurRadius.toPx() }
    Box(
        modifier = modifier.glassSurface(
            cornerRadius = cornerRadius,
            shape = shape,
            fillAlpha = fillAlpha,
            elevation = elevation,
            shadowTint = shadowTint
        )
    ) {
        if (blurPx > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        renderEffect = RenderEffect
                            .createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                            .asComposeRenderEffect()
                    }
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.24f),
                                TapMotionColors.FrostMist.copy(alpha = 0.14f)
                            )
                        )
                    )
            )
        }
        content()
    }
}
