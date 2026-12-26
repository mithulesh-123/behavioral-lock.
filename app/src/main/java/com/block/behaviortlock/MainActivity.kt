package com.block.behaviortlock

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.Settings
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.Locale
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.block.behaviortlock.ui.AuroraState
import com.block.behaviortlock.ui.AwwwardsWelcomeScreen
import com.block.behaviortlock.ui.BlockTheme
import com.block.behaviortlock.ui.DashboardScreen
import com.block.behaviortlock.ui.DecryptedStatusText
import com.block.behaviortlock.ui.DeviceStatusContent
import com.block.behaviortlock.ui.DiagnosticsBus
import com.block.behaviortlock.ui.DiagnosticsContent
import com.block.behaviortlock.ui.EnrolReviewScreen
import com.block.behaviortlock.ui.FloatingPillActionBar
import com.block.behaviortlock.ui.FloatingPillButton
import com.block.behaviortlock.ui.KineticDock
import com.block.behaviortlock.ui.KineticDockDestination
import com.block.behaviortlock.ui.KineticDockMath
import com.block.behaviortlock.ui.GeminiAnimatedPillSwitcher
import com.block.behaviortlock.ui.GeminiAuroraWashBackground
import com.block.behaviortlock.ui.GeminiColors
import com.block.behaviortlock.ui.KineticSplashScreen
import com.block.behaviortlock.ui.RecorderMode
import com.block.behaviortlock.ui.RecorderScreen
import com.block.behaviortlock.ui.SectionCard
import com.block.behaviortlock.ui.SettingsAuthGateScreen
import com.block.behaviortlock.ui.StatusPill
import com.block.behaviortlock.ui.TapMotionPadlockLogo
import com.block.behaviortlock.ui.TestRoutineScreen
import com.block.behaviortlock.ui.UnlockHistoryScreen
import com.block.behaviortlock.ui.theme.TapMotionColors

// Launch phases: splash -> onboarding (first run) -> app.
private const val PHASE_SPLASH = 0
private const val PHASE_ONBOARDING = 1
private const val PHASE_APP = 2

// ---------------------------------------------------------------------------
// MainActivity.kt — Dashboard, Enrollment route, Settings, Diagnostics,
// and Device Status in the Gemini light-mode aurora design language.
// ---------------------------------------------------------------------------

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_SHOW_PERMISSION_PROMPT = "show_permission_prompt"
    }

    private var pendingProfileAction: (() -> Unit)? = null
    private var bioCancelSignal: CancellationSignal? = null
    private var onNoDeviceCredentialCallback: (() -> Unit)? = null

    @Suppress("DEPRECATION")
    private val deviceCredentialLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val action = pendingProfileAction
        pendingProfileAction = null
        if (result.resultCode == RESULT_OK) {
            action?.invoke()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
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
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        setContent {
            BlockTheme {
                AppRoot()
            }
        }
    }

    override fun onDestroy() {
        bioCancelSignal?.cancel()
        bioCancelSignal = null
        pendingProfileAction = null
        super.onDestroy()
    }

    /**
     * Guards sensitive profile mutations ("Re-enroll" / "Delete Profile") with
     * `BiometricPrompt` (`BIOMETRIC_STRONG or DEVICE_CREDENTIAL`), falling back
     * to `KeyguardManager.createConfirmDeviceCredentialIntent()`.
     */
    internal fun authenticateProfileModification(
        title: String,
        subtitle: String,
        onNoCredentialConfigured: () -> Unit,
        onVerified: () -> Unit
    ) {
        pendingProfileAction = onVerified
        onNoDeviceCredentialCallback = onNoCredentialConfigured

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bm = getSystemService(BiometricManager::class.java)
            val authenticators =
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            if (bm != null && bm.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS) {
                bioCancelSignal?.cancel()
                val signal = CancellationSignal().also { bioCancelSignal = it }
                val prompt = BiometricPrompt.Builder(this)
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setAllowedAuthenticators(authenticators)
                    .build()
                prompt.authenticate(
                    signal,
                    mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            val action = pendingProfileAction
                            pendingProfileAction = null
                            action?.invoke()
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED ||
                                errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                            ) {
                                pendingProfileAction = null
                            } else {
                                launchKeyguardCredentialFallback(title, subtitle)
                            }
                        }
                    }
                )
                return
            }
        }

        launchKeyguardCredentialFallback(title, subtitle)
    }

    private fun launchKeyguardCredentialFallback(title: String, subtitle: String) {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && km.isDeviceSecure) {
            @Suppress("DEPRECATION")
            val confirmIntent = km.createConfirmDeviceCredentialIntent(title, subtitle)
            if (confirmIntent != null) {
                deviceCredentialLauncher.launch(confirmIntent)
                return
            }
        }
        pendingProfileAction = null
        onNoDeviceCredentialCallback?.invoke()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val secureWindow = (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (secureWindow) {
            val obscuredFlags = MotionEvent.FLAG_WINDOW_IS_OBSCURED or
                MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED
            if ((ev.flags and obscuredFlags) != 0) {
                return false
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Applies `FLAG_SECURE` and `filterTouchesWhenObscured` to the host Activity
 * window while active so screenshots, screen recorders, casts, and floating
 * tapjacking overlays cannot observe or inject into sensitive tap routines.
 */
@Composable
private fun SecureWindowWhileActive() {
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(context, view) {
        val window = (context.findActivity() ?: view.context.findActivity())?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val prevFilter = view.filterTouchesWhenObscured
        view.filterTouchesWhenObscured = true
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            view.filterTouchesWhenObscured = prevFilter
        }
    }
}

/** The screens in this app. */
enum class Screen { HOME, RECORD, TEST_UNLOCK, HISTORY, SETTINGS, DIAGNOSTICS, STATUS, SETUP }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(vm: AppViewModel = viewModel()) {
    var screen by remember { mutableStateOf(Screen.HOME) }

    val context = LocalContext.current
    val sensorManager = remember {
        context.getSystemService(android.content.Context.SENSOR_SERVICE) as android.hardware.SensorManager
    }
    val recorder = remember { Recorder(sensorManager) }
    val probe = remember { SensorProbe(sensorManager) }

    var phase by remember { mutableIntStateOf(PHASE_SPLASH) }
    var replayIntro by remember { mutableStateOf(false) }

    AnimatedContent(
        targetState = phase,
        transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(300)) },
        label = "launchPhase"
    ) { activePhase ->
        when (activePhase) {
            PHASE_SPLASH -> {
                KineticSplashScreen {
                    val hasProfile = vm.isRoutineUsable() || vm.enrolledTrace != null
                    phase = if (hasProfile && !replayIntro) PHASE_APP else PHASE_ONBOARDING
                }
            }

            PHASE_ONBOARDING -> {
                AwwwardsWelcomeScreen(
                    onFinished = {
                        replayIntro = false
                        vm.completeSetup()
                        phase = PHASE_APP
                    },
                    onRecordRoutine = {
                        replayIntro = false
                        vm.completeSetup()
                        phase = PHASE_APP
                        screen = Screen.RECORD
                    }
                )
            }

            else -> {
                AppDashboardScaffold(
                    vm = vm,
                    screen = screen,
                    onScreenChange = { screen = it },
                    recorder = recorder,
                    probe = probe,
                    onReplayIntro = {
                        replayIntro = true
                        screen = Screen.HOME
                        phase = PHASE_SPLASH
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppDashboardScaffold(
    vm: AppViewModel,
    screen: Screen,
    onScreenChange: (Screen) -> Unit,
    recorder: Recorder,
    probe: SensorProbe,
    onReplayIntro: () -> Unit
) {
    val context = LocalContext.current

    val dashboardState by vm.dashboardState.collectAsState()
    val unlockLogs by vm.unlockLogs.collectAsState()
    var showSecurityRequiredDialog by remember { mutableStateOf(false) }
    var showReEnrollPinDialog by remember { mutableStateOf(false) }
    var settingsAuthorized by remember { mutableStateOf(false) }

    LaunchedEffect(screen, vm.lockEnabled) {
        if (screen != Screen.SETTINGS || !vm.lockEnabled) {
            settingsAuthorized = false
        }
    }

    LifecycleResumeEffect(screen) {
        if (screen == Screen.DIAGNOSTICS) probe.start() else probe.stop()
        onPauseOrDispose {
            probe.stop()
            if (screen == Screen.SETTINGS) {
                settingsAuthorized = false
            }
        }
    }

    if (showReEnrollPinDialog) {
        SecureWindowWhileActive()
        ReEnrollPinVerificationDialog(
            onVerifyPin = { entered -> ProfileStore.verifyFallbackPin(context, entered) },
            onPinVerified = {
                showReEnrollPinDialog = false
                onScreenChange(Screen.RECORD)
            },
            onUseDeviceBiometric = {
                showReEnrollPinDialog = false
                val host = context.findActivity() as? MainActivity
                if (host != null) {
                    host.authenticateProfileModification(
                        title = "Verify Identity",
                        subtitle = "Authenticate to re-enroll your behavioral key",
                        onNoCredentialConfigured = { showSecurityRequiredDialog = true },
                        onVerified = { onScreenChange(Screen.RECORD) }
                    )
                } else {
                    showSecurityRequiredDialog = true
                }
            },
            onDismiss = { showReEnrollPinDialog = false }
        )
    }

    if (showSecurityRequiredDialog) {
        AlertDialog(
            onDismissRequest = { showSecurityRequiredDialog = false },
            containerColor = GeminiColors.CanvasWhite,
            title = {
                Text("Device Lock Required", color = GeminiColors.TextPrimary)
            },
            text = {
                Text(
                    "Set a screen lock PIN, pattern, or biometric in Android Settings to verify ownership before re-enrolling or deleting your behavioral profile.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GeminiColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSecurityRequiredDialog = false
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                        }
                    }
                ) {
                    Text("Open Security Settings")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSecurityRequiredDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    BackHandler(enabled = screen != Screen.HOME) {
        onScreenChange(Screen.HOME)
    }

    DisposableEffect(Unit) {
        onDispose { recorder.cancel() }
    }

    if (screen == Screen.RECORD) {
        RecorderRoute(vm, recorder) { onScreenChange(Screen.HOME) }
        return
    }

    if (screen == Screen.TEST_UNLOCK) {
        DirectTestUnlockRoute(vm, recorder) { onScreenChange(Screen.HOME) }
        return
    }

    if (screen == Screen.SETTINGS && vm.lockEnabled && vm.isRoutineUsable() && !settingsAuthorized) {
        SecureWindowWhileActive()
        val threatCtx = remember(vm.securityLevel) {
            ThreatContext.resolve(context, SecurityPreset.fromLabel(vm.securityLevel))
        }
        SettingsAuthGateScreen(
            recorder = recorder,
            enrolledCount = vm.enrolledEvents.size,
            stringMode = vm.stringMode,
            securityLevel = threatCtx.effective.label,
            isThreatElevated = threatCtx.elevatedByUsbDebugging,
            onVerifySingleAttempt = { trace ->
                vm.verify(trace, method = "Settings Gate")
            },
            onRequestBiometricAuth = {
                val host = context.findActivity() as? MainActivity
                if (host != null) {
                    host.authenticateProfileModification(
                        title = "Unlock Settings",
                        subtitle = "Verify identity before changing lock settings",
                        onNoCredentialConfigured = { showSecurityRequiredDialog = true },
                        onVerified = { settingsAuthorized = true }
                    )
                } else {
                    showSecurityRequiredDialog = true
                }
            },
            onAuthorized = { settingsAuthorized = true },
            onCancel = { onScreenChange(Screen.HOME) }
        )
        return
    }

    val auroraState = when (screen) {
        Screen.DIAGNOSTICS -> AuroraState.LISTENING
        else -> AuroraState.IDLE
    }

    GeminiAuroraWashBackground(
        state = auroraState,
        pitchDeg = if (screen == Screen.DIAGNOSTICS) DiagnosticsBus.pitch else 0f,
        rollDeg = if (screen == Screen.DIAGNOSTICS) DiagnosticsBus.roll else 0f,
        modifier = Modifier.fillMaxSize()
    ) {
        val navigateToEnrollment: () -> Unit = {
        if (dashboardState.enrolled) {
            if (vm.hasFallbackPin) {
                showReEnrollPinDialog = true
            } else {
                val host = context.findActivity() as? MainActivity
                if (host != null) {
                    host.authenticateProfileModification(
                        title = "Verify Identity",
                        subtitle = "Authenticate to re-enroll your behavioral key",
                        onNoCredentialConfigured = { showSecurityRequiredDialog = true },
                        onVerified = { onScreenChange(Screen.RECORD) }
                    )
                } else {
                    showSecurityRequiredDialog = true
                }
            }
        } else {
            onScreenChange(Screen.RECORD)
        }
    }

    Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = if (screen == Screen.HOME) WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
            topBar = {
                if (screen != Screen.HOME) {
                    CenterAlignedTopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                            scrolledContainerColor = GeminiColors.CanvasWhite.copy(alpha = 0.88f),
                            titleContentColor = GeminiColors.TextPrimary,
                            navigationIconContentColor = GeminiColors.TextPrimary
                        ),
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TapMotionPadlockLogo(size = 20.dp)
                                Text(
                                    when (screen) {
                                        Screen.HOME -> "TapMotion Lock"
                                        Screen.RECORD -> "Set up routine"
                                        Screen.TEST_UNLOCK -> "Test Unlock"
                                        Screen.HISTORY -> "Unlock History"
                                        Screen.SETTINGS -> "Settings"
                                        Screen.DIAGNOSTICS -> "Diagnostics"
                                        Screen.STATUS -> "Device status"
                                        Screen.SETUP -> "Welcome"
                                    }
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = { onScreenChange(Screen.HOME) }) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = "Back"
                                )
                            }
                        }
                    )
                }
            }
        ) { padding ->
            AnimatedContent(
                targetState = screen,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                label = "screenTransition"
            ) { activeScreen ->
                    when (activeScreen) {
                    Screen.HOME -> DashboardScreen(
                        state = dashboardState,
                        recorder = recorder,
                        onToggleLock = { enabled ->
                            if (!enabled && dashboardState.lockEnabled) {
                                val host = context.findActivity() as? MainActivity
                                if (host != null) {
                                    host.authenticateProfileModification(
                                        title = "Turn Off Protection",
                                        subtitle = "Authenticate to disable TapMotion Lock",
                                        onNoCredentialConfigured = { showSecurityRequiredDialog = true },
                                        onVerified = { vm.updateLockEnabled(false) }
                                    )
                                } else {
                                    showSecurityRequiredDialog = true
                                }
                            } else {
                                vm.updateLockEnabled(enabled)
                            }
                        },
                        onEnroll = navigateToEnrollment,
                        onDeleteProfile = {
                            val host = context.findActivity() as? MainActivity
                            if (host != null) {
                                host.authenticateProfileModification(
                                    title = "Verify Identity",
                                    subtitle = "Authenticate to delete your behavioral profile",
                                    onNoCredentialConfigured = { showSecurityRequiredDialog = true },
                                    onVerified = { vm.clearEnrolled() }
                                )
                            } else {
                                showSecurityRequiredDialog = true
                            }
                        },
                        onTestUnlock = {
                            recorder.clear()
                            onScreenChange(Screen.TEST_UNLOCK)
                        },
                        onOpenSettings = { onScreenChange(Screen.SETTINGS) },
                        onOpenDiagnostics = { onScreenChange(Screen.DIAGNOSTICS) },
                        onOpenDeviceStatus = { onScreenChange(Screen.STATUS) },
                        onRefreshThreatContext = { vm.refreshThreatContext() }
                    )
                    Screen.RECORD, Screen.TEST_UNLOCK -> Unit
                    Screen.HISTORY -> UnlockHistoryScreen(
                        logs = unlockLogs,
                        onClearHistory = { vm.clearUnlockLogs() }
                    )
                    Screen.SETTINGS -> SettingsContent(
                        vm = vm,
                        onReplayIntro = onReplayIntro
                    )
                    Screen.DIAGNOSTICS -> DiagnosticsContent(recorder)
                    Screen.STATUS -> DeviceStatusContent(recorder)
                    Screen.SETUP -> SetupContent(vm) { onScreenChange(Screen.HOME) }
                }
            }
        }

        if (KineticDockMath.shouldShowDock(screen.name)) {
            val selectedDockDestination = when (screen) {
                Screen.HOME -> KineticDockDestination.DASHBOARD
                Screen.RECORD -> KineticDockDestination.ENROLLMENT
                Screen.HISTORY -> KineticDockDestination.HISTORY
                Screen.SETTINGS -> KineticDockDestination.SETTINGS
                else -> KineticDockDestination.DASHBOARD
            }
            KineticDock(
                selectedDestination = selectedDockDestination,
                enrolledBadge = dashboardState.enrolled,
                onSelectDestination = { dest ->
                    when (dest) {
                        KineticDockDestination.DASHBOARD -> onScreenChange(Screen.HOME)
                        KineticDockDestination.ENROLLMENT -> navigateToEnrollment()
                        KineticDockDestination.HISTORY -> onScreenChange(Screen.HISTORY)
                        KineticDockDestination.SETTINGS -> onScreenChange(Screen.SETTINGS)
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}

@Composable
private fun DirectTestUnlockRoute(
    vm: AppViewModel,
    recorder: Recorder,
    onExit: () -> Unit
) {
    SecureWindowWhileActive()
    val context = LocalContext.current
    var testResult by remember { mutableStateOf<SessionResult?>(null) }
    val threatCtx = remember(vm.securityLevel) {
        ThreatContext.resolve(context, SecurityPreset.fromLabel(vm.securityLevel))
    }

    LaunchedEffect(vm.enrolledTrace, vm.stringMode) {
        recorder.enrolledSession = vm.enrolledTrace
            ?.let { AutoSegmenter.segment(it, vm.stringMode) } ?: DetectedSession()
    }

    TestRoutineScreen(
        recorder = recorder,
        enrolled = vm.enrolledEvents,
        enrolledSessions = vm.enrolledSessions(),
        result = testResult,
        onResult = { scored ->
            testResult = scored
            vm.logSessionVerification("Test Unlock", scored)
        },
        onBack = onExit,
        onFinish = onExit,
        preset = threatCtx.effective,
        stringMode = vm.stringMode
    )
}

@Composable
private fun SetupContent(vm: AppViewModel, done: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                "Unlock your phone the way you actually do things.",
                style = MaterialTheme.typography.headlineMedium,
                color = GeminiColors.TextPrimary
            )
            Text(
                "TapMotion Lock records how you hold your phone and the exact way " +
                    "you tap, swipe and draw, then only lets you in when you repeat " +
                    "that routine. It never uses your camera, microphone or network.",
                style = MaterialTheme.typography.bodyLarge,
                color = GeminiColors.TextSecondary
            )
            SectionCard(title = "Three steps") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("1.  Allow the app to lock your phone", style = MaterialTheme.typography.bodyLarge)
                    Text("2.  Record your routine (3 takes)", style = MaterialTheme.typography.bodyLarge)
                    Text("3.  Turn the lock on", style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        FloatingPillActionBar(
            label = "Get Started",
            icon = Icons.Outlined.PlayArrow,
            badgeTint = GeminiColors.PrimaryBlue,
            onClick = { vm.completeSetup(); done() },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
        )
    }
}

private fun gripOf(vm: AppViewModel): Triple<Float, Float, Float>? =
    (vm.enrolledGrip as? AppViewModel.GripInfo.Enrolled)?.let {
        Triple(it.pitch, it.roll, it.jitter)
    }

@Composable
private fun RecorderRoute(
    vm: AppViewModel,
    recorder: Recorder,
    onExit: () -> Unit
) {
    SecureWindowWhileActive()
    val context = LocalContext.current
    var stage by remember { mutableIntStateOf(0) }   // 0 = record, 1 = review, 2 = test
    var testResult by remember { mutableStateOf<SessionResult?>(null) }
    var addingTake by remember { mutableStateOf(false) }
    var takeMessage by remember { mutableStateOf<String?>(null) }
    var recorderEpoch by remember { mutableIntStateOf(0) }
    var showPostEnrollPinPrompt by remember { mutableStateOf(false) }
    var postEnrollPinDraft by remember { mutableStateOf("") }
    var postEnrollPinError by remember { mutableStateOf<String?>(null) }

    if (showPostEnrollPinPrompt) {
        AlertDialog(
            onDismissRequest = { showPostEnrollPinPrompt = false },
            containerColor = GeminiColors.CanvasWhite,
            title = {
                Text(
                    "Set Emergency Fallback PIN",
                    color = GeminiColors.TextPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "You completed Take 3 of 3. Configure a 4–8 digit emergency backup PIN (encrypted with PBKDF2 + AES-GCM) in case behavioral verification fails 3 times.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GeminiColors.TextSecondary
                    )
                    OutlinedTextField(
                        value = postEnrollPinDraft,
                        onValueChange = { next ->
                            if (next.length <= 8 && next.all { it.isDigit() }) {
                                postEnrollPinDraft = next
                                postEnrollPinError = null
                            }
                        },
                        label = { Text("4–8 digit Fallback PIN") },
                        singleLine = true,
                        visualTransformation = InstantPinMaskTransformation,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (postEnrollPinError != null) {
                        Text(
                            text = postEnrollPinError ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = GeminiColors.ErrorRed
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (postEnrollPinDraft.length < 4) {
                            postEnrollPinError = "PIN must be at least 4 digits"
                        } else {
                            vm.updateFallbackPin(postEnrollPinDraft)
                            postEnrollPinDraft = ""
                            postEnrollPinError = null
                            showPostEnrollPinPrompt = false
                        }
                    }
                ) {
                    Text("Save PIN")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        postEnrollPinDraft = ""
                        postEnrollPinError = null
                        showPostEnrollPinPrompt = false
                    }
                ) {
                    Text("Skip for now")
                }
            }
        )
    }

    fun backToRecording() {
        recorder.clear()
        testResult = null
        addingTake = false
        stage = 0
        recorderEpoch++
    }

    AnimatedContent(
        targetState = stage,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "enrolStage"
    ) { currentStage ->
        when (currentStage) {
            0 -> {
                val currentTakeNumber = if (addingTake) vm.totalTakes() + 1 else 1
                RecorderScreen(
                    recorder = recorder,
                    mode = RecorderMode.ENROLL,
                    enrolled = emptyList(),
                    stringMode = vm.stringMode,
                    promptTitle = "Take $currentTakeNumber of ${AppViewModel.MAX_TAKES}",
                    promptBody = if (addingTake)
                        "Perform the same routine again, in the same order.\n" +
                            "Consistent rhythm teaches the lock your normal variation."
                    else
                        "Perform your whole routine in one go —\ntap, draw, swipe, or shake.",
                    bannerMessage = if (addingTake) takeMessage else null,
                    resetKey = recorderEpoch,
                    onFinished = { trace ->
                        val detectedPreview = AutoSegmenter.segment(trace, vm.stringMode)
                        if (detectedPreview.isEmpty) {
                            takeMessage = if (trace.touches.isEmpty()) {
                                "No tap, stroke, or deliberate shake detected. Try again."
                            } else {
                                null
                            }
                            recorderEpoch++
                            return@RecorderScreen
                        }
                        if (addingTake) {
                            vm.addTakeAsync(trace) { r ->
                                when (r) {
                                    is AppViewModel.Result.Ok -> {
                                        takeMessage = "Take ${r.count} of ${AppViewModel.MAX_TAKES} saved."
                                    }
                                    is AppViewModel.Result.Failed -> takeMessage = r.why
                                }
                                if (vm.takeCount < AppViewModel.MAX_TAKES) {
                                    recorderEpoch++
                                    addingTake = true
                                    stage = 0
                                } else {
                                    addingTake = false
                                    stage = 1
                                    if (!vm.hasFallbackPin) {
                                        postEnrollPinDraft = ""
                                        postEnrollPinError = null
                                        showPostEnrollPinPrompt = true
                                    }
                                }
                            }
                        } else {
                            vm.enrollAsync(trace) {
                                if (vm.takeCount < AppViewModel.MAX_TAKES) {
                                    recorderEpoch++
                                    addingTake = true
                                    stage = 0
                                } else {
                                    addingTake = false
                                    stage = 1
                                    if (!vm.hasFallbackPin) {
                                        postEnrollPinDraft = ""
                                        postEnrollPinError = null
                                        showPostEnrollPinPrompt = true
                                    }
                                }
                            }
                        }
                    },
                    onCancel = onExit
                )
            }

            1 -> EnrolReviewScreen(
                summary = vm.enrolledSummary,
                events = vm.enrolledEvents,
                holdPitch = gripOf(vm)?.first,
                holdRoll = gripOf(vm)?.second,
                holdWobble = gripOf(vm)?.third,
                takeCount = vm.takeCount,
                maxTakes = AppViewModel.MAX_TAKES,
                recommendedTakes = AppViewModel.RECOMMENDED_TAKES,
                onAddTake = {
                    if (vm.takeCount < AppViewModel.MAX_TAKES) {
                        recorder.clear()
                        addingTake = true
                        takeMessage = null
                        stage = 0
                    }
                },
                infoMessage = takeMessage,
                onRemoveTake = { vm.removeTake(it) },
                onRecordAgain = { backToRecording() },
                onTest = {
                    recorder.clear()
                    stage = 2
                },
                onDone = { LockService.stop(context) }
            )

            else -> {
                LaunchedEffect(vm.enrolledTrace, vm.stringMode) {
                    recorder.enrolledSession = vm.enrolledTrace
                        ?.let { AutoSegmenter.segment(it, vm.stringMode) } ?: DetectedSession()
                }
                TestRoutineScreen(
                    recorder = recorder,
                    enrolled = vm.enrolledEvents,
                    enrolledSessions = vm.enrolledSessions(),
                    result = testResult,
                    onResult = { scored ->
                        testResult = scored
                        vm.logSessionVerification("Test Unlock", scored)
                    },
                    onBack = { stage = 1; testResult = null },
                    onFinish = onExit,
                    preset = SecurityPreset.fromLabel(vm.securityLevel),
                    stringMode = vm.stringMode
                )
            }
        }
    }
}

@Composable
private fun SettingsContent(
    vm: AppViewModel,
    onReplayIntro: () -> Unit
) {
    val context = LocalContext.current
    val isAdmin = remember { AdminReceiver.isAdminActive(context) }
    val routineUsable = vm.isRoutineUsable()

    val securityOptions = listOf("Relaxed", "Standard", "Strict")
    val selectedPresetIndex = securityOptions.indexOf(vm.securityLevel).coerceAtLeast(1)
    var showPinDialog by remember { mutableStateOf(false) }
    var pinDraft by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }

    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            containerColor = GeminiColors.CanvasWhite,
            title = {
                Text(
                    if (vm.hasFallbackPin) "Update Fallback PIN" else "Set Fallback PIN",
                    color = GeminiColors.TextPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter a 4–8 digit PIN stored encrypted with AES-256-GCM for emergency unlock after 3 failed attempts.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GeminiColors.TextSecondary
                    )
                    OutlinedTextField(
                        value = pinDraft,
                        onValueChange = { next ->
                            if (next.length <= 8 && next.all { it.isDigit() }) {
                                pinDraft = next
                                pinError = null
                            }
                        },
                        label = { Text("4–8 digit PIN") },
                        singleLine = true,
                        visualTransformation = InstantPinMaskTransformation,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                    )
                    if (pinError != null) {
                        Text(
                            pinError ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = GeminiColors.ErrorRed
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (pinDraft.length < 4) {
                            pinError = "PIN must be at least 4 digits"
                        } else {
                            vm.updateFallbackPin(pinDraft)
                            pinDraft = ""
                            showPinDialog = false
                        }
                    }
                ) {
                    Text("Save PIN")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pinDraft = ""
                        pinError = null
                        showPinDialog = false
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    LaunchedEffect(Unit) {
        vm.syncProfileFromStore()
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionCard(title = "Lock", subtitle = "How the phone locks") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "TapMotion Lock status",
                            style = MaterialTheme.typography.bodyLarge,
                            color = GeminiColors.TextPrimary
                        )
                        GeminiAnimatedPillSwitcher(
                            options = listOf("Active", "Off"),
                            selectedIndex = if (vm.lockEnabled) 0 else 1,
                            enabled = vm.lockEnabled || routineUsable,
                            onSelect = { idx -> vm.updateLockEnabled(idx == 0) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        item {
            SectionCard(title = "Security", subtitle = "How strict the match is") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(TapMotionColors.FrostMist)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Keystore Vault",
                            style = MaterialTheme.typography.labelMedium,
                            color = GeminiColors.TextSecondary
                        )
                        DecryptedStatusText(
                            text = "AES-256 ENCRYPTED",
                            color = TapMotionColors.CobaltDeepText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Security level",
                            style = MaterialTheme.typography.titleMedium,
                            color = GeminiColors.TextPrimary
                        )
                        GeminiAnimatedPillSwitcher(
                            options = securityOptions,
                            selectedIndex = selectedPresetIndex,
                            onSelect = { idx -> vm.updateSecurityLevel(securityOptions[idx]) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    HorizontalDivider(color = GeminiColors.SurfacePill)

                    SettingSwitch(
                        "Lock immediately on screen off",
                        "Off = ${vm.lockDelaySeconds}s delay",
                        vm.lockDelaySeconds == 0
                    ) { on ->
                        vm.updateLockDelay(if (on) 0 else 30)
                    }

                    HorizontalDivider(color = GeminiColors.SurfacePill)

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Emergency fallback PIN",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = GeminiColors.TextPrimary
                                )
                                Text(
                                    if (vm.hasFallbackPin) "Encrypted PIN configured (PBKDF2 + AES-GCM)"
                                    else "Recommended backup after 3 failed attempts",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = GeminiColors.TextSecondary
                                )
                            }
                            StatusPill(
                                text = if (vm.hasFallbackPin) "Set" else "Unset",
                                color = if (vm.hasFallbackPin) GeminiColors.Success else GeminiColors.TextSecondary
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FloatingPillButton(
                                label = if (vm.hasFallbackPin) "Change PIN" else "Set Fallback PIN",
                                icon = Icons.Outlined.Dialpad,
                                containerColor = GeminiColors.CanvasWhite,
                                onClick = {
                                    pinDraft = ""
                                    pinError = null
                                    showPinDialog = true
                                }
                            )
                    if (vm.hasFallbackPin) {
                                FloatingPillButton(
                                    label = "Remove",
                                    containerColor = GeminiColors.SurfacePill,
                                    onClick = { vm.clearFallbackPin() }
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(title = "Routine", subtitle = "How your gesture is recorded") {
                Column {
                    SettingSwitch(
                        "String mode",
                        "Treat the whole recording as one unbroken stroke, like a pattern lock",
                        vm.stringMode
                    ) { vm.updateStringMode(it) }
                    if (vm.stringMode) {
                        Text(
                            "Changing this clears your saved routine, so record a new one.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = GeminiColors.TextSecondary,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            }
        }

        item {
            val activePreset = SecurityPreset.fromLabel(vm.securityLevel)
            SectionCard(title = "Saved routine") {
                Column {
                    Text(
                        if (vm.enrolledTrace == null) "No routine set up"
                        else vm.enrolledSummary,
                        style = MaterialTheme.typography.bodyLarge,
                        color = GeminiColors.TextSecondary
                    )

                    if (vm.enrolledTrace != null) {
                        Spacer(Modifier.height(10.dp))
                        when (val grip = vm.enrolledGrip) {
                            is AppViewModel.GripInfo.None -> {
                                Text(
                                    "Posture: Flat Surface (Tilt check disabled)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = GeminiColors.TextSecondary
                                )
                            }
                            is AppViewModel.GripInfo.Enrolled -> {
                                val tolDeg = activePreset.holdAngleToleranceDeg
                                Text(
                                    "Hold angle: tilt ${String.format(Locale.US, "%.0f", grip.pitch)}° / " +
                                        "${String.format(Locale.US, "%.0f", grip.roll)}°, " +
                                        "wobble ±${String.format(Locale.US, "%.1f", grip.jitter)}° " +
                                        "(checked within ±$tolDeg°)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = GeminiColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(title = "Device status") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatusLine("Device admin", if (isAdmin) "granted" else "not granted")
                    StatusLine("App version", "1.0")
                }
            }
        }

        item {
            SectionCard(title = "Experience", subtitle = "Splash and welcome walkthrough") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Intro sequence",
                        style = MaterialTheme.typography.bodyLarge,
                        color = GeminiColors.TextPrimary
                    )
                    FloatingPillButton(
                        label = "Replay Intro",
                        icon = Icons.Outlined.PlayArrow,
                        containerColor = GeminiColors.SurfacePill,
                        onClick = onReplayIntro
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) GeminiColors.TextPrimary else GeminiColors.TextSecondary
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = GeminiColors.TextSecondary
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

/**
 * Masks every typed PIN digit immediately as a solid bullet (`\u2022`) without
 * honoring Android's temporary plaintext character echo (`••1` -> `•••3`).
 */
private val InstantPinMaskTransformation = VisualTransformation { text ->
    TransformedText(
        AnnotatedString("\u2022".repeat(text.text.length)),
        OffsetMapping.Identity
    )
}

@Composable
private fun ReEnrollPinVerificationDialog(
    onVerifyPin: (String) -> Boolean,
    onPinVerified: () -> Unit,
    onUseDeviceBiometric: () -> Unit,
    onDismiss: () -> Unit
) {
    var pinInput by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GeminiColors.CanvasWhite,
        title = {
            Text(
                "Verify Identity to Re-enroll",
                color = GeminiColors.TextPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Enter your fallback PIN (masked instantly) or authenticate using your device lock.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GeminiColors.TextSecondary
                )
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { next ->
                        if (next.length <= 8 && next.all { it.isDigit() }) {
                            pinInput = next
                            pinError = null
                        }
                    },
                    label = { Text("Fallback PIN") },
                    singleLine = true,
                    visualTransformation = InstantPinMaskTransformation,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                if (pinError != null) {
                    Text(
                        text = pinError ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = GeminiColors.ErrorRed
                    )
                }
                FloatingPillButton(
                    label = "Use Device Biometric / OS PIN",
                    icon = Icons.Outlined.Fingerprint,
                    containerColor = GeminiColors.SurfacePill,
                    contentColor = GeminiColors.PrimaryBlue,
                    onClick = onUseDeviceBiometric,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when {
                        pinInput.length < 4 -> pinError = "Enter your 4–8 digit PIN"
                        onVerifyPin(pinInput) -> {
                            pinInput = ""
                            onPinVerified()
                        }
                        else -> {
                            pinInput = ""
                            pinError = "Incorrect PIN"
                        }
                    }
                }
            ) {
                Text("Verify PIN")
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    pinInput = ""
                    pinError = null
                    onDismiss()
                }
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = GeminiColors.TextPrimary)
        StatusPill(
            value,
            if (value == "granted" || value == "active") GeminiColors.PrimaryBlue
            else GeminiColors.TextSecondary
        )
    }
}
