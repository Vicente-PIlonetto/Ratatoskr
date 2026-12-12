package app.ratatoskr.ui

import app.ratatoskr.R
import androidx.compose.ui.res.stringResource
import android.app.Activity
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.ratatoskr.bt.Link
import app.ratatoskr.core.engine.TrackpadEngine
import app.ratatoskr.core.gesture.GestureRecognizer
import app.ratatoskr.core.gesture.MouseButton
import app.ratatoskr.core.gesture.Pointer
import app.ratatoskr.data.Settings

@Composable
fun TrackpadScreen(
    engine: TrackpadEngine,
    link: Link,
    deviceName: String?,
    via: String?,
    settings: Settings,
    onComputers: () -> Unit,
    onSettings: () -> Unit,
) {
    val activity = LocalContext.current as Activity
    val keepOn = link == Link.CONNECTED || link == Link.RECONNECTING
    DisposableEffect(keepOn, settings.dimScreen) {
        val w = activity.window
        if (keepOn) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        w.attributes = w.attributes.apply {
            screenBrightness = if (settings.dimScreen && keepOn) 0.02f
            else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        onDispose {
            w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Pad)) {
        Column(Modifier.fillMaxSize()) {
            if (settings.screenButtons && settings.buttonsOnTop) ButtonStrip(engine, top = true)
            TouchSurface(engine, settings, Modifier.weight(1f).fillMaxWidth())
            if (settings.screenButtons && !settings.buttonsOnTop) ButtonStrip(engine, top = false)
        }
        StatusBar(
            link = link,
            deviceName = deviceName,
            via = via,
            onComputers = onComputers,
            onSettings = onSettings,
            alignBottom = settings.screenButtons && settings.buttonsOnTop,
        )
    }
}

@Composable
private fun BoxScope.StatusBar(link: Link, deviceName: String?, via: String?, onComputers: () -> Unit, onSettings: () -> Unit, alignBottom: Boolean) {
    val status = when (link) {
        Link.CONNECTED -> if (via != null) stringResource(R.string.connected_via, via) else stringResource(R.string.connected)
        Link.CONNECTING -> stringResource(R.string.connecting)
        Link.RECONNECTING -> stringResource(R.string.reconnecting)
        Link.IDLE -> stringResource(R.string.disconnected)
    }
    Row(
        Modifier
            .align(if (alignBottom) Alignment.BottomEnd else Alignment.TopEnd)
            .padding(10.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Palette.Pad),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        deviceName?.let { Text(it, style = Type.tiny, modifier = Modifier.padding(start = 10.dp, end = 8.dp)) }
        Text(
            status,
            style = Type.tiny.copy(color = if (link == Link.CONNECTED) Palette.Olive else Palette.Text),
            modifier = Modifier.padding(end = 6.dp),
        )
        BarButton(stringResource(R.string.computers), onComputers)
        BarButton(stringResource(R.string.settings), onSettings)
    }
}

@Composable
private fun BarButton(text: String, onClick: () -> Unit) {
    Text(
        text,
        style = Type.tiny,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

@Composable
private fun TouchSurface(engine: TrackpadEngine, settings: Settings, modifier: Modifier) {
    val recognizer = remember { GestureRecognizer() }
    recognizer.config = settings.gestureConfig()
    val showTouches by rememberUpdatedState(settings.showTouches)
    val touches = remember { mutableStateListOf<Offset>() }
    val dens = LocalDensity.current
    val dotRadius = with(dens) { 26.dp.toPx() }

    DisposableEffect(Unit) {
        onDispose { engine.handle(recognizer.cancel()) }
    }

    Box(
        modifier
            .padding(6.dp)
            .systemGestureExclusion()
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, Palette.Outline, RoundedCornerShape(14.dp))
            .onSizeChanged {
                recognizer.areaWidth = it.width / dens.density
                recognizer.areaHeight = it.height / dens.density
            }
            .drawBehind {
                touches.forEach { p ->
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
                            center = p,
                            radius = dotRadius,
                        ),
                        radius = dotRadius,
                        center = p,
                    )
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = withTimeoutOrNull(16L) { awaitPointerEvent() }
                        if (event == null) {
                            engine.handle(recognizer.tick(SystemClock.uptimeMillis()))
                            continue
                        }
                        val pressed = event.changes.filter { it.pressed }
                        val time = event.changes.maxOfOrNull { it.uptimeMillis } ?: SystemClock.uptimeMillis()
                        val pointers = pressed.map {
                            Pointer(it.id.value, it.position.x / density, it.position.y / density)
                        }
                        event.changes.forEach { it.consume() }
                        engine.handle(recognizer.process(time, pointers))
                        if (showTouches || touches.isNotEmpty()) {
                            touches.clear()
                            if (showTouches) pressed.forEach { touches += it.position }
                        }
                    }
                }
            },
    )
}

@Composable
private fun ButtonStrip(engine: TrackpadEngine, top: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(76.dp)
            .padding(start = 6.dp, end = 6.dp, top = if (top) 6.dp else 0.dp, bottom = if (top) 0.dp else 6.dp)
            .clip(RoundedCornerShape(14.dp)),
    ) {
        PadButton(engine, MouseButton.LEFT, top, Modifier.weight(1f))
        Spacer(Modifier.width(1.dp).fillMaxHeight().background(Palette.Line))
        PadButton(engine, MouseButton.RIGHT, top, Modifier.weight(1f))
    }
}

@Composable
private fun PadButton(engine: TrackpadEngine, button: MouseButton, top: Boolean, modifier: Modifier) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .fillMaxHeight()
            .background(if (pressed) Palette.SurfacePressed else Palette.Surface)
            .pointerInput(button) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    pressed = true
                    engine.screenButton(button, true)
                    try {
                        do {
                            val e = awaitPointerEvent()
                            e.changes.forEach { it.consume() }
                        } while (e.changes.any { it.pressed })
                    } finally {
                        pressed = false
                        engine.screenButton(button, false)
                    }
                }
            },
    ) {
        if (pressed) {
            Box(
                Modifier
                    .align(if (top) Alignment.BottomCenter else Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(Palette.Olive),
            )
        }
    }
}
