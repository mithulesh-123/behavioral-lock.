package com.block.behaviortlock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

// ---------------------------------------------------------------------------
// BootReceiver.kt — re-arms TapMotion Lock foreground service after reboot
// or package upgrade when lockEnabled is active.
// ---------------------------------------------------------------------------

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != "android.intent.action.LOCK_TASK_BOOT_COMPLETED"
        ) {
            return
        }
        val profile = ProfileStore.load(context)
        if (!profile.lockEnabled || !profile.isRoutineUsable()) return
        Log.d("BHT/Boot", "Boot/update detected ($action) — restarting lock service")
        runCatching { LockService.start(context) }
    }
}
