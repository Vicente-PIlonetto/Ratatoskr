package app.ratatoskr.bt

import app.ratatoskr.ui.UiText

enum class Support { CHECKING, SUPPORTED, UNSUPPORTED, NO_BLUETOOTH }
enum class Link { IDLE, CONNECTING, CONNECTED, RECONNECTING }

data class PcDevice(val address: String, val name: String)

/** Estado do modo mouse Bluetooth (só no Android; no iPad não existe). */
data class HidState(
    val permissionsGranted: Boolean = false,
    val bluetoothOn: Boolean = false,
    val support: Support = Support.CHECKING,
    val registered: Boolean = false,
    val link: Link = Link.IDLE,
    /** Computador conectado ou o que estamos tentando conectar. */
    val device: PcDevice? = null,
    /** Frase curta para mostrar na tela (estado ou erro). */
    val message: UiText? = null,
    val lastError: UiText? = null,
    val reportsPerSecond: Int = 0,
    val verticalHiRes: Boolean = false,
    val horizontalHiRes: Boolean = false,
    /** Muda quando a lista de pareados muda. */
    val bondedVersion: Int = 0,
)
