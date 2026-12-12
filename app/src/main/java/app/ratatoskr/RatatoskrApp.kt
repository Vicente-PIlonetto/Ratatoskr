package app.ratatoskr

import android.app.Application
import app.ratatoskr.bt.ConnectionService
import app.ratatoskr.bt.Haptics
import app.ratatoskr.bt.HidManager
import app.ratatoskr.bt.Link
import app.ratatoskr.core.engine.TrackpadEngine
import app.ratatoskr.core.gesture.SwipeDirection
import app.ratatoskr.core.hid.KeyCombo
import app.ratatoskr.core.hid.ReportAggregator
import app.ratatoskr.core.shortcuts.ShortcutMapper
import app.ratatoskr.data.NetComputer
import app.ratatoskr.data.SettingsRepository
import app.ratatoskr.net.NetManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Liga os três caminhos com uma prioridade: cabo, Bluetooth, Wi-Fi.
 * O cabo assume sozinho quando aparece (NetManager); quando cai, ou quando o Bluetooth cai,
 * este coordenador escolhe o próximo caminho para o mesmo computador.
 */
class RatatoskrApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val aggregator = ReportAggregator()
    lateinit var settings: SettingsRepository
        private set
    lateinit var haptics: Haptics
        private set
    lateinit var engine: TrackpadEngine
        private set
    lateinit var hid: HidManager
        private set
    lateinit var net: NetManager
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this, scope)
        haptics = Haptics(this) { settings.settings.value }
        engine = TrackpadEngine(aggregator, ::shortcutFor, haptics::onFeedback)
        hid = HidManager(this, settings, haptics, scope, aggregator, engine) { net.disconnectIfActive() }
        net = NetManager(this, settings, haptics, scope, aggregator, engine) { hid.disconnectIfActive() }
        net.onCableLost = ::fallbackFromCable

        scope.launch { settings.flow.collect { engine.settings = it.engineSettings() } }

        // Bluetooth caiu e o mesmo computador está no cabo ou no Wi-Fi: troca na hora.
        scope.launch {
            hid.state.map { it.link to it.device?.address }.distinctUntilChanged().collect { (link, addr) ->
                if (link != Link.RECONNECTING || addr == null) return@collect
                val c = computerForBluetooth(addr) ?: return@collect
                if (net.cableComputer()?.id == c.id || net.discoveredOnWifi(c.id)) net.connect(c.id)
            }
        }

        // Um só serviço em primeiro plano, para todos os caminhos.
        scope.launch {
            combine(hid.state, net.state) { h, n ->
                when {
                    n.link == Link.CONNECTED -> getString(R.string.notif_connected_to, n.computer?.name, n.route?.let { getString(it.label) })
                    n.link == Link.RECONNECTING -> getString(R.string.notif_reconnecting_to, n.computer?.name)
                    h.link == Link.CONNECTED -> getString(R.string.notif_connected_to, h.device?.name, "Bluetooth")
                    h.link == Link.RECONNECTING -> getString(R.string.notif_reconnecting_to, h.device?.name)
                    else -> null
                }
            }.distinctUntilChanged().collect { text ->
                if (text == null) ConnectionService.hide(this@RatatoskrApp) else ConnectionService.show(this@RatatoskrApp, text)
            }
        }
    }

    /** Chamado pela Activity ao abrir: espera o cabo aparecer e senão usa o melhor caminho do último computador. */
    fun autoConnect() {
        scope.launch {
            delay(1500)
            if (hid.state.value.link != Link.IDLE || net.state.value.link != Link.IDLE) return@launch
            val s = settings.load()
            val last = s.lastDevice ?: return@launch
            val c = s.netComputers.firstOrNull { it.deviceKey == last || (it.btAddress != null && it.btAddress == last) }
                ?: return@launch // Bluetooth puro: o HidManager reconecta sozinho
            connectBest(c)
        }
    }

    /** Cabo > Bluetooth > Wi-Fi. */
    fun connectBest(c: NetComputer) {
        when {
            net.cableComputer()?.id == c.id -> net.connect(c.id)
            c.btAddress != null && hid.canConnect(c.btAddress) -> hid.connect(c.btAddress)
            else -> net.connect(c.id)
        }
    }

    private fun fallbackFromCable(c: NetComputer) {
        val bt = c.btAddress
        if (bt != null && hid.canConnect(bt)) hid.connect(bt) else net.connect(c.id)
    }

    fun computerForBluetooth(address: String): NetComputer? =
        settings.settings.value.netComputers.firstOrNull { it.btAddress.equals(address, ignoreCase = true) }

    fun disconnectAll() {
        hid.disconnectIfActive()
        net.disconnectIfActive()
    }

    private fun shortcutFor(direction: SwipeDirection): KeyCombo? {
        val s = settings.settings.value
        val key = net.connectedKey ?: hid.connectedKey?.let { addr -> computerForBluetooth(addr)?.deviceKey ?: addr }
        return ShortcutMapper.comboFor(s.profileFor(key), direction, s.shortcuts)
    }
}
