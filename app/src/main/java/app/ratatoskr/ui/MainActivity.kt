package app.ratatoskr.ui

import app.ratatoskr.resources.Res
import app.ratatoskr.resources.cable_unpaired
import app.ratatoskr.resources.computer
import app.ratatoskr.resources.out_of_range
import app.ratatoskr.resources.route_cable_title
import app.ratatoskr.resources.wifi_unpaired
import app.ratatoskr.BuildConfig
import org.jetbrains.compose.resources.stringResource
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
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
import app.ratatoskr.RatatoskrApp
import app.ratatoskr.bt.Link

private enum class Screen { CONNECTION, TRACKPAD, SETTINGS, DIAGNOSTICS }

class MainActivity : ComponentActivity() {
    private val app get() = application as RatatoskrApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        setContent { TrackpadTheme { Root(app) } }
        handleUsbIntent(intent)
        app.autoConnect()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUsbIntent(intent)
    }

    /** O Android abre o app quando o Ratatoskr do PC põe o celular em modo acessório. */
    private fun handleUsbIntent(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_ACCESSORY_ATTACHED) return
        @Suppress("DEPRECATION")
        val acc: UsbAccessory? = intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY)
        acc?.let { app.netPlatform.attachAccessory(it) }
    }

    override fun onStart() {
        super.onStart()
        app.hid.start()
        app.net.start(onReady = app.netPlatform::onReady)
        app.net.setForeground(true)
        app.netPlatform.checkAccessories()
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
private fun Root(app: RatatoskrApp) {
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

    // O Ratatoskr (cabo ou Wi-Fi) tem a sessão quando está em uso; senão vale o Bluetooth.
    val netActive = netState.link != Link.IDLE
    val activeLink = if (netActive) netState.link else hidState.link
    val activeName = if (netActive) netState.computer?.name else {
        hidState.device?.address?.let { app.computerForBluetooth(it)?.name } ?: hidState.device?.name
    }
    val activeVia = if (netActive) netState.route?.let { stringResource(it.label) } else if (hidState.link != Link.IDLE) "Bluetooth" else null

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
    val cableTitle = stringResource(Res.string.route_cable_title)
    val items = buildList {
        val btAddrs = btDevices.map { it.address.uppercase() }.toSet()
        settings.netComputers.forEach { c ->
            val routes = buildList {
                if (netState.cable?.pcId == c.id) add(cableTitle)
                if (c.btAddress?.uppercase()?.let { it in btAddrs } == true) add("Bluetooth")
                if (netState.discovered.any { it.id == c.id }) add("Wi-Fi")
            }
            val netLink = if (netState.computer?.address == c.deviceKey) netState.link else Link.IDLE
            val btLink = if (c.btAddress != null && hidState.device?.address.equals(c.btAddress, true)) hidState.link else Link.IDLE
            add(
                ComputerItem(
                    key = c.deviceKey, name = c.name, transport = Transport.RATATOSKR,
                    detail = routes.joinToString(" · ").ifEmpty { stringResource(Res.string.out_of_range) },
                    link = if (netLink != Link.IDLE) netLink else btLink,
                    via = if (netLink != Link.IDLE) netState.route?.let { stringResource(it.label) } else if (btLink != Link.IDLE) "Bluetooth" else null,
                    paired = true, profile = settings.profileFor(c.deviceKey),
                ),
            )
        }
        val cable = netState.cable
        if (cable?.pcId != null && settings.netComputers.none { it.id == cable.pcId }) {
            add(
                ComputerItem(
                    key = "net:${cable.pcId}", name = cable.pcName ?: stringResource(Res.string.computer), transport = Transport.RATATOSKR,
                    detail = stringResource(Res.string.cable_unpaired), link = Link.IDLE, via = null,
                    paired = false, profile = settings.profileFor("net:${cable.pcId}"),
                ),
            )
        }
        netState.discovered.filter { d -> settings.netComputers.none { it.id == d.id } && d.id != cable?.pcId }.forEach { d ->
            add(
                ComputerItem(
                    key = "net:${d.id}", name = d.name, transport = Transport.RATATOSKR,
                    detail = stringResource(Res.string.wifi_unpaired), link = Link.IDLE, via = null,
                    paired = false, profile = settings.profileFor("net:${d.id}"),
                ),
            )
        }
        val merged = settings.netComputers.mapNotNull { it.btAddress?.uppercase() }.toSet()
        btDevices.filter { it.address.uppercase() !in merged }.forEach { d ->
            add(
                ComputerItem(
                    key = d.address, name = d.name, transport = Transport.BLUETOOTH,
                    detail = "Bluetooth",
                    link = if (hidState.device?.address == d.address) hidState.link else Link.IDLE,
                    via = "Bluetooth",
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
            via = activeVia,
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
                        if (item.transport == Transport.RATATOSKR) {
                            settings.netComputers.firstOrNull { it.deviceKey == item.key }?.let(app::connectBest)
                        } else {
                            hid.connect(item.key)
                        }
                    },
                    onDisconnect = { app.disconnectAll() },
                    onPairWifi = { item -> net.startPairing(item.key.removePrefix("net:")) },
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
                    appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_COMMIT})",
                )
                Screen.DIAGNOSTICS -> DiagnosticsScreen(hidState, netState, onBack = ::back)
                Screen.TRACKPAD -> Unit
            }
        }
    }
}
