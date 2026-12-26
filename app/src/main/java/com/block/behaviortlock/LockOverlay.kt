package com.block.behaviortlock

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.block.behaviortlock.ui.AURORA_RIPPLE_DURATION_MS
import com.block.behaviortlock.ui.AuroraKinetics
import com.block.behaviortlock.ui.AuroraMotionVisualTracker
import com.block.behaviortlock.ui.AuroraRipple
import com.block.behaviortlock.ui.BlockTheme
import com.block.behaviortlock.ui.KineticTouchEffectsState
import com.block.behaviortlock.ui.LockOverlayPhase
import com.block.behaviortlock.ui.LockOverlayScreen
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

// ---------------------------------------------------------------------------
// LockOverlay.kt — full-screen behavioral lock overlay hosted in WindowManager
// with ComposeView + hardware-accelerated LockOverlayScreen.
//
// Security & Reliability guarantees:
//   * No unauthenticated auto-dismiss timeout: unlocks ONLY via verified
//     behavioral routine, verified PBKDF2 Fallback PIN, or native OS
//     DEVICE_CREDENTIAL / BiometricPrompt recovery.
//   * FLAG_SECURE prevents screenshots / recents previews.
//   * Focusable host intercepts Back / Recents / Home keys; screenOrientation
//     is locked to prevent rotation resets; failedAttempts persist in AES-GCM.
//   * Synchronized show/teardown prevents duplicate WindowManager overlays or
//     BadTokenException during rapid screen-off/screen-on toggling.
// ---------------------------------------------------------------------------

object LockOverlay {

    private const val IDLE_SETTLE_AFTER_UP_MS = AutoSegmenter.IDLE_SETTLE_AFTER_UP_MS
    private const val SUCCESS_SURGE_MS = 520L
    private const val TAG = "BHT/Overlay"
    private const val REPORT_FILE = "last-attempt.txt"

    private val overlayLock = Any()

    private var windowManager: WindowManager? = null
    private var rootView: View? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var recorder: Recorder? = null
    private var enrolled: DetectedSession = DetectedSession()
    private var references: List<DetectedSession> = emptyList()
    private var selectedPreset: SecurityPreset = SecurityPreset.STANDARD
    private var activePreset: SecurityPreset = SecurityPreset.STANDARD

    private val handler = Handler(Looper.getMainLooper())
    private val evalExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "BHT-LockEval").apply { isDaemon = true }
    }
    private val evalInFlight = AtomicBoolean(false)
    private var attemptEpoch = 0
    private var lastTouchCount = -1
    private var lastMotionCount = -1

    @Volatile private var running = false
    @Volatile private var nativeRecoveryInProgress = false
    private var attemptsBeforePin = ProfileStore.DEFAULT_ATTEMPTS_BEFORE_PIN

    private var detected: List<DetectedEvent> = emptyList()
    private var detectedMotion: List<MotionPoint> = emptyList()
    private var settleAtElapsedMs = 0L
    private var settleEventCount = -1

    private val detectedGrip: Shape
        get() = ShapeBuilder.build(Trace(SegmentKind.TAP, emptyList(), detectedMotion))
    private var stringMode: Boolean = false
    private var judged: Boolean = false

    // -- Compose UI state observed by LockOverlayScreen ----------------------
    private var phaseState by mutableStateOf(LockOverlayPhase.LISTENING)
    private var securityLevelState by mutableStateOf("Standard")
    private var usbElevatedState by mutableStateOf(false)
    private var mismatchMessageState by mutableStateOf<String?>(null)
    private var matchScorePercentState by mutableStateOf<Int?>(null)
    private var attemptsUsedState by mutableIntStateOf(0)
    private var lockoutUntilMsState by mutableLongStateOf(0L)
    private var lockoutRemainingSecondsState by mutableIntStateOf(0)
    private var hasFallbackPinState by mutableStateOf(false)
    private var canUseDeviceCredentialState by mutableStateOf(false)
    private var pitchState by mutableFloatStateOf(0f)
    private var rollState by mutableFloatStateOf(0f)
    private var gyroRateState by mutableFloatStateOf(0f)
    private var touchIntensityState by mutableFloatStateOf(0f)
    private var touchVelocityState by mutableFloatStateOf(0f)
    private var effectivePressureState by mutableFloatStateOf(0f)
    private var touchFocusState by mutableStateOf<Offset?>(null)
    private var ripplesState by mutableStateOf<List<AuroraRipple>>(emptyList())

    private var nextRippleId = 1L
    private var lastHoldRippleAtMs = 0L
    private val visualTracker = AuroraMotionVisualTracker()
    private val kineticEffectsState = KineticTouchEffectsState()
    private var lastShakeRippleAtMs = 0L
    private var screenW = 1080f
    private var screenH = 2400f
    private var appContext: Context? = null

    val isShowing: Boolean
        get() = synchronized(overlayLock) { rootView != null }

    fun canDraw(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else true
    }

    /** Reset an in-progress touch attempt on screen-off without dismissing the lock. */
    fun onScreenOff() {
        handler.post {
            synchronized(overlayLock) {
                val rec = recorder ?: return@post
                if (rootView != null && running) {
                    startRecording(rec)
                }
            }
        }
    }

    /** Show the lock overlay safely on the main looper without duplicates. */
    fun show(context: Context) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { show(context.applicationContext) }
            return
        }

        synchronized(overlayLock) {
            if (rootView != null) {
                if (!nativeRecoveryInProgress) {
                    rootView?.visibility = View.VISIBLE
                }
                return
            }
            if (!canDraw(context)) return

            val profile = ProfileStore.load(context)
            val session = profile.enrolledSession()
            if (session.isEmpty || !profile.isRoutineUsable()) return

            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val sm = context.getSystemService(Context.SENSOR_SERVICE) as android.hardware.SensorManager
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            val rec = Recorder(sm)

            screenW = context.resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(1f)
            screenH = context.resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(1f)
            rec.screenWidth = screenW
            rec.screenHeight = screenH

            enrolled = session
            references = profile.allSessions().ifEmpty { listOf(session) }
            selectedPreset = profile.preset
            refreshThreatContext(context)
            attemptsBeforePin = profile.attemptsBeforePin.coerceAtLeast(3)

            recorder = rec
            running = false
            nativeRecoveryInProgress = false
            detected = emptyList()
            detectedMotion = emptyList()
            stringMode = profile.stringMode
            judged = false

            attemptsUsedState = profile.failedAttempts
            lockoutUntilMsState = profile.lockoutUntilMs
            lockoutRemainingSecondsState = LockoutPolicy.remainingSeconds(profile.lockoutUntilMs)
            hasFallbackPinState = profile.hasFallbackPin
            canUseDeviceCredentialState = km.isDeviceSecure
            phaseState = if (lockoutRemainingSecondsState > 0 || profile.failedAttempts >= attemptsBeforePin) {
                mismatchMessageState = if (lockoutRemainingSecondsState > 0) {
                    "Too many failed attempts • Wait ${lockoutRemainingSecondsState}s"
                } else {
                    "Too many failed attempts (${profile.failedAttempts}). Retry or use recovery."
                }
                LockOverlayPhase.MISMATCH
            } else {
                mismatchMessageState = null
                LockOverlayPhase.LISTENING
            }
            if (lockoutRemainingSecondsState > 0) {
                scheduleCooldownTicker()
            }
            pitchState = 0f
            rollState = 0f
            touchIntensityState = 0f
            touchFocusState = null
            ripplesState = emptyList()

            val owner = OverlayLifecycleOwner()
            val view = buildView(context, rec, owner)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_SECURE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                screenOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            try {
                wm.addView(view, params)
                windowManager = wm
                rootView = view
                lifecycleOwner = owner
                Log.d(TAG, "Overlay shown (preset=${activePreset.label})")
                if (phaseState == LockOverlayPhase.LISTENING) {
                    startRecording(rec)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to attach overlay window — falling back to LockActivity", t)
                owner.destroy()
                teardownLocked()
                runCatching {
                    context.startActivity(
                        Intent(context, LockActivity::class.java).apply {
                            addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    Intent.FLAG_ACTIVITY_NO_ANIMATION
                            )
                        }
                    )
                }
            }
        }
    }

    /** Hide the lock and hand the phone back after authentication. */
    fun dismiss() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { dismiss() }
            return
        }
        synchronized(overlayLock) {
            handler.removeCallbacksAndMessages(null)
            recorder?.cancel()
            teardownLocked()
        }
    }

    internal fun onNativeRecoverySucceeded() {
        handler.post {
            synchronized(overlayLock) {
                nativeRecoveryInProgress = false
                if (rootView == null) return@post
                appContext?.let {
                    DashboardPreferences.recordUnlockAttemptAsync(
                        it,
                        UnlockLogEntry(
                            timestampMs = System.currentTimeMillis(),
                            score = 100f,
                            passed = true,
                            method = "System Recovery",
                            detail = "Verified via device credential",
                            preset = activePreset.label
                        )
                    )
                }
                running = false
                recorder?.stop()
                phaseState = LockOverlayPhase.SUCCESS
                rootView?.visibility = View.VISIBLE
                spawnRipple(Offset(screenW * 0.5f, screenH * 0.5f), isMint = true)
            }
            handler.postDelayed({ dismiss() }, SUCCESS_SURGE_MS)
        }
    }

    internal fun onNativeRecoveryCancelled(context: Context) {
        handler.post {
            synchronized(overlayLock) {
                nativeRecoveryInProgress = false
                val view = rootView
                if (view != null) {
                    view.visibility = View.VISIBLE
                    view.requestFocus()
                    if (!running && lockoutRemainingSecondsState == 0 && attemptsUsedState < attemptsBeforePin) {
                        recorder?.let { startRecording(it) }
                    }
                } else if (ProfileStore.load(context).lockEnabled) {
                    show(context.applicationContext)
                }
            }
        }
    }

    private fun teardownLocked() {
        Log.d(TAG, "Overlay released")
        val view = rootView
        val wm = windowManager
        val owner = lifecycleOwner
        if (view != null && wm != null && view.isAttachedToWindow) {
            runCatching { wm.removeViewImmediate(view) }
                .onFailure { runCatching { wm.removeView(view) } }
        }
        owner?.destroy()
        lifecycleOwner = null
        rootView = null
        windowManager = null
        recorder = null
        running = false
        nativeRecoveryInProgress = false
        ripplesState = emptyList()
        touchIntensityState = 0f
        touchVelocityState = 0f
        effectivePressureState = 0f
        gyroRateState = 0f
        visualTracker.reset()
    }

    // -- recording + scoring ---------------------------------------------------

    private fun refreshThreatContext(context: Context): EffectiveSecurityContext {
        val ctx = ThreatContext.resolve(context, selectedPreset)
        activePreset = ctx.effective
        securityLevelState = ctx.effective.label
        usbElevatedState = ctx.elevatedByUsbDebugging
        return ctx
    }

    private fun startRecording(rec: Recorder) {
        if (LockoutPolicy.remainingSeconds(lockoutUntilMsState) > 0) {
            scheduleCooldownTicker()
            return
        }
        appContext?.let { refreshThreatContext(it) }
        rec.clear()
        rec.start(SegmentKind.DRAW)
        running = true
        judged = false

        detected = emptyList()
        detectedMotion = emptyList()
        settleAtElapsedMs = 0L
        settleEventCount = -1
        attemptEpoch += 1
        lastTouchCount = -1
        lastMotionCount = -1
        evalInFlight.set(false)

        phaseState = LockOverlayPhase.LISTENING
        matchScorePercentState = null
        mismatchMessageState = null
        pitchState = 0f
        rollState = 0f
        gyroRateState = 0f
        touchIntensityState = 0f
        touchVelocityState = 0f
        effectivePressureState = 0f
        touchFocusState = null
        ripplesState = emptyList()
        kineticEffectsState.clear()
        visualTracker.reset()

        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isShowing) return
            tick()
            handler.postDelayed(this, 80)
        }
    }

    private fun tick() {
        val rec = recorder
        if (rec == null || !running || nativeRecoveryInProgress) return

        pitchState = rec.livePitch
        rollState = rec.liveRoll
        gyroRateState = rec.liveGyroRate
        touchVelocityState = AuroraKinetics.decay(touchVelocityState)
        effectivePressureState = AuroraKinetics.decay(effectivePressureState)
        val latestEnergy = rec.liveEnergy
        val nowUptime = SystemClock.uptimeMillis()
        if (abs(latestEnergy) > 0.48f && nowUptime - lastShakeRippleAtMs >= 260L) {
            lastShakeRippleAtMs = nowUptime
            spawnRipple(
                center = Offset(screenW * 0.5f, screenH * 0.5f),
                isMint = phaseState == LockOverlayPhase.VERIFYING
            )
        }

        val curTouchCount = rec.touchCount
        val curMotionCount = rec.motionCount
        if ((curTouchCount != lastTouchCount || curMotionCount != lastMotionCount) &&
            (curTouchCount > 0 || curMotionCount > 0) &&
            evalInFlight.compareAndSet(false, true)
        ) {
            lastTouchCount = curTouchCount
            lastMotionCount = curMotionCount
            val epoch = attemptEpoch
            val live = rec.liveTouchBuffer
            val motion = rec.liveMotionBuffer
            val isStr = stringMode
            evalExecutor.execute {
                val session = AutoSegmenter.segment(
                    Trace(SegmentKind.DRAW, live, motion),
                    isStr
                )
                handler.post {
                    evalInFlight.set(false)
                    if (!isShowing || !running || epoch != attemptEpoch || judged) return@post
                    detected = session.events
                    detectedMotion = session.motion
                }
            }
        }

        val now = SystemClock.elapsedRealtime()
        val pointerDown = rec.isPointerDown
        val shakingNow = enrolled.events.any { it.kind == SegmentKind.SHAKE } && rec.isShakingNow(now)
        val activelyCapturing = pointerDown || shakingNow
        val lastUpMs = rec.lastActionUpElapsedMs
        val isSignature = SessionScorer.isSignatureRoutine(enrolled)

        if (!enrolled.isEmpty && !judged) {
            if (activelyCapturing) {
                if (phaseState != LockOverlayPhase.LISTENING) {
                    phaseState = LockOverlayPhase.LISTENING
                }
                settleAtElapsedMs = 0L
            } else if (detected.isNotEmpty()) {
                if (!isSignature && detected.size >= enrolled.events.size &&
                    (detected.size != settleEventCount || settleAtElapsedMs == 0L)
                ) {
                    settleEventCount = detected.size
                    settleAtElapsedMs = now + IDLE_SETTLE_AFTER_UP_MS
                }
                val nearTrigger = if (isSignature) {
                    lastUpMs > 0L && (now - lastUpMs) >= (IDLE_SETTLE_AFTER_UP_MS - 150L)
                } else {
                    detected.size >= enrolled.events.size
                }
                if (nearTrigger && phaseState != LockOverlayPhase.VERIFYING) {
                    phaseState = LockOverlayPhase.VERIFYING
                }

                if (AutoSegmenter.shouldTriggerAutoVerify(
                        enrolled = enrolled,
                        detected = detected,
                        isPointerDown = activelyCapturing,
                        lastActionUpElapsedMs = lastUpMs,
                        nowElapsedMs = now,
                        settleAtElapsedMs = settleAtElapsedMs
                    )
                ) {
                    judged = true
                    phaseState = LockOverlayPhase.VERIFYING
                    val epoch = attemptEpoch
                    val finalTrace = rec.stop()
                    val isStr = stringMode
                    val snapRefs = references
                    val threatCtx = appContext?.let { refreshThreatContext(it) }
                    val preset = threatCtx?.effective ?: activePreset
                    val presetLogLabel = if (threatCtx?.elevatedByUsbDebugging == true) {
                        "Strict (USB Debug)"
                    } else {
                        preset.label
                    }
                    evalExecutor.execute {
                        val attemptSession = AutoSegmenter.segment(finalTrace, isStr)
                        val outcome = MultiTakeScorer.bestOf(
                            snapRefs,
                            attemptSession,
                            preset
                        )
                        val res = outcome.best
                        handler.post {
                            if (!isShowing || !running || epoch != attemptEpoch) return@post
                            if (res.passed) {
                                appContext?.let {
                                    DashboardPreferences.recordUnlockAttemptAsync(
                                        it,
                                        res.toUnlockLogEntry(
                                            timestampMs = System.currentTimeMillis(),
                                            method = "Behavioral",
                                            preset = presetLogLabel
                                        )
                                    )
                                }
                                finishAttempt(scorePercent = res.displayScorePercent)
                            } else {
                                val attemptTs = System.currentTimeMillis()
                                appContext?.let {
                                    DashboardPreferences.recordUnlockAttemptAsync(
                                        it,
                                        res.toUnlockLogEntry(
                                            timestampMs = attemptTs,
                                            method = "Behavioral",
                                            preset = presetLogLabel
                                        )
                                    )
                                }
                                showFailure(res)
                                logResult(res, attemptSession.events, outcome)
                            }
                        }
                    }
                }
            } else {
                settleEventCount = -1
                settleAtElapsedMs = 0L
            }
        }
    }

    private fun spawnRipple(center: Offset, isMint: Boolean, pressure: Float = 0.5f) {
        val now = SystemClock.uptimeMillis()
        val id = nextRippleId++
        val active = ripplesState.filter { now - it.createdAtMs < AURORA_RIPPLE_DURATION_MS }
        ripplesState = (active + AuroraRipple(
            id = id,
            center = center,
            createdAtMs = now,
            isMint = isMint,
            pressure = pressure.coerceIn(0f, 1f)
        )).takeLast(14)
    }

    private fun pruneRipples(cutoffMs: Long) {
        if (ripplesState.isEmpty()) return
        val kept = ripplesState.filter { it.createdAtMs > cutoffMs }
        if (kept.size != ripplesState.size) {
            ripplesState = kept
        }
    }

    private val cooldownRunnable = object : Runnable {
        override fun run() {
            if (!isShowing) return
            val remaining = LockoutPolicy.remainingSeconds(lockoutUntilMsState)
            lockoutRemainingSecondsState = remaining
            if (remaining > 0) {
                handler.postDelayed(this, 250L)
            } else if (phaseState == LockOverlayPhase.MISMATCH && attemptsUsedState >= attemptsBeforePin) {
                mismatchMessageState = "Failed $attemptsUsedState attempts. Retry or unlock with recovery."
            }
        }
    }

    private fun scheduleCooldownTicker() {
        handler.removeCallbacks(cooldownRunnable)
        lockoutRemainingSecondsState = LockoutPolicy.remainingSeconds(lockoutUntilMsState)
        if (lockoutRemainingSecondsState > 0) {
            handler.postDelayed(cooldownRunnable, 250L)
        }
    }

    private fun finishAttempt(scorePercent: Int? = 100) {
        handler.removeCallbacks(cooldownRunnable)
        running = false
        recorder?.stop()
        appContext?.let {
            ProfileStore.resetFailedAttempts(it)
            Watchdog.disarm(it)
        }
        attemptsUsedState = 0
        lockoutUntilMsState = 0L
        lockoutRemainingSecondsState = 0
        matchScorePercentState = scorePercent
        phaseState = LockOverlayPhase.SUCCESS
        touchIntensityState = 0f
        touchVelocityState = 0f
        LockHaptics.unlockConfirm(rootView)
        spawnRipple(Offset(screenW * 0.5f, screenH * 0.5f), isMint = true)
        handler.postDelayed({ dismiss() }, SUCCESS_SURGE_MS)
    }

    private fun showFailure(result: SessionResult) {
        running = false
        recorder?.stop()
        val updated = appContext?.let { ProfileStore.recordFailedAttempt(it) }
        val totalFails = updated?.failedAttempts ?: (attemptsUsedState + 1)
        attemptsUsedState = totalFails
        lockoutUntilMsState = updated?.lockoutUntilMs ?: lockoutUntilMsState
        lockoutRemainingSecondsState = LockoutPolicy.remainingSeconds(lockoutUntilMsState)
        touchIntensityState = 0f
        touchVelocityState = 0f
        LockHaptics.rejectDoubleBuzz(rootView)
        mismatchMessageState = when {
            lockoutRemainingSecondsState > 0 ->
                "Too many failed attempts • Wait ${lockoutRemainingSecondsState}s"
            totalFails >= attemptsBeforePin ->
                "Failed $totalFails attempts. Retry or unlock with recovery."
            else ->
                result.headline
        }
        matchScorePercentState = result.displayScorePercent
        phaseState = LockOverlayPhase.MISMATCH
        if (lockoutRemainingSecondsState > 0) {
            scheduleCooldownTicker()
        }
    }

    // -- logging ---------------------------------------------------------------

    private fun logResult(
        res: SessionResult,
        detected: List<DetectedEvent>,
        outcome: MultiTakeScorer.MatchOutcome
    ) {
        Log.d(
            TAG,
            "REFUSED preset=${activePreset.label} headline='${res.headline}' " +
                "total=${res.totalScore.toInt()} bestTake=${outcome.bestIndex + 1}/${outcome.results.size}"
        )
        runCatching {
            appContext?.openFileOutput(REPORT_FILE, Context.MODE_APPEND)?.use { out ->
                out.write(buildString {
                    appendLine("---- attempt (${activePreset.label}) ----")
                    appendLine("headline=${res.headline} passed=${res.passed} total=${res.totalScore}")
                    appendLine("countOk=${res.countOk} seqOk=${res.sequenceOk} rhythmOk=${res.rhythmOk} gripOk=${res.gripOk}")
                    appendLine("detected=${detected.joinToString { it.kind.name }}")
                }.toByteArray())
            }
        }
    }

    // -- ComposeView WindowManager host ----------------------------------------

    @SuppressLint("ViewConstructor")
    private fun buildView(
        context: Context,
        rec: Recorder,
        owner: OverlayLifecycleOwner
    ): View {
        appContext = context.applicationContext

        val root = OverlayTouchHost(context).apply {
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            filterTouchesWhenObscured = true
            @Suppress("DEPRECATION")
            systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            owner.attachTo(this)
        }

        val composeView = ComposeView(context).apply {
            filterTouchesWhenObscured = true
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                BlockTheme {
                    LockOverlayScreen(
                        phase = phaseState,
                        securityLevel = securityLevelState,
                        ripples = ripplesState,
                        onPruneRipples = ::pruneRipples,
                        pitchDeg = pitchState,
                        rollDeg = rollState,
                        touchIntensity = touchIntensityState,
                        touchFocus = touchFocusState,
                        gyroRotationNorm = gyroRateState,
                        touchVelocityNorm = touchVelocityState,
                        effectivePressureNorm = effectivePressureState,
                        mismatchMessage = mismatchMessageState,
                        attemptsUsed = attemptsUsedState,
                        attemptsBeforePin = attemptsBeforePin,
                        hasFallbackPin = hasFallbackPinState,
                        canUseDeviceCredential = canUseDeviceCredentialState,
                        isThreatElevated = usbElevatedState,
                        lockoutRemainingSeconds = lockoutRemainingSecondsState,
                        kineticEffectsState = kineticEffectsState,
                        matchScorePercent = matchScorePercentState,
                        onRetry = {
                            if (lockoutRemainingSecondsState == 0) {
                                startRecording(rec)
                            }
                        },
                        onVerifyFallbackPin = { pin ->
                            if (lockoutRemainingSecondsState > 0) return@LockOverlayScreen false
                            val c = appContext ?: return@LockOverlayScreen false
                            if (ProfileStore.verifyFallbackPin(c, pin)) {
                                DashboardPreferences.recordUnlockAttemptAsync(
                                    c,
                                    UnlockLogEntry(
                                        timestampMs = System.currentTimeMillis(),
                                        score = 100f,
                                        passed = true,
                                        method = "Fallback PIN",
                                        detail = "Emergency PIN verified",
                                        preset = activePreset.label
                                    )
                                )
                                finishAttempt()
                                true
                            } else {
                                val updated = ProfileStore.recordFailedAttempt(c)
                                attemptsUsedState = updated.failedAttempts
                                lockoutUntilMsState = updated.lockoutUntilMs
                                lockoutRemainingSecondsState = LockoutPolicy.remainingSeconds(lockoutUntilMsState)
                                mismatchMessageState = if (lockoutRemainingSecondsState > 0) {
                                    "Too many failed attempts • Wait ${lockoutRemainingSecondsState}s"
                                } else {
                                    "Incorrect fallback PIN (${updated.failedAttempts} failed attempts)"
                                }
                                if (lockoutRemainingSecondsState > 0) {
                                    scheduleCooldownTicker()
                                }
                                false
                            }
                        },
                        onUseDeviceCredential = {
                            if (lockoutRemainingSecondsState > 0) return@LockOverlayScreen
                            val c = appContext ?: return@LockOverlayScreen
                            if (!canUseDeviceCredentialState) return@LockOverlayScreen
                            synchronized(overlayLock) {
                                nativeRecoveryInProgress = true
                                rootView?.visibility = View.GONE
                            }
                            RecoveryAuthActivity.launch(c)
                        }
                    )
                }
            }
        }

        root.addView(
            composeView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        root.onRawTouch = { event ->
            if (running) {
                val w = root.width.toFloat().coerceAtLeast(screenW)
                val h = root.height.toFloat().coerceAtLeast(screenH)
                rec.displayWidthPx = w
                rec.surfaceOffsetX = 0f
                rec.surfaceOffsetY = 0f
                rec.screenWidth = w
                rec.screenHeight = h
                rec.onTouchEvent(event)
                val mintPhase = phaseState == LockOverlayPhase.VERIFYING
                visualTracker.process(
                    event = event,
                    widthPx = w,
                    heightPx = h,
                    hapticView = root,
                    liveAccelZ = rec.liveAccelZ,
                    onActiveChange = { touchIntensityState = if (it) 1f else 0f },
                    onVelocityChange = { touchVelocityState = it },
                    currentVelocity = { touchVelocityState },
                    onPressureChange = { effectivePressureState = it },
                    onFocusChange = { touchFocusState = it },
                    onRipple = { pos ->
                        if (mintPhase) {
                            spawnRipple(pos, isMint = true, pressure = visualTracker.lastPressure)
                        }
                    }
                )
                kineticEffectsState.onMotionEvent(event, visualTracker.lastPressure)
            }
        }

        root.onFocusLost = {
            if (isShowing && !nativeRecoveryInProgress) {
                root.requestFocus()
            }
        }

        return root
    }

    private class OverlayTouchHost(context: Context) : FrameLayout(context) {
        var onRawTouch: ((MotionEvent) -> Unit)? = null
        var onFocusLost: (() -> Unit)? = null

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (isObscuredTouch(ev)) return false
            onRawTouch?.invoke(ev)
            return super.dispatchTouchEvent(ev)
        }

        private fun isObscuredTouch(ev: MotionEvent): Boolean {
            val masked = MotionEvent.FLAG_WINDOW_IS_OBSCURED or
                MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED
            return (ev.flags and masked) != 0
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            return when (event.keyCode) {
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_APP_SWITCH,
                KeyEvent.KEYCODE_HOME,
                KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_SEARCH -> true // Swallow navigation/bypass keys while locked.
                else -> super.dispatchKeyEvent(event)
            }
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (!hasWindowFocus) onFocusLost?.invoke()
        }
    }

    private class OverlayLifecycleOwner :
        LifecycleOwner,
        SavedStateRegistryOwner,
        ViewModelStoreOwner {

        private val lifecycleRegistry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        private val store = ViewModelStore()

        override val lifecycle: Lifecycle get() = lifecycleRegistry
        override val savedStateRegistry: SavedStateRegistry
            get() = savedStateController.savedStateRegistry
        override val viewModelStore: ViewModelStore get() = store

        fun attachTo(view: View) {
            savedStateController.performAttach()
            savedStateController.performRestore(null)
            view.setViewTreeLifecycleOwner(this)
            view.setViewTreeSavedStateRegistryOwner(this)
            view.setViewTreeViewModelStoreOwner(this)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun destroy() {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            store.clear()
        }
    }
}
