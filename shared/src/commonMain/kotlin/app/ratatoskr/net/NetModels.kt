package app.ratatoskr.net

import app.ratatoskr.bt.Link
import app.ratatoskr.bt.PcDevice
import app.ratatoskr.resources.Res
import app.ratatoskr.resources.route_cable
import app.ratatoskr.resources.route_wifi
import app.ratatoskr.ui.UiText
import org.jetbrains.compose.resources.StringResource

/** Tipo de cabo do modo acessório USB (Android); os outros são "adb" e "usbmux". */
const val CABLE_KIND_ACCESSORY = "accessory"

enum class Route(val label: StringResource) { CABLE(Res.string.route_cable), WIFI(Res.string.route_wifi) }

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
    val message: UiText? = null,
)
