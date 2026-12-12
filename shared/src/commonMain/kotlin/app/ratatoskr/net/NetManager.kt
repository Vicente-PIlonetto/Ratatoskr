package app.ratatoskr.net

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
import app.ratatoskr.core.net.PacketTransport
import app.ratatoskr.core.net.PairFailure
import app.ratatoskr.core.net.hexToBytes
import app.ratatoskr.core.net.toHex
import app.ratatoskr.core.secureRandomBytes
import app.ratatoskr.data.NetComputer
import app.ratatoskr.data.SettingsRepository
import app.ratatoskr.resources.Res
import app.ratatoskr.resources.address_not_found
import app.ratatoskr.resources.cant_reconnect
import app.ratatoskr.resources.connection_lost
import app.ratatoskr.resources.not_on_network
import app.ratatoskr.resources.pair_no_reply
import app.ratatoskr.resources.pair_not_confirmed
import app.ratatoskr.resources.pair_rejected
import app.ratatoskr.resources.pc_no_response
import app.ratatoskr.ui.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource

/** O que muda entre Android e iPad na conexão com o Ratatoskr do computador. */
interface NetPlatform {
    fun newUdpTransport(): PacketTransport

    /** Destinos de descoberta além dos salvos: broadcast (Android) ou o que o Bonjour achou (iPad). */
    fun discoveryTargets(): List<Endpoint.Udp>

    /** Nome ou IP para IP numérico; pode bloquear. */
    fun resolve(host: String): String?

    /** Nome deste aparelho, mostrado no computador ao parear. */
    fun deviceName(): String

    /** Wi-Fi em modo de baixa latência durante uma sessão por Wi-Fi. */
    fun wifiLowLatency(on: Boolean) {}

    /** A cada ciclo de descoberta; [cableAttached] diz se já há um cabo (o Android tenta o adb aqui). */
    fun onDiscoveryTick(cableAttached: Boolean) {}
}

/**
 * Conexão com o Ratatoskr do computador por cabo e por Wi-Fi. O cabo tem prioridade: quando
 * aparece, a sessão passa para ele; quando some, [onCableLost] decide o próximo caminho.
 * Tudo roda em [scope], que deve usar a thread principal.
 */
class NetManager(
    private val platform: NetPlatform,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val aggregator: ReportAggregator,
    private val engine: TrackpadEngine,
    /** Chamado antes de conectar, para desligar o Bluetooth. */
    private val onBeforeConnect: () -> Unit = {},
    /** Vibração de conexão e desconexão. */
    private val onConnectionFeedback: () -> Unit = {},
) {
    /** O cabo da sessão ativa caiu; quem coordena escolhe Bluetooth ou Wi-Fi. */
    var onCableLost: (NetComputer) -> Unit = { connect(it.id) }

    private val clock = TimeSource.Monotonic.markNow()
    private fun now() = clock.elapsedNow().inWholeMilliseconds

    private var phoneId: ByteArray? = null
    private var udp: NetClient? = null
    private var cable: NetClient? = null
    private var cableKind: String? = null

    private var current: NetComputer? = null
    private var activeRoute: Route? = null
    private var pairingTarget: Discovered? = null
    private var pairingClient: NetClient? = null
    private var foreground = false
    private var lastPong = 0L
    private var reconnectAttempts = 0
    @Volatile private var lastKeyboard = ByteArray(8)
    @Volatile private var activeClient: NetClient? = null
    private val manualTargets = mutableSetOf<Endpoint.Udp>()

    private var discoveryJob: Job? = null
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null

    private val _state = MutableStateFlow(NetState())
    val state: StateFlow<NetState> = _state.asStateFlow()

    val connectedKey: String?
        get() = if (_state.value.link == Link.CONNECTED) current?.deviceKey else null

    /** Pronto depois de [start]; o cabo só pode ser ligado a partir daí. */
    val ready: Boolean get() = phoneId != null

    val hasCable: Boolean get() = cable != null

    val cableKindAttached: String? get() = cableKind

    private val pump = ReportPump(
        engine, aggregator,
        rateHz = { settings.settings.value.reportRateHz },
        sink = ::send,
        onStats = { sent, _ -> _state.update { it.copy(reportsPerSecond = sent) } },
    )

    // ------------------------------------------------------------ início

    fun start(onReady: () -> Unit = {}) {
        if (udp != null) return
        scope.launch {
            val s = settings.load()
            val id = s.phoneId ?: secureRandomBytes(16).toHex().also(settings::setPhoneId)
            phoneId = id.hexToBytes()
            udp = NetClient(id.hexToBytes(), Listener(Route.WIFI), platform.newUdpTransport())
            restartDiscovery()
            onReady()
        }
    }

    fun setForeground(value: Boolean) {
        foreground = value
        restartDiscovery()
    }

    private fun restartDiscovery() {
        discoveryJob?.cancel()
        if (udp == null) return
        discoveryJob = scope.launch {
            while (true) {
                discoveryTick()
                if (!(foreground || _state.value.link != Link.IDLE)) break
                delay(2000)
            }
        }
    }

    /** Computador conhecido do outro lado do cabo, se houver. */
    fun cableComputer(): NetComputer? {
        val id = _state.value.cable?.pcId ?: return null
        return settings.settings.value.netComputers.firstOrNull { it.id == id }
    }

    fun discoveredOnWifi(id: String) = _state.value.discovered.any { it.id == id }

    private fun discoveryTick() {
        val c = udp ?: return
        // Cabo: o Android tenta o túnel do adb, mesmo durante uma sessão por Wi-Fi (para subir para o cabo).
        platform.onDiscoveryTick(cable != null)
        if (cable != null && _state.value.cable?.pcId == null) cable?.discover(listOf(Endpoint.Cable))
        if (_state.value.link != Link.CONNECTED || activeRoute != Route.WIFI) {
            val targets = mutableListOf<Endpoint>()
            targets += platform.discoveryTargets()
            settings.settings.value.netComputers.filter { it.host.isNotBlank() }.forEach { saved ->
                runCatching { ipOf(saved.host) }.getOrNull()?.let { targets += Endpoint.Udp(it, saved.port) }
            }
            targets += manualTargets
            c.discover(targets)
            val t = now()
            _state.update { st -> st.copy(discovered = st.discovered.filter { t - it.seenAt < 8000 }) }
        }
    }

    /** IP numérico direto; nomes passam pela plataforma (só os salvos e digitados chegam aqui). */
    private fun ipOf(host: String): String? = if (isIpLiteral(host)) host else platform.resolve(host)

    /** Procura o Ratatoskr num endereço digitado (útil pelo Tailscale). */
    fun addManual(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val oneColon = trimmed.count { it == ':' } == 1
        val host = if (oneColon) trimmed.substringBefore(':') else trimmed
        val port = if (oneColon) trimmed.substringAfter(':').toIntOrNull() ?: NetProtocol.DATA_PORT else NetProtocol.DATA_PORT
        scope.launch {
            val ip = withContext(Dispatchers.Default) { runCatching { ipOf(host) }.getOrNull() }
            if (ip == null) {
                _state.update { it.copy(message = UiText(Res.string.address_not_found)) }
                return@launch
            }
            val target = Endpoint.Udp(ip, port)
            manualTargets += target
            _state.update { it.copy(message = null) }
            udp?.discover(listOf(target))
        }
    }

    // ------------------------------------------------------------ cabo

    /**
     * A plataforma achou um cabo (adb, acessório USB, usbmuxd). [open] recebe o aviso de
     * fechamento e devolve o transporte. Com [replace], troca um cabo já ligado.
     * Devolve false se já havia cabo e não era para trocar.
     */
    fun attachCable(kind: String, replace: Boolean = false, open: (onClosed: () -> Unit) -> PacketTransport): Boolean {
        val id = phoneId ?: return false
        if (cable != null && !replace) return false
        cable?.close()
        cableKind = kind
        val transport = open { scope.launch { onCableClosed(kind) } }
        val client = NetClient(id, Listener(Route.CABLE), transport)
        cable = client
        _state.update { it.copy(cable = CableInfo(kind, null, null, null)) }
        client.discover(listOf(Endpoint.Cable))
        return true
    }

    /** O sistema avisou que o cabo de [kind] saiu. */
    fun detachCable(kind: String) {
        if (cableKind == kind) cable?.close()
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
            endSession(feedback = true)
            _state.update { it.copy(link = Link.IDLE, route = null) }
            if (c != null) onCableLost(c)
        }
    }

    // ------------------------------------------------------------ eventos dos clientes (threads de rede)

    private inner class Listener(private val route: Route) : NetClient.Listener {
        override fun onAnnounce(announce: NetProtocol.Announce, from: Endpoint) {
            scope.launch { handleAnnounce(route, announce, from) }
        }

        override fun onPairCode(code: String, pcName: String) {
            scope.launch { _state.update { it.copy(pairing = PairingState(pcName, PairStage.CODE, code)) } }
        }

        override fun onPaired(pcId: ByteArray, pcName: String, key: ByteArray, from: Endpoint) {
            scope.launch { handlePaired(pcId.toHex(), pcName, key.toHex(), from) }
        }

        override fun onPairFailed(reason: PairFailure) {
            scope.launch {
                pairingTarget = null
                pairingClient = null
                val text = when (reason) {
                    PairFailure.NO_REPLY -> Res.string.pair_no_reply
                    PairFailure.NOT_CONFIRMED -> Res.string.pair_not_confirmed
                    PairFailure.REJECTED -> Res.string.pair_rejected
                }
                _state.update { it.copy(pairing = null, message = UiText(text)) }
            }
        }

        override fun onConnected() {
            scope.launch { if (route == activeRoute) handleConnected() }
        }

        override fun onConnectFailed() {
            scope.launch { if (route == activeRoute) handleConnectFailed() }
        }

        override fun onPong(rttMs: Long) {
            scope.launch {
                if (route != activeRoute) return@launch
                lastPong = now()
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
                val host = (from as? Endpoint.Udp)?.host ?: return
                val d = Discovered(id, a.name, host, a.port, a.btAddress, now())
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
        val cableClient = cable
        val cableInfo = st.cable
        val name: String
        val client: NetClient
        val to: Endpoint
        if (cableInfo?.pcId == id && cableClient != null) {
            client = cableClient
            to = Endpoint.Cable
            name = cableInfo.pcName ?: "Ratatoskr"
            pairingTarget = st.discovered.firstOrNull { it.id == id }
        } else {
            val d = st.discovered.firstOrNull { it.id == id } ?: return
            client = udp ?: return
            to = Endpoint.Udp(d.host, d.port)
            name = d.name
            pairingTarget = d
        }
        pairingClient = client
        _state.update { it.copy(pairing = PairingState(name, PairStage.WAITING), message = null) }
        client.startPairing(to, platform.deviceName())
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
        val host = (from as? Endpoint.Udp)?.host ?: d?.host ?: ""
        val port = (from as? Endpoint.Udp)?.port ?: d?.port ?: NetProtocol.DATA_PORT
        val bt = st.cable?.takeIf { it.pcId == id }?.btAddress ?: d?.btAddress
        val c = NetComputer(id, name, host, port, keyHex, bt)
        settings.saveNetComputer(c)
        pairingTarget = null
        pairingClient = null
        _state.update { it.copy(pairing = null, message = null) }
        connectVia(if (st.cable?.pcId == id) Route.CABLE else Route.WIFI, c)
    }

    // ------------------------------------------------------------ sessão

    /** Conecta pelo melhor caminho do Ratatoskr: cabo, se estiver ligado, senão Wi-Fi. */
    fun connect(id: String) {
        val c = settings.settings.value.netComputers.firstOrNull { it.id == id } ?: return
        connectVia(if (_state.value.cable?.pcId == id && cable != null) Route.CABLE else Route.WIFI, c)
    }

    private fun wifiEndpoint(c: NetComputer): Endpoint.Udp? {
        val host = _state.value.discovered.firstOrNull { it.id == c.id }?.host ?: c.host
        val ip = host.takeIf { it.isNotBlank() }?.let { runCatching { ipOf(it) }.getOrNull() } ?: return null
        return Endpoint.Udp(ip, c.port)
    }

    private fun connectVia(route: Route, c: NetComputer) {
        val client = (if (route == Route.CABLE) cable else udp) ?: return
        val endpoint: Endpoint = if (route == Route.CABLE) {
            Endpoint.Cable
        } else {
            wifiEndpoint(c) ?: run {
                _state.update { it.copy(link = Link.IDLE, message = UiText(Res.string.not_on_network, c.name)) }
                return
            }
        }
        onBeforeConnect()
        reconnectJob?.cancel()
        if (activeClient != null && activeClient !== client) activeClient?.disconnect()
        endSession(feedback = false)
        current = c
        activeRoute = route
        activeClient = client
        _state.update {
            it.copy(
                link = Link.CONNECTING, computer = PcDevice(c.deviceKey, c.name), route = route,
                host = (endpoint as? Endpoint.Udp)?.host, message = null, rttMs = null,
            )
        }
        client.connect(endpoint, c.key.hexToBytes())
        restartDiscovery()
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
        lastPong = now()
        _state.update { it.copy(link = Link.CONNECTED, message = null) }
        pump.start()
        pingJob?.cancel()
        pingJob = scope.launch {
            while (_state.value.link == Link.CONNECTED) {
                if (now() - lastPong > PONG_TIMEOUT_MS) {
                    connectionLost()
                    return@launch
                }
                activeClient?.ping(aggregator.heldButtons, lastKeyboard)
                delay(1000)
            }
        }
        settings.setLastDevice(c.deviceKey)
        if (activeRoute == Route.WIFI) platform.wifiLowLatency(true)
        onConnectionFeedback()
    }

    private fun handleConnectFailed() {
        when (_state.value.link) {
            Link.RECONNECTING -> scheduleReconnect(1000)
            Link.CONNECTING -> _state.update { it.copy(link = Link.IDLE, message = UiText(Res.string.pc_no_response)) }
            else -> Unit
        }
    }

    private fun connectionLost() {
        endSession(feedback = true)
        reconnectAttempts = 0
        _state.update { it.copy(link = Link.RECONNECTING, message = UiText(Res.string.connection_lost), reportsPerSecond = 0) }
        scheduleReconnect(1000)
    }

    private fun scheduleReconnect(afterMs: Long) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(afterMs)
            reconnect()
        }
    }

    private fun reconnect() {
        if (_state.value.link != Link.RECONNECTING) return
        // O endereço pode ter mudado (DHCP); a descoberta atualiza o salvo.
        val c = current?.let { cur -> settings.settings.value.netComputers.firstOrNull { it.id == cur.id } ?: cur } ?: return
        current = c
        if (++reconnectAttempts > MAX_RECONNECT_ATTEMPTS) {
            _state.update { it.copy(link = Link.IDLE, message = UiText(Res.string.cant_reconnect)) }
            return
        }
        val route = if (_state.value.cable?.pcId == c.id && cable != null) Route.CABLE else Route.WIFI
        val client = (if (route == Route.CABLE) cable else udp) ?: return
        activeRoute = route
        activeClient = client
        val endpoint = if (route == Route.CABLE) {
            Endpoint.Cable
        } else {
            wifiEndpoint(c) ?: run {
                scheduleReconnect(2000)
                return
            }
        }
        _state.update { it.copy(route = route) }
        client.connect(endpoint, c.key.hexToBytes(), attempts = 2)
    }

    /** Para o envio e solta tudo, sem mudar o estado mostrado. */
    private fun endSession(feedback: Boolean) {
        pingJob?.cancel()
        pump.stop()
        aggregator.reset()
        engine.stopInertia()
        platform.wifiLowLatency(false)
        if (feedback && _state.value.link == Link.CONNECTED) onConnectionFeedback()
        _state.update { it.copy(reportsPerSecond = 0, rttMs = null) }
    }

    fun disconnect() {
        reconnectJob?.cancel()
        activeClient?.disconnect()
        endSession(feedback = true)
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

    private companion object {
        const val PONG_TIMEOUT_MS = 4000L
        const val MAX_RECONNECT_ATTEMPTS = 40
    }
}

/** "192.168.0.10" sim; "pc.local", "::1" não. */
fun isIpLiteral(host: String): Boolean {
    val parts = host.split('.')
    return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() <= 255 }
}
