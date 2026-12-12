package app.ratatoskr.ios

import app.ratatoskr.core.engine.Feedback
import app.ratatoskr.data.Settings
import app.ratatoskr.data.VibrationStrength
import platform.UIKit.UIImpactFeedbackGenerator
import platform.UIKit.UIImpactFeedbackStyle
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** Toques do motor háptico. O iPad não tem motor háptico: lá isto não faz nada. */
class IosHaptics(private val settings: () -> Settings) {
    fun onFeedback(f: Feedback) {
        val s = settings()
        val enabled = when (f) {
            Feedback.LEFT_CLICK, Feedback.MIDDLE_CLICK -> s.vibrateLeftClick
            Feedback.RIGHT_CLICK -> s.vibrateRightClick
            Feedback.DRAG_START, Feedback.DRAG_END -> s.vibrateDrag
            Feedback.SWIPE -> s.vibrateSwipe
        }
        if (s.vibration && enabled) impact(s.vibrationStrength)
    }

    fun connection() {
        val s = settings()
        if (s.vibration && s.vibrateConnection) impact(VibrationStrength.STRONG)
    }

    fun test(strength: VibrationStrength) = impact(strength)

    private fun impact(strength: VibrationStrength) {
        val style = when (strength) {
            VibrationStrength.WEAK -> UIImpactFeedbackStyle.UIImpactFeedbackStyleLight
            VibrationStrength.MEDIUM -> UIImpactFeedbackStyle.UIImpactFeedbackStyleMedium
            VibrationStrength.STRONG -> UIImpactFeedbackStyle.UIImpactFeedbackStyleHeavy
        }
        // O motor chama daqui de várias threads; o UIKit só aceita a principal.
        dispatch_async(dispatch_get_main_queue()) { UIImpactFeedbackGenerator(style).impactOccurred() }
    }
}
