package com.block.behaviortlock

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

// ---------------------------------------------------------------------------
// RecoveryAuthActivity.kt — native Android KeyguardManager / BiometricPrompt
// (DEVICE_CREDENTIAL) recovery flow launched from LockOverlay after failed
// attempts. Never unlocks without genuine OS credential verification.
// ---------------------------------------------------------------------------

class RecoveryAuthActivity : ComponentActivity() {

    private var cancellationSignal: CancellationSignal? = null

    @Suppress("DEPRECATION")
    private val keyguardLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            onAuthenticated()
        } else {
            onCancelled()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isDeviceSecure) {
            onCancelled()
            return
        }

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
                val signal = CancellationSignal()
                cancellationSignal = signal
                prompt.authenticate(
                    signal,
                    mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            onAuthenticated()
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            onCancelled()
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
            onCancelled()
        }
    }

    override fun onDestroy() {
        cancellationSignal?.cancel()
        cancellationSignal = null
        super.onDestroy()
    }

    private fun onAuthenticated() {
        ProfileStore.resetFailedAttempts(this)
        Watchdog.disarm(this)
        LockOverlay.onNativeRecoverySucceeded()
        finish()
    }

    private fun onCancelled() {
        LockOverlay.onNativeRecoveryCancelled(this)
        finish()
    }

    companion object {
        fun launch(context: Context) {
            val intent = Intent(context, RecoveryAuthActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
            context.startActivity(intent)
        }
    }
}
