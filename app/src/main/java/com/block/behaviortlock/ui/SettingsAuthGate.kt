package com.block.behaviortlock.ui

import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.AutoSegmenter
import com.block.behaviortlock.DetectedEvent
import com.block.behaviortlock.LockHaptics
import com.block.behaviortlock.Recorder
import com.block.behaviortlock.SegmentKind
import com.block.behaviortlock.SessionResult
import com.block.behaviortlock.Trace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

// ---------------------------------------------------------------------------
// SettingsAuthGate.kt — Protects Settings access when Lock status is Active
// with strictly 1 behavioral attempt OR BiometricPrompt (DEVICE_CREDENTIAL).
// ---------------------------------------------------------------------------

private const val SETTINGS_SETTLE_MS = 700L

@Composable
fun SettingsAuthGateScreen(
    recorder: Recorder,
    enrolledCount: Int,
    stringMode: Boolean,
    securityLevel: String,
    isThreatElevated: Boolean,
    onVerifySingleAttempt: (Trace) -> SessionResult,
    onRequestBiometricAuth: () -> Unit,
    onAuthorized: () -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current

    var phase by remember { mutableStateOf(LockOverlayPhase.LISTENING) }
    var attemptUsed by remember { mutableStateOf(false) }
    var failureHeadline by remember { mutableStateOf<String?>(null) }

    var livePitch by remember { mutableFloatStateOf(0f) }
    var liveRoll by remember { mutableFloatStateOf(0f) }
    var liveGyroRate by remember { mutableFloatStateOf(0f) }
    var touchActive by remember { mutableStateOf(false) }
    var touchVelocity by remember { mutableFloatStateOf(0f) }
    var effectivePressure by remember { mutableFloatStateOf(0f) }
    var touchFocus by remember { mutableStateOf<Offset?>(null) }
    val visualTracker = remember { AuroraMotionVisualTracker() }
    val kineticEffectsState = rememberKineticTouchEffectsState()
    var ripples by remember { mutableStateOf<List<AuroraRipple>>(emptyList()) }
    var nextRippleId by remember { mutableLongStateOf(1L) }
    var lastShakeRippleAtMs by remember { mutableLongStateOf(0L) }

    fun spawnRipple(center: Offset, isMint: Boolean, pressure: Float = 0.5f) {
        val now = SystemClock.uptimeMillis()
        val id = nextRippleId++
        val active = ripples.filter { now - it.createdAtMs < AURORA_RIPPLE_DURATION_MS }
        ripples = (active + AuroraRipple(
            id = id,
            center = center,
            createdAtMs = now,
            isMint = isMint,
            pressure = pressure.coerceIn(0f, 1f)
        )).takeLast(12)
    }

    val frameTimeMs = remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    LaunchedEffect(ripples.isNotEmpty()) {
        if (ripples.isEmpty()) return@LaunchedEffect
        while (true) {
            withFrameNanos {
                val now = SystemClock.uptimeMillis()
                frameTimeMs.longValue = now
                val cutoff = now - AURORA_RIPPLE_DURATION_MS
                val kept = ripples.filter { it.createdAtMs > cutoff }
                if (kept.size != ripples.size) ripples = kept
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { recorder.cancel() }
    }

    LaunchedEffect(attemptUsed) {
        if (attemptUsed) return@LaunchedEffect

        recorder.clear()
        val initW = context.resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(1f)
        val initH = context.resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(1f)
        recorder.displayWidthPx = initW
        recorder.surfaceOffsetX = 0f
        recorder.surfaceOffsetY = 0f
        recorder.screenWidth = initW
        recorder.screenHeight = initH
        recorder.start(SegmentKind.DRAW)

        var settleAtMs = 0L
        var settleCount = -1
        var lastTouchCount = -1
        var lastMotionCount = -1
        var cachedEvents: List<DetectedEvent> = emptyList()

        while (phase == LockOverlayPhase.LISTENING || phase == LockOverlayPhase.VERIFYING) {
            livePitch = recorder.livePitch
            liveRoll = recorder.liveRoll
            liveGyroRate = recorder.liveGyroRate
            touchVelocity = AuroraKinetics.decay(touchVelocity)
            effectivePressure = AuroraKinetics.decay(effectivePressure)

            val energy = recorder.liveEnergy
            val nowUptime = SystemClock.uptimeMillis()
            if (abs(energy) > 0.48f && nowUptime - lastShakeRippleAtMs >= 260L) {
                lastShakeRippleAtMs = nowUptime
                spawnRipple(
                    center = Offset(recorder.screenWidth * 0.5f, recorder.screenHeight * 0.5f),
                    isMint = phase == LockOverlayPhase.VERIFYING
                )
            }

            val curTouches = recorder.touchCount
            val curMotion = recorder.motionCount
            if ((curTouches != lastTouchCount || curMotion != lastMotionCount) &&
                (curTouches > 0 || curMotion > 0)
            ) {
                lastTouchCount = curTouches
                lastMotionCount = curMotion
                val live = recorder.liveTouchBuffer
                val motion = recorder.liveMotionBuffer
                cachedEvents = withContext(Dispatchers.Default) {
                    AutoSegmenter.segment(Trace(SegmentKind.DRAW, live, motion), stringMode).events
                }
            }

            val now = SystemClock.elapsedRealtime()
            val activelyBusy = recorder.isPointerDown || recorder.isShakingNow(now)
            if (activelyBusy) {
                if (phase != LockOverlayPhase.LISTENING) {
                    phase = LockOverlayPhase.LISTENING
                }
                settleAtMs = 0L
            } else if (enrolledCount > 0 && cachedEvents.size >= enrolledCount) {
                if (phase != LockOverlayPhase.VERIFYING) {
                    phase = LockOverlayPhase.VERIFYING
                }
                if (cachedEvents.size != settleCount || settleAtMs == 0L) {
                    settleCount = cachedEvents.size
                    settleAtMs = now + SETTINGS_SETTLE_MS
                }
                if (now >= settleAtMs) {
                    val trace = recorder.stop()
                    val res = withContext(Dispatchers.Default) {
                        onVerifySingleAttempt(trace)
                    }
                    touchActive = false
                    touchVelocity = 0f
                    if (res.passed) {
                        LockHaptics.unlockConfirm(view)
                        phase = LockOverlayPhase.SUCCESS
                        spawnRipple(
                            center = Offset(recorder.screenWidth * 0.5f, recorder.screenHeight * 0.5f),
                            isMint = true
                        )
                        delay(360L)
                        onAuthorized()
                    } else {
                        LockHaptics.rejectDoubleBuzz(view)
                        attemptUsed = true
                        failureHeadline = "${res.headline}. Verify with Device PIN or Biometrics."
                        phase = LockOverlayPhase.MISMATCH
                    }
                    break
                }
            }
            delay(80L)
        }
    }

    val capturing = !attemptUsed && (phase == LockOverlayPhase.LISTENING || phase == LockOverlayPhase.VERIFYING)
    val auroraState = when (phase) {
        LockOverlayPhase.LISTENING -> AuroraState.LISTENING
        LockOverlayPhase.VERIFYING -> AuroraState.VERIFYING
        LockOverlayPhase.SUCCESS -> AuroraState.SUCCESS
        LockOverlayPhase.MISMATCH -> AuroraState.MISMATCH
    }

    GeminiAuroraWashBackground(
        state = auroraState,
        pitchDeg = livePitch,
        rollDeg = liveRoll,
        touchIntensity = if (touchActive) 1f else 0f,
        touchFocus = touchFocus,
        gyroRotationNorm = liveGyroRate,
        touchVelocityNorm = touchVelocity,
        effectivePressureNorm = effectivePressure,
        modifier = Modifier.fillMaxSize()
    ) {
        Box(Modifier.fillMaxSize()) {
            // Privacy-safe expanding aurora ripples + hardware MotionEvent capture (beneath interactive controls).
            @OptIn(ExperimentalComposeUiApi::class)
            Box(
                Modifier
                    .fillMaxSize()
                    .onSizeChanged { sz ->
                        if (sz.width > 0 && sz.height > 0) {
                            val w = sz.width.toFloat()
                            val h = sz.height.toFloat()
                            recorder.displayWidthPx = w
                            recorder.surfaceOffsetX = 0f
                            recorder.surfaceOffsetY = 0f
                            recorder.screenWidth = w
                            recorder.screenHeight = h
                        }
                    }
                    .pointerInteropFilter { event ->
                        if (!capturing) return@pointerInteropFilter false
                        recorder.onTouchEvent(event)
                        val isMint = phase == LockOverlayPhase.VERIFYING
                        visualTracker.process(
                            event = event,
                            widthPx = recorder.screenWidth,
                            heightPx = recorder.screenHeight,
                            hapticView = view,
                            liveAccelZ = recorder.liveAccelZ,
                            onActiveChange = { touchActive = it },
                            onVelocityChange = { touchVelocity = it },
                            currentVelocity = { touchVelocity },
                            onPressureChange = { effectivePressure = it },
                            onFocusChange = { touchFocus = it },
                            onRipple = { pos ->
                                if (isMint) {
                                    spawnRipple(pos, isMint = true, pressure = visualTracker.lastPressure)
                                }
                            }
                        )
                        kineticEffectsState.onMotionEvent(event, visualTracker.lastPressure)
                        true
                    }
                    .drawWithCache {
                        val minRadiusPx = 22.dp.toPx()
                        val maxRadiusPx = 158.dp.toPx()
                        val minScale = (minRadiusPx / maxRadiusPx).coerceAtLeast(0.05f)
                        val blueBrush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0.00f to GeminiColors.IceBlue.copy(alpha = 0.14f),
                                0.34f to GeminiColors.SkyBlue.copy(alpha = 0.28f),
                                0.62f to GeminiColors.SkyBlue.copy(alpha = 1.00f),
                                0.84f to GeminiColors.IceBlue.copy(alpha = 0.42f),
                                1.00f to GeminiColors.SkyBlue.copy(alpha = 0.0f)
                            ),
                            center = Offset.Zero,
                            radius = maxRadiusPx
                        )
                        val mintBrush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0.00f to GeminiColors.AquaWash.copy(alpha = 0.14f),
                                0.34f to GeminiColors.MintEmerald.copy(alpha = 0.28f),
                                0.62f to GeminiColors.MintEmerald.copy(alpha = 1.00f),
                                0.84f to GeminiColors.AquaWash.copy(alpha = 0.42f),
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
                                val pressureScale = 0.78f + pressureNorm * 0.58f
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
            KineticTouchEffectsLayer(
                state = kineticEffectsState,
                persistTrail = false,
                observePointerEvents = false,
                modifier = Modifier.fillMaxSize()
            )
            // Top bar: back button + Settings Access mode pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCancel) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = GeminiColors.TextPrimary
                    )
                }

                GeminiPillContainer(
                    containerColor = GeminiColors.CanvasWhite,
                    elevation = 2.dp
                ) {
                    Text(
                        text = if (isThreatElevated) "Settings • Strict 92%" else "Settings • $securityLevel",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = GeminiColors.TextPrimary
                    )
                }
            }

            // Center feedback shown only after completion/failure so capture space stays completely open.
            if (phase == LockOverlayPhase.SUCCESS || attemptUsed) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (phase == LockOverlayPhase.SUCCESS) "Settings Unlocked" else "Behavioral check failed",
                        style = MaterialTheme.typography.titleLarge,
                        color = GeminiColors.TextPrimary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (phase == LockOverlayPhase.SUCCESS) {
                            "Authorizing access…"
                        } else {
                            failureHeadline ?: "1 behavioral attempt allowed. Verify with Device PIN / Biometrics."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = GeminiColors.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }

            // Bottom floating pill options
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                FloatingPillActionBar(
                    label = "Use Device PIN / Biometrics",
                    subtitle = if (attemptUsed) "Required to unlock Settings" else "Verify via system prompt",
                    icon = Icons.Outlined.Fingerprint,
                    badgeTint = GeminiColors.PrimaryBlue,
                    onClick = onRequestBiometricAuth
                )
                FloatingPillButton(
                    label = "Cancel",
                    containerColor = GeminiColors.SurfacePill,
                    onClick = onCancel
                )
            }
        }
    }
}
