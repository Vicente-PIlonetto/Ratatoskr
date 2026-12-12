package app.ratatoskr.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.ratatoskr.core.gesture.SwipeDirection
import app.ratatoskr.core.shortcuts.Profile
import app.ratatoskr.core.shortcuts.ShortcutPreset
import app.ratatoskr.core.shortcuts.SwipeMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Preferências num DataStore criado pela plataforma (arquivo "settings"). */
class SettingsRepository(private val store: DataStore<Preferences>, private val scope: CoroutineScope) {

    private object K {
        val screenButtons = booleanPreferencesKey("screen_buttons")
        val buttonsOnTop = booleanPreferencesKey("buttons_on_top")
        val tapToClick = booleanPreferencesKey("tap_to_click")
        val showTouches = booleanPreferencesKey("show_touches")
        val pointerSpeed = floatPreferencesKey("pointer_speed")
        val pointerAccel = floatPreferencesKey("pointer_accel")
        val scrollSpeed = floatPreferencesKey("scroll_speed")
        val scrollInertia = booleanPreferencesKey("scroll_inertia")
        val naturalV = booleanPreferencesKey("natural_v")
        val naturalH = booleanPreferencesKey("natural_h")
        val vibration = booleanPreferencesKey("vibration")
        val vibrationStrength = stringPreferencesKey("vibration_strength")
        val vibLeft = booleanPreferencesKey("vib_left")
        val vibRight = booleanPreferencesKey("vib_right")
        val vibDrag = booleanPreferencesKey("vib_drag")
        val vibSwipe = booleanPreferencesKey("vib_swipe")
        val vibConn = booleanPreferencesKey("vib_conn")
        val dim = booleanPreferencesKey("dim_screen")
        val tapSlop = floatPreferencesKey("tap_slop")
        val tapTimeout = intPreferencesKey("tap_timeout")
        val deadZone = floatPreferencesKey("dead_zone")
        val reportRate = intPreferencesKey("report_rate")
        val lastDevice = stringPreferencesKey("last_device")
        val deviceProfiles = stringSetPreferencesKey("device_profiles")
        val phoneId = stringPreferencesKey("phone_id")
        val netComputers = stringSetPreferencesKey("net_computers")
        fun shortcut(p: Profile, d: SwipeDirection) = stringPreferencesKey("sc_${p.name}_${d.name}")
    }

    val flow: Flow<Settings> = store.data.map(::read)

    val settings: StateFlow<Settings> = flow.stateIn(scope, SharingStarted.Eagerly, Settings())

    suspend fun load(): Settings = flow.first()

    private fun read(p: Preferences): Settings {
        val d = Settings()
        val shortcuts = Profile.entries.associateWith { profile ->
            val base = d.shortcutsFor(profile)
            SwipeDirection.entries.associateWith { dir ->
                ShortcutPreset.fromId(p[K.shortcut(profile, dir)]) ?: base.getValue(dir)
            }
        }
        val profiles = p[K.deviceProfiles].orEmpty().mapNotNull { entry ->
            val addr = entry.substringBefore('|')
            val prof = Profile.entries.firstOrNull { it.name == entry.substringAfter('|') }
            prof?.let { addr to it }
        }.toMap()
        return Settings(
            screenButtons = p[K.screenButtons] ?: d.screenButtons,
            buttonsOnTop = p[K.buttonsOnTop] ?: d.buttonsOnTop,
            tapToClick = p[K.tapToClick] ?: d.tapToClick,
            showTouches = p[K.showTouches] ?: d.showTouches,
            pointerSpeed = p[K.pointerSpeed] ?: d.pointerSpeed,
            pointerAcceleration = p[K.pointerAccel] ?: d.pointerAcceleration,
            scrollSpeed = p[K.scrollSpeed] ?: d.scrollSpeed,
            scrollInertia = p[K.scrollInertia] ?: d.scrollInertia,
            naturalVertical = p[K.naturalV] ?: d.naturalVertical,
            naturalHorizontal = p[K.naturalH] ?: d.naturalHorizontal,
            shortcuts = shortcuts,
            vibration = p[K.vibration] ?: d.vibration,
            vibrationStrength = VibrationStrength.entries.firstOrNull { it.name == p[K.vibrationStrength] }
                ?: d.vibrationStrength,
            vibrateLeftClick = p[K.vibLeft] ?: d.vibrateLeftClick,
            vibrateRightClick = p[K.vibRight] ?: d.vibrateRightClick,
            vibrateDrag = p[K.vibDrag] ?: d.vibrateDrag,
            vibrateSwipe = p[K.vibSwipe] ?: d.vibrateSwipe,
            vibrateConnection = p[K.vibConn] ?: d.vibrateConnection,
            dimScreen = p[K.dim] ?: d.dimScreen,
            tapSlopDp = p[K.tapSlop] ?: d.tapSlopDp,
            tapTimeoutMs = p[K.tapTimeout] ?: d.tapTimeoutMs,
            edgeDeadZoneDp = p[K.deadZone] ?: d.edgeDeadZoneDp,
            reportRateHz = p[K.reportRate] ?: d.reportRateHz,
            lastDevice = p[K.lastDevice],
            deviceProfiles = profiles,
            phoneId = p[K.phoneId],
            netComputers = p[K.netComputers].orEmpty().mapNotNull(::decodeComputer).sortedBy { it.name.lowercase() },
        )
    }

    private fun encodeComputer(c: NetComputer) =
        listOf(c.id, urlEncode(c.name), c.host, c.port.toString(), c.key, c.btAddress.orEmpty())
            .joinToString("|")

    private fun decodeComputer(s: String): NetComputer? {
        val f = s.split('|')
        if (f.size < 5) return null
        return NetComputer(
            f[0], urlDecode(f[1]), f[2], f[3].toIntOrNull() ?: return null, f[4],
            f.getOrNull(5)?.takeIf { it.isNotBlank() },
        )
    }

    private fun editComputers(block: (List<NetComputer>) -> List<NetComputer>) = edit { prefs ->
        val list = prefs[K.netComputers].orEmpty().mapNotNull(::decodeComputer)
        prefs[K.netComputers] = block(list).map(::encodeComputer).toSet()
    }

    fun setPhoneId(id: String) = edit { it[K.phoneId] = id }

    fun saveNetComputer(c: NetComputer) = editComputers { list -> list.filterNot { it.id == c.id } + c }

    fun removeNetComputer(id: String) = editComputers { list -> list.filterNot { it.id == id } }

    fun updateNetHost(id: String, host: String?, port: Int?, btAddress: String?) = editComputers { list ->
        list.map {
            if (it.id != id) it
            else it.copy(host = host ?: it.host, port = port ?: it.port, btAddress = btAddress ?: it.btAddress)
        }
    }

    private fun edit(block: (MutablePreferences) -> Unit) {
        scope.launch { store.edit { block(it) } }
    }

    fun setScreenButtons(v: Boolean) = edit { it[K.screenButtons] = v }
    fun setButtonsOnTop(v: Boolean) = edit { it[K.buttonsOnTop] = v }
    fun setTapToClick(v: Boolean) = edit { it[K.tapToClick] = v }
    fun setShowTouches(v: Boolean) = edit { it[K.showTouches] = v }
    fun setPointerSpeed(v: Float) = edit { it[K.pointerSpeed] = v }
    fun setPointerAcceleration(v: Float) = edit { it[K.pointerAccel] = v }
    fun setScrollSpeed(v: Float) = edit { it[K.scrollSpeed] = v }
    fun setScrollInertia(v: Boolean) = edit { it[K.scrollInertia] = v }
    fun setNaturalVertical(v: Boolean) = edit { it[K.naturalV] = v }
    fun setNaturalHorizontal(v: Boolean) = edit { it[K.naturalH] = v }
    fun setVibration(v: Boolean) = edit { it[K.vibration] = v }
    fun setVibrationStrength(v: VibrationStrength) = edit { it[K.vibrationStrength] = v.name }
    fun setVibrateLeftClick(v: Boolean) = edit { it[K.vibLeft] = v }
    fun setVibrateRightClick(v: Boolean) = edit { it[K.vibRight] = v }
    fun setVibrateDrag(v: Boolean) = edit { it[K.vibDrag] = v }
    fun setVibrateSwipe(v: Boolean) = edit { it[K.vibSwipe] = v }
    fun setVibrateConnection(v: Boolean) = edit { it[K.vibConn] = v }
    fun setDimScreen(v: Boolean) = edit { it[K.dim] = v }
    fun setTapSlop(v: Float) = edit { it[K.tapSlop] = v }
    fun setTapTimeout(v: Int) = edit { it[K.tapTimeout] = v }
    fun setDeadZone(v: Float) = edit { it[K.deadZone] = v }
    fun setReportRate(v: Int) = edit { it[K.reportRate] = v }
    fun setLastDevice(address: String?) = edit {
        if (address == null) it.remove(K.lastDevice) else it[K.lastDevice] = address
    }

    fun setShortcut(profile: Profile, direction: SwipeDirection, preset: ShortcutPreset) =
        edit { it[K.shortcut(profile, direction)] = preset.id }

    fun setShortcuts(profile: Profile, map: SwipeMap) = edit { prefs ->
        map.forEach { (dir, preset) -> prefs[K.shortcut(profile, dir)] = preset.id }
    }

    fun setDeviceProfile(address: String, profile: Profile) = edit { prefs ->
        val rest = prefs[K.deviceProfiles].orEmpty().filterNot { it.startsWith("$address|") }
        prefs[K.deviceProfiles] = rest.toSet() + "$address|${profile.name}"
    }

    fun resetAdvanced() = edit {
        it.remove(K.tapSlop); it.remove(K.tapTimeout); it.remove(K.deadZone); it.remove(K.reportRate)
    }
}

// Igual ao URLEncoder/URLDecoder do Java (UTF-8, espaço vira "+"), para ler o que já foi salvo.
private const val URL_SAFE = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.-*_"
private const val HEX_UPPER = "0123456789ABCDEF"

internal fun urlEncode(text: String): String = buildString {
    for (b in text.encodeToByteArray()) {
        val c = (b.toInt() and 0xFF).toChar()
        when {
            c in URL_SAFE -> append(c)
            c == ' ' -> append('+')
            else -> {
                val v = b.toInt() and 0xFF
                append('%').append(HEX_UPPER[v shr 4]).append(HEX_UPPER[v and 0xF])
            }
        }
    }
}

internal fun urlDecode(text: String): String {
    val out = ArrayList<Byte>(text.length)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            c == '+' -> out += ' '.code.toByte()
            c == '%' && i + 2 < text.length -> {
                out += text.substring(i + 1, i + 3).toInt(16).toByte()
                i += 2
            }
            else -> c.toString().encodeToByteArray().forEach { out += it }
        }
        i++
    }
    return out.toByteArray().decodeToString()
}
