package app.ratatoskr.ui

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import app.ratatoskr.R
import app.ratatoskr.bt.HidState
import app.ratatoskr.bt.Link
import app.ratatoskr.bt.Support
import app.ratatoskr.net.CableInfo
import app.ratatoskr.net.NetManager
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
            true -> R.string.diag_can
            false -> R.string.diag_cannot
            null -> when {
                !s.permissionsGranted -> R.string.diag_allow
                !s.bluetoothOn -> R.string.diag_turn_on
                else -> R.string.diag_checking
            }
        },
    )

    fun verdictColor(s: HidState): Color = if (canHid(s) == true) Palette.Olive else Palette.Text

    @Composable
    private fun linkText(link: Link, name: String?, connected: String): String = when (link) {
        Link.CONNECTED -> connected
        Link.CONNECTING -> stringResource(R.string.connecting_to, name.orEmpty())
        Link.RECONNECTING -> stringResource(R.string.reconnecting_to, name.orEmpty())
        Link.IDLE -> stringResource(R.string.none)
    }

    @Composable
    fun rows(s: HidState): List<Pair<String, String>> = listOf(
        "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        stringResource(R.string.model) to "${Build.MANUFACTURER} ${Build.MODEL}",
        stringResource(R.string.bt_permission) to stringResource(if (s.permissionsGranted) R.string.granted else R.string.denied),
        "Bluetooth" to stringResource(if (s.bluetoothOn) R.string.on else R.string.off),
        "BluetoothHidDevice" to stringResource(
            when (s.support) {
                Support.CHECKING -> R.string.checking
                Support.SUPPORTED -> R.string.supported
                Support.UNSUPPORTED -> R.string.not_supported
                Support.NO_BLUETOOTH -> R.string.no_bluetooth
            },
        ),
        stringResource(R.string.hid_registration) to stringResource(if (s.registered) R.string.registered else R.string.not_registered),
        stringResource(R.string.connected_computer) to linkText(s.link, s.device?.name, s.device?.name ?: "-"),
        stringResource(R.string.reports_bt) to s.reportsPerSecond.toString(),
        stringResource(R.string.smooth_scroll) to when {
            s.link != Link.CONNECTED -> "-"
            s.verticalHiRes && s.horizontalHiRes -> stringResource(R.string.smooth_on)
            s.verticalHiRes -> stringResource(R.string.smooth_vertical)
            else -> stringResource(R.string.smooth_off)
        },
        stringResource(R.string.last_error_bt) to (s.lastError ?: stringResource(R.string.none)),
    )

    @Composable
    private fun cableText(c: CableInfo?): String {
        if (c == null) return stringResource(R.string.none)
        val kind = if (c.kind == NetManager.KIND_ACCESSORY) stringResource(R.string.cable_accessory) else c.kind
        return if (c.pcName != null) {
            stringResource(R.string.cable_attached_pc, kind, c.pcName)
        } else {
            stringResource(R.string.cable_attached, kind)
        }
    }

    @Composable
    fun netRows(n: NetState): List<Pair<String, String>> {
        val route = n.route?.let { stringResource(it.label) }.orEmpty()
        return listOf(
            stringResource(R.string.computer) to linkText(
                n.link, n.computer?.name,
                stringResource(R.string.computer_via, n.computer?.name.orEmpty(), route),
            ),
            stringResource(R.string.route_cable_title) to cableText(n.cable),
            stringResource(R.string.network_address) to (n.host?.takeIf { n.link != Link.IDLE } ?: "-"),
            stringResource(R.string.latency) to (n.rttMs?.let { "$it ms" } ?: "-"),
            stringResource(R.string.reports_per_second) to n.reportsPerSecond.toString(),
            stringResource(R.string.computers_on_network) to n.discovered.size.toString(),
        )
    }
}
