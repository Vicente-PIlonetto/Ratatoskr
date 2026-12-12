package app.trackpad.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.trackpad.core.engine.TrackpadEngine
import app.trackpad.core.gesture.SwipeDirection
import app.trackpad.core.hid.HidDescriptor
import app.trackpad.core.hid.HidReports
import app.trackpad.core.hid.KeyCombo
import app.trackpad.core.hid.ReportAggregator
import app.trackpad.core.shortcuts.ShortcutMapper
import app.trackpad.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.Executor
import java.util.concurrent.locks.LockSupport

enum class Support { CHECKING, SUPPORTED, UNSUPPORTED, NO_BLUETOOTH }
enum class Link { IDLE, CONNECTING, CONNECTED, RECONNECTING }

data class PcDevice(val address: String, val name: String)

data class HidState(
    val permissionsGranted: Boolean = false,
    val bluetoothOn: Boolean = false,
    val support: Support = Support.CHECKING,
    val registered: Boolean = false,
    val link: Link = Link.IDLE,
    /** Computador conectado ou o que estamos tentando conectar. */
    val device: PcDevice? = null,
    /** Frase curta para mostrar na tela (estado ou erro). */
    val message: String? = null,
    val lastError: String? = null,
    val reportsPerSecond: Int = 0,
    val verticalHiRes: Boolean = false,
    val horizontalHiRes: Boolean = false,
    /** Muda quando a lista de pareados muda. */
    val bondedVersion: Int = 0,
)

/**
 * Dono do perfil BluetoothHidDevice. Vive enquanto o processo existir, então a conexão
 * continua se a Activity for recriada. Callbacks chegam na thread principal; os relatórios
 * saem de uma thread própria num ritmo fixo.
 */
@SuppressLint("MissingPermission")
class HidManager(
    private val context: Context,
    private val settings: SettingsRepository,
    private val haptics: Haptics,
    private val scope: CoroutineScope,
) {
    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { main.post(it) }
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter

    @Volatile private var hid: BluetoothHidDevice? = null
    private var proxyRequested = false
    private var started = false
    private var autoConnectDone = false

    @Volatile private var host: BluetoothDevice? = null
    private var target: BluetoothDevice? = null
    private var userDisconnect = false
    private var reconnectAttempts = 0
    private var pairingUntil = 0L
    private var sender: Sender? = null

    private val _state = MutableStateFlow(HidState())
    val state: StateFlow<HidState> = _state.asStateFlow()

    val aggregator = ReportAggregator()
    val engine = TrackpadEngine(aggregator, ::shortcutFor, haptics::onFeedback)

    init {
        scope.launch { settings.flow.collect { engine.settings = it.engineSettings() } }
    }

    // ------------------------------------------------------------------ início

    fun requiredPermissions(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_SCAN)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    /** Só as de Bluetooth são obrigatórias; a de notificação é opcional. */
    fun hasBluetoothPermissions(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE).all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun start() {
        val granted = hasBluetoothPermissions()
        _state.update { it.copy(permissionsGranted = granted) }
        if (!granted || started) return
        started = true
        if (adapter == null) {
            _state.update { it.copy(support = Support.NO_BLUETOOTH, lastError = "Este aparelho não tem Bluetooth.") }
            return
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onBluetoothState(adapter.isEnabled)
    }

    private fun onBluetoothState(on: Boolean) {
        _state.update {
            it.copy(bluetoothOn = on, message = if (on) null else "O Bluetooth está desligado.")
        }
        if (on) {
            openProxy()
        } else {
            stopSender()
            main.removeCallbacks(reconnectRunnable)
            host = null
            ConnectionService.hide(context)
            hid?.let { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) }
            hid = null
            proxyRequested = false
            autoConnectDone = false
            _state.update { it.copy(registered = false, link = Link.IDLE) }
        }
    }

    private fun openProxy() {
        if (hid != null || proxyRequested) return
        proxyRequested = true
        val ok = try {
            adapter?.getProfileProxy(context, proxyListener, BluetoothProfile.HID_DEVICE) == true
        } catch (e: Exception) {
            false
        }
        if (!ok) {
            proxyRequested = false
            markUnsupported("O sistema recusou o perfil HID Device (getProfileProxy).")
            return
        }
        main.postDelayed(proxyTimeout, 5000)
    }

    private val proxyTimeout = Runnable {
        if (hid == null) markUnsupported("O perfil HID Device não respondeu em 5 s.")
    }

    private fun markUnsupported(reason: String) {
        _state.update { it.copy(support = Support.UNSUPPORTED, lastError = reason) }
    }

    private val proxyListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            main.removeCallbacks(proxyTimeout)
            hid = proxy as BluetoothHidDevice
            _state.update { it.copy(support = Support.SUPPORTED) }
            registerApp()
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            hid = null
            proxyRequested = false
            stopSender()
            host = null
            _state.update { it.copy(registered = false, link = Link.IDLE) }
        }
    }

    private fun registerApp() {
        val h = hid ?: return
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "Trackpad", "Mouse", "Android",
            BluetoothHidDevice.SUBCLASS1_COMBO,
            HidDescriptor.bytes,
        )
        val ok = try {
            h.registerApp(sdp, null, null, mainExecutor, hidCallback)
        } catch (e: Exception) {
            false
        }
        if (!ok) {
            _state.update {
                it.copy(lastError = "O registro do HID foi recusado. Outro app pode estar usando o modo HID.")
            }
        }
    }

    // ------------------------------------------------------------------ callbacks HID

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            _state.update { it.copy(registered = registered) }
            if (!registered) {
                _state.update { it.copy(lastError = "O registro do HID foi desfeito pelo sistema.") }
                return
            }
            if (!autoConnectDone) {
                autoConnectDone = true
                scope.launch {
                    val last = settings.load().lastDevice
                    val dev = last?.let { addr -> bondedDevices().firstOrNull { it.address == addr } }
                    if (dev != null && host == null) connect(dev.address)
                }
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTING -> if (_state.value.link == Link.IDLE) {
                    _state.update { it.copy(link = Link.CONNECTING, device = device.toPc(), message = null) }
                }
                BluetoothProfile.STATE_CONNECTED -> onConnected(device)
                BluetoothProfile.STATE_DISCONNECTED -> onDisconnected(device)
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val h = hid ?: return
            val s = _state.value
            val data = when {
                type == BluetoothHidDevice.REPORT_TYPE_FEATURE && id.toInt() == HidDescriptor.MOUSE_REPORT_ID ->
                    HidReports.multiplierFeature(s.verticalHiRes, s.horizontalHiRes)
                type == BluetoothHidDevice.REPORT_TYPE_INPUT && id.toInt() == HidDescriptor.MOUSE_REPORT_ID ->
                    ByteArray(HidDescriptor.MOUSE_REPORT_SIZE)
                type == BluetoothHidDevice.REPORT_TYPE_INPUT && id.toInt() == HidDescriptor.KEYBOARD_REPORT_ID ->
                    ByteArray(HidDescriptor.KEYBOARD_REPORT_SIZE)
                else -> null
            }
            if (data != null) h.replyReport(device, type, id, data)
            else h.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            if (type == BluetoothHidDevice.REPORT_TYPE_FEATURE) {
                HidReports.parseMultiplierFeature(id.toInt(), data)?.let { (v, hz) ->
                    aggregator.verticalHiRes = v
                    aggregator.horizontalHiRes = hz
                    _state.update { it.copy(verticalHiRes = v, horizontalHiRes = hz) }
                }
            }
            hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }

        override fun onVirtualCableUnplug(device: BluetoothDevice) {
            if (device == target) target = null
            onDisconnected(device)
        }
    }

    private fun onConnected(device: BluetoothDevice) {
        main.removeCallbacks(reconnectRunnable)
        main.removeCallbacks(connectTimeout)
        host = device
        target = device
        userDisconnect = false
        reconnectAttempts = 0
        // Até o computador ativar o multiplicador, a roda trabalha em degraus inteiros.
        aggregator.reset()
        aggregator.verticalHiRes = false
        aggregator.horizontalHiRes = false
        _state.update {
            it.copy(
                link = Link.CONNECTED, device = device.toPc(), message = null,
                verticalHiRes = false, horizontalHiRes = false,
            )
        }
        settings.setLastDevice(device.address)
        startSender(device)
        ConnectionService.show(context, "Conectado a ${device.toPc().name}")
        haptics.connection()
    }

    private fun onDisconnected(device: BluetoothDevice) {
        val wasHost = device == host
        if (wasHost) {
            host = null
            stopSender()
            aggregator.reset()
            engine.stopInertia()
            haptics.connection()
        }
        val s = _state.value
        when {
            wasHost && !userDisconnect && target != null -> startReconnect()
            s.link == Link.RECONNECTING -> Unit // a próxima tentativa já está agendada
            s.link == Link.CONNECTING && device == target -> {
                main.removeCallbacks(connectTimeout)
                _state.update {
                    it.copy(link = Link.IDLE, message = "Não foi possível conectar a ${device.toPc().name}.")
                }
            }
            wasHost -> {
                _state.update { it.copy(link = Link.IDLE, message = null) }
                ConnectionService.hide(context)
            }
        }
    }

    // ------------------------------------------------------------------ ações

    fun connect(address: String) {
        val h = hid ?: return
        val dev = adapter?.getRemoteDevice(address) ?: return
        main.removeCallbacks(reconnectRunnable)
        userDisconnect = false
        target = dev
        _state.update { it.copy(link = Link.CONNECTING, device = dev.toPc(), message = null) }
        val current = host
        if (current != null && current != dev) {
            userDisconnect = true
            h.disconnect(current)
            main.postDelayed({ userDisconnect = false; doConnect(dev) }, 600)
        } else if (current == null) {
            doConnect(dev)
        }
    }

    private fun doConnect(dev: BluetoothDevice) {
        _state.update { it.copy(link = Link.CONNECTING, device = dev.toPc(), message = null) }
        val ok = hid?.connect(dev) == true
        if (!ok) {
            _state.update {
                it.copy(link = Link.IDLE, message = "Não foi possível conectar a ${dev.toPc().name}.",
                    lastError = "BluetoothHidDevice.connect devolveu falso.")
            }
            return
        }
        main.removeCallbacks(connectTimeout)
        main.postDelayed(connectTimeout, 15_000)
    }

    private val connectTimeout = Runnable {
        if (_state.value.link == Link.CONNECTING) {
            _state.update {
                it.copy(link = Link.IDLE, message = "O computador não respondeu. Confira se ele está ligado e com o Bluetooth ativo.")
            }
        }
    }

    fun disconnect() {
        userDisconnect = true
        main.removeCallbacks(reconnectRunnable)
        main.removeCallbacks(connectTimeout)
        val h = hid
        val dev = host
        if (h != null && dev != null) {
            aggregator.releaseAll().forEach { h.sendReport(dev, it.id, it.data) }
            h.disconnect(dev)
        }
        target = null
        _state.update { it.copy(link = Link.IDLE, message = null) }
        ConnectionService.hide(context)
    }

    private fun startReconnect() {
        reconnectAttempts = 0
        val name = target?.toPc()?.name ?: ""
        _state.update { it.copy(link = Link.RECONNECTING, message = "Conexão perdida. Tentando reconectar.") }
        ConnectionService.show(context, "Tentando reconectar a $name")
        main.removeCallbacks(reconnectRunnable)
        main.postDelayed(reconnectRunnable, 1500)
    }

    private val reconnectRunnable: Runnable = object : Runnable {
        override fun run() {
            val dev = target
            if (dev == null || host != null || _state.value.link != Link.RECONNECTING) return
            if (++reconnectAttempts > MAX_RECONNECT_ATTEMPTS) {
                _state.update { it.copy(link = Link.IDLE, message = "Não foi possível reconectar.") }
                ConnectionService.hide(context)
                return
            }
            hid?.connect(dev)
            main.postDelayed(this, 4000)
        }
    }

    /** Marca o início do pareamento; quem chama mostra o pedido de ficar visível. */
    fun beginPairing() {
        pairingUntil = SystemClock.elapsedRealtime() + 180_000
    }

    fun bondedDevices(): List<PcDevice> {
        val a = adapter ?: return emptyList()
        if (!hasBluetoothPermissions()) return emptyList()
        val bonded = try { a.bondedDevices.orEmpty() } catch (e: SecurityException) { emptySet() }
        return bonded
            .filter { dev ->
                val major = dev.bluetoothClass?.majorDeviceClass
                major == null || major == BluetoothClass.Device.Major.COMPUTER ||
                    major == BluetoothClass.Device.Major.UNCATEGORIZED || major == BluetoothClass.Device.Major.MISC ||
                    dev == host
            }
            .map { it.toPc() }
            .sortedBy { it.name.lowercase() }
    }

    private fun BluetoothDevice.toPc(): PcDevice {
        val n = try { name } catch (e: SecurityException) { null }
        return PcDevice(address, n?.takeIf { it.isNotBlank() } ?: address)
    }

    private fun shortcutFor(direction: SwipeDirection): KeyCombo? {
        val s = settings.settings.value
        return ShortcutMapper.comboFor(s.profileFor(host?.address), direction, s.shortcuts)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    BluetoothAdapter.STATE_ON -> onBluetoothState(true)
                    BluetoothAdapter.STATE_OFF -> onBluetoothState(false)
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    _state.update { it.copy(bondedVersion = it.bondedVersion + 1) }
                    val bond = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
                    @Suppress("DEPRECATION")
                    val dev: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    if (bond == BluetoothDevice.BOND_BONDED && dev != null &&
                        SystemClock.elapsedRealtime() < pairingUntil && host == null
                    ) {
                        pairingUntil = 0L
                        main.postDelayed({ if (host == null) connect(dev.address) }, 1500)
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ envio

    private fun startSender(device: BluetoothDevice) {
        stopSender()
        sender = Sender(device).also { it.start() }
    }

    private fun stopSender() {
        sender?.running = false
        sender = null
        _state.update { it.copy(reportsPerSecond = 0) }
    }

    private inner class Sender(private val device: BluetoothDevice) : Thread("hid-sender") {
        @Volatile var running = true

        override fun run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
            var last = System.nanoTime()
            var next = last
            var windowStart = last
            var sent = 0
            var failed = 0
            while (running) {
                val now = System.nanoTime()
                engine.tick((now - last) / 1_000_000f)
                last = now
                val h = hid ?: break
                for (r in aggregator.nextReports()) {
                    val ok = try { h.sendReport(device, r.id, r.data) } catch (e: Exception) { false }
                    if (ok) sent++ else failed++
                }
                if (now - windowStart >= 1_000_000_000L) {
                    val rate = sent
                    val fails = failed
                    _state.update {
                        it.copy(
                            reportsPerSecond = rate,
                            lastError = if (fails > 0) "$fails relatórios não foram enviados no último segundo." else it.lastError,
                        )
                    }
                    sent = 0; failed = 0; windowStart = now
                }
                val hz = settings.settings.value.reportRateHz.coerceIn(30, 250)
                next += 1_000_000_000L / hz
                val wait = next - System.nanoTime()
                if (wait > 0) LockSupport.parkNanos(wait) else next = System.nanoTime()
            }
        }
    }

    private companion object {
        const val MAX_RECONNECT_ATTEMPTS = 30
    }
}
