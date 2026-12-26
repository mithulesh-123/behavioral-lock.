package com.block.behaviortlock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log

// ---------------------------------------------------------------------------
// LockService.kt — foreground service keeping TapMotion Lock responsive to
// SCREEN_ON / SCREEN_OFF across background restrictions on Android 12-16+.
// ---------------------------------------------------------------------------

class LockService : Service() {

    private val TAG = "BHT/LockService"
    private var screenReceiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> {
                    Log.d(TAG, "Screen on")
                    onScreenOn()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    Log.d(TAG, "Screen off")
                    screenOffAt = System.currentTimeMillis()
                    LockOverlay.onScreenOff()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()

        if (!screenReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenReceiver, filter)
            }
            screenReceiverRegistered = true
        }

        handleIntent(intent)
        return START_STICKY
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
            ACTION_SHOW_LOCK -> onScreenOn()
        }
    }

    private fun onScreenOn() {
        val profile = ProfileStore.load(this)
        if (!profile.lockEnabled) return

        // Uses Profile.isRoutineUsable() so both multi-action and stringMode work.
        if (!profile.isRoutineUsable()) {
            Log.w(TAG, "Lock enabled but routine is not usable — skipping lock")
            return
        }

        if (profile.lockDelaySeconds > 0 && screenOffAt > 0L) {
            val sinceOff = System.currentTimeMillis() - screenOffAt
            if (sinceOff < profile.lockDelaySeconds * 1000L) return
        }

        showLockUi()
    }

    private fun showLockUi() {
        if (!LockOverlay.canDraw(this)) {
            Log.w(TAG, "Overlay permission not granted — falling back to LockActivity")
            notifyPermissionMissing()
            runCatching { showLockActivity() }
            return
        }
        LockOverlay.show(this)
    }

    private fun notifyPermissionMissing() {
        try {
            startForegroundCompat()

            val open = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(MainActivity.EXTRA_SHOW_PERMISSION_PROMPT, true)
            }
            val pending = PendingIntent.getActivity(
                this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, LockApp.CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            val notification = builder
                .setContentTitle("TapMotion Lock needs overlay permission")
                .setContentText("Tap to allow \"Display over other apps\"")
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentIntent(pending)
                .setOngoing(true)
                .build()

            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.notify(NOTIFICATION_ID_PERMISSION, notification)
        } catch (t: Throwable) {
            Log.e(TAG, "Could not show permission prompt", t)
        }
    }

    private fun showLockActivity() {
        val intent = Intent(this, LockActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
        }
        startActivity(intent)
    }

    override fun onDestroy() {
        LockOverlay.dismiss()
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(LockApp.CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    LockApp.CHANNEL_ID,
                    getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply { setShowBadge(false) }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun startForegroundCompat() {
        ensureChannel()
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, LockApp.CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val NOTIFICATION_ID_PERMISSION = 1002
        const val ACTION_STOP = "com.block.behaviortlock.STOP"
        const val ACTION_SHOW_LOCK = "com.block.behaviortlock.SHOW_LOCK"

        @Volatile var screenOffAt: Long = 0L

        fun start(context: Context) {
            val intent = Intent(context, LockService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LockService::class.java))
        }

        fun showLockNow(context: Context) {
            val intent = Intent(context, LockService::class.java).apply {
                action = ACTION_SHOW_LOCK
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
