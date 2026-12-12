package app.ratatoskr.ui

import androidx.compose.runtime.Composable
import app.ratatoskr.bt.HidState
import app.ratatoskr.bt.Link
import app.ratatoskr.bt.PcDevice
import app.ratatoskr.data.Settings
import app.ratatoskr.net.NetState
import app.ratatoskr.resources.Res
import app.ratatoskr.resources.cable_unpaired
import app.ratatoskr.resources.computer
import app.ratatoskr.resources.out_of_range
import app.ratatoskr.resources.route_cable_title
import app.ratatoskr.resources.wifi_unpaired
import org.jetbrains.compose.resources.stringResource

/**
 * A lista da tela de computadores: os pareados com o Ratatoskr (com os caminhos em que
 * aparecem agora), o do cabo e os da rede ainda sem par, e os só de Bluetooth.
 * [hidState] é null onde não há Bluetooth HID (iPad).
 */
@Composable
fun computerItems(settings: Settings, netState: NetState, hidState: HidState?, btDevices: List<PcDevice>): List<ComputerItem> {
    val cableTitle = stringResource(Res.string.route_cable_title)
    return buildList {
        val btAddrs = btDevices.map { it.address.uppercase() }.toSet()
        settings.netComputers.forEach { c ->
            val routes = buildList {
                if (netState.cable?.pcId == c.id) add(cableTitle)
                if (c.btAddress?.uppercase()?.let { it in btAddrs } == true) add("Bluetooth")
                if (netState.discovered.any { it.id == c.id }) add("Wi-Fi")
            }
            val netLink = if (netState.computer?.address == c.deviceKey) netState.link else Link.IDLE
            val btLink = hidState?.takeIf { c.btAddress != null && it.device?.address.equals(c.btAddress, true) }?.link ?: Link.IDLE
            add(
                ComputerItem(
                    key = c.deviceKey, name = c.name, transport = Transport.RATATOSKR,
                    detail = routes.joinToString(" · ").ifEmpty { stringResource(Res.string.out_of_range) },
                    link = if (netLink != Link.IDLE) netLink else btLink,
                    via = if (netLink != Link.IDLE) netState.route?.let { stringResource(it.label) } else if (btLink != Link.IDLE) "Bluetooth" else null,
                    paired = true, profile = settings.profileFor(c.deviceKey),
                ),
            )
        }
        val cable = netState.cable
        if (cable?.pcId != null && settings.netComputers.none { it.id == cable.pcId }) {
            add(
                ComputerItem(
                    key = "net:${cable.pcId}", name = cable.pcName ?: stringResource(Res.string.computer), transport = Transport.RATATOSKR,
                    detail = stringResource(Res.string.cable_unpaired), link = Link.IDLE, via = null,
                    paired = false, profile = settings.profileFor("net:${cable.pcId}"),
                ),
            )
        }
        netState.discovered.filter { d -> settings.netComputers.none { it.id == d.id } && d.id != cable?.pcId }.forEach { d ->
            add(
                ComputerItem(
                    key = "net:${d.id}", name = d.name, transport = Transport.RATATOSKR,
                    detail = stringResource(Res.string.wifi_unpaired), link = Link.IDLE, via = null,
                    paired = false, profile = settings.profileFor("net:${d.id}"),
                ),
            )
        }
        val merged = settings.netComputers.mapNotNull { it.btAddress?.uppercase() }.toSet()
        btDevices.filter { it.address.uppercase() !in merged }.forEach { d ->
            add(
                ComputerItem(
                    key = d.address, name = d.name, transport = Transport.BLUETOOTH,
                    detail = "Bluetooth",
                    link = if (hidState?.device?.address == d.address) hidState.link else Link.IDLE,
                    via = "Bluetooth",
                    paired = true, profile = settings.profileFor(d.address),
                ),
            )
        }
    }

}
