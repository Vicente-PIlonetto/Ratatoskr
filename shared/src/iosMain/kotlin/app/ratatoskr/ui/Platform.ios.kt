package app.ratatoskr.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import platform.Foundation.NSProcessInfo
import platform.UIKit.UIApplication
import platform.UIKit.UIDevice
import platform.UIKit.UIScreen

@Composable
actual fun ScreenAwake(keepOn: Boolean, dim: Boolean) {
    DisposableEffect(keepOn, dim) {
        val screen = UIScreen.mainScreen
        val before = screen.brightness
        UIApplication.sharedApplication.idleTimerDisabled = keepOn
        if (dim && keepOn) screen.brightness = 0.02
        onDispose {
            UIApplication.sharedApplication.idleTimerDisabled = false
            if (dim && keepOn) screen.brightness = before
        }
    }
}

// No iPad não há gestos de borda que roubem o toque dentro do app.
actual fun Modifier.excludeSystemGestures(): Modifier = this

actual fun uptimeMillis(): Long = (NSProcessInfo.processInfo.systemUptime * 1000.0).toLong()

actual fun systemRow(): Pair<String, String> = UIDevice.currentDevice.let { it.systemName to it.systemVersion }

actual fun deviceModel(): String = "Apple ${UIDevice.currentDevice.model}"
