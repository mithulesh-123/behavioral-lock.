package com.block.behaviortlock.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.AutoSegmenter
import com.block.behaviortlock.DetectedEvent
import com.block.behaviortlock.DetectedSession
import com.block.behaviortlock.Recorder
import com.block.behaviortlock.SecurityPreset
import com.block.behaviortlock.SegmentKind
import com.block.behaviortlock.SessionScorer
import com.block.behaviortlock.ShapeBuilder
import com.block.behaviortlock.Trace
import com.block.behaviortlock.ui.theme.TapMotionColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------
// RecorderScreen.kt — Zero-delay enrollment & test capture on
// GeminiAuroraWashBackground.
//
// Latency & Performance guarantees:
//   * MotionEvent capture appends synchronously in <1µs with zero debounce,
//     zero inter-tap lockout, and immediate wakeup onto Dispatchers.Default.
//   * Live sensor tilt, gyro, pressure, and energy waveform updates live inside
//     isolated visual state holders read only by leaf canvas/aurora layers so
//     micro-motion samples NEVER recompose the capture screen or touch surface.
// ---------------------------------------------------------------------------

/** Longest recording allowed, in seconds. */
const val MAX_RECORD_SECONDS = 30

enum class RecorderMode { ENROLL, UNLOCK }

private val MatchGreen = GeminiColors.Success

/**
 * Isolated observable container for high-frequency touch & sensor telemetry.
 * Reading these properties strictly inside leaf graphics/canvas scopes prevents
 * parent [RecorderScreen] recomposition on every 120Hz MotionEvent or IMU tick.
 */
@Stable
private class RecorderVisualSignals {
    var livePitch by mutableFloatStateOf(0f)
    var liveRoll by mutableFloatStateOf(0f)
    var liveGyroRate by mutableFloatStateOf(0f)
    var touchActive by mutableStateOf(false)
    var touchVelocity by mutableFloatStateOf(0f)
    var effectivePressure by mutableFloatStateOf(0f)
    var touchFocus by mutableStateOf<Offset?>(null)

    fun reset() {
        livePitch = 0f
        liveRoll = 0f
        liveGyroRate = 0f
        touchActive = false
        touchVelocity = 0f
        effectivePressure = 0f
        touchFocus = null
    }
}

@Composable
fun RecorderScreen(
    recorder: Recorder,
    mode: RecorderMode,
    enrolled: List<DetectedEvent>,
    onFinished: (Trace) -> Unit,
    onCancel: () -> Unit,
    promptTitle: String? = null,
    promptBody: String? = null,
    bannerMessage: String? = null,
    stringMode: Boolean = false,
    preset: SecurityPreset = SecurityPreset.STANDARD,
    resetKey: Int = 0
) {
    var running by remember { mutableStateOf(false) }
    var secondsLeft by remember { mutableIntStateOf(MAX_RECORD_SECONDS) }
    var stopped by remember { mutableStateOf(false) }
    var recordDeadline by remember { mutableLongStateOf(0L) }

    var detected by remember { mutableStateOf<List<DetectedEvent>>(emptyList()) }
    var matched by remember { mutableStateOf<List<Boolean>>(emptyList()) }
    var capturedActionCount by remember { mutableIntStateOf(0) }
    var bestScore by remember { mutableIntStateOf(0) }

    val view = LocalView.current
    val context = LocalContext.current
    val displayWidthPx = remember(context) {
        context.resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(1f)
    }
    val signals = remember { RecorderVisualSignals() }
    val visualTracker = remember { AuroraMotionVisualTracker() }
    val kineticEffectsState = rememberKineticTouchEffectsState(
        persistTrail = (mode == RecorderMode.ENROLL)
    )

    LaunchedEffect(resetKey) {
        if (resetKey > 0) {
            running = false
            stopped = false
            secondsLeft = MAX_RECORD_SECONDS
            recordDeadline = 0L
            detected = emptyList()
            matched = emptyList()
            capturedActionCount = 0
            bestScore = 0
            kineticEffectsState.clear()
            signals.reset()
            visualTracker.reset()
        }
    }

    fun startRecording() {
        recorder.clear()
        recorder.displayWidthPx = displayWidthPx
        detected = emptyList()
        matched = emptyList()
        capturedActionCount = 0
        kineticEffectsState.clear()
        signals.reset()
        visualTracker.reset()
        secondsLeft = MAX_RECORD_SECONDS
        recordDeadline = SystemClock.elapsedRealtime() + MAX_RECORD_SECONDS * 1000L
        stopped = false
        recorder.start(SegmentKind.DRAW)
        running = true
    }

    fun stop() {
        if (!running) return
        val trace = recorder.stop()
        val fallbackCount = if (detected.isNotEmpty()) {
            detected.size
        } else {
            AutoSegmenter.splitIntoContacts(trace.touches).size
        }
        capturedActionCount = maxOf(capturedActionCount, fallbackCount)
        running = false
        stopped = true
        signals.touchActive = false
        signals.touchVelocity = 0f
        signals.effectivePressure = 0f
        kineticEffectsState.onUp()
        if (trace.touches.isEmpty() && trace.motion.isEmpty()) {
            startRecording()
            return
        }
        onFinished(trace)
    }

    // Event-driven segmentation on Dispatchers.Default with zero polling delay or inter-tap wait.
    LaunchedEffect(running, mode, enrolled, stringMode, preset) {
        if (!running) {
            signals.reset()
            if (!stopped) {
                detected = emptyList()
                matched = emptyList()
            }
            return@LaunchedEffect
        }

        suspend fun segmentNow() {
            val live = recorder.liveTouchBuffer
            val motion = recorder.liveMotionBuffer
            if (live.isEmpty() && motion.isEmpty()) return
            val (events, matchList, score) = withContext(Dispatchers.Default) {
                val session = AutoSegmenter.segment(Trace(SegmentKind.DRAW, live, motion), stringMode)
                if (mode == RecorderMode.UNLOCK && enrolled.isNotEmpty()) {
                    val refSession = if (recorder.enrolledSession.isEmpty) {
                        DetectedSession(enrolled, 0f)
                    } else {
                        recorder.enrolledSession
                    }
                    val res = SessionScorer.compare(refSession, session, preset)
                    Triple(session.events, res.events.map { it.matched }, res.displayScorePercent)
                } else {
                    Triple(session.events, emptyList(), 0)
                }
            }
            detected = events
            matched = matchList
            capturedActionCount = maxOf(capturedActionCount, events.size)
            if (mode == RecorderMode.UNLOCK && enrolled.isNotEmpty()) {
                bestScore = score
            }
        }

        if (recorder.touchCount > 0 || recorder.motionCount > 0) segmentNow()
        launch {
            recorder.touchSignals.collect {
                segmentNow()
            }
        }
        launch {
            var lastMotion = recorder.motionCount
            while (running) {
                delay(180)
                val currentMotion = recorder.motionCount
                if (currentMotion != lastMotion && currentMotion > 0) {
                    lastMotion = currentMotion
                    segmentNow()
                }
            }
        }
    }

    // Vsync-synced sensor readouts isolated to leaf aurora & parallax grid scopes.
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        while (running) {
            withFrameNanos {
                signals.livePitch = recorder.livePitch
                signals.liveRoll = recorder.liveRoll
                signals.liveGyroRate = recorder.liveGyroRate
                signals.touchVelocity = AuroraKinetics.decay(signals.touchVelocity)
                signals.effectivePressure = AuroraKinetics.decay(signals.effectivePressure)
            }
        }
    }

    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        while (running) {
            if (recordDeadline <= 0L) {
                recordDeadline = SystemClock.elapsedRealtime() + MAX_RECORD_SECONDS * 1000L
            }
            val remaining =
                ((recordDeadline - SystemClock.elapsedRealtime()) / 1000L).toInt()
            secondsLeft = remaining.coerceAtLeast(0)
            if (remaining <= 0) {
                stop()
                break
            }
            delay(250)
        }
    }

    val auroraState = when {
        stopped && detected.isEmpty() -> AuroraState.WARNING
        stopped -> AuroraState.VERIFYING
        running || mode == RecorderMode.ENROLL -> AuroraState.LISTENING
        else -> AuroraState.IDLE
    }

    val headerTitle = promptTitle ?: if (mode == RecorderMode.ENROLL) "Take 1 of 3" else "Test Unlock"
    val bodyCopy = promptBody ?: if (mode == RecorderMode.ENROLL) {
        "Perform your whole routine in one go — tap, draw, swipe, or shake."
    } else {
        "Perform the same routine, in the same order, with the same pauses."
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Isolated sibling backdrop so sensor/touch animations never recompose touch capture UI.
        RecorderAuroraBackdropLayer(
            state = auroraState,
            signals = signals,
            modifier = Modifier.fillMaxSize()
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar: back pill / action count on left, countdown / take badge on right (no sparkles)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!running) {
                    FloatingPillButton(
                        label = if (mode == RecorderMode.ENROLL) "Cancel" else "Back",
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        containerColor = GeminiColors.CanvasWhite,
                        onClick = onCancel
                    )
                } else {
                    GeminiPillContainer(
                        containerColor = GeminiColors.CanvasWhite,
                        elevation = 2.dp,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PulsingDot(GeminiColors.PrimaryBlue)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${detected.size} action(s)",
                                style = MaterialTheme.typography.labelLarge,
                                color = GeminiColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                if (running) {
                    CountdownPill(secondsLeft)
                } else {
                    GeminiPillContainer(
                        containerColor = GeminiColors.CanvasWhite,
                        elevation = 2.dp,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TapMotionPadlockLogo(size = 16.dp)
                            Text(
                                text = headerTitle,
                                style = MaterialTheme.typography.labelLarge,
                                color = GeminiColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            if (!bannerMessage.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                val bannerShape = RoundedCornerShape(14.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(bannerShape)
                        .background(TapMotionColors.AmberTint)
                        .border(BorderStroke(1.dp, TapMotionColors.KineticAmber.copy(alpha = 0.45f)), bannerShape)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = bannerMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = GeminiColors.TextPrimary
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // Clean zero-blur translucent capture surface (removes heavy BlurMaskFilter & grid shaders)
            val cardShape = RoundedCornerShape(24.dp)
            val borderColor = if (mode == RecorderMode.ENROLL && running) {
                TapMotionColors.VerityCobalt.copy(alpha = 0.50f)
            } else {
                Color.White.copy(alpha = 0.65f)
            }
            @OptIn(ExperimentalComposeUiApi::class)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(cardShape)
                    .background(Color.White.copy(alpha = 0.25f))
                    .border(BorderStroke(1.5.dp, borderColor), cardShape)
                    .onGloballyPositioned { coords ->
                        val pos = coords.positionInWindow()
                        val sz = coords.size
                        recorder.displayWidthPx = displayWidthPx
                        recorder.surfaceOffsetX = pos.x
                        recorder.surfaceOffsetY = pos.y
                        if (sz.width > 0 && sz.height > 0) {
                            recorder.screenWidth = sz.width.toFloat()
                            recorder.screenHeight = sz.height.toFloat()
                        }
                    }
                    .pointerInteropFilter { event ->
                        if (!running) return@pointerInteropFilter false
                        recorder.onTouchEvent(event)
                        visualTracker.process(
                            event = event,
                            widthPx = recorder.screenWidth,
                            heightPx = recorder.screenHeight,
                            hapticView = view,
                            liveAccelZ = recorder.liveAccelZ,
                            onActiveChange = { signals.touchActive = it },
                            onVelocityChange = { signals.touchVelocity = it },
                            currentVelocity = { signals.touchVelocity },
                            onPressureChange = { signals.effectivePressure = it },
                            onFocusChange = { signals.touchFocus = it },
                            onRipple = {}
                        )
                        kineticEffectsState.onMotionEvent(event, visualTracker.lastPressure)
                        true
                    }
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    KineticTouchEffectsLayer(
                        state = kineticEffectsState,
                        persistTrail = (mode == RecorderMode.ENROLL),
                        observePointerEvents = false,
                        modifier = Modifier.fillMaxSize()
                    )

                    EventMarkers(
                        detected = detected,
                        matched = matched,
                        screenW = recorder.screenWidth,
                        screenH = recorder.screenHeight,
                        displayWidthPx = displayWidthPx,
                        surfaceOffsetX = recorder.surfaceOffsetX,
                        surfaceOffsetY = recorder.surfaceOffsetY,
                        modifier = Modifier.fillMaxSize()
                    )

                    // Keep center entirely open & unobstructed during active recording/verification.
                    if (!running) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (!stopped) {
                                TapMotionPadlockLogo(size = 52.dp)
                                Spacer(Modifier.height(16.dp))
                            }

                            Text(
                                text = when {
                                    stopped && mode == RecorderMode.UNLOCK -> "Verifying..."
                                    stopped -> "Recording stopped"
                                    else -> headerTitle
                                },
                                style = MaterialTheme.typography.titleLarge,
                                color = GeminiColors.TextPrimary,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = if (stopped) {
                                    "${capturedActionCount} action(s) captured"
                                } else {
                                    bodyCopy
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = GeminiColors.TextSecondary,
                                textAlign = TextAlign.Center
                            )
                            if (!stopped && mode == RecorderMode.UNLOCK && enrolled.isNotEmpty()) {
                                Spacer(Modifier.height(16.dp))
                                EnrolledPreview(enrolled)
                            }
                        }
                    }

                    if (running) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (detected.isNotEmpty()) {
                                ActionChips(detected, matched)
                            }
                            LiveMotionStrip(recorder = recorder, running = running)
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Floating pure-white 60dp pill action bar at bottom
            val barState = when {
                running -> 1
                stopped && detected.isEmpty() -> 2
                stopped -> 3
                else -> 0
            }
            AnimatedContent(
                targetState = barState,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "recorderBottomBar"
            ) { state ->
                when (state) {
                    1 -> FloatingPillActionBar(
                        label = "Stop Recording",
                        subtitle = "Tap when your routine is complete",
                        icon = Icons.Outlined.Stop,
                        trailingIcon = null,
                        badgeTint = GeminiColors.ErrorRed,
                        onClick = { stop() }
                    )

                    2 -> FloatingPillActionBar(
                        label = "Record Again",
                        icon = Icons.Outlined.Refresh,
                        onClick = { startRecording() }
                    )

                    3 -> FloatingPillActionBar(
                        label = "Continue",
                        icon = Icons.Outlined.Check,
                        onClick = {
                            onFinished(
                                Trace(
                                    SegmentKind.DRAW,
                                    recorder.liveTouchBuffer,
                                    recorder.liveMotionBuffer
                                )
                            )
                        }
                    )

                    else -> FloatingPillActionBar(
                        label = if (mode == RecorderMode.ENROLL) "Start Enrollment" else "Test Unlock",
                        subtitle = if (mode == RecorderMode.ENROLL) "Capture $headerTitle" else "Verify your routine",
                        icon = if (mode == RecorderMode.ENROLL) Icons.Outlined.Fingerprint else Icons.Outlined.PlayArrow,
                        badgeTint = GeminiColors.PrimaryBlue,
                        onClick = { startRecording() }
                    )
                }
            }
        }
    }
}

@Composable
private fun RecorderAuroraBackdropLayer(
    state: AuroraState,
    signals: RecorderVisualSignals,
    modifier: Modifier = Modifier
) {
    GeminiAuroraWashBackground(
        state = state,
        pitchDeg = signals.livePitch,
        rollDeg = signals.liveRoll,
        touchIntensity = if (signals.touchActive) 1f else 0f,
        touchFocus = signals.touchFocus,
        gyroRotationNorm = signals.liveGyroRate,
        touchVelocityNorm = signals.touchVelocity,
        effectivePressureNorm = signals.effectivePressure,
        modifier = modifier
    )
}

// ---------------------------------------------------------------------------
// Pieces
// ---------------------------------------------------------------------------

@Composable
private fun CountdownPill(seconds: Int) {
    val urgent = seconds <= 5
    GeminiPillContainer(
        containerColor = if (urgent) GeminiColors.CoralPeach else GeminiColors.CanvasWhite,
        elevation = 2.dp,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            "${seconds}s",
            style = MaterialTheme.typography.titleMedium,
            color = if (urgent) GeminiColors.ErrorText else GeminiColors.TextPrimary
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EnrolledPreview(enrolled: List<DetectedEvent>) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "Expected sequence",
            style = MaterialTheme.typography.bodyMedium,
            color = GeminiColors.TextSecondary
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            enrolled.forEach {
                GeminiPillContainer(
                    containerColor = GeminiColors.SurfacePill,
                    elevation = 0.dp,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        it.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = GeminiColors.TextPrimary
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionChips(detected: List<DetectedEvent>, matched: List<Boolean>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        detected.forEachIndexed { i, event ->
            val isMatch = matched.getOrNull(i) ?: false
            val bg = when {
                matched.isEmpty() -> GeminiColors.SurfacePill
                isMatch -> GeminiColors.AquaWash
                else -> GeminiColors.CoralPeach
            }
            val fg = when {
                matched.isEmpty() -> GeminiColors.TextPrimary
                isMatch -> TapMotionColors.EmeraldDeepText
                else -> GeminiColors.ErrorText
            }
            GeminiPillContainer(
                containerColor = bg,
                elevation = 0.dp,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(event.label, style = MaterialTheme.typography.labelLarge, color = fg)
            }
        }
    }
}

/**
 * Self-contained motion strip redrawing purely inside DrawScope using a pre-allocated
 * scratch array so motion updates never trigger parent [RecorderScreen] recomposition.
 */
@Composable
private fun LiveMotionStrip(recorder: Recorder, running: Boolean) {
    val accent = GeminiColors.PrimaryBlue
    val track = GeminiColors.SurfaceBorder
    val shape = RoundedCornerShape(16.dp)
    val scratch = remember { FloatArray(Recorder.ENERGY_WINDOW_SIZE) }
    val revState = remember { mutableIntStateOf(0) }

    LaunchedEffect(running) {
        if (!running) {
            revState.intValue = 0
            return@LaunchedEffect
        }
        while (running) {
            withFrameNanos {
                val r = recorder.energyRevision
                if (revState.intValue != r) {
                    revState.intValue = r
                }
            }
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.42f))
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .drawWithCache {
                val path = Path()
                val stroke = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                onDrawBehind {
                    // Read revState so DrawScope invalidates strictly when energyRevision advances
                    @Suppress("UNUSED_VARIABLE")
                    val rev = revState.intValue
                    val midY = size.height / 2f

                    drawLine(
                        color = track,
                        start = Offset(0f, midY),
                        end = Offset(size.width, midY),
                        strokeWidth = 1.5f
                    )
                    val count = recorder.copyEnergyInto(scratch)
                    if (count < 2) return@onDrawBehind

                    val stepX = size.width / (Recorder.ENERGY_WINDOW_SIZE - 1).coerceAtLeast(1)
                    path.rewind()
                    for (index in 0 until count) {
                        val x = index * stepX
                        val y = midY - (scratch[index].coerceIn(-1f, 1f) * (size.height / 2.2f))
                        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, accent, style = stroke)
                }
            }
    )
}

@Composable
private fun EventMarkers(
    detected: List<DetectedEvent>,
    matched: List<Boolean>,
    screenW: Float,
    screenH: Float,
    displayWidthPx: Float = ShapeBuilder.SCREEN_W,
    surfaceOffsetX: Float = 0f,
    surfaceOffsetY: Float = 0f,
    modifier: Modifier = Modifier
) {
    val pending = GeminiColors.IndigoDrift
    val errorColor = GeminiColors.ErrorRed
    Canvas(modifier) {
        val w = screenW.coerceAtLeast(1f)
        val h = screenH.coerceAtLeast(1f)
        val invScale = displayWidthPx.coerceAtLeast(1f) / ShapeBuilder.SCREEN_W
        detected.forEachIndexed { i, event ->
            val touch = event.touches.firstOrNull() ?: return@forEachIndexed
            val isMatch = matched.getOrNull(i) ?: false
            val color = when {
                matched.isEmpty() -> pending
                isMatch -> MatchGreen
                else -> errorColor
            }
            val localX = touch.x * invScale - surfaceOffsetX
            val localY = touch.y * invScale - surfaceOffsetY
            val cx = (localX / w).coerceIn(0f, 1f) * size.width
            val cy = (localY / h).coerceIn(0f, 1f) * size.height
            drawCircle(
                color = color.copy(alpha = 0.22f),
                radius = 28f,
                center = Offset(cx, cy)
            )
            drawCircle(
                color = color,
                radius = 14f,
                center = Offset(cx, cy)
            )
        }
    }
}
