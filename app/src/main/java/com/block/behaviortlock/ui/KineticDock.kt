package com.block.behaviortlock.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.block.behaviortlock.ui.theme.TapMotionColors
import com.block.behaviortlock.ui.theme.glassSurface

// ---------------------------------------------------------------------------
// KineticDock.kt — ReactBits-inspired floating glass-porcelain navigation
// dock with 4 core destinations, spring pill highlight, and 1.12f icon lift.
// ---------------------------------------------------------------------------

enum class KineticDockDestination(
    val label: String,
    val icon: ImageVector
) {
    DASHBOARD("Dashboard", Icons.Rounded.Shield),
    ENROLLMENT("Enrollment", Icons.Rounded.Fingerprint),
    HISTORY("History", Icons.Rounded.History),
    SETTINGS("Settings", Icons.Rounded.Tune)
}

object KineticDockMath {
    const val SELECTED_ICON_SCALE = 1.12f
    const val UNSELECTED_ICON_SCALE = 1.00f

    private val HIDDEN_SCREENS = setOf(
        "RECORD",
        "TEST_UNLOCK",
        "SETUP",
        "LOCK_OVERLAY"
    )

    fun targetIconScale(isSelected: Boolean): Float =
        if (isSelected) SELECTED_ICON_SCALE else UNSELECTED_ICON_SCALE

    /**
     * Hides the floating dock during full-screen capture (enrollment takes 1..3,
     * test unlock, onboarding setup, and the live lock overlay)
     * so nothing obstructs touch capture or exposes navigation while locked.
     */
    fun shouldShowDock(screenName: String): Boolean = screenName !in HIDDEN_SCREENS
}

private val DockActiveGradient = Brush.linearGradient(
    colors = listOf(TapMotionColors.VerityCobalt, TapMotionColors.CyberElectricPurple)
)

/**
 * Floating rounded glass-porcelain capsule dock (`#FFFFFF @ 94%`, `1.dp` hairline border,
 * `6.dp` ambient shadow) respecting bottom navigation bar insets.
 */
@Composable
fun KineticDock(
    selectedDestination: KineticDockDestination,
    onSelectDestination: (KineticDockDestination) -> Unit,
    modifier: Modifier = Modifier,
    enrolledBadge: Boolean = true
) {
    val destinations = KineticDockDestination.entries
    val selectedIndex = destinations.indexOf(selectedDestination).coerceAtLeast(0)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .glassSurface(
                    shape = CircleShape,
                    fillAlpha = 0.72f,
                    elevation = 8.dp,
                    shadowTint = TapMotionColors.CyberElectricPurple
                )
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(5.dp)
            ) {
                val itemWidth = (maxWidth / destinations.size).coerceAtLeast(1.dp)
                val pillOffset by animateDpAsState(
                    targetValue = itemWidth * selectedIndex,
                    animationSpec = spring(
                        dampingRatio = 0.74f,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    label = "kineticDockPillOffset"
                )

                // Sliding spring pill highlight behind the active destination (lambda offset avoids frame recomposition)
                Box(
                    modifier = Modifier
                        .offset { IntOffset(pillOffset.roundToPx(), 0) }
                        .width(itemWidth)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(TapMotionColors.PorcelainSkyWash.copy(alpha = 0.76f))
                        .border(
                            width = 1.dp,
                            color = TapMotionColors.VerityCobalt.copy(alpha = 0.20f),
                            shape = CircleShape
                        )
                )

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    destinations.forEach { dest ->
                        val isSelected = dest == selectedDestination
                        val iconScale by animateFloatAsState(
                            targetValue = KineticDockMath.targetIconScale(isSelected),
                            animationSpec = spring(
                                dampingRatio = 0.65f,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            label = "dockIconScale_${dest.name}"
                        )
                        val interactionSource = remember { MutableInteractionSource() }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { onSelectDestination(dest) }
                                )
                                .semantics {
                                    contentDescription = dest.label
                                    selected = isSelected
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box(contentAlignment = Alignment.TopEnd) {
                                Icon(
                                    imageVector = dest.icon,
                                    contentDescription = null,
                                    tint = if (isSelected) Color.White else TapMotionColors.GraphiteMute,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .graphicsLayer {
                                            scaleX = iconScale
                                            scaleY = iconScale
                                            if (isSelected) {
                                                compositingStrategy = CompositingStrategy.Offscreen
                                            }
                                        }
                                        .then(
                                            if (isSelected) {
                                                Modifier.drawWithCache {
                                                    onDrawWithContent {
                                                        drawContent()
                                                        drawRect(
                                                            brush = DockActiveGradient,
                                                            blendMode = BlendMode.SrcAtop
                                                        )
                                                    }
                                                }
                                            } else {
                                                Modifier
                                            }
                                        )
                                )
                                if (dest == KineticDockDestination.ENROLLMENT && !enrolledBadge) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 1.dp, end = 0.dp)
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(TapMotionColors.KineticAmber)
                                    )
                                }
                            }

                            AnimatedVisibility(
                                visible = isSelected,
                                enter = fadeIn(tween(180)) + expandVertically(tween(180)),
                                exit = fadeOut(tween(140)) + shrinkVertically(tween(140))
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = dest.label,
                                        fontSize = 10.5.sp,
                                        lineHeight = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TapMotionColors.CobaltDeepText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
