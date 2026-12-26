package com.block.behaviortlock.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.AutoSegmenter
import com.block.behaviortlock.DetectedEvent
import com.block.behaviortlock.DetectedSession
import com.block.behaviortlock.EvaluatorXRay
import com.block.behaviortlock.MultiTakeScorer
import com.block.behaviortlock.Recorder
import com.block.behaviortlock.SecurityPreset
import com.block.behaviortlock.SessionResult
import com.block.behaviortlock.SessionScorer
import com.block.behaviortlock.ui.theme.TapMotionColors

// ---------------------------------------------------------------------------
// EnrolFlow.kt — enrollment review and verification screens styled in the
// Gemini light-mode aurora design language.
// ---------------------------------------------------------------------------

private val MatchGreen = GeminiColors.Success

/** Step 1: show detected actions with dwell/gap metrics, take count, and Test Unlock bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EnrolReviewScreen(
    summary: String,
    events: List<DetectedEvent>,
    holdPitch: Float? = null,
    holdRoll: Float? = null,
    holdWobble: Float? = null,
    takeCount: Int = 1,
    maxTakes: Int = 5,
    recommendedTakes: Int = 3,
    infoMessage: String? = null,
    onAddTake: () -> Unit = {},
    onRemoveTake: (Int) -> Unit = {},
    onRecordAgain: () -> Unit,
    onTest: () -> Unit,
    onDone: () -> Unit
) {
    GeminiAuroraWashBackground(
        state = if (events.size < 2) AuroraState.WARNING else AuroraState.SUCCESS,
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 20.dp, bottom = 148.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Column(Modifier.padding(horizontal = 4.dp)) {
                    Text(
                        "Routine recorded",
                        style = MaterialTheme.typography.headlineMedium,
                        color = GeminiColors.TextPrimary
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Detected actions and timing metrics from your enrollment:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GeminiColors.TextSecondary
                    )
                }

                AnimatedContent(
                    targetState = events,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "reviewEvents"
                ) { currentEvents ->
                    SectionCard {
                        Column {
                            TechSectionHeader(
                                title = "DETECTED ACTIONS & PRESSURE TELEMETRY",
                                subtitle = summary
                            )
                            Spacer(Modifier.height(14.dp))
                            SegmentIconRow(currentEvents, iconSize = 38.dp)
                            Spacer(Modifier.height(16.dp))
                            RoutineTimeline(currentEvents)
                            Spacer(Modifier.height(18.dp))
                            RoutineMetricsList(currentEvents)
                        }
                    }
                }

                AnimatedContent(
                    targetState = takeCount,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "reviewTakes"
                ) { currentTakes ->
                    ElectricBorderCard(
                        active = currentTakes < maxTakes,
                        cornerRadius = 24.dp,
                        containerColor = GeminiSoftCardColor,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SectionCard(
                            title = "Recordings",
                            subtitle = "Take $currentTakes of $maxTakes",
                            containerColor = Color.Transparent
                        ) {
                        Column {
                            if (infoMessage != null) {
                                Text(
                                    infoMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = GeminiColors.PrimaryBlue
                                )
                                Spacer(Modifier.height(10.dp))
                            }
                            Text(
                                if (currentTakes < recommendedTakes)
                                    "Record $recommendedTakes takes so the lock learns your natural variation."
                                else
                                    "Good — this routine covers your normal variation across $currentTakes takes.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = GeminiColors.TextSecondary
                            )
                            Spacer(Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                repeat(maxTakes) { i ->
                                    val filled = i < currentTakes
                                    Box(
                                        Modifier
                                            .size(if (filled) 12.dp else 10.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (filled) GeminiColors.PrimaryBlue
                                                else GeminiColors.SurfacePill
                                            )
                                    )
                                }
                            }
                            if (currentTakes < maxTakes) {
                                Spacer(Modifier.height(14.dp))
                                FloatingPillButton(
                                    label = "Record Take ${currentTakes + 1} of $maxTakes",
                                    icon = Icons.Outlined.Fingerprint,
                                    containerColor = GeminiColors.CanvasWhite,
                                    onClick = onAddTake,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (currentTakes > 1) {
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    "Remove a take:",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = GeminiColors.TextSecondary
                                )
                                Spacer(Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    repeat(currentTakes) { i ->
                                        FloatingPillButton(
                                            label = "Take ${i + 1}",
                                            icon = Icons.Outlined.Close,
                                            containerColor = GeminiColors.SurfacePill,
                                            onClick = { onRemoveTake(i) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }
                }

                if (holdPitch == null || holdRoll == null || holdWobble == null) {
                    SectionCard(title = "Recorded lying flat") {
                        Column {
                            HoldPreviewRow(
                                pitchDeg = null,
                                rollDeg = null,
                                wobbleDeg = null
                            )
                            Spacer(Modifier.height(14.dp))
                            FloatingPillButton(
                                label = "Re-record while holding phone",
                                icon = Icons.Outlined.Refresh,
                                containerColor = GeminiColors.CanvasWhite,
                                onClick = onRecordAgain,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                if (events.size < 2) {
                    SectionCard(title = "Add more actions") {
                        Text(
                            "This routine has only ${events.size} action. Do at least two " +
                                "different actions — for example tap three times, then draw " +
                                "a shape — so the lock is secure.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = GeminiColors.ErrorRed
                        )
                    }
                }

                if (summary.split(" ").size > 15) {
                    SectionCard(title = "That's a long routine") {
                        Text(
                            "This routine has many actions. A shorter one is faster to " +
                                "perform every day.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = GeminiColors.TextSecondary
                        )
                    }
                }
            }

            // Floating bottom pill actions
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                FloatingPillButton(
                    label = "Record Routine Again",
                    icon = Icons.Outlined.Refresh,
                    containerColor = GeminiColors.SurfacePill,
                    onClick = onRecordAgain
                )
                FloatingPillActionBar(
                    label = "Test Unlock",
                    subtitle = "Verify your routine works reliably",
                    icon = Icons.Outlined.PlayArrow,
                    badgeTint = GeminiColors.PrimaryBlue,
                    onClick = onTest
                )
            }
        }
    }
}

/**
 * Step 2: the user immediately tries their routine on the same animated
 * recorder before finishing setup.
 */
@Composable
fun TestRoutineScreen(
    recorder: Recorder,
    enrolled: List<DetectedEvent>,
    enrolledSessions: List<DetectedSession> = emptyList(),
    result: SessionResult?,
    onResult: (SessionResult) -> Unit,
    onBack: () -> Unit,
    onFinish: () -> Unit,
    preset: SecurityPreset = SecurityPreset.STANDARD,
    stringMode: Boolean = false
) {
    var dismissed by remember { mutableStateOf(false) }
    var localResult by remember { mutableStateOf<SessionResult?>(null) }
    val shownResult = if (dismissed) null else (localResult ?: result)
    var attempt by remember { mutableIntStateOf(0) }

    Box(Modifier.fillMaxSize()) {
        RecorderScreen(
            recorder = recorder,
            mode = RecorderMode.UNLOCK,
            enrolled = enrolled,
            stringMode = stringMode,
            preset = preset,
            resetKey = attempt,
            onFinished = { trace ->
                val attemptSession = AutoSegmenter.segment(trace, stringMode)
                val refs = enrolledSessions.ifEmpty {
                    if (recorder.enrolledSession.isEmpty) emptyList() else listOf(recorder.enrolledSession)
                }
                val scored = MultiTakeScorer.bestOf(refs, attemptSession, preset).best
                localResult = scored
                dismissed = false
                onResult(scored)
            },
            onCancel = onBack
        )

        AnimatedContent(
            targetState = shownResult,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "testResultOverlay"
        ) { activeResult ->
            if (activeResult != null) {
                TestResultSheet(
                    result = activeResult,
                    threshold = (preset.minTotalScore * 100f).toInt(),
                    onRetry = {
                        recorder.clear()
                        localResult = null
                        dismissed = true
                        attempt += 1
                    },
                    onDone = onFinish
                )
            }
        }
    }
}

/** The pass/fail panel shown after testing. */
@Composable
private fun TestResultSheet(
    result: SessionResult,
    threshold: Int = CountUpMath.DEFAULT_THRESHOLD,
    onRetry: () -> Unit,
    onDone: () -> Unit
) {
    val color = if (result.passed) MatchGreen else GeminiColors.ErrorRed
    var showXRay by remember(result) { mutableStateOf(true) }
    val displayScorePercent = remember(result) { result.displayScorePercent }
    val xray = remember(result, displayScorePercent) {
        EvaluatorXRay.fromSessionResult(result, displayScorePercent = displayScorePercent)
    }

    GeminiAuroraWashBackground(
        state = if (result.passed) AuroraState.SUCCESS else AuroraState.MISMATCH,
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .padding(top = 28.dp, bottom = 148.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                BiometricOrbVisualizer(
                    phase = if (result.passed) LockOverlayPhase.SUCCESS else LockOverlayPhase.MISMATCH,
                    orbSize = 140.dp,
                    scorePercent = displayScorePercent
                )
                if (result.passed) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(TapMotionColors.EmeraldTint)
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        DecryptedStatusText(
                            text = "ACCESS GRANTED",
                            animationKey = result,
                            color = TapMotionColors.BiometricEmerald,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "It works!",
                        style = MaterialTheme.typography.headlineMedium,
                        color = color
                    )
                } else {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(TapMotionColors.CrimsonTint)
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        GlitchAlertText(
                            text = "UNLOCK FAILED",
                            foregroundColor = TapMotionColors.AlertCrimson,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            animationKey = result,
                            triggerHaptic = true
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    GlitchAlertText(
                        text = result.headline.ifBlank { "Behavior did not match" },
                        foregroundColor = TapMotionColors.ObsidianSlate,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        animationKey = result,
                        triggerHaptic = false
                    )
                }
                Spacer(Modifier.height(6.dp))
                CountUpScoreText(
                    targetScore = displayScorePercent,
                    threshold = threshold,
                    prefix = "Overall match: ",
                    suffix = "%",
                    animationKey = result,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(Modifier.height(14.dp))

                // Optional toggle pill for the 4-axis Evaluator X-Ray Breakdown card
                GeminiPillContainer(
                    containerColor = GeminiColors.CanvasWhite.copy(alpha = 0.94f),
                    elevation = 2.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                    modifier = Modifier.clickable { showXRay = !showXRay }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TapMotionPadlockLogo(size = 16.dp)
                        Text(
                            text = if (showXRay) "Hide Evaluator X-Ray" else "Show Evaluator X-Ray",
                            style = MaterialTheme.typography.labelLarge,
                            color = GeminiColors.TextPrimary
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showXRay,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column {
                        Spacer(Modifier.height(14.dp))
                        EvaluatorXRayCard(
                            xray = xray,
                            threshold = threshold
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                SectionCard(title = "Action by action") {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        result.events.forEach { match ->
                            Column {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        SegmentIconBadge(match.kind, size = 32.dp)
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            match.kind.label,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = GeminiColors.TextPrimary
                                        )
                                    }
                                    StatusPill(
                                        text = if (match.matched) "Matched" else "Off",
                                        color = if (match.matched) MatchGreen else GeminiColors.ErrorRed
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                ScoreBar(
                                    progress = match.score / 100f,
                                    color = if (match.matched) MatchGreen else GeminiColors.ErrorRed
                                )
                                Spacer(Modifier.height(4.dp))
                                val summaryNote = if (match.pressureMeasured) {
                                    "${match.note} • Touch Pressure & Area: ${match.pressureScore.toInt()}%"
                                } else {
                                    match.note
                                }
                                Text(
                                    summaryNote,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = GeminiColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }

            // Floating bottom pill actions
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                FloatingPillButton(
                    label = "Try Again",
                    icon = Icons.Outlined.Refresh,
                    containerColor = GeminiColors.SurfacePill,
                    onClick = onRetry
                )
                if (result.passed) {
                    StarBorderButton(
                        label = "Save Profile",
                        subtitle = "AES-256 encrypted behavioral key",
                        icon = Icons.Outlined.Check,
                        badgeTint = MatchGreen,
                        onClick = onDone
                    )
                } else {
                    FloatingPillActionBar(
                        label = "Back to Review",
                        icon = Icons.Outlined.Check,
                        badgeTint = GeminiColors.TextPrimary,
                        onClick = onDone
                    )
                }
            }
        }
    }
}
