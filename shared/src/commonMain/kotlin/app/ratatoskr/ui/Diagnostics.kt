package app.ratatoskr.ui

import app.ratatoskr.resources.Res
import app.ratatoskr.resources.bt_permission
import app.ratatoskr.resources.cable_accessory
import app.ratatoskr.resources.cable_attached
import app.ratatoskr.resources.cable_attached_pc
import app.ratatoskr.resources.checking
import app.ratatoskr.resources.computer
import app.ratatoskr.resources.computer_via
import app.ratatoskr.resources.computers_on_network
import app.ratatoskr.resources.connected_computer
import app.ratatoskr.resources.connecting_to
import app.ratatoskr.resources.denied
import app.ratatoskr.resources.diag_allow
import app.ratatoskr.resources.diag_can
import app.ratatoskr.resources.diag_cannot
import app.ratatoskr.resources.diag_checking
import app.ratatoskr.resources.diag_turn_on
import app.ratatoskr.resources.granted
import app.ratatoskr.resources.hid_registration
import app.ratatoskr.resources.last_error_bt
import app.ratatoskr.resources.latency
import app.ratatoskr.resources.model
import app.ratatoskr.resources.network_address
import app.ratatoskr.resources.no_bluetooth
import app.ratatoskr.resources.none
import app.ratatoskr.resources.not_registered
import app.ratatoskr.resources.not_supported
import app.ratatoskr.resources.off
import app.ratatoskr.resources.on
import app.ratatoskr.resources.reconnecting_to
import app.ratatoskr.resources.registered
import app.ratatoskr.resources.reports_bt
import app.ratatoskr.resources.reports_per_second
import app.ratatoskr.resources.route_cable_title
import app.ratatoskr.resources.smooth_off
import app.ratatoskr.resources.smooth_on
import app.ratatoskr.resources.smooth_scroll
import app.ratatoskr.resources.smooth_vertical
import app.ratatoskr.resources.supported
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import org.jetbrains.compose.resources.stringResource
import app.ratatoskr.bt.HidState
import app.ratatoskr.bt.Link
import app.ratatoskr.bt.Support
import app.ratatoskr.net.CableInfo
import app.ratatoskr.net.CABLE_KIND_ACCESSORY
import app.ratatoskr.net.NetState

object Diagnostics {
    private fun canHid(s: HidState): Boolean? = when {
        !s.permissionsGranted -> null
        s.support == Support.NO_BLUETOOTH || s.support == Support.UNSUPPORTED -> false
        !s.bluetoothOn -> null
        s.support == Support.SUPPORTED && s.registered -> true
        s.support == Support.SUPPORTED && s.lastError != null -> false
        else -> null
    }

    @Composable
    fun verdict(s: HidState): String = stringResource(
        when (canHid(s)) {
            true -> Res.string.diag_can
            false -> Res.string.diag_cannot
            null -> when {
                !s.permissionsGranted -> Res.string.diag_allow
                !s.bluetoothOn -> Res.string.diag_turn_on
                else -> Res.string.diag_checking
            }
        },
    )

    fun verdictColor(s: HidState): Color = if (canHid(s) == true) Palette.Olive else Palette.Text

    @Composable
    private fun linkText(link: Link, name: String?, connected: String): String = when (link) {
        Link.CONNECTED -> connected
        Link.CONNECTING -> stringResource(Res.string.connecting_to, name.orEmpty())
        Link.RECONNECTING -> stringResource(Res.string.reconnecting_to, name.orEmpty())
        Link.IDLE -> stringResource(Res.string.none)
    }

    @Composable
    fun deviceRows(): List<Pair<String, String>> = listOf(systemRow(), stringResource(Res.string.model) to deviceModel())

    @Composable
    fun rows(s: HidState): List<Pair<String, String>> = deviceRows() + listOf(
        stringResource(Res.string.bt_permission) to stringResource(if (s.permissionsGranted) Res.string.granted else Res.string.denied),
        "Bluetooth" to stringResource(if (s.bluetoothOn) Res.string.on else Res.string.off),
        "BluetoothHidDevice" to stringResource(
            when (s.support) {
                Support.CHECKING -> Res.string.checking
                Support.SUPPORTED -> Res.string.supported
                Support.UNSUPPORTED -> Res.string.not_supported
                Support.NO_BLUETOOTH -> Res.string.no_bluetooth
            },
        ),
        stringResource(Res.string.hid_registration) to stringResource(if (s.registered) Res.string.registered else Res.string.not_registered),
        stringResource(Res.string.connected_computer) to linkText(s.link, s.device?.name, s.device?.name ?: "-"),
        stringResource(Res.string.reports_bt) to s.reportsPerSecond.toString(),
        stringResource(Res.string.smooth_scroll) to when {
            s.link != Link.CONNECTED -> "-"
            s.verticalHiRes && s.horizontalHiRes -> stringResource(Res.string.smooth_on)
            s.verticalHiRes -> stringResource(Res.string.smooth_vertical)
            else -> stringResource(Res.string.smooth_off)
        },
        stringResource(Res.string.last_error_bt) to (s.lastError?.asString() ?: stringResource(Res.string.none)),
    )

    @Composable
    private fun cableText(c: CableInfo?): String {
        if (c == null) return stringResource(Res.string.none)
        val kind = if (c.kind == CABLE_KIND_ACCESSORY) stringResource(Res.string.cable_accessory) else c.kind
        return if (c.pcName != null) {
            stringResource(Res.string.cable_attached_pc, kind, c.pcName)
        } else {
            stringResource(Res.string.cable_attached, kind)
        }
    }

    @Composable
    fun netRows(n: NetState): List<Pair<String, String>> {
        val route = n.route?.let { stringResource(it.label) }.orEmpty()
        return listOf(
            stringResource(Res.string.computer) to linkText(
                n.link, n.computer?.name,
                stringResource(Res.string.computer_via, n.computer?.name.orEmpty(), route),
            ),
            stringResource(Res.string.route_cable_title) to cableText(n.cable),
            stringResource(Res.string.network_address) to (n.host?.takeIf { n.link != Link.IDLE } ?: "-"),
            stringResource(Res.string.latency) to (n.rttMs?.let { "$it ms" } ?: "-"),
            stringResource(Res.string.reports_per_second) to n.reportsPerSecond.toString(),
            stringResource(Res.string.computers_on_network) to n.discovered.size.toString(),
        )
    }
}
