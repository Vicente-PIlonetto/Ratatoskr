package app.ratatoskr.data

import app.ratatoskr.resources.Res
import app.ratatoskr.resources.medium
import app.ratatoskr.resources.strong
import app.ratatoskr.resources.weak
import org.jetbrains.compose.resources.StringResource
import app.ratatoskr.core.engine.EngineSettings
import app.ratatoskr.core.gesture.GestureConfig
import app.ratatoskr.core.gesture.SwipeDirection
import app.ratatoskr.core.shortcuts.Profile
import app.ratatoskr.core.shortcuts.ShortcutSuggestions
import app.ratatoskr.core.shortcuts.SwipeMap

/** Computador pareado com o Ratatoskr do PC (cabo ou Wi-Fi). [key] em hexadecimal. */
data class NetComputer(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val key: String,
    /** Endereço Bluetooth do computador, se ele informou: liga o mesmo PC nos três caminhos. */
    val btAddress: String? = null,
) {
    val deviceKey: String get() = "net:$id"
}

enum class VibrationStrength(val label: StringResource) { WEAK(Res.string.weak), MEDIUM(Res.string.medium), STRONG(Res.string.strong) }

data class Settings(
    // Trackpad
    val screenButtons: Boolean = false,
    val buttonsOnTop: Boolean = false,
    val tapToClick: Boolean = true,
    val showTouches: Boolean = true,
    // Ponteiro
    val pointerSpeed: Float = 1f,
    val pointerAcceleration: Float = 0.5f,
    // Rolagem
    val scrollSpeed: Float = 1f,
    val scrollInertia: Boolean = true,
    val naturalVertical: Boolean = true,
    val naturalHorizontal: Boolean = true,
    // Gestos
    val shortcuts: Map<Profile, SwipeMap> = mapOf(
        Profile.WINDOWS to ShortcutSuggestions.windows,
        Profile.LINUX to ShortcutSuggestions.linuxDefault,
    ),
    // Vibração
    val vibration: Boolean = true,
    val vibrationStrength: VibrationStrength = VibrationStrength.MEDIUM,
    val vibrateLeftClick: Boolean = true,
    val vibrateRightClick: Boolean = true,
    val vibrateDrag: Boolean = true,
    val vibrateSwipe: Boolean = true,
    val vibrateConnection: Boolean = true,
    // Tela
    val dimScreen: Boolean = false,
    // Avançado
    val tapSlopDp: Float = 10f,
    val tapTimeoutMs: Int = 200,
    val edgeDeadZoneDp: Float = 12f,
    val reportRateHz: Int = 100,
    // Conexão
    val lastDevice: String? = null,
    val deviceProfiles: Map<String, Profile> = emptyMap(),
    // Wi-Fi
    val phoneId: String? = null,
    val netComputers: List<NetComputer> = emptyList(),
) {
    fun profileFor(address: String?): Profile = address?.let { deviceProfiles[it] } ?: Profile.LINUX

    fun shortcutsFor(profile: Profile): SwipeMap =
        shortcuts[profile] ?: ShortcutSuggestions.defaultFor(profile)

    fun engineSettings() = EngineSettings(
        pointerSpeed = pointerSpeed,
        pointerAcceleration = pointerAcceleration,
        scrollSpeed = scrollSpeed,
        inertia = scrollInertia,
        naturalVertical = naturalVertical,
        naturalHorizontal = naturalHorizontal,
    )

    fun gestureConfig() = GestureConfig(
        tapSlopDp = tapSlopDp,
        tapTimeoutMs = tapTimeoutMs.toLong(),
        edgeDeadZoneDp = edgeDeadZoneDp,
        // Sem botões na tela, tocar é o único jeito de clicar.
        tapToClick = tapToClick || !screenButtons,
    )

    companion object {
        val directions = SwipeDirection.entries
    }
}
