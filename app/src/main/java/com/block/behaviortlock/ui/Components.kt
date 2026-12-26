package com.block.behaviortlock.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.ui.theme.GlassCard
import com.block.behaviortlock.ui.theme.TapMotionColors
import com.block.behaviortlock.ui.theme.glassSurface

// ---------------------------------------------------------------------------
// Components.kt — Kinetic Prism on Porcelain cards, floating pill bar,
// animated pill switchers, soft pill containers, and readouts.
// ---------------------------------------------------------------------------

/** Soft frosted-mist card surface used for borderless Kinetic Prism containers. */
val GeminiSoftCardColor = TapMotionColors.FrostMist

/**
 * Floating, full-width pure-white pill action bar (`height = 60.dp`,
 * `CircleShape`, `#FFFFFF` fill, `4.dp` soft ambient shadow) paired with a
 * circular `#F0F4F9` icon badge.
 */
@Composable
fun FloatingPillActionBar(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    trailingIcon: ImageVector? = Icons.AutoMirrored.Outlined.ArrowForward,
    badgeTint: Color = GeminiColors.TextPrimary
) {
    val contentAlpha = if (enabled) 1f else 0.42f
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .glassSurface(
                shape = CircleShape,
                fillAlpha = if (enabled) 0.72f else 0.56f,
                elevation = if (enabled) 8.dp else 2.dp
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(GeminiColors.SurfacePill),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = badgeTint.copy(alpha = contentAlpha),
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    color = GeminiColors.TextPrimary.copy(alpha = contentAlpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = GeminiColors.TextSecondary.copy(alpha = contentAlpha),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (trailingIcon != null) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(GeminiColors.SurfacePill),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = trailingIcon,
                        contentDescription = null,
                        tint = GeminiColors.TextPrimary.copy(alpha = contentAlpha),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Secondary floating pill button for paired bottom actions or inline card pills.
 */
@Composable
fun FloatingPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    containerColor: Color = GeminiColors.SurfacePill,
    contentColor: Color = GeminiColors.TextPrimary,
    enabled: Boolean = true
) {
    val alpha = if (enabled) 1f else 0.42f
    val isGlassPill = containerColor == GeminiColors.CanvasWhite || containerColor == GeminiColors.SurfacePill
    Box(
        modifier = modifier
            .height(48.dp)
            .then(
                if (isGlassPill) {
                    Modifier.glassSurface(
                        shape = CircleShape,
                        fillAlpha = if (containerColor == GeminiColors.CanvasWhite) 0.72f else 0.62f,
                        elevation = if (enabled && containerColor == GeminiColors.CanvasWhite) 6.dp else 2.dp
                    )
                } else {
                    Modifier
                        .clip(CircleShape)
                        .background(containerColor)
                }
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor.copy(alpha = alpha),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor.copy(alpha = alpha),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

/**
 * Smooth sliding white pill tab switcher inside a `#F0F4F9` capsule container,
 * inspired by the Gemini `Chat | Task` pill toggle.
 */
@Composable
fun GeminiAnimatedPillSwitcher(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    if (options.isEmpty()) return
    val clampedIndex = selectedIndex.coerceIn(0, options.lastIndex)
    val outerAlpha = if (enabled) 1f else 0.48f

    BoxWithConstraints(
        modifier = modifier
            .clip(CircleShape)
            .background(GeminiColors.SurfacePill)
            .padding(4.dp)
            .height(40.dp)
    ) {
        val tabWidth = (maxWidth / options.size).coerceAtLeast(1.dp)
        val indicatorOffset by animateDpAsState(
            targetValue = tabWidth * clampedIndex,
            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
            label = "pillSwitcherOffset"
        )

        // Sliding white indicator pill
        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(tabWidth)
                .fillMaxHeight()
                .shadow(
                    elevation = 2.dp,
                    shape = CircleShape,
                    ambientColor = GeminiColors.PrimaryBlue.copy(alpha = 0.14f),
                    spotColor = Color.Black.copy(alpha = 0.08f)
                )
                .clip(CircleShape)
                .background(GeminiColors.CanvasWhite)
        )

        // Tab labels
        Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEachIndexed { index, title ->
                val isSelected = index == clampedIndex
                val textColor by animateColorAsState(
                    targetValue = (if (isSelected) GeminiColors.TextPrimary else GeminiColors.TextSecondary)
                        .copy(alpha = outerAlpha),
                    animationSpec = tween(180),
                    label = "pillTabText"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable(
                            enabled = enabled,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (index != clampedIndex) onSelect(index)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = textColor,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Reusable soft surface-tinted pill container (`#F0F4F9` or `#FFFFFF`) with
 * a subtle soft shadow.
 */
@Composable
fun GeminiPillContainer(
    modifier: Modifier = Modifier,
    containerColor: Color = GeminiColors.SurfacePill,
    shape: Shape = CircleShape,
    elevation: Dp = 2.dp,
    borderColor: Color = Color.Transparent,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit
) {
    val isDefaultGlass = containerColor == GeminiColors.CanvasWhite || containerColor == GeminiColors.SurfacePill
    Box(
        modifier = modifier
            .then(
                if (isDefaultGlass) {
                    Modifier.glassSurface(
                        shape = shape,
                        fillAlpha = if (containerColor == GeminiColors.CanvasWhite) 0.72f else 0.64f,
                        elevation = elevation.coerceAtLeast(4.dp)
                    )
                } else {
                    Modifier
                        .shadow(
                            elevation = elevation,
                            shape = shape,
                            ambientColor = GeminiColors.PrimaryBlue.copy(alpha = 0.14f),
                            spotColor = Color.Black.copy(alpha = 0.08f)
                        )
                        .clip(shape)
                        .background(containerColor)
                        .then(
                            if (borderColor != Color.Transparent) {
                                Modifier.border(1.dp, borderColor, shape)
                            } else {
                                Modifier
                            }
                        )
                }
            )
            .padding(contentPadding),
        contentAlignment = contentAlignment,
        content = content
    )
}

/** A clean frosted-glass rounded card (`24.dp` radius) used across the app. */
@Composable
fun SectionCard(
    title: String? = null,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    containerColor: Color = GeminiSoftCardColor,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(24.dp)
    if (containerColor == Color.Transparent) {
        Card(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
        ) {
            SectionCardInner(title, subtitle, trailing, content)
        }
    } else {
        GlassCard(
            modifier = modifier.fillMaxWidth(),
            cornerRadius = 24.dp,
            fillAlpha = 0.62f,
            elevation = 8.dp
        ) {
            SectionCardInner(title, subtitle, trailing, content)
        }
    }
}

@Composable
private fun SectionCardInner(
    title: String?,
    subtitle: String?,
    trailing: @Composable (() -> Unit)?,
    content: @Composable () -> Unit
) {
    Column(Modifier.padding(20.dp)) {
        if (!title.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        color = GeminiColors.TextPrimary
                    )
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = GeminiColors.TextSecondary
                        )
                    }
                }
                trailing?.invoke()
            }
            Box(Modifier.padding(top = 14.dp)) { content() }
        } else {
            content()
        }
    }
}

/** A clean borderless tappable card (`24.dp` radius) for the home menu. */
@Composable
fun ActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val alpha = if (enabled) 1f else 0.42f
    val shape = RoundedCornerShape(24.dp)
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = GeminiSoftCardColor,
            disabledContainerColor = GeminiColors.SurfacePill.copy(alpha = 0.65f)
        )
    ) {
        Column(Modifier.padding(18.dp)) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(GeminiColors.SurfacePill),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = GeminiColors.TextPrimary.copy(alpha = alpha),
                    modifier = Modifier.size(21.dp)
                )
            }
            Column(Modifier.padding(top = 14.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = GeminiColors.TextPrimary.copy(alpha = alpha)
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = GeminiColors.TextSecondary.copy(alpha = alpha),
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
}

/** An animated 0..1 progress bar used to show a factor's score. */
@Composable
fun ScoreBar(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(Motion.NORMAL, easing = FastOutSlowInEasing),
        label = "scoreBar"
    )
    Box(
        modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(CircleShape)
            .background(TapMotionColors.FrostMist)
    ) {
        Box(
            Modifier
                .fillMaxWidth(animated)
                .height(8.dp)
                .clip(CircleShape)
                .background(
                    if (color == TapMotionColors.BiometricEmerald) {
                        Brush.horizontalGradient(TapMotionColors.VerityPrismColors)
                    } else {
                        Brush.horizontalGradient(listOf(color, color))
                    }
                )
        )
    }
}

/** A pulsing dot used to show that recording is in progress. */
@Composable
fun PulsingDot(color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val scale by transition.animateFloat(
        initialValue = 0.6f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )
    Box(
        modifier
            .size((12 * scale).dp)
            .clip(CircleShape)
            .background(color)
    )
}

/** A small coloured status pill with soft surface tint. */
@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    GeminiPillContainer(
        modifier = modifier,
        containerColor = GeminiColors.SurfacePill,
        elevation = 0.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp)
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = color,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/** A labelled live readout value. */
@Composable
fun Readout(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = GeminiColors.TextSecondary
        )
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            color = GeminiColors.TextPrimary
        )
    }
}

/** A row of readouts separated by even spacing. */
@Composable
fun ReadoutRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        content = { content() }
    )
}

/** Small labelled waveform area used on the Diagnostics screen. */
@Composable
fun WaveformLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = GeminiColors.TextSecondary,
        modifier = modifier
    )
}
