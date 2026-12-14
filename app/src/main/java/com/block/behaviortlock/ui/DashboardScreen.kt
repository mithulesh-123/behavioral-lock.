package com.block.behaviortlock.ui

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.block.behaviortlock.AdminReceiver
import com.block.behaviortlock.DashboardUiState
import com.block.behaviortlock.LockOverlay
import com.block.behaviortlock.LockService
import com.block.behaviortlock.Recorder
import com.block.behaviortlock.dashboardChipLabel
import com.block.behaviortlock.ui.theme.TapMotionColors

// ---------------------------------------------------------------------------
// DashboardScreen.kt — Kinetic Prism Home / Main Control Hub.
//
// Reactive UI backed by StateFlow (`DashboardUiState`) over
// `GeminiAuroraWashBackground(AuroraState.IDLE)`.
// ---------------------------------------------------------------------------

private val MintFill = TapMotionColors.EmeraldTint
private val MintText = TapMotionColors.BiometricEmerald
private val AmberFill = TapMotionColors.AmberTint
private val AmberText = TapMotionColors.AmberDeepText

@Composable
fun DashboardScreen(
    state: DashboardUiState,
    recorder: Recorder,
    onToggleLock: (Boolean) -> Unit,
    onEnroll: () -> Unit,
    onDeleteProfile: () -> Unit = {},
    onTestUnlock: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenDeviceStatus: () -> Unit,
    onRefreshThreatContext: () -> Unit = {}
) {
    val context = LocalContext.current

    var overlayGranted by remember { mutableStateOf(LockOverlay.canDraw(context)) }
    var adminActive by remember { mutableStateOf(AdminReceiver.isAdminActive(context)) }
    var batteryUnrestricted by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }

    LifecycleResumeEffect(Unit) {
        overlayGranted = LockOverlay.canDraw(context)
        adminActive = AdminReceiver.isAdminActive(context)
        batteryUnrestricted = isIgnoringBatteryOptimizations(context)
        onRefreshThreatContext()
        onPauseOrDispose { }
    }

    KineticTouchEffectsLayer(
        modifier = Modifier.fillMaxSize(),
        observePointerEvents = true
    ) {
        val navBottomPadding = WindowInsets.safeDrawing
            .only(WindowInsetsSides.Bottom)
            .asPaddingValues()
            .calculateBottomPadding()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        ) {
            DashboardTopHeader()

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 6.dp,
                    end = 16.dp,
                    bottom = 114.dp + navBottomPadding
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item(key = "hero_control_hub") {
                    HeroLockControlHubCard(
                        state = state,
                        overlayGranted = overlayGranted,
                        onToggleLock = onToggleLock,
                        onTestUnlock = onTestUnlock,
                        onTestLockNow = {
                            if (overlayGranted) {
                                LockService.showLockNow(context)
                            } else {
                                launchOverlayPermission(context)
                            }
                        }
                    )
                }

                item(key = "behavioral_profile") {
                    BehavioralProfileStatusCard(
                        state = state,
                        onReEnroll = onEnroll,
                        onDeleteProfile = onDeleteProfile,
                        onOpenSettings = onOpenSettings
                    )
                }

                item(key = "readiness_strip") {
                    SensorAndPermissionReadinessStrip(
                        hasAccelerometer = recorder.hasAccelerometer,
                        hasGyroscope = recorder.hasGyroscope,
                        overlayGranted = overlayGranted,
                        adminGranted = adminActive,
                        batteryUnrestricted = batteryUnrestricted,
                        onSensorsClick = onOpenDiagnostics,
                        onOverlayClick = {
                            if (overlayGranted) onOpenDeviceStatus()
                            else launchOverlayPermission(context)
                        },
                        onAdminClick = {
                            if (adminActive) onOpenDeviceStatus()
                            else launchDeviceAdminPrompt(context)
                        },
                        onBatteryClick = {
                            if (batteryUnrestricted) onOpenDeviceStatus()
                            else launchBatteryOptimizationSettings(context)
                        },
                        onOpenDeviceStatus = onOpenDeviceStatus
                    )
                }
            }
        }
    }
}

@Composable
private fun DashboardTopHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .shadow(
                        elevation = 2.dp,
                        shape = CircleShape,
                        ambientColor = TapMotionLogoPalette.BodyTopGreen.copy(alpha = 0.18f),
                        spotColor = Color.Black.copy(alpha = 0.08f)
                    )
                    .clip(CircleShape)
                    .background(GeminiColors.CanvasWhite),
                contentAlignment = Alignment.Center
            ) {
                TapMotionPadlockLogo(size = 24.dp)
            }
            TechHeroTitle(
                text = "TapMotion Lock",
                fontSize = 20.sp,
                lineHeight = 24.sp,
                showUnderline = false,
                color = GeminiColors.TextPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun HeroLockControlHubCard(
    state: DashboardUiState,
    overlayGranted: Boolean,
    onToggleLock: (Boolean) -> Unit,
    onTestUnlock: () -> Unit,
    onTestLockNow: () -> Unit
) {
    val activeShieldBrush = remember {
        Brush.linearGradient(colors = TapMotionColors.VerityPrismColors)
    }
    val inactiveShieldBrush = remember {
        Brush.linearGradient(
            colors = listOf(GeminiColors.SurfacePill, GeminiColors.SurfacePill)
        )
    }
    val iconTint by animateColorAsState(
        targetValue = if (state.lockEnabled) GeminiColors.CanvasWhite else GeminiColors.TextSecondary,
        animationSpec = tween(durationMillis = 260),
        label = "heroShieldTint"
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 4.dp,
                shape = RoundedCornerShape(28.dp),
                ambientColor = GeminiColors.PrimaryBlue.copy(alpha = 0.12f),
                spotColor = Color.Black.copy(alpha = 0.08f)
            ),
        shape = RoundedCornerShape(28.dp),
        color = GeminiColors.CanvasWhite.copy(alpha = 0.92f)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(
                            if (state.lockEnabled) activeShieldBrush else inactiveShieldBrush
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = state.lockEnabled,
                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                        label = "verityShieldState"
                    ) { enabled ->
                        Icon(
                            imageVector = Icons.Outlined.Shield,
                            contentDescription = if (enabled) "Protection Active" else "Protection Off",
                            tint = iconTint,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (state.lockEnabled) "Protection Active" else "Protection Paused",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = GeminiColors.TextPrimary
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (state.lockEnabled) {
                            "Protects device when screen turns off"
                        } else {
                            "Tap to enable behavioral screen protection"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = GeminiColors.TextSecondary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(TapMotionColors.FrostMist)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = TapMotionColors.VerityCobalt,
                            modifier = Modifier.size(13.dp)
                        )
                        DecryptedStatusText(
                            text = "AES-256 ENCRYPTED",
                            color = TapMotionColors.CobaltDeepText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            GeminiAnimatedPillSwitcher(
                options = listOf("Active", "Off"),
                selectedIndex = if (state.lockEnabled) 0 else 1,
                enabled = state.lockEnabled || state.routineUsable,
                onSelect = { idx -> onToggleLock(idx == 0) },
                modifier = Modifier.fillMaxWidth()
            )

            if (state.routineUsable) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (!overlayGranted) {
                            "Grant overlay permission to display lock"
                        } else {
                            "Ready for instant screen lock check"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (!overlayGranted) AmberText else GeminiColors.TextSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FloatingPillButton(
                            label = "Test Unlock",
                            icon = Icons.Outlined.PlayArrow,
                            containerColor = GeminiColors.PrimaryTint,
                            contentColor = TapMotionColors.CobaltDeepText,
                            onClick = onTestUnlock,
                            modifier = Modifier.weight(1f)
                        )
                        FloatingPillButton(
                            label = "Test Lock Now",
                            icon = Icons.Outlined.Lock,
                            containerColor = GeminiColors.SurfacePill,
                            onClick = onTestLockNow,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else if (state.routineProblem != null) {
                Text(
                    text = state.routineProblem,
                    style = MaterialTheme.typography.bodySmall,
                    color = AmberText
                )
            }
        }
    }
}

@Composable
private fun BehavioralProfileStatusCard(
    state: DashboardUiState,
    onReEnroll: () -> Unit,
    onDeleteProfile: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = GeminiSoftCardColor
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TechSectionHeader(
                    title = "BEHAVIORAL PROFILE",
                    modifier = Modifier.weight(1f)
                )

                val badgeBg = if (state.enrolled) MintFill else AmberFill
                val badgeText = if (state.enrolled) MintText else AmberText
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = if (state.enrolled) {
                            "Enrolled • ${state.takeCount}/${state.maxTakes} Takes"
                        } else {
                            "Not Enrolled"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeText
                    )
                }
            }

            AnimatedContent(
                targetState = state.enrolled,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                label = "profileCardBody"
            ) { isEnrolled ->
                if (!isEnrolled) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Record 3 consistent takes of your tap, swipe, draw, or motion routine to activate personalized protection.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = GeminiColors.TextSecondary
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (state.enrolledEvents.isNotEmpty()) {
                            SegmentIconRow(
                                events = state.enrolledEvents,
                                iconSize = 34.dp
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ProfileMetricLine(
                                label = "Actions",
                                value = state.actionSummary.ifBlank { "${state.enrolledEvents.size} Actions" }
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "Baseline Rhythm",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = GeminiColors.TextSecondary
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    RhythmMetricPill(
                                        text = "Dwell: ${formatMs(state.avgDwellMs)}",
                                        modifier = Modifier.weight(1f)
                                    )
                                    RhythmMetricPill(
                                        text = "Gap: ${formatMs(state.avgGapMs)}",
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            ProfileMetricLine(
                                label = "Posture Mode",
                                value = state.postureLabel,
                                valueColor = if (state.hasEnrolledHold) GeminiColors.TextPrimary else AmberText
                            )
                        }
                    }
                }
            }

            val presetBg = if (state.elevatedByUsbDebugging) AmberFill else GeminiColors.SurfacePill
            val presetFg = if (state.elevatedByUsbDebugging) AmberText else GeminiColors.TextPrimary

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(CircleShape)
                        .background(presetBg)
                        .clickable(onClick = onOpenSettings)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (state.elevatedByUsbDebugging) {
                                Icons.Outlined.WarningAmber
                            } else {
                                Icons.Outlined.Tune
                            },
                            contentDescription = null,
                            tint = if (state.elevatedByUsbDebugging) AmberText else GeminiColors.PrimaryBlue,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (state.elevatedByUsbDebugging) {
                                "Strict 92% • USB Debugging Active"
                            } else {
                                state.securityPreset.dashboardChipLabel()
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = presetFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (!state.enrolled) {
                    Spacer(modifier = Modifier.width(10.dp))
                    FloatingPillButton(
                        label = "Enroll",
                        icon = Icons.Outlined.Fingerprint,
                        containerColor = GeminiColors.CanvasWhite,
                        onClick = onReEnroll
                    )
                }
            }

            if (state.enrolled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FloatingPillButton(
                        label = "Delete Profile",
                        icon = Icons.Outlined.DeleteOutline,
                        containerColor = TapMotionColors.CrimsonTint,
                        contentColor = TapMotionColors.AlertCrimson,
                        onClick = onDeleteProfile,
                        modifier = Modifier.weight(1f)
                    )
                    FloatingPillButton(
                        label = "Re-enroll",
                        icon = Icons.Outlined.Refresh,
                        containerColor = GeminiColors.CanvasWhite,
                        onClick = onReEnroll,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun RhythmMetricPill(
    text: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(GeminiColors.CanvasWhite.copy(alpha = 0.88f))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = GeminiColors.TextPrimary,
            softWrap = true
        )
    }
}

@Composable
private fun ProfileMetricLine(
    label: String,
    value: String,
    valueColor: Color = GeminiColors.TextPrimary
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = GeminiColors.TextSecondary
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            textAlign = TextAlign.End,
            softWrap = true,
            modifier = Modifier.weight(1f)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SensorAndPermissionReadinessStrip(
    hasAccelerometer: Boolean,
    hasGyroscope: Boolean,
    overlayGranted: Boolean,
    adminGranted: Boolean,
    batteryUnrestricted: Boolean,
    onSensorsClick: () -> Unit,
    onOverlayClick: () -> Unit,
    onAdminClick: () -> Unit,
    onBatteryClick: () -> Unit,
    onOpenDeviceStatus: () -> Unit
) {
    val imuReady = hasAccelerometer && hasGyroscope
    val sensorLabel = when {
        imuReady -> "6-Axis IMU + Touch Ready"
        hasAccelerometer -> "Accelerometer Ready • No Gyroscope"
        else -> "IMU Sensors Unavailable"
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 2.dp,
                shape = RoundedCornerShape(24.dp),
                ambientColor = GeminiColors.PrimaryBlue.copy(alpha = 0.08f),
                spotColor = Color.Black.copy(alpha = 0.05f)
            ),
        shape = RoundedCornerShape(24.dp),
        color = GeminiColors.CanvasWhite.copy(alpha = 0.92f)
    ) {
        Column(
            modifier = Modifier.padding(start = 18.dp, top = 18.dp, end = 18.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TechSectionHeader(
                    title = "SYSTEM READINESS",
                    compact = true,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Device Status",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = GeminiColors.PrimaryBlue,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onOpenDeviceStatus)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // Sensors pill row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (imuReady) MintFill.copy(alpha = 0.72f) else AmberFill)
                    .clickable(onClick = onSensorsClick)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (imuReady) Icons.Outlined.Sensors else Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = if (imuReady) MintText else AmberText,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Sensors: $sensorLabel",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (imuReady) MintText else AmberText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Permissions strip
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReadinessChip(
                    label = "Overlay",
                    ready = overlayGranted,
                    onClick = onOverlayClick
                )
                ReadinessChip(
                    label = "Device Admin",
                    ready = adminGranted,
                    onClick = onAdminClick
                )
                ReadinessChip(
                    label = "Battery Unrestricted",
                    ready = batteryUnrestricted,
                    onClick = onBatteryClick
                )
            }
        }
    }
}

@Composable
private fun ReadinessChip(
    label: String,
    ready: Boolean,
    onClick: () -> Unit
) {
    val bg = if (ready) MintFill else AmberFill
    val fg = if (ready) MintText else AmberText
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = if (ready) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
            contentDescription = if (ready) "$label ready" else "$label needs attention",
            tint = fg,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1
        )
    }
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

private fun launchOverlayPermission(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}")
    )
    runCatching { context.startActivity(intent) }
}

private fun launchDeviceAdminPrompt(context: Context) {
    val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
        putExtra(
            DevicePolicyManager.EXTRA_DEVICE_ADMIN,
            ComponentName(context, AdminReceiver::class.java)
        )
    }
    runCatching { context.startActivity(intent) }
}

private fun launchBatteryOptimizationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    runCatching { context.startActivity(intent) }
}
