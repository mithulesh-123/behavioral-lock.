package com.block.behaviortlock

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.Toast

// ---------------------------------------------------------------------------
// AdminReceiver.kt — handles device-admin permission so TapMotion Lock can
// lock the device cleanly and show LockOverlay/LockActivity over keyguard.
// ---------------------------------------------------------------------------

class AdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        val profile = ProfileStore.load(context)
        ProfileStore.save(context, profile.copy(setupDone = true))
        Toast.makeText(context, "TapMotion Lock is now allowed to lock the phone", Toast.LENGTH_LONG).show()
    }

    override fun onDisabled(context: Context, intent: Intent) {
        Watchdog.restoreSystemLock(context)
        Toast.makeText(context, "TapMotion Lock turned off — system lock restored", Toast.LENGTH_LONG).show()
    }

    companion object {
        fun isAdminActive(context: Context): Boolean {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = ComponentName(context, AdminReceiver::class.java)
            return dpm.isAdminActive(admin)
        }

        /** Locks the device screen once Device Admin is granted. */
        fun lockNow(context: Context) {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            try {
                dpm.lockNow()
            } catch (_: Throwable) {
            }
        }
    }
}