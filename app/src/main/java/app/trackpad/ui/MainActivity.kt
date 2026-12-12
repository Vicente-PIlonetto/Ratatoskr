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
        app.net.start()
        app.net.setForeground(true)
    }

    override fun onStop() {
        super.onStop()
        app.net.setForeground(false)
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
    val net = app.net
    val hidState by hid.state.collectAsStateWithLifecycle()
    val netState by net.state.collectAsStateWithLifecycle()
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    var stack by rememberSaveable { mutableStateOf(listOf(Screen.CONNECTION)) }
    var pairingHint by remember { mutableStateOf(false) }
    val screen = stack.last()
    fun go(s: Screen) { stack = stack + s }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) }

    // O modo Wi-Fi tem prioridade quando está em uso; senão vale o Bluetooth.
    val wifiActive = netState.link != Link.IDLE
    val activeLink = if (wifiActive) netState.link else hidState.link
    val activeName = if (wifiActive) netState.computer?.name else hidState.device?.name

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
    LaunchedEffect(activeLink) {
        if (activeLink == Link.CONNECTED) {
            pairingHint = false
            if (stack.last() == Screen.CONNECTION) go(Screen.TRACKPAD)
        }
    }

    BackHandler(enabled = stack.size > 1) { back() }

    val btDevices = remember(hidState.bondedVersion, hidState.link, hidState.permissionsGranted, hidState.bluetoothOn, hidState.registered) {
        hid.bondedDevices()
    }
    val items = buildList {
        settings.netComputers.forEach { c ->
            val online = netState.discovered.any { it.id == c.id }
            add(
                ComputerItem(
                    key = c.deviceKey, name = c.name, transport = Transport.WIFI,
                    detail = "Wi-Fi · ${c.host}" + if (online) "" else " · não encontrado",
                    link = if (netState.computer?.address == c.deviceKey) netState.link else Link.IDLE,
                    paired = true, profile = settings.profileFor(c.deviceKey),
                ),
            )
        }
        netState.discovered.filter { d -> settings.netComputers.none { it.id == d.id } }.forEach { d ->
            add(
                ComputerItem(
                    key = "net:${d.id}", name = d.name, transport = Transport.WIFI,
                    detail = "Wi-Fi · ${d.host} · não pareado", link = Link.IDLE,
                    paired = false, profile = settings.profileFor("net:${d.id}"),
                ),
            )
        }
        btDevices.forEach { d ->
            add(
                ComputerItem(
                    key = d.address, name = d.name, transport = Transport.BLUETOOTH,
                    detail = "Bluetooth · ${d.address}",
                    link = if (hidState.device?.address == d.address) hidState.link else Link.IDLE,
                    paired = true, profile = settings.profileFor(d.address),
                ),
            )
        }
    }

    when (screen) {
        Screen.TRACKPAD -> TrackpadScreen(
            engine = app.engine,
            link = activeLink,
            deviceName = activeName,
            settings = settings,
            onComputers = { stack = listOf(Screen.CONNECTION) },
            onSettings = { go(Screen.SETTINGS) },
        )
        else -> Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            when (screen) {
                Screen.CONNECTION -> ConnectionScreen(
                    hidState = hidState,
                    message = netState.message,
                    items = items,
                    activeLink = activeLink,
                    pairingHint = pairingHint,
                    pairing = netState.pairing,
                    onConnect = { item ->
                        if (item.transport == Transport.WIFI) net.connect(item.key.removePrefix("net:")) else hid.connect(item.key)
                    },
                    onDisconnect = { item ->
                        if (item.transport == Transport.WIFI) net.disconnect() else hid.disconnect()
                    },
                    onPairWifi = { item ->
                        netState.discovered.firstOrNull { "net:${it.id}" == item.key }?.let(net::startPairing)
                    },
                    onForget = { item -> net.forget(item.key.removePrefix("net:")) },
                    onProfile = { item, p -> app.settings.setDeviceProfile(item.key, p) },
                    onPairBluetooth = {
                        hid.beginPairing()
                        discoverable.launch(
                            Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120),
                        )
                    },
                    onAddAddress = net::addManual,
                    onConfirmPairing = net::confirmPairing,
                    onCancelPairing = net::cancelPairing,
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
                Screen.DIAGNOSTICS -> DiagnosticsScreen(hidState, netState, onBack = ::back)
                Screen.TRACKPAD -> Unit
            }
        }
    }
}
