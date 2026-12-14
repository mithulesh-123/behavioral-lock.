package com.block.behaviortlock.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.block.behaviortlock.ui.theme.TapMotionColors
import java.util.Locale

// ---------------------------------------------------------------------------
// TechText.kt — ReactBits-inspired TechHeroTitle and TechSectionHeader
// composables with geometric tracking, VerityCobalt -> PulseCyan accent
// underlines, and a crisp 300ms vertical clip-mask slide-up entrance.
// ---------------------------------------------------------------------------

private val TechRevealEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private const val TECH_REVEAL_DURATION_MS = 300

private val TechAccentBrush = Brush.horizontalGradient(
    colors = listOf(TapMotionColors.VerityCobalt, TapMotionColors.PulseCyan)
)

/**
 * Hero display title styled in geometric SemiBold (`28.sp`, `-0.5.sp` tracking) with a
 * `300ms` vertical clip-mask slide-up reveal and optional Cobalt->Cyan accent bar.
 */
@Composable
fun TechHeroTitle(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = TapMotionColors.ObsidianSlate,
    fontSize: TextUnit = 28.sp,
    lineHeight: TextUnit = 34.sp,
    letterSpacing: TextUnit = (-0.5).sp,
    textAlign: TextAlign = TextAlign.Start,
    showUnderline: Boolean = true,
    underlineWidth: Dp = 44.dp,
    revealProgress: Float? = null,
    maxLines: Int = 3
) {
    val autoProgress = remember(text) { Animatable(0f) }
    LaunchedEffect(text, revealProgress == null) {
        if (revealProgress == null) {
            autoProgress.snapTo(0f)
            autoProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = TECH_REVEAL_DURATION_MS, easing = TechRevealEasing)
            )
        }
    }

    val progress = (revealProgress ?: autoProgress.value).coerceIn(0f, 1f)
    val risePx = with(LocalDensity.current) { 18.dp.toPx() }
    val alignment = when (textAlign) {
        TextAlign.Center -> Alignment.CenterHorizontally
        TextAlign.End -> Alignment.End
        else -> Alignment.Start
    }

    Column(
        modifier = modifier.semantics {
            heading()
            contentDescription = text
        },
        horizontalAlignment = alignment
    ) {
        Box(modifier = Modifier.clipToBounds()) {
            Text(
                text = text,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = letterSpacing,
                fontFamily = FontFamily.SansSerif,
                color = color,
                textAlign = textAlign,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer {
                    translationY = (1f - progress) * risePx
                    alpha = progress
                }
            )
        }
        if (showUnderline) {
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .width((underlineWidth * progress).coerceAtLeast(0.dp))
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(TechAccentBrush)
            )
        }
    }
}

/**
 * Geometric uppercase section header (`+1.2.sp` tracking) paired with a subtle
 * `VerityCobalt -> PulseCyan` horizontal accent underline and `300ms` clip-mask reveal.
 */
@Composable
fun TechSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    color: Color = TapMotionColors.ObsidianSlate,
    compact: Boolean = false
) {
    val uppercaseTitle = remember(title) { title.uppercase(Locale.US) }
    val progress = remember(uppercaseTitle) { Animatable(0f) }
    LaunchedEffect(uppercaseTitle) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = TECH_REVEAL_DURATION_MS, easing = TechRevealEasing)
        )
    }

    val p = progress.value.coerceIn(0f, 1f)
    val risePx = with(LocalDensity.current) { 12.dp.toPx() }
    val barWidth = if (compact) 24.dp else 32.dp

    Column(
        modifier = modifier.semantics {
            heading()
            contentDescription = uppercaseTitle
        }
    ) {
        Box(modifier = Modifier.clipToBounds()) {
            Text(
                text = uppercaseTitle,
                fontSize = if (compact) 11.sp else 12.sp,
                lineHeight = if (compact) 15.sp else 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                fontFamily = FontFamily.SansSerif,
                color = color,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer {
                    translationY = (1f - p) * risePx
                    alpha = p
                }
            )
        }
        Spacer(modifier = Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .width((barWidth * p).coerceAtLeast(0.dp))
                .height(2.dp)
                .clip(CircleShape)
                .background(TechAccentBrush)
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TapMotionColors.GraphiteMute,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
