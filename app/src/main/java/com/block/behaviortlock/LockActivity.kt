package com.block.behaviortlock

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.block.behaviortlock.ui.AURORA_RIPPLE_DURATION_MS
import com.block.behaviortlock.ui.AuroraKinetics
import com.block.behaviortlock.ui.AuroraMotionVisualTracker
import com.block.behaviortlock.ui.AuroraRipple
import com.block.behaviortlock.ui.AuroraState
import com.block.behaviortlock.ui.BlockTheme
import com.block.behaviortlock.ui.GeminiAuroraWashBackground
import com.block.behaviortlock.ui.GeminiColors
import com.block.behaviortlock.ui.KineticTouchEffectsState
import com.block.behaviortlock.ui.LockOverlayPhase
import com.block.behaviortlock.ui.LockOverlayScreen
import com.block.behaviortlock.ui.rememberKineticTouchEffectsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

// ---------------------------------------------------------------------------
// LockActivity.kt — full-screen device-owner lock screen powered by
// LockOverlayScreen and GeminiAuroraWashBackground.
//
// Security guarantees:
//   * No unauthenticated timeout auto-unlock.
//   * FLAG_SECURE + setRecentsScreenshotEnabled(false) + immersive sticky bars.
//   * BackHandler blocks back navigation; failed attempts persist in AES-GCM.
//   * Recovery requires PBKDF2 Fallback PIN or native DEVICE_CREDENTIAL.
// ---------------------------------------------------------------------------

private const val IDLE_SETTLE_AFTER_UP_MS = AutoSegmenter.IDLE_SETTLE_AFTER_UP_MS
private const val SUCCESS_SURGE_MS = 520L

class LockActivity : ComponentActivity() {

    private var unlockedFlag = false
    private var verifyingNativeCredential = false
    private var cancellationSignal: CancellationSignal? = null
    private var onNativeSuccessCallback: (() -> Unit)? = null

    @Suppress("DEPRECATION")
    private val keyguardLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        verifyingNativeCredential = false
        if (result.resultCode == RESULT_OK) {
            onNativeCredentialVerified()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(false)
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.decorView.filterTouchesWhenObscured = true
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        val profile = ProfileStore.load(this)
        val enrolledSession = profile.enrolledSession()
        val references = profile.allSessions().ifEmpty {
            if (enrolledSession.isEmpty) emptyList() else listOf(enrolledSession)
        }
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

        setContent {
            BackHandler(enabled = !unlockedFlag) {
                // Intentionally blocked while locked.
            }
            BlockTheme {
                LockScreenContent(
                    enrolled = enrolledSession,
                    references = references,
                    preset = profile.preset,
                    securityLevel = profile.securityLevel,
                    stringMode = profile.stringMode,
                    attemptsBeforePin = profile.attemptsBeforePin.coerceAtLeast(3),
                    initialFailedAttempts = profile.failedAttempts,
                    initialLockoutUntilMs = profile.lockoutUntilMs,
                    hasFallbackPin = profile.hasFallbackPin,
                    canUseDeviceCredential = km.isDeviceSecure,
                    onRequestDeviceCredential = { onVerified ->
                        onNativeSuccessCallback = onVerified
                        launchNativeCredentialPrompt()
                    },
                    onUnlocked = {
                        unlockedFlag = true
                        finish()
                    },
                    onUnenrolledReset = {
                        unlockedFlag = true
                        releaseUnenrolledPhone()
                    }
                )
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val obscuredFlags = MotionEvent.FLAG_WINDOW_IS_OBSCURED or
            MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED
        if ((ev.flags and obscuredFlags) != 0) {
            return false
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!unlockedFlag && !verifyingNativeCredential && !isFinishing) {
            // Re-assert lock screen if user tries Home/Recents in strong mode.
            startActivity(Intent(this, LockActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            })
        }
    }

    override fun onDestroy() {
        cancellationSignal?.cancel()
        cancellationSignal = null
        super.onDestroy()
    }

    private fun launchNativeCredentialPrompt() {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isDeviceSecure) return
        verifyingNativeCredential = true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bm = getSystemService(BiometricManager::class.java)
            val authenticators =
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            if (bm != null && bm.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS) {
                val prompt = BiometricPrompt.Builder(this)
                    .setTitle("TapMotion Lock Recovery")
                    .setSubtitle("Verify your device PIN, pattern, or biometrics to unlock")
                    .setAllowedAuthenticators(authenticators)
                    .build()
                val signal = CancellationSignal().also { cancellationSignal = it }
                prompt.authenticate(
                    signal,
                    mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            verifyingNativeCredential = false
                            onNativeCredentialVerified()
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            verifyingNativeCredential = false
                        }
                    }
                )
                return
            }
        }

        @Suppress("DEPRECATION")
        val confirmIntent = km.createConfirmDeviceCredentialIntent(
            "TapMotion Lock Recovery",
            "Enter your device PIN, pattern, or password to unlock"
        )
        if (confirmIntent != null) {
            keyguardLauncher.launch(confirmIntent)
        } else {
            verifyingNativeCredential = false
        }
    }

    private fun onNativeCredentialVerified() {
        ProfileStore.resetFailedAttempts(this)
        Watchdog.disarm(this)
        onNativeSuccessCallback?.invoke()
    }

    private fun releaseUnenrolledPhone() {
        if (AdminReceiver.isAdminActive(this)) {
            Watchdog.restoreSystemLock(this)
            finishAndRemoveTask()
        } else {
            val current = ProfileStore.load(this)
            ProfileStore.save(this, current.copy(lockEnabled = false))
            LockService.stop(this)
            finishAndRemoveTask()
        }
    }
}

@Composable
private fun LockScreenContent(
    enrolled: DetectedSession,
    references: List<DetectedSession>,
    preset: SecurityPreset,
    securityLevel: String,
    stringMode: Boolean,
    attemptsBeforePin: Int,
    initialFailedAttempts: Int,
    initialLockoutUntilMs: Long,
    hasFallbackPin: Boolean,
    canUseDeviceCredential: Boolean,
    onRequestDeviceCredential: (onVerified: () -> Unit) -> Unit,
    onUnlocked: () -> Unit,
    onUnenrolledReset: () -> Unit
) {
    if (enrolled.isEmpty) {
        NoRoutineNotice(onUnenrolledReset)
        return
    }

    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val sensorManager = remember {
        context.getSystemService(Context.SENSOR_SERVICE) as android.hardware.SensorManager
    }
    val recorder = remember {
        Recorder(sensorManager).apply {
            screenWidth = context.resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(1f)
            screenHeight = context.resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(1f)
            enrolledSession = enrolled
        }
    }

    var attempts by remember { mutableIntStateOf(initialFailedAttempts) }
    var lockoutUntilMs by remember { mutableLongStateOf(initialLockoutUntilMs) }
    var lockoutRemainingSec by remember {
        mutableIntStateOf(LockoutPolicy.remainingSeconds(initialLockoutUntilMs))
    }
    var phase by remember {
        mutableStateOf(
            if (lockoutRemainingSec > 0 || initialFailedAttempts >= attemptsBeforePin) {
                LockOverlayPhase.MISMATCH
            } else {
                LockOverlayPhase.LISTENING
            }
        )
    }
    var attemptEpoch by remember { mutableIntStateOf(0) }
    var mismatchMessage by remember {
        mutableStateOf(
            when {
                lockoutRemainingSec > 0 ->
                    "Too many failed attempts • Wait ${lockoutRemainingSec}s"
                initialFailedAttempts >= attemptsBeforePin ->
                    "Failed $initialFailedAttempts attempts. Retry or unlock with recovery."
                else -> null
            }
        )
    }

    LaunchedEffect(lockoutUntilMs) {
        if (lockoutUntilMs <= 0L) {
            lockoutRemainingSec = 0
            return@LaunchedEffect
        }
        while (true) {
            val remaining = LockoutPolicy.remainingSeconds(lockoutUntilMs)
            lockoutRemainingSec = remaining
            if (remaining <= 0) {
                if (phase == LockOverlayPhase.MISMATCH && attempts >= attemptsBeforePin) {
                    mismatchMessage = "Failed $attempts attempts. Retry or unlock with recovery."
                }
                break
            }
            delay(250L)
        }
    }

    var livePitch by remember { mutableFloatStateOf(0f) }
    var liveRoll by remember { mutableFloatStateOf(0f) }
    var liveGyroRate by remember { mutableFloatStateOf(0f) }
    var touchActive by remember { mutableStateOf(false) }
    var touchVelocity by remember { mutableFloatStateOf(0f) }
    var effectivePressure by remember { mutableFloatStateOf(0f) }
    var touchFocus by remember { mutableStateOf<Offset?>(null) }
    val visualTracker = remember { AuroraMotionVisualTracker() }
    val kineticEffectsState = rememberKineticTouchEffectsState()
    var matchScorePercent by remember { mutableStateOf<Int?>(null) }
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
        )).takeLast(14)
    }

    var threatCtx by remember(preset) { mutableStateOf(ThreatContext.resolve(context, preset)) }

    DisposableEffect(context, preset) {
        threatCtx = ThreatContext.resolve(context, preset)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                threatCtx = ThreatContext.resolve(context, preset)
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ADB_ENABLED),
                false,
                observer
            )
        }
        onDispose {
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
            recorder.cancel()
        }
    }

    LaunchedEffect(attemptEpoch) {
        if (LockoutPolicy.remainingSeconds(lockoutUntilMs) > 0) {
            return@LaunchedEffect
        }
        if (phase == LockOverlayPhase.MISMATCH && attempts >= attemptsBeforePin && attemptEpoch == 0) {
            return@LaunchedEffect
        }
        recorder.clear()
        recorder.start(SegmentKind.DRAW)
        phase = LockOverlayPhase.LISTENING
        matchScorePercent = null
        mismatchMessage = null
        liveGyroRate = 0f
        touchActive = false
        touchVelocity = 0f
        effectivePressure = 0f
        visualTracker.reset()
        touchFocus = null
        ripples = emptyList()

        var settleAtMs = 0L
        var settleCount = -1
        var lastTouchCount = -1
        var lastMotionCount = -1
        var cachedEvents: List<DetectedEvent> = emptyList()
        var cachedMotion: List<MotionPoint> = emptyList()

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
                val session = withContext(Dispatchers.Default) {
                    AutoSegmenter.segment(Trace(SegmentKind.DRAW, live, motion), stringMode)
                }
                cachedEvents = session.events
                cachedMotion = session.motion
            }

            val now = SystemClock.elapsedRealtime()
            val pointerDown = recorder.isPointerDown
            val shakingNow = enrolled.events.any { it.kind == SegmentKind.SHAKE } && recorder.isShakingNow(now)
            val activelyCapturing = pointerDown || shakingNow
            val lastUpMs = recorder.lastActionUpElapsedMs
            val isSignature = SessionScorer.isSignatureRoutine(enrolled)

            if (activelyCapturing) {
                if (phase != LockOverlayPhase.LISTENING) {
                    phase = LockOverlayPhase.LISTENING
                }
                settleAtMs = 0L
            } else if (!enrolled.isEmpty && cachedEvents.isNotEmpty()) {
                if (!isSignature && cachedEvents.size >= enrolled.events.size &&
                    (cachedEvents.size != settleCount || settleAtMs == 0L)
                ) {
                    settleCount = cachedEvents.size
                    settleAtMs = now + IDLE_SETTLE_AFTER_UP_MS
                }
                val nearTrigger = if (isSignature) {
                    lastUpMs > 0L && (now - lastUpMs) >= (IDLE_SETTLE_AFTER_UP_MS - 150L)
                } else {
                    cachedEvents.size >= enrolled.events.size
                }
                if (nearTrigger && phase != LockOverlayPhase.VERIFYING) {
                    phase = LockOverlayPhase.VERIFYING
                }

                if (AutoSegmenter.shouldTriggerAutoVerify(
                        enrolled = enrolled,
                        detected = cachedEvents,
                        isPointerDown = activelyCapturing,
                        lastActionUpElapsedMs = lastUpMs,
                        nowElapsedMs = now,
                        settleAtElapsedMs = settleAtMs
                    )
                ) {
                    phase = LockOverlayPhase.VERIFYING
                    val finalTrace = recorder.stop()
                    val currentThreat = ThreatContext.resolve(context, preset)
                    threatCtx = currentThreat
                    val outcome = withContext(Dispatchers.Default) {
                        val attemptSession = AutoSegmenter.segment(finalTrace, stringMode)
                        MultiTakeScorer.bestOf(
                            references,
                            attemptSession,
                            currentThreat.effective
                        )
                    }
                    val res = outcome.best
                    if (res.passed) {
                        DashboardPreferences.recordUnlockAttemptAsync(
                            context,
                            res.toUnlockLogEntry(
                                timestampMs = System.currentTimeMillis(),
                                method = "Behavioral",
                                preset = if (currentThreat.elevatedByUsbDebugging) {
                                    "Strict (USB Debug)"
                                } else {
                                    currentThreat.effective.label
                                }
                            )
                        )
                        ProfileStore.resetFailedAttempts(context)
                        Watchdog.disarm(context)
                        attempts = 0
                        lockoutUntilMs = 0L
                        lockoutRemainingSec = 0
                        matchScorePercent = res.displayScorePercent
                        phase = LockOverlayPhase.SUCCESS
                        touchActive = false
                        touchVelocity = 0f
                        LockHaptics.unlockConfirm(view)
                        spawnRipple(
                            center = Offset(recorder.screenWidth * 0.5f, recorder.screenHeight * 0.5f),
                            isMint = true
                        )
                        delay(SUCCESS_SURGE_MS)
                        onUnlocked()
                    } else {
                        val attemptTs = System.currentTimeMillis()
                        DashboardPreferences.recordUnlockAttemptAsync(
                            context,
                            res.toUnlockLogEntry(
                                timestampMs = attemptTs,
                                method = "Behavioral",
                                preset = if (currentThreat.elevatedByUsbDebugging) {
                                    "Strict (USB Debug)"
                                } else {
                                    currentThreat.effective.label
                                }
                            )
                        )
                        val updated = ProfileStore.recordFailedAttempt(context)
                        attempts = updated.failedAttempts
                        lockoutUntilMs = updated.lockoutUntilMs
                        lockoutRemainingSec = LockoutPolicy.remainingSeconds(lockoutUntilMs)
                        touchActive = false
                        touchVelocity = 0f
                        LockHaptics.rejectDoubleBuzz(view)
                        mismatchMessage = when {
                            lockoutRemainingSec > 0 ->
                                "Too many failed attempts • Wait ${lockoutRemainingSec}s"
                            attempts >= attemptsBeforePin ->
                                "Failed $attempts attempts. Retry or unlock with recovery."
                            else -> res.headline
                        }
                        matchScorePercent = res.displayScorePercent
                        phase = LockOverlayPhase.MISMATCH
                    }
                    break
                }
            } else {
                settleCount = -1
                settleAtMs = 0L
            }
            delay(60)
        }
    }

    LaunchedEffect(phase) {
        if (phase == LockOverlayPhase.SUCCESS) {
            delay(SUCCESS_SURGE_MS)
            onUnlocked()
        }
    }

    val capturing = phase == LockOverlayPhase.LISTENING || phase == LockOverlayPhase.VERIFYING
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
    ) {
        LockOverlayScreen(
            phase = phase,
            securityLevel = threatCtx.effective.label,
            ripples = ripples,
            onPruneRipples = { cutoff ->
                val kept = ripples.filter { it.createdAtMs > cutoff }
                if (kept.size != ripples.size) ripples = kept
            },
            pitchDeg = livePitch,
            rollDeg = liveRoll,
            touchIntensity = if (touchActive) 1f else 0f,
            touchFocus = touchFocus,
            gyroRotationNorm = liveGyroRate,
            touchVelocityNorm = touchVelocity,
            effectivePressureNorm = effectivePressure,
            mismatchMessage = mismatchMessage,
            attemptsUsed = attempts,
            attemptsBeforePin = attemptsBeforePin,
            hasFallbackPin = hasFallbackPin,
            canUseDeviceCredential = canUseDeviceCredential,
            isThreatElevated = threatCtx.elevatedByUsbDebugging,
            lockoutRemainingSeconds = lockoutRemainingSec,
            kineticEffectsState = kineticEffectsState,
            matchScorePercent = matchScorePercent,
            onRetry = {
                if (lockoutRemainingSec == 0) {
                    attemptEpoch += 1
                }
            },
            onVerifyFallbackPin = { pin ->
                if (lockoutRemainingSec > 0) return@LockOverlayScreen false
                if (ProfileStore.verifyFallbackPin(context, pin)) {
                    DashboardPreferences.recordUnlockAttemptAsync(
                        context,
                        UnlockLogEntry(
                            timestampMs = System.currentTimeMillis(),
                            score = 100f,
                            passed = true,
                            method = "Fallback PIN",
                            detail = "Emergency PIN verified",
                            preset = preset.label
                        )
                    )
                    ProfileStore.resetFailedAttempts(context)
                    Watchdog.disarm(context)
                    attempts = 0
                    lockoutUntilMs = 0L
                    lockoutRemainingSec = 0
                    phase = LockOverlayPhase.SUCCESS
                    true
                } else {
                    val updated = ProfileStore.recordFailedAttempt(context)
                    attempts = updated.failedAttempts
                    lockoutUntilMs = updated.lockoutUntilMs
                    lockoutRemainingSec = LockoutPolicy.remainingSeconds(lockoutUntilMs)
                    mismatchMessage = if (lockoutRemainingSec > 0) {
                        "Too many failed attempts • Wait ${lockoutRemainingSec}s"
                    } else {
                        "Incorrect fallback PIN (${updated.failedAttempts} failed attempts)"
                    }
                    false
                }
            },
            onUseDeviceCredential = {
                if (lockoutRemainingSec > 0) return@LockOverlayScreen
                onRequestDeviceCredential {
                    DashboardPreferences.recordUnlockAttemptAsync(
                        context,
                        UnlockLogEntry(
                            timestampMs = System.currentTimeMillis(),
                            score = 100f,
                            passed = true,
                            method = "System Recovery",
                            detail = "Verified via device credential",
                            preset = preset.label
                        )
                    )
                    attempts = 0
                    lockoutUntilMs = 0L
                    lockoutRemainingSec = 0
                    phase = LockOverlayPhase.SUCCESS
                }
            }
        )
    }
}

/** Shown when the phone locks but no routine has been enrolled. */
@Composable
private fun NoRoutineNotice(onGiveUp: () -> Unit) {
    GeminiAuroraWashBackground(
        state = AuroraState.WARNING,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                Icons.Default.Lock,
                contentDescription = null,
                tint = GeminiColors.Warning,
                modifier = Modifier.size(64.dp)
            )
            Text(
                "No routine set up",
                style = MaterialTheme.typography.titleLarge,
                color = GeminiColors.TextPrimary,
                modifier = Modifier.padding(top = 16.dp)
            )
            Text(
                "The lock is on but there is nothing to match against.",
                style = MaterialTheme.typography.bodyMedium,
                color = GeminiColors.TextSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp)
            )
            Button(onClick = onGiveUp, modifier = Modifier.padding(top = 24.dp)) {
                Text("Open the app")
            }
        }
    }
}
