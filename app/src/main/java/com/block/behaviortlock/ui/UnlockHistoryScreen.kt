package com.block.behaviortlock.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.EvaluatorXRay
import com.block.behaviortlock.UnlockLogEntry
import com.block.behaviortlock.ui.theme.TapMotionColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// UnlockHistoryScreen.kt — chronological history of genuine and impostor
// behavioral unlock & test verification attempts.
// ---------------------------------------------------------------------------

private val HistoryMintBg = TapMotionColors.EmeraldTint
private val HistoryMintFg = TapMotionColors.BiometricEmerald
private val HistoryWarnBg = TapMotionColors.CrimsonTint
private val HistoryWarnFg = TapMotionColors.AlertCrimson

@Composable
fun UnlockHistoryScreen(
    logs: List<UnlockLogEntry>,
    onClearHistory: () -> Unit
) {
    val formatter = remember {
        SimpleDateFormat("MMM d • HH:mm:ss", Locale.getDefault())
    }
    val genuineCount = logs.count { it.passed }
    val blockedCount = logs.size - genuineCount
    val hasAnyXRay = logs.any { it.hasXRay }
    var expandAllXRay by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "history_summary") {
            SectionCard(
                title = "Unlock History",
                subtitle = if (logs.isEmpty()) "No attempts logged yet"
                else "${logs.size} recorded attempts",
                trailing = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (hasAnyXRay) {
                            GeminiPillContainer(
                                containerColor = if (expandAllXRay) GeminiColors.PrimaryBlue.copy(alpha = 0.12f)
                                else GeminiColors.SurfacePill,
                                elevation = 0.dp,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                                modifier = Modifier.clickable { expandAllXRay = !expandAllXRay }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    TapMotionPadlockLogo(size = 15.dp)
                                    Text(
                                        text = if (expandAllXRay) "X-Ray On" else "X-Ray",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (expandAllXRay) GeminiColors.PrimaryBlue else GeminiColors.TextPrimary
                                    )
                                }
                            }
                        }
                        if (logs.isNotEmpty()) {
                            FloatingPillButton(
                                label = "Clear",
                                icon = Icons.Outlined.DeleteOutline,
                                containerColor = GeminiColors.SurfacePill,
                                onClick = onClearHistory
                            )
                        }
                    }
                }
            ) {
                if (logs.isEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(GeminiColors.SurfacePill),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.History,
                                contentDescription = null,
                                tint = GeminiColors.PrimaryBlue,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = "Lock screen unlocks, failed impostor attempts, and Test Unlock scores will appear here with timestamps.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = GeminiColors.TextSecondary
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SummaryStatBadge(
                            label = "Genuine",
                            value = "$genuineCount",
                            bg = HistoryMintBg,
                            fg = HistoryMintFg,
                            modifier = Modifier.weight(1f)
                        )
                        SummaryStatBadge(
                            label = "Rejected",
                            value = "$blockedCount",
                            bg = HistoryWarnBg,
                            fg = HistoryWarnFg,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        items(
            items = logs,
            key = { "${it.timestampMs}_${it.method}_${it.score}" }
        ) { entry ->
            UnlockLogCard(
                entry = entry,
                formattedTime = if (entry.timestampMs > 0L) {
                    formatter.format(Date(entry.timestampMs))
                } else {
                    "Unknown time"
                },
                forceExpandXRay = expandAllXRay
            )
        }
    }
}

@Composable
private fun SummaryStatBadge(
    label: String,
    value: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = fg
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg
        )
    }
}

@Composable
private fun UnlockLogCard(
    entry: UnlockLogEntry,
    formattedTime: String,
    forceExpandXRay: Boolean
) {
    val xray = remember(entry) { EvaluatorXRay.fromLogEntry(entry) }
    var userExpanded by remember(entry, forceExpandXRay) { mutableStateOf(forceExpandXRay) }
    val badgeBg = if (entry.passed) HistoryMintBg else HistoryWarnBg
    val badgeFg = if (entry.passed) HistoryMintFg else HistoryWarnFg
    val scoreText = "${entry.score.roundToInt().coerceIn(0, 100)}%"

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 2.dp,
                shape = RoundedCornerShape(22.dp),
                ambientColor = GeminiColors.PrimaryBlue.copy(alpha = 0.08f),
                spotColor = Color.Black.copy(alpha = 0.05f)
            )
            .then(
                if (xray != null) {
                    Modifier.clickable { userExpanded = !userExpanded }
                } else {
                    Modifier
                }
            ),
        shape = RoundedCornerShape(22.dp),
        color = GeminiColors.CanvasWhite.copy(alpha = 0.94f)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(badgeBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (entry.passed) {
                            Icons.Outlined.CheckCircle
                        } else {
                            Icons.Outlined.WarningAmber
                        },
                        contentDescription = null,
                        tint = badgeFg,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (entry.passed) "Genuine • ${entry.method}" else "Mismatch • ${entry.method}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = GeminiColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "$formattedTime • ${entry.preset}",
                        style = MaterialTheme.typography.bodySmall,
                        color = GeminiColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (entry.detail.isNotBlank()) {
                        Text(
                            text = entry.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = GeminiColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (xray != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(
                                        if (userExpanded) GeminiColors.PrimaryBlue.copy(alpha = 0.12f)
                                        else GeminiColors.SurfacePill
                                    )
                                    .clickable { userExpanded = !userExpanded }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                TapMotionPadlockLogo(size = 13.dp)
                                Text(
                                    text = if (userExpanded) "Hide X-Ray" else "X-Ray",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (userExpanded) GeminiColors.PrimaryBlue else GeminiColors.TextPrimary
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = scoreText,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeFg
                    )
                }
            }

            AnimatedVisibility(
                visible = userExpanded && xray != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                if (xray != null) {
                    val thresholdPercent = when {
                        entry.preset.startsWith("Strict", ignoreCase = true) -> 92
                        entry.preset.startsWith("Relaxed", ignoreCase = true) -> 75
                        else -> CountUpMath.DEFAULT_THRESHOLD
                    }
                    EvaluatorXRayCard(
                        xray = xray,
                        compact = true,
                        threshold = thresholdPercent,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                    )
                }
            }
        }
    }
}
