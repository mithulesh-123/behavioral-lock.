package com.block.behaviortlock.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.block.behaviortlock.ui.theme.TapMotionColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Choreographed Awwwards-inspired kinetic splash screen rendered over the
 * Cyber-Biometric aurora wash (`AuroraState.SPLASH`, `#5227FF` + `#06B6D4`).
 *
 * Timeline (`1,400ms` total):
 * - `0ms–500ms`: Centered Fingerprint Padlock emblem springs in (`0.82f -> 1.0f`)
 *   while two concentric cobalt/violet sonar waves pulse outward (`60.dp -> 170.dp`).
 * - `350ms–800ms`: Masked editorial title `"TapMotion Lock"` rises smoothly from a `20.dp` clip mask.
 * - `500ms–950ms`: Subtitle `"Not a pattern. Not a PIN. You are the key."` fades in beneath the title.
 * - `1,400ms`: Invokes [onFinished] for smart routing.
 */
@Composable
fun KineticSplashScreen(
    surface: AuroraSurface = AuroraSurface.PORCELAIN,
    onFinished: () -> Unit
) {
    val wave1Progress = remember { Animatable(0f) }
    val wave2Progress = remember { Animatable(0f) }
    val titleProgress = remember { Animatable(0f) }
    val subtitleAlpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        val outEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

        launch {
            wave1Progress.animateTo(1f, tween(durationMillis = 1050, easing = FastOutSlowInEasing))
        }
        launch {
            delay(180L)
            wave2Progress.animateTo(1f, tween(durationMillis = 1050, easing = FastOutSlowInEasing))
        }
        launch {
            delay(350L)
            titleProgress.animateTo(1f, tween(durationMillis = 450, easing = outEase))
        }
        launch {
            delay(500L)
            subtitleAlpha.animateTo(1f, tween(durationMillis = 450, easing = FastOutSlowInEasing))
        }

        delay(1450L)
        onFinished()
    }

    val titleColor = if (surface == AuroraSurface.OBSIDIAN) {
        TapMotionColors.SoftPorcelain
    } else {
        TapMotionColors.ObsidianSlate
    }
    val subtitleColor = if (surface == AuroraSurface.OBSIDIAN) {
        TapMotionColors.DarkOnSurfaceVariant
    } else {
        TapMotionColors.GraphiteMute
    }

    CyberBiometricAurora(
        state = AuroraState.SPLASH,
        surface = surface,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(220.dp)
                    .drawWithCache {
                        val minRadiusPx = 60.dp.toPx()
                        val maxRadiusPx = 170.dp.toPx()
                        val radiusSpanPx = maxRadiusPx - minRadiusPx
                        val wave1Stroke = Stroke(width = 2.dp.toPx())
                        val wave2Stroke = Stroke(width = 1.5.dp.toPx())
                        val wave1Color = TapMotionColors.VerityCobalt
                        val wave2Color = TapMotionColors.KineticViolet

                        onDrawBehind {
                            val p1 = wave1Progress.value
                            if (p1 > 0f && p1 < 1f) {
                                drawCircle(
                                    color = wave1Color.copy(alpha = 0.45f * (1f - p1)),
                                    radius = minRadiusPx + radiusSpanPx * p1,
                                    style = wave1Stroke
                                )
                            }

                            val p2 = wave2Progress.value
                            if (p2 > 0f && p2 < 1f) {
                                drawCircle(
                                    color = wave2Color.copy(alpha = 0.45f * (1f - p2)),
                                    radius = minRadiusPx + radiusSpanPx * p2,
                                    style = wave2Stroke
                                )
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                NeonLogoVisualizer(logoSize = 116.dp)
            }

            Spacer(modifier = Modifier.height(8.dp))

            TechHeroTitle(
                text = "TapMotion Lock",
                color = titleColor,
                textAlign = TextAlign.Center,
                showUnderline = true,
                revealProgress = titleProgress.value
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Not a pattern. Not a PIN. You are the key.",
                fontSize = 14.sp,
                fontWeight = FontWeight.Normal,
                color = subtitleColor,
                textAlign = TextAlign.Center,
                modifier = Modifier.graphicsLayer {
                    alpha = subtitleAlpha.value
                }
            )
        }
    }
}

/**
 * Compatibility alias forwarding to [KineticSplashScreen].
 */
@Composable
fun SplashScreen(onFinished: () -> Unit) {
    KineticSplashScreen(onFinished = onFinished)
}
