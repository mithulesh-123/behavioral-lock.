package com.block.behaviortlock.ui

import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.block.behaviortlock.AdminReceiver
import com.block.behaviortlock.LockOverlay
import com.block.behaviortlock.Recorder

// ---------------------------------------------------------------------------
// DeviceStatus.kt — permissions & sensor availability styled in the Gemini
// light-mode aurora design language.
// ---------------------------------------------------------------------------

/** One permission/status row and its state. */
data class StatusItem(
    val title: String,
    val explanation: String,
    val granted: Boolean,
    val required: Boolean,
    val fixLabel: String = "Grant",
    val fix: (() -> Unit)? = null,
    val optional: String? = null
)

@Composable
fun DeviceStatusContent(recorder: Recorder) {
    val context = LocalContext.current

    val adminActive = AdminReceiver.isAdminActive(context)
    val overlay = LockOverlay.canDraw(context)

    val batterySaverIgnored = run {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    val keyguardSecure = run {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        km.isDeviceSecure
    }

    val notificationsEnabled = run {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.areNotificationsEnabled()
    }

    val items = listOf(
        StatusItem(
            title = "Display over other apps",
            explanation = "Lets the behavioural lock draw over the screen. " +
                "Without this the lock cannot appear at all.",
            granted = overlay,
            required = true,
            fixLabel = "Open settings",
            fix = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            }
        ),
        StatusItem(
            title = "Device administrator",
            explanation = "Allows the app to lock the phone and restore the " +
                "system lock if anything goes wrong.",
            granted = adminActive,
            required = false,
            fixLabel = "Activate",
            fix = {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(
                        DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                        ComponentName(context, AdminReceiver::class.java)
                    )
                }
                try { context.startActivity(intent) } catch (_: Throwable) { }
            }
        ),
        StatusItem(
            title = "Phone PIN or pattern set",
            explanation = "Your normal phone unlock is the safety fallback. Strongly recommended.",
            granted = keyguardSecure,
            required = false,
            optional = if (keyguardSecure) null else "No fallback if you get locked out",
            fixLabel = "Set one",
            fix = {
                context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
            }
        ),
        StatusItem(
            title = "Ignore battery optimisation",
            explanation = "Stops the system killing the lock service in the background " +
                "(essential on MIUI/HyperOS and OneUI).",
            granted = batterySaverIgnored,
            required = false,
            fixLabel = "Allow",
            fix = {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                try { context.startActivity(intent) } catch (_: Throwable) { }
            }
        ),
        StatusItem(
            title = "Foreground service notifications",
            explanation = "Keeps the lock service visible and protected on Android 12–16.",
            granted = notificationsEnabled,
            required = false,
            fixLabel = "Enable",
            fix = {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    }
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                }
                try { context.startActivity(intent) } catch (_: Throwable) { }
            }
        )
    )

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionCard(
                title = "Device status",
                subtitle = "${items.count { it.granted }} of ${items.size} ready"
            ) {
                Text(
                    "Every item the lock needs is listed here. Fix anything marked " +
                        "in red so the lock can run reliably.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GeminiColors.TextSecondary
                )
            }
        }

        items(items.size) { index ->
            StatusCard(items[index])
        }

        item {
            SectionCard(title = "Sensors on this phone") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SensorLine("Accelerometer", recorder.hasAccelerometer)
                    SensorLine("Gyroscope", recorder.hasGyroscope)
                    SensorLine("Gravity", recorder.hasGravity)
                    SensorLine("Rotation vector", recorder.hasRotationVector)
                    SensorLine("Linear acceleration", recorder.hasLinearAcceleration)
                }
            }
        }
    }
}

@Composable
private fun StatusCard(item: StatusItem) {
    val color = when {
        item.granted -> GeminiColors.Success
        item.required -> GeminiColors.ErrorRed
        else -> GeminiColors.TextSecondary
    }

    SectionCard(title = item.title) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(GeminiColors.SurfacePill),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (item.granted) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                        contentDescription = if (item.granted) "Granted" else "Not granted",
                        tint = color,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    if (item.granted) "Ready" else (item.optional ?: "Not set up"),
                    style = MaterialTheme.typography.titleMedium,
                    color = color
                )
            }
            Text(
                item.explanation,
                style = MaterialTheme.typography.bodyMedium,
                color = GeminiColors.TextSecondary,
                modifier = Modifier.padding(top = 8.dp)
            )
            if (!item.granted && item.fix != null) {
                Spacer(Modifier.height(12.dp))
                FloatingPillButton(
                    label = item.fixLabel,
                    containerColor = GeminiColors.CanvasWhite,
                    onClick = { item.fix.invoke() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun SensorLine(name: String, available: Boolean) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge, color = GeminiColors.TextPrimary)
        StatusPill(
            text = if (available) "available" else "not available",
            color = if (available) GeminiColors.PrimaryBlue else GeminiColors.TextSecondary
        )
    }
}
