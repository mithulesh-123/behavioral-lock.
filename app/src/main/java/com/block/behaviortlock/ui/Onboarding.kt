package com.block.behaviortlock.ui

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.block.behaviortlock.AdminReceiver
import com.block.behaviortlock.LockOverlay
import com.block.behaviortlock.ui.theme.TapMotionColors

// ---------------------------------------------------------------------------
// Onboarding.kt — Awwwards-inspired editorial welcome & permission walkthrough
// matching the Gemini light-aurora visual language.
//
// Collects overlay and optional device-admin permissions with live resume checks,
// while always keeping "Skip" available so the user is never blocked.
// ---------------------------------------------------------------------------

private const val WELCOME_STEPS = 3

@Composable
fun AwwwardsWelcomeScreen(
    onFinished: () -> Unit,
    onRecordRoutine: () -> Unit
) {
    val context = LocalContext.current
    var step by remember { mutableIntStateOf(0) }

    // Re-read permission state whenever the user returns from Android Settings.
    var overlayGranted by remember { mutableStateOf(LockOverlay.canDraw(context)) }
    var adminGranted by remember { mutableStateOf(AdminReceiver.isAdminActive(context)) }
    LifecycleResumeEffect(Unit) {
        overlayGranted = LockOverlay.canDraw(context)
        adminGranted = AdminReceiver.isAdminActive(context)
        onPauseOrDispose { }
    }

    val lastStep = step == WELCOME_STEPS - 1
    val stepEase = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }

    GeminiAuroraWashBackground(
        state = AuroraState.IDLE,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(top = 18.dp, bottom = 20.dp)
        ) {
            // ---- Top editorial header: pill progress indicators + skip ----
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(WELCOME_STEPS) { index ->
                        val isCurrent = index == step
                        val isCompleted = index < step
                        val pillWidth by animateDpAsState(
                            targetValue = if (isCurrent) 28.dp else 8.dp,
                            animationSpec = tween(durationMillis = 280, easing = stepEase),
                            label = "welcomeStepPillWidth"
                        )
                        Box(
                            modifier = Modifier
                                .width(pillWidth)
                                .height(8.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isCurrent || isCompleted -> GeminiColors.PrimaryBlue
                                        else -> GeminiColors.SurfacePill
                                    }
                                )
                        )
                    }
                }

                TextButton(onClick = onFinished) {
                    Text(
                        text = if (lastStep) "Done" else "Skip for now",
                        style = MaterialTheme.typography.labelLarge,
                        color = GeminiColors.TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // ---- Animated step body ----
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        (fadeIn(tween(260, easing = stepEase)) +
                            slideInVertically(tween(260, easing = stepEase)) { it / 16 }) togetherWith
                            (fadeOut(tween(180)) +
                                slideOutVertically(tween(180)) { -it / 16 })
                    },
                    label = "awwwardsWelcomeStep"
                ) { activeStep ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        when (activeStep) {
                            0 -> EditorialWelcomeStep()
                            1 -> WelcomePermissionStep(
                                overlayGranted = overlayGranted,
                                adminGranted = adminGranted,
                                onGrantOverlay = {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                },
                                onGrantAdmin = {
                                    context.startActivity(
                                        Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                                            putExtra(
                                                DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                                                ComponentName(context, AdminReceiver::class.java)
                                            )
                                        }
                                    )
                                }
                            )
                            else -> WelcomeReadyStep(overlayGranted = overlayGranted)
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }

            if (step == 1 && !overlayGranted) {
                Text(
                    text = "Grant \"Display over other apps\" to continue — the lock overlay cannot appear without it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GeminiColors.ErrorRed,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }

            // ---- Bottom floating pill navigation ----
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val canAdvance = step != 1 || overlayGranted
                if (lastStep) {
                    StarBorderButton(
                        label = "Create My Behavioral Key",
                        subtitle = "Enroll 3 consistent takes",
                        icon = Icons.Outlined.Fingerprint,
                        badgeTint = TapMotionColors.CyberElectricPurple,
                        enabled = canAdvance,
                        onClick = onRecordRoutine
                    )
                } else {
                    FloatingPillActionBar(
                        label = if (step == 1 && !overlayGranted) "Grant overlay to continue" else "Continue",
                        icon = Icons.AutoMirrored.Outlined.ArrowForward,
                        badgeTint = if (canAdvance) GeminiColors.PrimaryBlue else GeminiColors.TextSecondary,
                        enabled = canAdvance,
                        onClick = { step += 1 }
                    )
                }

                if (step > 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FloatingPillButton(
                            label = "Back",
                            icon = Icons.AutoMirrored.Outlined.ArrowBack,
                            containerColor = GeminiColors.SurfacePill,
                            onClick = { step -= 1 }
                        )
                        if (lastStep) {
                            FloatingPillButton(
                                label = "Go to dashboard",
                                containerColor = GeminiColors.CanvasWhite,
                                onClick = onFinished
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compatibility alias forwarding to [AwwwardsWelcomeScreen].
 */
@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
    onRecordRoutine: () -> Unit
) {
    AwwwardsWelcomeScreen(
        onFinished = onFinished,
        onRecordRoutine = onRecordRoutine
    )
}

@Composable
private fun EditorialWelcomeStep() {
    Surface(
        shape = CircleShape,
        color = GeminiColors.CanvasWhite,
        shadowElevation = 4.dp,
        modifier = Modifier.size(72.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            TapMotionPadlockLogo(size = 42.dp)
        }
    }

    Spacer(modifier = Modifier.height(22.dp))

    StatusPill(
        text = "KINETIC IDENTITY",
        color = GeminiColors.PrimaryBlue
    )

    Spacer(modifier = Modifier.height(14.dp))

    TechHeroTitle(
        text = "Not a pattern. Not a PIN. You are the key.",
        fontSize = 28.sp,
        lineHeight = 34.sp,
        color = GeminiColors.TextPrimary
    )

    Spacer(modifier = Modifier.height(12.dp))

    Text(
        text = "Record a short kinetic routine — tap, swipe, draw, or hold naturally — and repeat it to unlock. TapMotion Lock reads your micro-timing, path geometry, and hold posture.",
        style = MaterialTheme.typography.bodyLarge,
        color = GeminiColors.TextSecondary
    )

    Spacer(modifier = Modifier.height(22.dp))

    SectionCard(
        title = "Your privacy",
        subtitle = "Verified strictly on-device"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PrivacyLine("No camera", "never requested")
            PrivacyLine("No microphone", "never requested")
            PrivacyLine("100% offline", "zero network telemetry")
            PrivacyLine("Encrypted vault", "AES-256-GCM hardware keystore")
        }
    }
}

@Composable
private fun WelcomePermissionStep(
    overlayGranted: Boolean,
    adminGranted: Boolean,
    onGrantOverlay: () -> Unit,
    onGrantAdmin: () -> Unit
) {
    WelcomeBadge(icon = Icons.Outlined.Shield)

    Spacer(modifier = Modifier.height(20.dp))

    TechHeroTitle(
        text = "Two system permissions",
        color = GeminiColors.TextPrimary
    )

    Spacer(modifier = Modifier.height(10.dp))

    Text(
        text = "Needed so TapMotion Lock can protect your screen immediately when you wake the phone. Each check turns green as soon as it is granted.",
        style = MaterialTheme.typography.bodyLarge,
        color = GeminiColors.TextSecondary
    )

    Spacer(modifier = Modifier.height(22.dp))

    SectionCard(title = "Required access") {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PermissionRow(
                title = "Display over other apps",
                subtitle = "Renders the kinetic lock overlay on screen wake",
                granted = overlayGranted,
                buttonLabel = "Grant",
                onClick = onGrantOverlay
            )
            PermissionRow(
                title = "Device administrator",
                subtitle = "Enables immediate lock & security enforcement",
                granted = adminGranted,
                buttonLabel = "Activate",
                onClick = onGrantAdmin
            )
        }
    }
}

@Composable
private fun WelcomeReadyStep(overlayGranted: Boolean) {
    WelcomeBadge(icon = Icons.Outlined.Fingerprint)

    Spacer(modifier = Modifier.height(20.dp))

    TechHeroTitle(
        text = "Craft your 3-take routine",
        color = GeminiColors.TextPrimary
    )

    Spacer(modifier = Modifier.height(10.dp))

    Text(
        text = if (overlayGranted) {
            "Perform your gesture naturally three times in a row — taps, swipes, holds, or subtle tilts — so TapMotion Lock learns your authentic rhythm."
        } else {
            "Overlay permission is still off, so the lock overlay cannot appear yet. You can go back to grant it now or explore the dashboard first."
        },
        style = MaterialTheme.typography.bodyLarge,
        color = GeminiColors.TextSecondary
    )

    Spacer(modifier = Modifier.height(22.dp))

    SectionCard(
        title = "Shoulder-surf safe",
        subtitle = "Privacy built into the lock canvas"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PrivacyLine("Ephemeral ripples", "fades in 500ms, never lingers")
            PrivacyLine("Timing & posture", "micro-rhythms others cannot copy")
            PrivacyLine("Emergency fallback", "PBKDF2-backed PIN option in Settings")
        }
    }
}

@Composable
private fun WelcomeBadge(icon: ImageVector) {
    Surface(
        shape = CircleShape,
        color = GeminiColors.SurfacePill,
        modifier = Modifier.size(68.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = GeminiColors.PrimaryBlue,
                modifier = Modifier.size(32.dp)
            )
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    buttonLabel: String,
    onClick: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(
                    if (granted) GeminiColors.Success.copy(alpha = 0.16f)
                    else GeminiColors.SurfacePill
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (granted) Icons.Default.Check else Icons.Outlined.Visibility,
                contentDescription = if (granted) "Granted" else "Not granted",
                tint = if (granted) GeminiColors.Success else GeminiColors.TextSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = GeminiColors.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = GeminiColors.TextSecondary
            )
        }
        if (!granted) {
            FloatingPillButton(
                label = buttonLabel,
                containerColor = GeminiColors.CanvasWhite,
                onClick = onClick
            )
        }
    }
}

@Composable
private fun PrivacyLine(label: String, note: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Default.Check,
            contentDescription = null,
            tint = GeminiColors.PrimaryBlue,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = "  $label — ",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = GeminiColors.TextPrimary
        )
        Text(
            text = note,
            style = MaterialTheme.typography.bodyMedium,
            color = GeminiColors.TextSecondary
        )
    }
}
