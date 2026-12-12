package app.ratatoskr.net

import app.ratatoskr.core.net.PairFailure
import app.ratatoskr.R
import androidx.annotation.StringRes
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.ratatoskr.bt.Haptics
import app.ratatoskr.bt.Link
import app.ratatoskr.bt.PcDevice
import app.ratatoskr.bt.ReportPump
import app.ratatoskr.core.engine.TrackpadEngine
import app.ratatoskr.core.hid.HidDescriptor
import app.ratatoskr.core.hid.HidReport
import app.ratatoskr.core.hid.ReportAggregator
import app.ratatoskr.core.net.Endpoint
import app.ratatoskr.core.net.NetClient
import app.ratatoskr.core.net.NetProtocol
import app.ratatoskr.core.net.StreamTransport
import app.ratatoskr.core.net.UdpTransport
import app.ratatoskr.core.net.hexToBytes
import app.ratatoskr.core.net.toHex
import app.ratatoskr.data.NetComputer
import app.ratatoskr.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Executors

enum class Route(@StringRes val label: Int) { CABLE(R.string.route_cable), WIFI(R.string.route_wifi) }

/** Computador com o Ratatoskr encontrado na rede. */
data class Discovered(val id: String, val name: String, val host: String, val port: Int, val btAddress: String?, val seenAt: Long)

/** O que está do outro lado do cabo. */
data class CableInfo(val kind: String, val pcId: String?, val pcName: String?, val btAddress: String?)

enum class PairStage { WAITING, CODE, CONFIRMING }

data class PairingState(val name: String, val stage: PairStage, val code: String? = null)

data class NetState(
    val link: Link = Link.IDLE,
    /** address = "net:<id>" */
    val computer: PcDevice? = null,
    val route: Route? = null,
    val host: String? = null,
    val discovered: List<Discovered> = emptyList(),
    val cable: CableInfo? = null,
    val pairing: PairingState? = null,
    val rttMs: Long? = null,
    val reportsPerSecond: Int = 0,
    val message: String? = null,
)

/**
 * Conexão com o Ratatoskr do computador por cabo (adb reverse ou modo acessório USB) e por
 * Wi-Fi. O cabo tem prioridade: quando aparece, a sessão passa para ele; quando some,
 * [onCableLost] decide o próximo caminho (Bluetooth ou Wi-Fi).
 */
class NetManager(
    private val context: Context,
    private val settings: SettingsRepository,
    private val haptics: Haptics,
    private val scope: CoroutineScope,
    private val aggregator: ReportAggregator,
    private val engine: TrackpadEngine,
    /** Chamado antes de conectar, para desligar o Bluetooth. */
    private val onBeforeConnect: () -> Unit,
) {
    /** O cabo da sessão ativa caiu; quem coordena escolhe Bluetooth ou Wi-Fi. */
    var onCableLost: (NetComputer) -> Unit = { connect(it.id) }

    private val main = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor { r -> Thread(r, "cable-probe").apply { isDaemon = true } }
    private var phoneId: ByteArray? = null
    private var udp: NetClient? = null
    private var cable: NetClient? = null
    private var cableKind: String? = null
    private var probing = false

    private var current: NetComputer? = null
    private var activeRoute: Route? = null
    private var pairingTarget: Discovered? = null
    private var pairingClient: NetClient? = null
    private var foreground = false
    private var lastPong = 0L
    private var reconnectAttempts = 0
    @Volatile private var lastKeyboard = ByteArray(8)
    @Volatile private var activeClient: NetClient? = null
    private val manualTargets = mutableSetOf<InetSocketAddress>()

    private val _state = MutableStateFlow(NetState())
    val state: StateFlow<NetState> = _state.asStateFlow()

    val connectedKey: String?
        get() = if (_state.value.link == Link.CONNECTED) current?.deviceKey else null

    private val wifiLock: WifiManager.WifiLock? = run {
        val wm = context.applicationContext.getSystemService(WifiManager::class.java) ?: return@run null
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wm.createWifiLock(mode, "ratatoskr").apply { setReferenceCounted(false) }
    }

    private val pump = ReportPump(
        engine, aggregator,
        rateHz = { settings.settings.value.reportRateHz },
        sink = ::send,
        onStats = { sent, _ -> _state.update { it.copy(reportsPerSecond = sent) } },
    )

    // ------------------------------------------------------------ início

    fun start() {
        if (udp != null) return
        scope.launch {
            val s = settings.load()
            val id = s.phoneId ?: ByteArray(16).also(SecureRandom()::nextBytes).toHex().also(settings::setPhoneId)
            phoneId = id.hexToBytes()
            udp = NetClient(id.hexToBytes(), Listener(Route.WIFI), UdpTransport())
            ContextCompat.registerReceiver(
                context, usbReceiver,
                IntentFilter().apply {
                    addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
                    addAction(ACTION_USB_PERMISSION)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            main.post(discoveryRunnable)
            checkAccessories()
        }
    }

    fun setForeground(value: Boolean) {
        foreground = value
        main.removeCallbacks(discoveryRunnable)
        if (value) main.post(discoveryRunnable)
    }

    /** Computador conhecido do outro lado do cabo, se houver. */
    fun cableComputer(): NetComputer? {
        val id = _state.value.cable?.pcId ?: return null
        return settings.settings.value.netComputers.firstOrNull { it.id == id }
    }

    fun discoveredOnWifi(id: String) = _state.value.discovered.any { it.id == id }

    private val discoveryRunnable: Runnable = object : Runnable {
        override fun run() {
            val c = udp ?: return
            // Cabo pelo adb: tenta o túnel local, mesmo durante uma sessão por Wi-Fi (para subir para o cabo).
            if (cable == null) probeAdb()
            else if (_state.value.cable?.pcId == null) cable?.discover(listOf(Endpoint.Cable))
            if (_state.value.link != Link.CONNECTED || activeRoute != Route.WIFI) {
                val targets = mutableListOf<Endpoint>()
                broadcastAddresses().forEach { targets += Endpoint.Udp(InetSocketAddress(it, NetProtocol.DATA_PORT)) }
                settings.settings.value.netComputers.filter { it.host.isNotBlank() }.forEach { saved ->
                    runCatching { InetAddress.getByName(saved.host) }.getOrNull()
                        ?.let { targets += Endpoint.Udp(InetSocketAddress(it, saved.port)) }
                }
                manualTargets.forEach { targets += Endpoint.Udp(it) }
                c.discover(targets)
                val now = SystemClock.elapsedRealtime()
                _state.update { st -> st.copy(discovered = st.discovered.filter { now - it.seenAt < 8000 }) }
            }
            if (foreground || _state.value.link != Link.IDLE) main.postDelayed(this, 2000)
        }
    }

    private fun broadcastAddresses(): List<InetAddress> {
        val out = mutableListOf<InetAddress>(InetAddress.getByName("255.255.255.255"))
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return out
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return out
        for (la in lp.linkAddresses) {
            val a = la.address as? Inet4Address ?: continue
            val prefix = la.prefixLength
            if (prefix !in 8..30) continue
            val ip = a.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
            val bc = ip or (-1 ushr prefix)
            out += InetAddress.getByAddress(byteArrayOf((bc ushr 24).toByte(), (bc ushr 16).toByte(), (bc ushr 8).toByte(), bc.toByte()))
        }
        return out
    }

    /** Procura o Ratatoskr num endereço digitado (útil pelo Tailscale). */
    fun addManual(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val oneColon = trimmed.count { it == ':' } == 1
        val host = if (oneColon) trimmed.substringBefore(':') else trimmed
        val port = if (oneColon) trimmed.substringAfter(':').toIntOrNull() ?: NetProtocol.DATA_PORT else NetProtocol.DATA_PORT
        scope.launch {
            val addr = withContext(Dispatchers.IO) { runCatching { InetAddress.getByName(host) }.getOrNull() }
            if (addr == null) {
                _state.update { it.copy(message = context.getString(R.string.address_not_found)) }
                return@launch
            }
            val target = InetSocketAddress(addr, port)
            manualTargets += target
            _state.update { it.copy(message = null) }
            udp?.discover(listOf(Endpoint.Udp(target)))
        }
    }

    // ------------------------------------------------------------ cabo

    private fun probeAdb() {
        if (probing) return
        val id = phoneId ?: return
        probing = true
        bg.execute {
            val sock = Socket()
            val ok = try {
                sock.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), NetProtocol.CABLE_PORT), 300)
                sock.tcpNoDelay = true
                true
            } catch (e: Exception) {
                runCatching { sock.close() }
                false
            }
            main.post {
                probing = false
                if (ok && cable == null) {
                    attachStream(id, "adb", StreamTransport(sock.getInputStream(), sock.getOutputStream(), sock::close) {
                        main.post { onCableClosed("adb") }
                    })
                } else if (ok) {
                    runCatching { sock.close() }
                }
            }
        }
    }

    /** O app foi aberto (ou já estava) com o celular no modo acessório USB. */
    fun attachAccessory(acc: UsbAccessory) {
        val id = phoneId ?: run { main.postDelayed({ attachAccessory(acc) }, 300); return }
        if (acc.manufacturer != "Ratatoskr") return
        if (cableKind == KIND_ACCESSORY) return
        val usb = context.getSystemService(UsbManager::class.java) ?: return
        val pfd: ParcelFileDescriptor = try { usb.openAccessory(acc) } catch (e: Exception) { null } ?: return
        cable?.close()
        val fd = pfd.fileDescriptor
        attachStream(id, KIND_ACCESSORY, StreamTransport(FileInputStream(fd), FileOutputStream(fd), pfd::close) {
            main.post { onCableClosed(KIND_ACCESSORY) }
        })
    }

    fun checkAccessories() {
        val usb = context.getSystemService(UsbManager::class.java) ?: return
        val acc = usb.accessoryList?.firstOrNull { it.manufacturer == "Ratatoskr" } ?: return
        if (usb.hasPermission(acc)) {
            attachAccessory(acc)
        } else {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(context, 0, Intent(ACTION_USB_PERMISSION).setPackage(context.packageName), flags)
            usb.requestPermission(acc, pi)
        }
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_ACCESSORY_DETACHED -> if (cableKind == KIND_ACCESSORY) cable?.close()
                ACTION_USB_PERMISSION -> if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) checkAccessories()
            }
        }
    }

    private fun attachStream(id: ByteArray, kind: String, transport: StreamTransport) {
        cableKind = kind
        val client = NetClient(id, Listener(Route.CABLE), transport)
        cable = client
        _state.update { it.copy(cable = CableInfo(kind, null, null, null)) }
        client.discover(listOf(Endpoint.Cable))
    }

    private fun onCableClosed(kind: String) {
        if (cableKind != kind) return
        val wasActive = activeRoute == Route.CABLE && _state.value.link != Link.IDLE
        cable?.close()
        cable = null
        cableKind = null
        _state.update { it.copy(cable = null) }
        if (pairingClient != null && pairingTarget == null) cancelPairing()
        if (wasActive) {
            val c = current
            endSession(haptic = true)
            _state.update { it.copy(link = Link.IDLE, route = null) }
            if (c != null) onCableLost(c)
        }
    }

    // ------------------------------------------------------------ eventos dos clientes (threads de rede)

    private inner class Listener(private val route: Route) : NetClient.Listener {
        override fun onAnnounce(announce: NetProtocol.Announce, from: Endpoint) {
            main.post { handleAnnounce(route, announce, from) }
        }

        override fun onPairCode(code: String, pcName: String) {
            main.post { _state.update { it.copy(pairing = PairingState(pcName, PairStage.CODE, code)) } }
        }

        override fun onPaired(pcId: ByteArray, pcName: String, key: ByteArray, from: Endpoint) {
            main.post { handlePaired(pcId.toHex(), pcName, key.toHex(), from) }
        }

        override fun onPairFailed(reason: PairFailure) {
            main.post {
                pairingTarget = null
                pairingClient = null
                _state.update {
                    it.copy(
                        pairing = null,
                        message = context.getString(
                            when (reason) {
                                PairFailure.NO_REPLY -> R.string.pair_no_reply
                                PairFailure.NOT_CONFIRMED -> R.string.pair_not_confirmed
                                PairFailure.REJECTED -> R.string.pair_rejected
                            },
                        ),
                    )
                }
            }
        }

        override fun onConnected() {
            main.post { if (route == activeRoute) handleConnected() }
        }

        override fun onConnectFailed() {
            main.post { if (route == activeRoute) handleConnectFailed() }
        }

        override fun onPong(rttMs: Long) {
            main.post {
                if (route != activeRoute) return@post
                lastPong = SystemClock.elapsedRealtime()
                _state.update { it.copy(rttMs = rttMs) }
            }
        }
    }

    private fun handleAnnounce(route: Route, a: NetProtocol.Announce, from: Endpoint) {
        val id = a.pcId.toHex()
        val saved = settings.settings.value.netComputers.firstOrNull { it.id == id }
        when (route) {
            Route.CABLE -> {
                val kind = cableKind ?: return
                val first = _state.value.cable?.pcId == null
                _state.update { it.copy(cable = CableInfo(kind, id, a.name, a.btAddress)) }
                if (saved != null) {
                    if (a.btAddress != null && saved.btAddress != a.btAddress) settings.updateNetHost(id, null, null, a.btAddress)
                    // O cabo é o caminho principal: assume a sessão assim que aparece.
                    if (first && !(activeRoute == Route.CABLE && current?.id == id && _state.value.link != Link.IDLE)) {
                        connectVia(Route.CABLE, saved.copy(btAddress = a.btAddress ?: saved.btAddress))
                    }
                }
            }
            Route.WIFI -> {
                val host = (from as? Endpoint.Udp)?.address?.address?.hostAddress ?: return
                val d = Discovered(id, a.name, host, a.port, a.btAddress, SystemClock.elapsedRealtime())
                _state.update { st -> st.copy(discovered = st.discovered.filterNot { it.id == id } + d) }
                if (saved != null && (saved.host != host || saved.port != a.port || (a.btAddress != null && saved.btAddress != a.btAddress))) {
                    settings.updateNetHost(id, host, a.port, a.btAddress)
                }
            }
        }
    }

    // ------------------------------------------------------------ pareamento

    /** Pareia com um computador encontrado no cabo (id) ou na rede. */
    fun startPairing(id: String) {
        val st = _state.value
        val name: String
        val client: NetClient
        val to: Endpoint
        if (st.cable?.pcId == id && cable != null) {
            client = cable!!
            to = Endpoint.Cable
            name = st.cable.pcName ?: context.getString(R.string.computer)
            pairingTarget = st.discovered.firstOrNull { it.id == id }
        } else {
            val d = st.discovered.firstOrNull { it.id == id } ?: return
            client = udp ?: return
            to = Endpoint.Udp(InetSocketAddress(InetAddress.getByName(d.host), d.port))
            name = d.name
            pairingTarget = d
        }
        pairingClient = client
        _state.update { it.copy(pairing = PairingState(name, PairStage.WAITING), message = null) }
        client.startPairing(to, phoneName())
    }

    fun confirmPairing() {
        pairingClient?.confirmPairing()
        _state.update { st -> st.copy(pairing = st.pairing?.copy(stage = PairStage.CONFIRMING)) }
    }

    fun cancelPairing() {
        pairingClient?.cancelPairing()
        pairingClient = null
        pairingTarget = null
        _state.update { it.copy(pairing = null) }
    }

    private fun handlePaired(id: String, name: String, keyHex: String, from: Endpoint) {
        val st = _state.value
        val d = st.discovered.firstOrNull { it.id == id }
        val host = (from as? Endpoint.Udp)?.address?.address?.hostAddress ?: d?.host ?: ""
        val port = (from as? Endpoint.Udp)?.address?.port ?: d?.port ?: NetProtocol.DATA_PORT
        val bt = st.cable?.takeIf { it.pcId == id }?.btAddress ?: d?.btAddress
        val c = NetComputer(id, name, host, port, keyHex, bt)
        settings.saveNetComputer(c)
        pairingTarget = null
        pairingClient = null
        _state.update { it.copy(pairing = null, message = null) }
        connectVia(if (st.cable?.pcId == id) Route.CABLE else Route.WIFI, c)
    }

    private fun phoneName(): String =
        android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL

    // ------------------------------------------------------------ sessão

    /** Conecta pelo melhor caminho do Ratatoskr: cabo, se estiver ligado, senão Wi-Fi. */
    fun connect(id: String) {
        val c = settings.settings.value.netComputers.firstOrNull { it.id == id } ?: return
        connectVia(if (_state.value.cable?.pcId == id && cable != null) Route.CABLE else Route.WIFI, c)
    }

    private fun connectVia(route: Route, c: NetComputer) {
        val client = (if (route == Route.CABLE) cable else udp) ?: return
        val endpoint: Endpoint = if (route == Route.CABLE) {
            Endpoint.Cable
        } else {
            val host = _state.value.discovered.firstOrNull { it.id == c.id }?.host ?: c.host
            val addr = host.takeIf { it.isNotBlank() }?.let { runCatching { InetAddress.getByName(it) }.getOrNull() }
            if (addr == null) {
                _state.update { it.copy(link = Link.IDLE, message = context.getString(R.string.not_on_network, c.name)) }
                return
            }
            Endpoint.Udp(InetSocketAddress(addr, c.port))
        }
        onBeforeConnect()
        main.removeCallbacks(reconnectRunnable)
        if (activeClient != null && activeClient !== client) activeClient?.disconnect()
        endSession(haptic = false)
        current = c
        activeRoute = route
        activeClient = client
        _state.update {
            it.copy(
                link = Link.CONNECTING, computer = PcDevice(c.deviceKey, c.name), route = route,
                host = (endpoint as? Endpoint.Udp)?.address?.address?.hostAddress, message = null, rttMs = null,
            )
        }
        client.connect(endpoint, c.key.hexToBytes())
    }

    private fun handleConnected() {
        val c = current ?: return
        if (_state.value.link == Link.IDLE) { // desconectou enquanto esperava
            activeClient?.disconnect()
            return
        }
        reconnectAttempts = 0
        aggregator.reset()
        aggregator.verticalHiRes = true
        aggregator.horizontalHiRes = true
        lastKeyboard = ByteArray(8)
        lastPong = SystemClock.elapsedRealtime()
        _state.update { it.copy(link = Link.CONNECTED, message = null) }
        pump.start()
        main.removeCallbacks(pingRunnable)
        main.post(pingRunnable)
        settings.setLastDevice(c.deviceKey)
        if (activeRoute == Route.WIFI) wifiLock?.acquire()
        haptics.connection()
    }

    private fun handleConnectFailed() {
        when (_state.value.link) {
            Link.RECONNECTING -> main.postDelayed(reconnectRunnable, 1000)
            Link.CONNECTING -> _state.update {
                it.copy(
                    link = Link.IDLE,
                    message = context.getString(R.string.pc_no_response),
                )
            }
            else -> Unit
        }
    }

    private val pingRunnable: Runnable = object : Runnable {
        override fun run() {
            if (_state.value.link != Link.CONNECTED) return
            if (SystemClock.elapsedRealtime() - lastPong > PONG_TIMEOUT_MS) {
                connectionLost()
                return
            }
            activeClient?.ping(aggregator.heldButtons, lastKeyboard)
            main.postDelayed(this, 1000)
        }
    }

    private fun connectionLost() {
        endSession(haptic = true)
        reconnectAttempts = 0
        _state.update { it.copy(link = Link.RECONNECTING, message = context.getString(R.string.connection_lost), reportsPerSecond = 0) }
        main.postDelayed(reconnectRunnable, 1000)
    }

    private val reconnectRunnable = Runnable {
        if (_state.value.link != Link.RECONNECTING) return@Runnable
        // O endereço pode ter mudado (DHCP); a descoberta atualiza o salvo.
        val c = current?.let { cur -> settings.settings.value.netComputers.firstOrNull { it.id == cur.id } ?: cur }
            ?: return@Runnable
        current = c
        if (++reconnectAttempts > MAX_RECONNECT_ATTEMPTS) {
            _state.update { it.copy(link = Link.IDLE, message = context.getString(R.string.cant_reconnect)) }
            return@Runnable
        }
        val route = if (_state.value.cable?.pcId == c.id && cable != null) Route.CABLE else Route.WIFI
        val client = (if (route == Route.CABLE) cable else udp) ?: return@Runnable
        activeRoute = route
        activeClient = client
        val endpoint = if (route == Route.CABLE) {
            Endpoint.Cable
        } else {
            val host = _state.value.discovered.firstOrNull { it.id == c.id }?.host ?: c.host
            val addr = runCatching { InetAddress.getByName(host) }.getOrNull()
            if (addr == null) {
                main.postDelayed(reconnectRunnableRef(), 2000)
                return@Runnable
            }
            Endpoint.Udp(InetSocketAddress(addr, c.port))
        }
        _state.update { it.copy(route = route) }
        client.connect(endpoint, c.key.hexToBytes(), attempts = 2)
    }

    private fun reconnectRunnableRef(): Runnable = reconnectRunnable

    /** Para o envio e solta tudo, sem mudar o estado mostrado. */
    private fun endSession(haptic: Boolean) {
        main.removeCallbacks(pingRunnable)
        pump.stop()
        aggregator.reset()
        engine.stopInertia()
        wifiLock?.release()
        if (haptic && _state.value.link == Link.CONNECTED) haptics.connection()
        _state.update { it.copy(reportsPerSecond = 0, rttMs = null) }
    }

    fun disconnect() {
        main.removeCallbacks(reconnectRunnable)
        activeClient?.disconnect()
        endSession(haptic = true)
        activeClient = null
        activeRoute = null
        _state.update { it.copy(link = Link.IDLE, route = null, message = null) }
    }

    fun disconnectIfActive() {
        if (_state.value.link != Link.IDLE) disconnect()
    }

    fun forget(id: String) {
        if (current?.id == id) disconnectIfActive()
        settings.removeNetComputer(id)
        if (settings.settings.value.lastDevice == "net:$id") settings.setLastDevice(null)
    }

    // ------------------------------------------------------------ envio (thread de relatórios)

    private fun send(reports: List<HidReport>): Int {
        val c = activeClient ?: return reports.size
        reports.lastOrNull { it.id == HidDescriptor.KEYBOARD_REPORT_ID }?.let { lastKeyboard = it.data }
        // Mudanças de botão e de tecla vão duplicadas no Wi-Fi: um pacote perdido não deixa nada preso.
        val important = reports.any { r ->
            r.id == HidDescriptor.KEYBOARD_REPORT_ID || (1 until r.data.size).all { r.data[it].toInt() == 0 }
        }
        return if (c.sendReports(reports, important)) 0 else reports.size
    }

    companion object {
        private const val PONG_TIMEOUT_MS = 4000L
        private const val MAX_RECONNECT_ATTEMPTS = 40
        private const val ACTION_USB_PERMISSION = "app.ratatoskr.USB_PERMISSION"
        const val KIND_ACCESSORY = "accessory"
    }
}
