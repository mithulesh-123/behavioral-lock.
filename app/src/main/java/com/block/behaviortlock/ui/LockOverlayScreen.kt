package com.block.behaviortlock.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.ui.theme.TapMotionColors

// ---------------------------------------------------------------------------
// LockOverlayScreen.kt — Gemini light-mode aurora lock screen UI.
//
// Privacy & Security guarantees:
//   * Zero persistent tap dots, coordinates, or connecting trajectory lines.
//   * Transient expanding aurora ripples fade completely within 500ms.
//   * Emergency recovery requires verifying either the PBKDF2-hashed Fallback
//     PIN or Android's native DEVICE_CREDENTIAL / BiometricPrompt flow.
// ---------------------------------------------------------------------------

/** Semantic phase of the lock overlay. */
enum class LockOverlayPhase {
    LISTENING,
    VERIFYING,
    SUCCESS,
    MISMATCH
}

/** Lifetime of each privacy-safe expanding aurora ripple, in milliseconds. */
const val AURORA_RIPPLE_DURATION_MS = 450L

/** Single expanding aurora wave ripple spawned on tap, hold, or shake. */
@Immutable
data class AuroraRipple(
    val id: Long,
    val center: Offset,
    val createdAtMs: Long,
    val isMint: Boolean = false,
    val pressure: Float = 0.5f
)

@Composable
fun LockOverlayScreen(
    phase: LockOverlayPhase,
    securityLevel: String,
    ripples: List<AuroraRipple>,
    onPruneRipples: (cutoffMs: Long) -> Unit = {},
    pitchDeg: Float = 0f,
    rollDeg: Float = 0f,
    touchIntensity: Float = 0f,
    touchFocus: Offset? = null,
    gyroRotationNorm: Float = 0f,
    touchVelocityNorm: Float = 0f,
    effectivePressureNorm: Float = 0f,
    mismatchMessage: String? = null,
    attemptsUsed: Int = 0,
    attemptsBeforePin: Int = 3,
    hasFallbackPin: Boolean = false,
    canUseDeviceCredential: Boolean = false,
    isThreatElevated: Boolean = false,
    lockoutRemainingSeconds: Int = 0,
    onRetry: () -> Unit = {},
    onVerifyFallbackPin: (String) -> Boolean = { false },
    onUseDeviceCredential: () -> Unit = {},
    onStatusClick: () -> Unit = {},
    kineticEffectsState: KineticTouchEffectsState? = null,
    matchScorePercent: Int? = null,
    surface: AuroraSurface = AuroraSurface.PORCELAIN,
    modifier: Modifier = Modifier
) {
    var showPinKeypad by remember(phase) { mutableStateOf(false) }
    var pinInput by remember(showPinKeypad) { mutableStateOf("") }
    var pinError by remember(showPinKeypad) { mutableStateOf<String?>(null) }

    val auroraState = when (phase) {
        LockOverlayPhase.LISTENING -> AuroraState.LOCKED_IDLE
        LockOverlayPhase.VERIFYING -> AuroraState.VERIFYING
        LockOverlayPhase.SUCCESS -> AuroraState.VERIFIED
        LockOverlayPhase.MISMATCH -> AuroraState.REJECTED
    }
    val heroTextColor = if (surface == AuroraSurface.OBSIDIAN) {
        TapMotionColors.SoftPorcelain
    } else {
        TapMotionColors.ObsidianSlate
    }
    val heroSubtitleColor = if (surface == AuroraSurface.OBSIDIAN) {
        TapMotionColors.DarkOnSurfaceVariant
    } else {
        TapMotionColors.GraphiteMute
    }

    val frameTimeMs = remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    LaunchedEffect(ripples.isNotEmpty()) {
        if (ripples.isEmpty()) return@LaunchedEffect
        while (true) {
            withFrameNanos {
                val now = SystemClock.uptimeMillis()
                frameTimeMs.longValue = now
                onPruneRipples(now - AURORA_RIPPLE_DURATION_MS)
            }
        }
    }

    CyberBiometricAurora(
        state = auroraState,
        surface = surface,
        pitchDeg = pitchDeg,
        rollDeg = rollDeg,
        touchIntensity = touchIntensity,
        touchFocus = touchFocus,
        gyroRotationNorm = gyroRotationNorm,
        touchVelocityNorm = touchVelocityNorm,
        effectivePressureNorm = effectivePressureNorm,
        modifier = modifier.fillMaxSize()
    ) {
        // Privacy-safe expanding aurora ripples (fade out completely within 500ms).
        // Brushes are cached once in drawWithCache so onDrawBehind performs zero allocations.
        Box(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val minRadiusPx = 22.dp.toPx()
                    val maxRadiusPx = 158.dp.toPx()
                    val minScale = (minRadiusPx / maxRadiusPx).coerceAtLeast(0.05f)
                    val blueBrush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to TapMotionColors.PorcelainSkyWash.copy(alpha = 0.22f),
                            0.34f to TapMotionColors.AuroraBlue.copy(alpha = 0.42f),
                            0.62f to TapMotionColors.PulseCyan.copy(alpha = 1.00f),
                            0.84f to TapMotionColors.AuroraBlue.copy(alpha = 0.48f),
                            1.00f to TapMotionColors.AuroraBlue.copy(alpha = 0.0f)
                        ),
                        center = Offset.Zero,
                        radius = maxRadiusPx
                    )
                    val mintBrush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to GeminiColors.AquaWash.copy(alpha = 0.22f),
                            0.34f to GeminiColors.MintEmerald.copy(alpha = 0.40f),
                            0.62f to GeminiColors.MintEmerald.copy(alpha = 1.00f),
                            0.84f to GeminiColors.AquaWash.copy(alpha = 0.48f),
                            1.00f to GeminiColors.MintEmerald.copy(alpha = 0.0f)
                        ),
                        center = Offset.Zero,
                        radius = maxRadiusPx
                    )
                    onDrawBehind {
                        val now = frameTimeMs.longValue
                        for (i in ripples.indices) {
                            val ripple = ripples[i]
                            val elapsed = now - ripple.createdAtMs
                            if (elapsed < 0L || elapsed >= AURORA_RIPPLE_DURATION_MS) continue
                            val t = (elapsed.toFloat() / AURORA_RIPPLE_DURATION_MS.toFloat()).coerceIn(0f, 1f)
                            val eased = FastOutSlowInEasing.transform(t)
                            val pressureNorm = ripple.pressure.coerceIn(0f, 1f)
                            val pressureScale = 0.80f + pressureNorm * 0.56f
                            val scaleFactor = (minScale + (1f - minScale) * eased) * pressureScale

                            val fadeIn = (t / 0.10f).coerceIn(0f, 1f)
                            val fadeOut = (1f - ((t - 0.10f).coerceAtLeast(0f) / 0.90f))
                            val waveAlpha = 0.50f * fadeIn * fadeOut * fadeOut
                            if (waveAlpha <= 0.004f) continue

                            withTransform({
                                translate(ripple.center.x, ripple.center.y)
                                scale(scaleFactor, scaleFactor, Offset.Zero)
                            }) {
                                drawCircle(
                                    brush = if (ripple.isMint) mintBrush else blueBrush,
                                    radius = maxRadiusPx,
                                    center = Offset.Zero,
                                    alpha = waveAlpha
                                )
                            }
                        }
                    }
                }
        )

        val resolvedKineticState = kineticEffectsState ?: rememberKineticTouchEffectsState(persistTrail = false)
        KineticTouchEffectsLayer(
            state = resolvedKineticState,
            persistTrail = false,
            observePointerEvents = (kineticEffectsState == null),
            modifier = Modifier.fillMaxSize()
        )

        // Top floating pill bar + optional ADB threat badge
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val statusIcon = when (phase) {
                    LockOverlayPhase.LISTENING -> Icons.Outlined.Lock
                    LockOverlayPhase.VERIFYING -> Icons.Outlined.VerifiedUser
                    LockOverlayPhase.SUCCESS -> Icons.Outlined.LockOpen
                    LockOverlayPhase.MISMATCH -> Icons.Outlined.Lock
                }
                val statusTint = when (phase) {
                    LockOverlayPhase.LISTENING -> GeminiColors.TextPrimary
                    LockOverlayPhase.VERIFYING,
                    LockOverlayPhase.SUCCESS -> GeminiColors.Success
                    LockOverlayPhase.MISMATCH -> GeminiColors.ErrorRed
                }
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .shadow(
                            elevation = 2.dp,
                            shape = CircleShape,
                            ambientColor = GeminiColors.PrimaryBlue.copy(alpha = 0.14f),
                            spotColor = Color.Black.copy(alpha = 0.10f)
                        )
                        .clip(CircleShape)
                        .background(GeminiColors.CanvasWhite)
                        .border(1.dp, GeminiColors.SurfaceBorder, CircleShape)
                        .clickable(onClick = onStatusClick),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = "Lock status: ${phase.name.lowercase()}",
                        tint = statusTint,
                        modifier = Modifier.size(20.dp)
                    )
                }

                GeminiPillContainer(
                    containerColor = GeminiColors.CanvasWhite,
                    elevation = 2.dp,
                    contentPadding = PaddingValues(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TapMotionPadlockLogo(size = 18.dp)
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = "TapMotion Lock",
                            style = MaterialTheme.typography.labelLarge,
                            color = GeminiColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (isThreatElevated) TapMotionColors.AmberTint else GeminiColors.SurfacePill
                                )
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = if (isThreatElevated) "Strict 92%" else securityLevel,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isThreatElevated) TapMotionColors.AmberDeepText else GeminiColors.TextSecondary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = isThreatElevated,
                enter = fadeIn(tween(220)),
                exit = fadeOut(tween(180))
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(TapMotionColors.AmberTint)
                        .border(1.dp, TapMotionColors.KineticAmber.copy(alpha = 0.35f), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = TapMotionColors.AmberDeepText,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Strict 92% • USB Debugging Active",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = TapMotionColors.AmberDeepText
                    )
                }
            }
        }

        // Center Hero (or Emergency Fallback PIN Keypad when active)
        val cooldownActive = lockoutRemainingSeconds > 0
        if (phase == LockOverlayPhase.MISMATCH && showPinKeypad && !cooldownActive) {
            FallbackPinSheet(
                pin = pinInput,
                error = pinError,
                canUseDeviceCredential = canUseDeviceCredential,
                onDigit = { digit ->
                    if (pinInput.length < 8) {
                        pinInput += digit
                        pinError = null
                    }
                },
                onBackspace = {
                    if (pinInput.isNotEmpty()) {
                        pinInput = pinInput.dropLast(1)
                        pinError = null
                    }
                },
                onSubmit = {
                    if (pinInput.length < 4) {
                        pinError = "Enter at least 4 digits"
                    } else if (!onVerifyFallbackPin(pinInput)) {
                        pinError = "Incorrect fallback PIN"
                        pinInput = ""
                    }
                },
                onUseDeviceCredential = onUseDeviceCredential,
                onCancel = { showPinKeypad = false },
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
            )
        } else {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                BiometricOrbVisualizer(
                    phase = phase,
                    orbSize = 140.dp,
                    surface = surface,
                    scorePercent = matchScorePercent,
                    effectivePressure = effectivePressureNorm,
                    touchIntensity = touchIntensity,
                    gyroRotationNorm = gyroRotationNorm,
                    touchVelocityNorm = touchVelocityNorm
                )

                Spacer(Modifier.height(22.dp))

                AnimatedContent(
                    targetState = phase,
                    transitionSpec = {
                        fadeIn(tween(240)) togetherWith fadeOut(tween(180))
                    },
                    label = "heroText"
                ) { currentPhase ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val headline = when (currentPhase) {
                            LockOverlayPhase.LISTENING -> "Listening for your routine..."
                            LockOverlayPhase.VERIFYING -> "Verifying behavioral signature..."
                            LockOverlayPhase.SUCCESS -> "Unlocked"
                            LockOverlayPhase.MISMATCH -> "Routine didn't match"
                        }
                        val subtitle = when (currentPhase) {
                            LockOverlayPhase.LISTENING -> "Tap, hold, or shake naturally"
                            LockOverlayPhase.VERIFYING -> "Checking timing, shape, and grip"
                            LockOverlayPhase.SUCCESS -> "Identity verified"
                            LockOverlayPhase.MISMATCH ->
                                if (cooldownActive) {
                                    "Too many failed attempts • Wait ${lockoutRemainingSeconds}s"
                                } else {
                                    mismatchMessage ?: "Behavior did not match"
                                }
                        }
                        when (currentPhase) {
                            LockOverlayPhase.VERIFYING -> {
                                DecryptedStatusText(
                                    text = "VERIFYING...",
                                    loopPulse = true,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = heroTextColor,
                                    textAlign = TextAlign.Center
                                )
                            }
                            LockOverlayPhase.MISMATCH -> {
                                GlitchAlertText(
                                    text = "UNLOCK FAILED",
                                    foregroundColor = TapMotionColors.AlertCrimson,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    animationKey = "$attemptsUsed:$mismatchMessage",
                                    triggerHaptic = false
                                )
                            }
                            else -> {
                                Text(
                                    text = headline,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = heroTextColor,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (currentPhase == LockOverlayPhase.MISMATCH) {
                            GlitchAlertText(
                                text = subtitle,
                                foregroundColor = heroSubtitleColor,
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center,
                                animationKey = "$attemptsUsed:$mismatchMessage",
                                triggerHaptic = false
                            )
                        } else {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = heroSubtitleColor,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }

        // Bottom floating pill actions on MISMATCH
        val recoveryUnlocked = attemptsUsed >= attemptsBeforePin
        val actionsEnabled = !cooldownActive
        AnimatedVisibility(
            visible = phase == LockOverlayPhase.MISMATCH && (!showPinKeypad || cooldownActive),
            enter = fadeIn(tween(280)) + slideInVertically(tween(280)) { it / 2 },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 28.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (cooldownActive) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(TapMotionColors.AmberTint)
                            .border(1.dp, TapMotionColors.KineticAmber.copy(alpha = 0.45f), CircleShape)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = TapMotionColors.AmberDeepText,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Too many failed attempts • Wait ${lockoutRemainingSeconds}s",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = TapMotionColors.AmberDeepText
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FloatingPillButton(
                        label = "Try Again",
                        icon = Icons.Outlined.Refresh,
                        containerColor = GeminiColors.CanvasWhite,
                        enabled = actionsEnabled,
                        onClick = onRetry
                    )

                    if (recoveryUnlocked && hasFallbackPin) {
                        FloatingPillButton(
                            label = "Use Fallback PIN",
                            icon = Icons.Outlined.Dialpad,
                            containerColor = GeminiColors.CanvasWhite,
                            enabled = actionsEnabled,
                            onClick = { showPinKeypad = true }
                        )
                    } else if (recoveryUnlocked && canUseDeviceCredential) {
                        FloatingPillButton(
                            label = "Use Fallback PIN",
                            icon = Icons.Outlined.Fingerprint,
                            containerColor = GeminiColors.CanvasWhite,
                            enabled = actionsEnabled,
                            onClick = onUseDeviceCredential
                        )
                    }
                }

                if (recoveryUnlocked && hasFallbackPin && canUseDeviceCredential) {
                    FloatingPillButton(
                        label = "Use Device PIN / Biometrics",
                        icon = Icons.Outlined.Fingerprint,
                        containerColor = GeminiColors.CanvasWhite,
                        enabled = actionsEnabled,
                        onClick = onUseDeviceCredential
                    )
                }
            }
        }
    }
}

@Composable
private fun FallbackPinSheet(
    pin: String,
    error: String?,
    canUseDeviceCredential: Boolean,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    onUseDeviceCredential: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.35f))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.65f)), shape)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Emergency Fallback PIN",
            style = MaterialTheme.typography.titleMedium,
            color = GeminiColors.TextPrimary
        )
        Spacer(Modifier.height(10.dp))

        // Masked PIN dots
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(24.dp)
        ) {
            if (pin.isEmpty()) {
                Text(
                    text = "Enter 4–8 digits",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GeminiColors.TextSecondary
                )
            } else {
                repeat(pin.length) {
                    Box(
                        Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(GeminiColors.PrimaryBlue)
                    )
                }
            }
        }

        if (error != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = GeminiColors.ErrorRed
            )
        }

        Spacer(Modifier.height(14.dp))

        val rows = listOf(
            listOf('1', '2', '3'),
            listOf('4', '5', '6'),
            listOf('7', '8', '9')
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    row.forEach { digit ->
                        PinDigitKey(label = digit.toString()) { onDigit(digit) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PinIconKey(
                    icon = Icons.AutoMirrored.Outlined.Backspace,
                    contentDescription = "Backspace",
                    onClick = onBackspace
                )
                PinDigitKey(label = "0") { onDigit('0') }
                PinIconKey(
                    icon = Icons.Outlined.Check,
                    contentDescription = "Verify PIN",
                    tint = GeminiColors.PrimaryBlue,
                    onClick = onSubmit
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FloatingPillButton(
                label = "Back",
                containerColor = GeminiColors.SurfacePill,
                onClick = onCancel
            )
            if (canUseDeviceCredential) {
                FloatingPillButton(
                    label = "Device PIN",
                    icon = Icons.Outlined.Fingerprint,
                    containerColor = GeminiColors.SurfacePill,
                    onClick = onUseDeviceCredential
                )
            }
        }
    }
}

@Composable
private fun PinDigitKey(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(58.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.65f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleLarge,
            color = GeminiColors.TextPrimary
        )
    }
}

@Composable
private fun PinIconKey(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    tint: Color = GeminiColors.TextPrimary,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(58.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.65f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}
