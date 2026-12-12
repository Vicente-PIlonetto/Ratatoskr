package app.trackpad.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.trackpad.bt.Haptics
import app.trackpad.bt.Link
import app.trackpad.bt.PcDevice
import app.trackpad.bt.ReportPump
import app.trackpad.core.engine.TrackpadEngine
import app.trackpad.core.hid.HidDescriptor
import app.trackpad.core.hid.HidReport
import app.trackpad.core.hid.ReportAggregator
import app.trackpad.core.net.NetClient
import app.trackpad.core.net.NetProtocol
import app.trackpad.core.net.hexToBytes
import app.trackpad.core.net.toHex
import app.trackpad.data.NetComputer
import app.trackpad.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import java.security.SecureRandom

/** Computador com o trackpad-helper encontrado na rede. */
data class Discovered(val id: String, val name: String, val host: String, val port: Int, val seenAt: Long)

enum class PairStage { WAITING, CODE, CONFIRMING }

data class PairingState(val name: String, val stage: PairStage, val code: String? = null)

data class NetState(
    val link: Link = Link.IDLE,
    /** address = "net:<id>" */
    val computer: PcDevice? = null,
    val host: String? = null,
    val discovered: List<Discovered> = emptyList(),
    val pairing: PairingState? = null,
    val rttMs: Long? = null,
    val reportsPerSecond: Int = 0,
    val message: String? = null,
    val lastError: String? = null,
)

/** Modo Wi-Fi: descoberta, pareamento e sessão com o trackpad-helper no computador. */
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
    private val main = Handler(Looper.getMainLooper())
    private var client: NetClient? = null
    private var current: NetComputer? = null
    private var pairingTarget: Discovered? = null
    private var foreground = false
    private var lastPong = 0L
    private var reconnectAttempts = 0
    @Volatile private var lastKeyboard = ByteArray(8)
    private val manualTargets = mutableSetOf<Pair<InetAddress, Int>>()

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
        wm.createWifiLock(mode, "trackpad").apply { setReferenceCounted(false) }
    }

    private val pump = ReportPump(
        engine, aggregator,
        rateHz = { settings.settings.value.reportRateHz },
        sink = ::send,
        onStats = { sent, _ -> _state.update { it.copy(reportsPerSecond = sent) } },
    )

    // ------------------------------------------------------------ início

    fun start() {
        if (client != null) return
        scope.launch {
            val s = settings.load()
            val id = s.phoneId ?: ByteArray(16).also(SecureRandom()::nextBytes).toHex().also(settings::setPhoneId)
            client = NetClient(id.hexToBytes(), listener)
            main.post(discoveryRunnable)
            val last = s.lastDevice
            if (last != null && last.startsWith("net:")) {
                s.netComputers.firstOrNull { it.deviceKey == last }?.let(::connect)
            }
        }
    }

    fun setForeground(value: Boolean) {
        foreground = value
        main.removeCallbacks(discoveryRunnable)
        if (value) main.post(discoveryRunnable)
    }

    private val discoveryRunnable: Runnable = object : Runnable {
        override fun run() {
            val c = client ?: return
            if (foreground && _state.value.link != Link.CONNECTED) {
                val targets = broadcastAddresses()
                c.discover(targets)
                settings.settings.value.netComputers.forEach { saved ->
                    runCatching { InetAddress.getByName(saved.host) }.getOrNull()?.let { c.discover(listOf(it), saved.port) }
                }
                manualTargets.forEach { (addr, port) -> c.discover(listOf(addr), port) }
                val now = SystemClock.elapsedRealtime()
                _state.update { st -> st.copy(discovered = st.discovered.filter { now - it.seenAt < 8000 }) }
            }
            if (foreground) main.postDelayed(this, 2500)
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

    /** Procura o trackpad-helper num endereço digitado (útil pelo Tailscale). */
    fun addManual(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val host = trimmed.substringBeforeLast(':', trimmed).takeIf { trimmed.count { it == ':' } == 1 } ?: trimmed
        val port = if (trimmed.count { it == ':' } == 1) trimmed.substringAfterLast(':').toIntOrNull() ?: NetProtocol.DATA_PORT
        else NetProtocol.DATA_PORT
        scope.launch {
            val addr = withContext(Dispatchers.IO) { runCatching { InetAddress.getByName(host) }.getOrNull() }
            if (addr == null) {
                _state.update { it.copy(message = "Endereço não encontrado.") }
                return@launch
            }
            manualTargets += addr to port
            _state.update { it.copy(message = null) }
            client?.discover(listOf(addr), port)
        }
    }

    // ------------------------------------------------------------ eventos do cliente (threads de rede)

    private val listener = object : NetClient.Listener {
        override fun onAnnounce(pcId: ByteArray, name: String, address: InetAddress, port: Int) = main.post {
            val id = pcId.toHex()
            val host = address.hostAddress ?: return@post
            val d = Discovered(id, name, host, port, SystemClock.elapsedRealtime())
            _state.update { st -> st.copy(discovered = st.discovered.filterNot { it.id == id } + d) }
            val saved = settings.settings.value.netComputers.firstOrNull { it.id == id }
            if (saved != null && (saved.host != host || saved.port != port)) settings.updateNetHost(id, host, port)
        }.let { }

        override fun onPairCode(code: String, pcName: String) = main.post {
            _state.update { it.copy(pairing = PairingState(pcName, PairStage.CODE, code)) }
        }.let { }

        override fun onPaired(pcId: ByteArray, pcName: String, key: ByteArray, address: InetAddress) = main.post {
            val target = pairingTarget
            pairingTarget = null
            val c = NetComputer(pcId.toHex(), pcName, address.hostAddress ?: target?.host ?: "", target?.port ?: NetProtocol.DATA_PORT, key.toHex())
            settings.saveNetComputer(c)
            _state.update { it.copy(pairing = null, message = null) }
            connect(c)
        }.let { }

        override fun onPairFailed(reason: String) = main.post {
            pairingTarget = null
            _state.update { it.copy(pairing = null, message = reason) }
        }.let { }

        override fun onConnected() = main.post(::onConnected).let { }

        override fun onConnectFailed() = main.post {
            when (_state.value.link) {
                Link.RECONNECTING -> main.postDelayed(reconnectRunnable, 1000)
                Link.CONNECTING -> _state.update {
                    it.copy(
                        link = Link.IDLE,
                        message = "O computador não respondeu. Confira se o trackpad-helper está rodando e se o firewall libera a porta UDP ${NetProtocol.DATA_PORT}.",
                    )
                }
                else -> Unit
            }
        }.let { }

        override fun onPong(rttMs: Long) = main.post {
            lastPong = SystemClock.elapsedRealtime()
            _state.update { it.copy(rttMs = rttMs) }
        }.let { }
    }

    // ------------------------------------------------------------ pareamento

    fun startPairing(d: Discovered) {
        val c = client ?: return
        pairingTarget = d
        _state.update { it.copy(pairing = PairingState(d.name, PairStage.WAITING), message = null) }
        c.startPairing(InetAddress.getByName(d.host), phoneName())
    }

    fun confirmPairing() {
        client?.confirmPairing()
        _state.update { st -> st.copy(pairing = st.pairing?.copy(stage = PairStage.CONFIRMING)) }
    }

    fun cancelPairing() {
        client?.cancelPairing()
        pairingTarget = null
        _state.update { it.copy(pairing = null) }
    }

    private fun phoneName(): String =
        android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL

    // ------------------------------------------------------------ sessão

    fun connect(id: String) {
        settings.settings.value.netComputers.firstOrNull { it.id == id }?.let(::connect)
    }

    private fun connect(c: NetComputer) {
        val cl = client ?: return
        onBeforeConnect()
        main.removeCallbacks(reconnectRunnable)
        main.removeCallbacks(pingRunnable)
        pump.stop()
        current = c
        _state.update {
            it.copy(link = Link.CONNECTING, computer = PcDevice(c.deviceKey, c.name), host = c.host, message = null, rttMs = null)
        }
        val addr = runCatching { InetAddress.getByName(c.host) }.getOrNull()
        if (addr == null) {
            _state.update { it.copy(link = Link.IDLE, message = "Endereço inválido: ${c.host}") }
            return
        }
        cl.connect(addr, c.port, c.key.hexToBytes())
    }

    private fun onConnected() {
        val c = current ?: return
        if (_state.value.link == Link.IDLE) { // desconectou enquanto esperava
            client?.disconnect()
            return
        }
        reconnectAttempts = 0
        aggregator.reset()
        aggregator.verticalHiRes = true
        aggregator.horizontalHiRes = true
        lastKeyboard = ByteArray(8)
        lastPong = SystemClock.elapsedRealtime()
        _state.update { it.copy(link = Link.CONNECTED, message = null, host = c.host) }
        pump.start()
        main.removeCallbacks(pingRunnable)
        main.post(pingRunnable)
        settings.setLastDevice(c.deviceKey)
        wifiLock?.acquire()
        haptics.connection()
    }

    private val pingRunnable: Runnable = object : Runnable {
        override fun run() {
            if (_state.value.link != Link.CONNECTED) return
            if (SystemClock.elapsedRealtime() - lastPong > PONG_TIMEOUT_MS) {
                connectionLost()
                return
            }
            client?.ping(aggregator.heldButtons, lastKeyboard)
            main.postDelayed(this, 1000)
        }
    }

    private fun connectionLost() {
        pump.stop()
        aggregator.reset()
        engine.stopInertia()
        haptics.connection()
        reconnectAttempts = 0
        _state.update { it.copy(link = Link.RECONNECTING, message = "Conexão perdida. Tentando reconectar.", reportsPerSecond = 0) }
        main.postDelayed(reconnectRunnable, 1000)
    }

    private val reconnectRunnable = Runnable {
        if (_state.value.link != Link.RECONNECTING) return@Runnable
        // O endereço pode ter mudado (DHCP); a descoberta atualiza o salvo.
        val c = current?.let { cur -> settings.settings.value.netComputers.firstOrNull { it.id == cur.id } ?: cur }
            ?: return@Runnable
        current = c
        if (++reconnectAttempts > MAX_RECONNECT_ATTEMPTS) {
            _state.update { it.copy(link = Link.IDLE, message = "Não foi possível reconectar.") }
            wifiLock?.release()
            return@Runnable
        }
        val addr = runCatching { InetAddress.getByName(c.host) }.getOrNull() ?: return@Runnable
        client?.connect(addr, c.port, c.key.hexToBytes(), attempts = 2)
    }

    fun disconnect() {
        main.removeCallbacks(reconnectRunnable)
        main.removeCallbacks(pingRunnable)
        pump.stop()
        client?.disconnect()
        aggregator.reset()
        engine.stopInertia()
        if (_state.value.link == Link.CONNECTED) haptics.connection()
        _state.update { it.copy(link = Link.IDLE, message = null, reportsPerSecond = 0, rttMs = null) }
        wifiLock?.release()
    }

    fun disconnectIfActive() {
        if (_state.value.link != Link.IDLE) disconnect()
    }

    fun forget(id: String) {
        if (current?.id == id) disconnectIfActive()
        settings.removeNetComputer(id)
        val last = settings.settings.value.lastDevice
        if (last == "net:$id") settings.setLastDevice(null)
    }

    // ------------------------------------------------------------ envio (thread de relatórios)

    private fun send(reports: List<HidReport>): Int {
        val c = client ?: return reports.size
        reports.lastOrNull { it.id == HidDescriptor.KEYBOARD_REPORT_ID }?.let { lastKeyboard = it.data }
        // Mudanças de botão e de tecla vão duplicadas: um pacote perdido não deixa nada preso.
        val important = reports.any { r ->
            r.id == HidDescriptor.KEYBOARD_REPORT_ID || (1 until r.data.size).all { r.data[it].toInt() == 0 }
        }
        return if (c.sendReports(reports, important)) 0 else reports.size
    }

    private companion object {
        const val PONG_TIMEOUT_MS = 4000L
        const val MAX_RECONNECT_ATTEMPTS = 40
    }
}
