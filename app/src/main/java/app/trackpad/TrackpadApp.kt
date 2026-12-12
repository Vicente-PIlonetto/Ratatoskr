package app.trackpad

import android.app.Application
import app.trackpad.bt.Haptics
import app.trackpad.bt.HidManager
import app.trackpad.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class TrackpadApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var settings: SettingsRepository
        private set
    lateinit var haptics: Haptics
        private set
    lateinit var hid: HidManager
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this, scope)
        haptics = Haptics(this) { settings.settings.value }
        hid = HidManager(this, settings, haptics, scope)
    }
}
