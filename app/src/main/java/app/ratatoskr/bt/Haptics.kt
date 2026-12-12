package app.ratatoskr.bt

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import app.ratatoskr.core.engine.Feedback
import app.ratatoskr.data.Settings
import app.ratatoskr.data.VibrationStrength

class Haptics(context: Context, private val settings: () -> Settings) {
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }

    val hasAmplitudeControl: Boolean get() = vibrator?.hasAmplitudeControl() == true

    fun onFeedback(f: Feedback) {
        val s = settings()
        val enabled = when (f) {
            Feedback.LEFT_CLICK, Feedback.MIDDLE_CLICK -> s.vibrateLeftClick
            Feedback.RIGHT_CLICK -> s.vibrateRightClick
            Feedback.DRAG_START, Feedback.DRAG_END -> s.vibrateDrag
            Feedback.SWIPE -> s.vibrateSwipe
        }
        if (s.vibration && enabled) vibrate(s.vibrationStrength)
    }

    fun connection() {
        val s = settings()
        if (s.vibration && s.vibrateConnection) vibrate(s.vibrationStrength, long = true)
    }

    fun test(strength: VibrationStrength) = vibrate(strength)

    private fun vibrate(strength: VibrationStrength, long: Boolean = false) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val effect = if (v.hasAmplitudeControl()) {
            val (ms, amp) = when (strength) {
                VibrationStrength.WEAK -> 10L to 60
                VibrationStrength.MEDIUM -> 14L to 150
                VibrationStrength.STRONG -> 20L to 255
            }
            VibrationEffect.createOneShot(if (long) ms * 3 else ms, amp)
        } else {
            val ms = when (strength) {
                VibrationStrength.WEAK -> 6L
                VibrationStrength.MEDIUM -> 15L
                VibrationStrength.STRONG -> 30L
            }
            VibrationEffect.createOneShot(if (long) ms * 3 else ms, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        v.vibrate(effect)
    }
}
