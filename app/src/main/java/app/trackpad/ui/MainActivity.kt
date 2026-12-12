package app.trackpad.ui

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trackpad.TrackpadApp
import app.trackpad.bt.Link

private enum class Screen { CONNECTION, TRACKPAD, SETTINGS, DIAGNOSTICS }

class MainActivity : ComponentActivity() {
    private val app get() = application as TrackpadApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        setContent { TrackpadTheme { Root(app) } }
    }

    override fun onStart() {
        super.onStart()
        app.hid.start()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}

@Composable
private fun Root(app: TrackpadApp) {
    val hid = app.hid
    val state by hid.state.collectAsStateWithLifecycle()
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    var stack by rememberSaveable { mutableStateOf(listOf(Screen.CONNECTION)) }
    var pairingHint by remember { mutableStateOf(false) }
    val screen = stack.last()
    fun go(s: Screen) { stack = stack + s }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hid.start()
    }
    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val discoverable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        // O resultado é a duração em segundos; cancelado = RESULT_CANCELED (0).
        pairingHint = r.resultCode > 0
    }

    LaunchedEffect(Unit) {
        if (!hid.hasBluetoothPermissions()) permissions.launch(hid.requiredPermissions()) else hid.start()
    }
    // Abre o trackpad sozinho quando a conexão acontece na tela de computadores.
    LaunchedEffect(state.link) {
        if (state.link == Link.CONNECTED) {
            pairingHint = false
            if (stack.last() == Screen.CONNECTION) go(Screen.TRACKPAD)
        }
    }

    BackHandler(enabled = stack.size > 1) { back() }

    val devices = remember(state.bondedVersion, state.link, state.permissionsGranted, state.bluetoothOn, state.registered) {
        hid.bondedDevices()
    }

    when (screen) {
        Screen.TRACKPAD -> TrackpadScreen(
            engine = hid.engine,
            state = state,
            settings = settings,
            onComputers = { stack = listOf(Screen.CONNECTION) },
            onSettings = { go(Screen.SETTINGS) },
        )
        else -> Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            when (screen) {
                Screen.CONNECTION -> ConnectionScreen(
                    state = state,
                    settings = settings,
                    devices = devices,
                    pairingHint = pairingHint,
                    onConnect = hid::connect,
                    onDisconnect = hid::disconnect,
                    onProfile = app.settings::setDeviceProfile,
                    onPair = {
                        hid.beginPairing()
                        discoverable.launch(
                            Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120),
                        )
                    },
                    onOpenTrackpad = { go(Screen.TRACKPAD) },
                    onSettings = { go(Screen.SETTINGS) },
                    onDiagnostics = { go(Screen.DIAGNOSTICS) },
                    onRequestPermissions = { permissions.launch(hid.requiredPermissions()) },
                    onEnableBluetooth = { enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
                )
                Screen.SETTINGS -> SettingsScreen(
                    s = settings,
                    repo = app.settings,
                    hasAmplitudeControl = app.haptics.hasAmplitudeControl,
                    onTestVibration = app.haptics::test,
                    onDiagnostics = { go(Screen.DIAGNOSTICS) },
                    onBack = ::back,
                )
                Screen.DIAGNOSTICS -> DiagnosticsScreen(state, onBack = ::back)
                Screen.TRACKPAD -> Unit
            }
        }
    }
}
