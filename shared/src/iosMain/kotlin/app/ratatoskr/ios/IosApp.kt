@file:OptIn(ExperimentalForeignApi::class)

package app.ratatoskr.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.ratatoskr.bt.Link
import app.ratatoskr.core.engine.TrackpadEngine
import app.ratatoskr.core.gesture.SwipeDirection
import app.ratatoskr.core.hid.KeyCombo
import app.ratatoskr.core.hid.ReportAggregator
import app.ratatoskr.core.shortcuts.ShortcutMapper
import app.ratatoskr.data.SettingsRepository
import app.ratatoskr.net.NetManager
import app.ratatoskr.ui.ConnectionScreen
import app.ratatoskr.ui.DiagnosticsScreen
import app.ratatoskr.ui.Palette
import app.ratatoskr.ui.SettingsScreen
import app.ratatoskr.ui.TrackpadScreen
import app.ratatoskr.ui.TrackpadTheme
import app.ratatoskr.ui.computerItems
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okio.Path.Companion.toPath
import org.jetbrains.compose.resources.stringResource
import platform.Foundation.NSBundle
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIViewController

/** Tudo o que vive enquanto o app está aberto: preferências, motor do trackpad e conexão. */
class IosAppCore {
    val scope = MainScope()
    val settings = SettingsRepository(
        PreferenceDataStoreFactory.createWithPath(produceFile = { "${documentsPath()}/settings.preferences_pb".toPath() }),
        scope,
    )
    val haptics = IosHaptics { settings.settings.value }
    private val aggregator = ReportAggregator()
    val engine = TrackpadEngine(aggregator, ::shortcutFor, haptics::onFeedback)
    private val platform = IosNet()
    val net = NetManager(platform, settings, scope, aggregator, engine, onConnectionFeedback = haptics::connection)

    init {
        platform.net = net
        scope.launch { settings.flow.collect { engine.settings = it.engineSettings() } }
        val center = NSNotificationCenter.defaultCenter
        center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) { _ ->
            net.setForeground(true)
        }
        center.addObserverForName(UIApplicationWillResignActiveNotification, null, NSOperationQueue.mainQueue) { _ ->
            net.setForeground(false)
        }
        net.start(onReady = platform::onReady)
        net.setForeground(true)
        autoConnect()
    }

    /** Espera o cabo aparecer e, se nada conectar, tenta o último computador. */
    private fun autoConnect() {
        scope.launch {
            delay(1500)
            if (net.state.value.link != Link.IDLE) return@launch
            val s = settings.load()
            val c = s.netComputers.firstOrNull { it.deviceKey == s.lastDevice } ?: return@launch
            net.connect(c.id)
        }
    }

    private fun shortcutFor(direction: SwipeDirection): KeyCombo? {
        val s = settings.settings.value
        return ShortcutMapper.comboFor(s.profileFor(net.connectedKey), direction, s.shortcuts)
    }

    val appVersion: String
        get() {
            val info = NSBundle.mainBundle
            val name = info.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: "?"
            val build = info.objectForInfoDictionaryKey("CFBundleVersion") as? String
            return if (build != null) "$name ($build)" else name
        }

    private fun documentsPath(): String {
        val url = NSFileManager.defaultManager.URLForDirectory(NSDocumentDirectory, NSUserDomainMask, null, true, null) as NSURL?
        return requireNotNull(url?.path)
    }
}

private enum class Screen { CONNECTION, TRACKPAD, SETTINGS, DIAGNOSTICS }

/** Chamado pelo app em Swift. */
@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController {
    val core = IosAppCore()
    return ComposeUIViewController { TrackpadTheme { IosRoot(core) } }
}

@Composable
private fun IosRoot(core: IosAppCore) {
    val net = core.net
    val netState by net.state.collectAsState()
    val settings by core.settings.settings.collectAsState()
    var stack by remember { mutableStateOf(listOf(Screen.CONNECTION)) }
    val screen = stack.last()
    fun go(s: Screen) { stack = stack + s }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) }

    LaunchedEffect(netState.link) {
        if (netState.link == Link.CONNECTED && stack.last() == Screen.CONNECTION) go(Screen.TRACKPAD)
    }

    val items = computerItems(settings, netState, null, emptyList())
    when (screen) {
        Screen.TRACKPAD -> TrackpadScreen(
            engine = core.engine,
            link = netState.link,
            deviceName = netState.computer?.name,
            via = netState.route?.let { stringResource(it.label) },
            settings = settings,
            onComputers = { stack = listOf(Screen.CONNECTION) },
            onSettings = { go(Screen.SETTINGS) },
        )
        else -> Box(Modifier.fillMaxSize().background(Palette.Pad).windowInsetsPadding(WindowInsets.safeDrawing)) {
            when (screen) {
                Screen.CONNECTION -> ConnectionScreen(
                    hidState = null,
                    message = netState.message,
                    items = items,
                    activeLink = netState.link,
                    pairingHint = false,
                    pairing = netState.pairing,
                    onConnect = { item -> net.connect(item.key.removePrefix("net:")) },
                    onDisconnect = { net.disconnectIfActive() },
                    onPairWifi = { item -> net.startPairing(item.key.removePrefix("net:")) },
                    onForget = { item -> net.forget(item.key.removePrefix("net:")) },
                    onProfile = { item, p -> core.settings.setDeviceProfile(item.key, p) },
                    onPairBluetooth = {},
                    onAddAddress = net::addManual,
                    onConfirmPairing = net::confirmPairing,
                    onCancelPairing = net::cancelPairing,
                    onOpenTrackpad = { go(Screen.TRACKPAD) },
                    onSettings = { go(Screen.SETTINGS) },
                    onDiagnostics = { go(Screen.DIAGNOSTICS) },
                    onRequestPermissions = {},
                    onEnableBluetooth = {},
                )
                Screen.SETTINGS -> SettingsScreen(
                    s = settings,
                    repo = core.settings,
                    hasAmplitudeControl = true,
                    onTestVibration = core.haptics::test,
                    onDiagnostics = { go(Screen.DIAGNOSTICS) },
                    onBack = ::back,
                    appVersion = core.appVersion,
                )
                Screen.DIAGNOSTICS -> DiagnosticsScreen(null, netState, onBack = ::back)
                Screen.TRACKPAD -> Unit
            }
        }
    }
}
