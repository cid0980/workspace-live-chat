package com.cid0980.workspacechat

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Short vibrations: a light tick under a button, and a soft double beat when a reply arrives while its chat is
 * on screen. Each has its own switch in Settings. Ticks also follow the phone's own touch feedback setting.
 */
internal object Buzz {
    const val KEY_BUTTONS = "buzz_buttons"
    const val KEY_REPLIES = "buzz_replies"
    /** Wait, beat, pause, beat: also the pattern of the reply notification. */
    val REPLY_PATTERN = longArrayOf(0, 24, 90, 36)

    fun on(context: Context, key: String) = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean(key, true)

    fun tap(view: View) {
        if (on(view.context, KEY_BUTTONS)) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    fun reply(context: Context) {
        if (!on(context, KEY_REPLIES)) return
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        if (vibrator.hasVibrator()) vibrator.vibrate(VibrationEffect.createWaveform(REPLY_PATTERN, -1))
    }
}
