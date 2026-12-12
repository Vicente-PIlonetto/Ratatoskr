package app.trackpad

import android.app.Application
import app.trackpad.bt.ConnectionService
import app.trackpad.bt.Haptics
import app.trackpad.bt.HidManager
import app.trackpad.bt.Link
import app.trackpad.core.engine.TrackpadEngine
import app.trackpad.core.gesture.SwipeDirection
import app.trackpad.core.hid.KeyCombo
import app.trackpad.core.hid.ReportAggregator
import app.trackpad.core.shortcuts.ShortcutMapper
import app.trackpad.data.SettingsRepository
import app.trackpad.net.NetManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class TrackpadApp : Application() {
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

        scope.launch { settings.flow.collect { engine.settings = it.engineSettings() } }
        // Um só serviço em primeiro plano, para os dois modos.
        scope.launch {
            combine(hid.state, net.state) { h, n ->
                when {
                    n.link == Link.CONNECTED -> "Conectado a ${n.computer?.name} (Wi-Fi)"
                    n.link == Link.RECONNECTING -> "Tentando reconectar a ${n.computer?.name}"
                    h.link == Link.CONNECTED -> "Conectado a ${h.device?.name}"
                    h.link == Link.RECONNECTING -> "Tentando reconectar a ${h.device?.name}"
                    else -> null
                }
            }.distinctUntilChanged().collect { text ->
                if (text == null) ConnectionService.hide(this@TrackpadApp) else ConnectionService.show(this@TrackpadApp, text)
            }
        }
    }

    fun disconnectAll() {
        hid.disconnectIfActive()
        net.disconnectIfActive()
    }

    private fun shortcutFor(direction: SwipeDirection): KeyCombo? {
        val s = settings.settings.value
        val key = net.connectedKey ?: hid.connectedKey
        return ShortcutMapper.comboFor(s.profileFor(key), direction, s.shortcuts)
    }
}
