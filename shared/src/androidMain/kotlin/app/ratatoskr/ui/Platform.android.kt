package app.ratatoskr.ui

import android.app.Activity
import android.os.Build
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun ScreenAwake(keepOn: Boolean, dim: Boolean) {
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(keepOn, dim) {
        val w = activity.window
        if (keepOn) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        w.attributes = w.attributes.apply {
            screenBrightness = if (dim && keepOn) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        onDispose {
            w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
}

actual fun Modifier.excludeSystemGestures(): Modifier = systemGestureExclusion()

actual fun uptimeMillis(): Long = SystemClock.uptimeMillis()

actual fun systemRow(): Pair<String, String> = "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

actual fun deviceModel(): String = "${Build.MANUFACTURER} ${Build.MODEL}"
