package com.block.behaviortlock

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// AppViewModel.kt — holds the app's state: enrolled behavioral template,
// reactive DataStore StateFlow lock control, unlock logs, and scoring.
// ---------------------------------------------------------------------------

/** Reactive UI model driving the Home / Main Dashboard with zero flicker. */
data class DashboardUiState(
    val lockEnabled: Boolean = false,
    val routineUsable: Boolean = false,
    val routineProblem: String? = null,
    val enrolled: Boolean = false,
    val takeCount: Int = 0,
    val maxTakes: Int = AppViewModel.MAX_TAKES,
    val actionSummary: String = "",
    val avgDwellMs: Float = 0f,
    val avgGapMs: Float = 0f,
    val postureLabel: String = "Flat Surface • Tilt Disabled",
    val hasEnrolledHold: Boolean = false,
    val securityPreset: SecurityPreset = SecurityPreset.STANDARD,
    val selectedPreset: SecurityPreset = SecurityPreset.STANDARD,
    val usbDebuggingActive: Boolean = false,
    val elevatedByUsbDebugging: Boolean = false,
    val enrolledEvents: List<DetectedEvent> = emptyList(),
    val recentLogsCount: Int = 0
)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private var profile = ProfileStore.load(app)

    // --- state exposed to the UI ---
    var enrolledTrace by mutableStateOf(profile.enrolledTrace)
        private set
    var enrolledSummary by mutableStateOf(profile.enrolledSummary)
        private set
    /** Additional recordings of the same routine, beyond the first. */
    var extraTraces by mutableStateOf(profile.extraTraces)
        private set
    var lockEnabled by mutableStateOf(profile.lockEnabled)
        private set
    var setupDone by mutableStateOf(profile.setupDone)
        private set
    var securityLevel by mutableStateOf(profile.securityLevel)
        private set
    var attemptsBeforePin by mutableStateOf(profile.attemptsBeforePin)
        private set
    var lockDelaySeconds by mutableStateOf(profile.lockDelaySeconds)
        private set
    var stringMode by mutableStateOf(profile.stringMode)
        private set
    var hasFallbackPin by mutableStateOf(profile.hasFallbackPin)
        private set

    /** The most recent unlock attempt, shown on the test/lock screen. */
    var lastResult by mutableStateOf<SessionResult?>(null)
        private set

    private var cachedEventsTrace: Trace? = null
    private var cachedEventsStringMode: Boolean = false
    private var cachedEventsList: List<DetectedEvent> = emptyList()

    /** The detected actions inside the enrolled routine, cached across recompositions. */
    val enrolledEvents: List<DetectedEvent>
        get() {
            val trace = enrolledTrace ?: return emptyList()
            if (trace === cachedEventsTrace && stringMode == cachedEventsStringMode) {
                return cachedEventsList
            }
            val computed = AutoSegmenter.segment(trace, stringMode).events
            cachedEventsTrace = trace
            cachedEventsStringMode = stringMode
            cachedEventsList = computed
            return computed
        }

    private val persistExecutor = Executors.newSingleThreadExecutor()
    private val pendingPersistCount = AtomicInteger(0)

    /** How many recordings the user has made. */
    val takeCount: Int get() = totalTakes()

    private val profileSnapshotFlow = MutableStateFlow(profile)
    private val usbDebuggingFlow = MutableStateFlow(ThreatContext.isUsbDebuggingEnabled(app))
    private val adbObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshThreatContext()
        }
    }

    /** Persisted DataStore lock state backed by StateFlow so UI state never resets or flickers. */
    val lockEnabledFlow: StateFlow<Boolean> = DashboardPreferences
        .lockEnabledFlow(app, defaultValue = profile.lockEnabled)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = profile.lockEnabled
        )

    /** Persisted recent unlock & test verification history backed by DataStore StateFlow. */
    val unlockLogs: StateFlow<List<UnlockLogEntry>> = DashboardPreferences
        .unlockLogsFlow(app)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    /** Combined reactive Dashboard state for zero-flicker rendering. */
    val dashboardState: StateFlow<DashboardUiState> = combine(
        lockEnabledFlow,
        profileSnapshotFlow,
        unlockLogs,
        usbDebuggingFlow
    ) { dsLockEnabled, currentProfile, logs, usbActive ->
        buildDashboardState(
            lockEnabled = dsLockEnabled && currentProfile.isRoutineUsable(),
            currentProfile = currentProfile,
            logsCount = logs.size,
            usbDebuggingActive = usbActive
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = buildDashboardState(
            lockEnabled = profile.lockEnabled && profile.isRoutineUsable(),
            currentProfile = profile,
            logsCount = 0,
            usbDebuggingActive = usbDebuggingFlow.value
        )
    )

    init {
        runCatching {
            app.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ADB_ENABLED),
                false,
                adbObserver
            )
        }
        viewModelScope.launch {
            DashboardPreferences.seedLockEnabledIfUnset(getApplication(), profile.lockEnabled)
            lockEnabledFlow.collect { dsEnabled ->
                val effective = dsEnabled && profile.isRoutineUsable()
                if (lockEnabled != effective) {
                    lockEnabled = effective
                }
            }
        }
    }

    override fun onCleared() {
        runCatching {
            getApplication<Application>().contentResolver.unregisterContentObserver(adbObserver)
        }
        persistExecutor.shutdown()
        super.onCleared()
    }

    fun refreshThreatContext() {
        usbDebuggingFlow.value = ThreatContext.isUsbDebuggingEnabled(getApplication())
    }

    companion object {
        const val MAX_TAKES = 3
        const val RECOMMENDED_TAKES = 3
    }

    val enrolledGrip: GripInfo
        get() = gripOf(enrolledTrace)

    sealed interface GripInfo {
        data object None : GripInfo
        data class Enrolled(val pitch: Float, val roll: Float, val jitter: Float) : GripInfo
    }

    private fun gripOf(trace: Trace?): GripInfo {
        val currentTrace = trace ?: return GripInfo.None
        val grip = ShapeBuilder.build(Trace(SegmentKind.TAP, emptyList(), currentTrace.motion))
        return if (grip.hasGrip) {
            GripInfo.Enrolled(grip.meanPitch, grip.meanRoll, grip.tiltJitterDeg)
        } else {
            GripInfo.None
        }
    }

    private fun buildDashboardState(
        lockEnabled: Boolean,
        currentProfile: ProfileStore.Profile,
        logsCount: Int,
        usbDebuggingActive: Boolean
    ): DashboardUiState {
        val events = currentProfile.enrolledSession().events
        val routineUsable = currentProfile.isRoutineUsable()
        val grip = gripOf(currentProfile.enrolledTrace)
        val takes = if (currentProfile.enrolledTrace == null) 0 else 1 + currentProfile.extraTraces.size
        val threatCtx = ThreatContext.resolveEffectivePreset(currentProfile.preset, usbDebuggingActive)

        val avgDwell = if (events.isNotEmpty()) {
            events.map { it.durationMs }.average().toFloat()
        } else {
            0f
        }
        val avgGap = when {
            events.size > 1 -> events.drop(1).map { it.gapBeforeMs }.average().toFloat()
            events.size == 1 -> events.first().gapBeforeMs
            else -> 0f
        }
        val postureLabel = when (grip) {
            is GripInfo.Enrolled -> "Handheld • Pitch ${grip.pitch.roundToInt()}°"
            is GripInfo.None -> "Flat Surface • Tilt Disabled"
        }

        return DashboardUiState(
            lockEnabled = lockEnabled,
            routineUsable = routineUsable,
            routineProblem = routineProblemFor(currentProfile),
            enrolled = currentProfile.enrolledTrace != null,
            takeCount = takes,
            maxTakes = MAX_TAKES,
            actionSummary = formatActionSummary(events, currentProfile.stringMode),
            avgDwellMs = avgDwell,
            avgGapMs = avgGap,
            postureLabel = postureLabel,
            hasEnrolledHold = grip is GripInfo.Enrolled,
            securityPreset = threatCtx.effective,
            selectedPreset = threatCtx.selected,
            usbDebuggingActive = threatCtx.usbDebuggingActive,
            elevatedByUsbDebugging = threatCtx.elevatedByUsbDebugging,
            enrolledEvents = events,
            recentLogsCount = logsCount
        )
    }

    private fun formatActionSummary(events: List<DetectedEvent>, stringMode: Boolean): String {
        if (events.isEmpty()) return ""
        val strokes = AutoSegmenter.splitIntoContacts(events.flatMap { it.touches }).size
        if (stringMode) {
            return if (strokes > 1) "Signature ($strokes strokes)" else "Continuous Signature"
        }
        if (SessionScorer.isSignatureRoutine(DetectedSession(events))) {
            return if (strokes > 1) "Signature ($strokes strokes)" else "Signature"
        }
        val counts = events.groupingBy { it.kind }.eachCount()
        return counts.entries.joinToString(", ") { (kind, count) ->
            val noun = when (kind) {
                SegmentKind.TAP -> if (count == 1) "Tap" else "Taps"
                SegmentKind.HOLD -> if (count == 1) "Hold" else "Holds"
                SegmentKind.SWIPE -> if (count == 1) "Swipe" else "Swipes"
                SegmentKind.DRAW -> if (count == 1) "Draw" else "Draws"
                SegmentKind.SHAKE -> if (count == 1) "Shake" else "Shakes"
                SegmentKind.STRING -> if (count == 1) "Stroke" else "Strokes"
            }
            "$count $noun"
        }
    }

    private fun persist() {
        val snapshot = profile.copy(
            enrolledTrace = enrolledTrace,
            extraTraces = extraTraces,
            enrolledSummary = enrolledSummary,
            lockEnabled = lockEnabled,
            setupDone = setupDone,
            securityLevel = securityLevel,
            attemptsBeforePin = attemptsBeforePin,
            lockDelaySeconds = lockDelaySeconds,
            stringMode = stringMode
        )
        profile = snapshot
        profileSnapshotFlow.value = snapshot
        val appContext = getApplication<Application>()
        pendingPersistCount.incrementAndGet()
        persistExecutor.execute {
            try {
                ProfileStore.save(appContext, snapshot)
            } finally {
                pendingPersistCount.decrementAndGet()
            }
        }
    }

    fun updateFallbackPin(pin: String) {
        val updated = ProfileStore.setFallbackPin(getApplication(), pin)
        profile = updated
        hasFallbackPin = updated.hasFallbackPin
        profileSnapshotFlow.value = updated
    }

    fun clearFallbackPin() {
        profile = profile.copy(fallbackPinHash = "", fallbackPinSalt = "")
        hasFallbackPin = false
        ProfileStore.save(getApplication(), profile)
        profileSnapshotFlow.value = profile
    }

    // -- enrolment -----------------------------------------------------------

    private fun commitPrimaryTake(trace: Trace, session: DetectedSession) {
        enrolledTrace = trace
        extraTraces = emptyList()
        enrolledSummary = session.summary()
        cachedEventsTrace = trace
        cachedEventsStringMode = stringMode
        cachedEventsList = session.events
        persist()
    }

    private fun applyAdditionalTake(trace: Trace, session: DetectedSession): Result {
        if (!AutoSegmenter.isUsableSession(session, stringMode, trace.touches.size)) {
            return Result.Failed("That recording was too short to be a valid take.")
        }
        if (enrolledTrace == null) {
            commitPrimaryTake(trace, session)
            return Result.Ok(1)
        }
        val existingSession = DetectedSession(enrolledEvents, 0f, enrolledTrace?.motion ?: emptyList())
        val sigCompat = SessionScorer.isSignatureRoutine(existingSession) &&
            SessionScorer.isSignatureRoutine(session) &&
            AutoSegmenter.splitIntoContacts(trace.touches).size ==
            AutoSegmenter.splitIntoContacts(existingSession.events.flatMap { it.touches }).size
        if (!sigCompat && !isTakeSequenceCompatible(existingSession, session)) {
            return Result.Failed(
                "That is a different routine (\"${session.summary()}\"). " +
                    "Each take must be the same actions in the same order."
            )
        }
        if (totalTakes() >= MAX_TAKES) {
            return Result.Failed("You already have $MAX_TAKES takes. That is the limit.")
        }
        extraTraces = extraTraces + trace
        persist()
        return Result.Ok(totalTakes())
    }

    /** Asynchronous enrollment off the main thread so multi-take transitions stay jank-free. */
    fun enrollAsync(trace: Trace, onComplete: () -> Unit) {
        val continuous = stringMode
        viewModelScope.launch {
            val session = withContext(Dispatchers.Default) {
                AutoSegmenter.segment(trace, continuous)
            }
            commitPrimaryTake(trace, session)
            onComplete()
        }
    }

    fun addTakeAsync(trace: Trace, onComplete: (Result) -> Unit) {
        val continuous = stringMode
        viewModelScope.launch {
            val session = withContext(Dispatchers.Default) {
                AutoSegmenter.segment(trace, continuous)
            }
            onComplete(applyAdditionalTake(trace, session))
        }
    }

    /** Save a newly recorded session as the user's routine. Replaces everything. */
    fun enroll(trace: Trace) {
        commitPrimaryTake(trace, AutoSegmenter.segment(trace, stringMode))
    }

    fun addTake(trace: Trace): Result =
        applyAdditionalTake(trace, AutoSegmenter.segment(trace, stringMode))

    fun removeTake(index: Int) {
        val all = (listOfNotNull(enrolledTrace) + extraTraces).toMutableList()
        if (index !in all.indices) return
        all.removeAt(index)
        enrolledTrace = all.firstOrNull()
        extraTraces = all.drop(1)
        enrolledSummary = enrolledTrace?.let {
            AutoSegmenter.segment(it, stringMode).summary()
        } ?: ""
        persist()
    }

    sealed interface Result {
        data class Ok(val count: Int) : Result
        data class Failed(val why: String) : Result
    }

    private fun isTakeSequenceCompatible(
        expected: DetectedSession,
        actual: DetectedSession
    ): Boolean {
        if (expected.events.size != actual.events.size) return false
        for (i in expected.events.indices) {
            val e = expected.events[i].kind
            val a = actual.events[i].kind
            val compatible = e == a ||
                ((e == SegmentKind.DRAW || e == SegmentKind.SWIPE || e == SegmentKind.STRING) &&
                    (a == SegmentKind.DRAW || a == SegmentKind.SWIPE || a == SegmentKind.STRING))
            if (!compatible) return false
        }
        return true
    }

    fun enrolledSessions(): List<DetectedSession> = profile.allSessions()

    fun totalTakes(): Int = if (enrolledTrace == null) 0 else 1 + extraTraces.size

    fun clearEnrolled() {
        enrolledTrace = null
        extraTraces = emptyList()
        enrolledSummary = ""
        updateLockEnabled(false)
    }

    // -- usability checks -----------------------------------------------------

    fun isRoutineUsable(): Boolean {
        val trace = enrolledTrace ?: return false
        return AutoSegmenter.isUsableSession(
            session = DetectedSession(enrolledEvents, 0f, trace.motion),
            stringMode = stringMode,
            rawTouchCount = trace.touches.size
        )
    }

    fun routineProblem(): String? = routineProblemFor(profile)

    private fun routineProblemFor(p: ProfileStore.Profile): String? {
        if (p.enrolledTrace == null) {
            return "Enroll a 3-take behavioral signature before enabling lock protection."
        }
        if (p.stringMode) {
            return if (p.enrolledTrace.touches.size <= 20)
                "That string is too short. Draw a longer stroke so it is secure."
            else null
        }
        val session = p.enrolledSession()
        if (!AutoSegmenter.isUsableSession(session, p.stringMode, p.enrolledTrace.touches.size)) {
            return "Perform at least two actions or a longer freehand signature so it is secure."
        }
        return null
    }

    // -- settings -------------------------------------------------------------

    fun updateLockEnabled(enabled: Boolean) {
        val targetEnabled = if (enabled && !isRoutineUsable()) false else enabled
        lockEnabled = targetEnabled
        if (!targetEnabled) {
            Watchdog.restoreSystemLock(getApplication())
            LockService.stop(getApplication())
        } else {
            LockService.start(getApplication())
        }
        persist()
        viewModelScope.launch {
            DashboardPreferences.setLockEnabled(getApplication(), targetEnabled)
        }
    }

    fun updateSecurityLevel(level: String) {
        securityLevel = level
        persist()
    }

    fun updateStringMode(enabled: Boolean) {
        stringMode = enabled
        enrolledTrace = null
        extraTraces = emptyList()
        enrolledSummary = ""
        updateLockEnabled(false)
    }

    fun updateLockDelay(seconds: Int) {
        lockDelaySeconds = seconds
        persist()
    }

    fun completeSetup() {
        setupDone = true
        persist()
    }

    /** Reload active encrypted profile state from disk so Settings never displays stale data. */
    fun syncProfileFromStore() {
        if (pendingPersistCount.get() > 0) {
            refreshThreatContext()
            return
        }
        val loaded = ProfileStore.load(getApplication())
        profile = loaded
        enrolledTrace = loaded.enrolledTrace
        extraTraces = loaded.extraTraces
        enrolledSummary = loaded.enrolledSummary
        securityLevel = loaded.securityLevel
        attemptsBeforePin = loaded.attemptsBeforePin
        lockDelaySeconds = loaded.lockDelaySeconds
        setupDone = loaded.setupDone
        stringMode = loaded.stringMode
        hasFallbackPin = loaded.hasFallbackPin
        profileSnapshotFlow.value = loaded
        refreshThreatContext()
    }

    fun clearUnlockLogs() {
        viewModelScope.launch {
            DashboardPreferences.clearUnlockLogs(getApplication())
        }
    }

    fun logSessionVerification(method: String, result: SessionResult) {
        lastResult = result
        val threatCtx = ThreatContext.resolve(getApplication(), SecurityPreset.fromLabel(securityLevel))
        val presetLabel = if (threatCtx.elevatedByUsbDebugging) {
            "Strict (USB Debug)"
        } else {
            threatCtx.effective.label
        }
        DashboardPreferences.recordUnlockAttemptAsync(
            getApplication(),
            result.toUnlockLogEntry(
                timestampMs = System.currentTimeMillis(),
                method = method,
                preset = presetLabel
            )
        )
    }

    // -- unlock ---------------------------------------------------------------

    /** Score a fresh attempt against the enrolled routine using the active preset. */
    fun verify(attempt: Trace, method: String = "Test Unlock"): SessionResult {
        val references = profile.allSessions().ifEmpty {
            val single = enrolledTrace?.let { AutoSegmenter.segment(it, stringMode) } ?: DetectedSession()
            if (single.isEmpty) emptyList() else listOf(single)
        }
        val attempted = AutoSegmenter.segment(attempt, stringMode)
        val threatCtx = ThreatContext.resolve(getApplication(), SecurityPreset.fromLabel(securityLevel))
        val outcome = MultiTakeScorer.bestOf(references, attempted, threatCtx.effective)
        val result = outcome.best
        lastResult = result
        DashboardPreferences.recordUnlockAttemptAsync(
            getApplication(),
            result.toUnlockLogEntry(
                timestampMs = System.currentTimeMillis(),
                method = method,
                preset = if (threatCtx.elevatedByUsbDebugging) "Strict (USB Debug)" else threatCtx.effective.label
            )
        )
        return result
    }

    fun clearResult() {
        lastResult = null
    }
}
