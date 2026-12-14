package com.block.behaviortlock

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Tactile haptic feedback helper using Android [HapticFeedbackConstants] for
 * eyes-free confirmation on touch, unlock, and mismatch without visual cues.
 */
object LockHaptics {

    private const val HAPTIC_FLAGS = HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
    private const val REJECT_DOUBLE_PULSE_DELAY_MS = 95L

    /** Crisp micro-tick fired on each finger contact (`ACTION_DOWN`). */
    fun tapTick(view: View?) {
        if (view == null) return
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK, HAPTIC_FLAGS)
    }

    /** Clean celebratory confirmation pulse fired on unlock (`>= 85%` / genuine match). */
    fun unlockConfirm(view: View?) {
        if (view == null) return
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(constant, HAPTIC_FLAGS)
    }

    /** Crisp double-buzz rejection feedback fired on behavioral verification failure. */
    fun rejectDoubleBuzz(view: View?) {
        if (view == null) return
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(constant, HAPTIC_FLAGS)
        view.postDelayed(
            {
                if (view.isAttachedToWindow) {
                    view.performHapticFeedback(constant, HAPTIC_FLAGS)
                }
            },
            REJECT_DOUBLE_PULSE_DELAY_MS
        )
    }
}
