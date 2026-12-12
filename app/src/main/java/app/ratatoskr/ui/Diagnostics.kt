package app.ratatoskr.ui

import android.os.Build
import androidx.compose.ui.graphics.Color
import app.ratatoskr.bt.HidState
import app.ratatoskr.bt.Link
import app.ratatoskr.bt.Support
import app.ratatoskr.net.NetState

object Diagnostics {
    private const val CAN = "Este celular pode funcionar como mouse Bluetooth."
    private const val CANNOT = "Este celular não permite o modo mouse Bluetooth."

    fun verdict(s: HidState): String = when {
        !s.permissionsGranted -> "Permita o acesso ao Bluetooth para verificar."
        s.support == Support.NO_BLUETOOTH || s.support == Support.UNSUPPORTED -> CANNOT
        !s.bluetoothOn -> "Ligue o Bluetooth para verificar."
        s.support == Support.SUPPORTED && s.registered -> CAN
        s.support == Support.SUPPORTED && s.lastError != null -> CANNOT
        else -> "Verificando."
    }

    fun verdictColor(s: HidState): Color = if (verdict(s) == CAN) Palette.Olive else Palette.Text

    fun rows(s: HidState): List<Pair<String, String>> = listOf(
        "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "Modelo" to "${Build.MANUFACTURER} ${Build.MODEL}",
        "Permissão de Bluetooth" to if (s.permissionsGranted) "Concedida" else "Negada",
        "Bluetooth" to if (s.bluetoothOn) "Ligado" else "Desligado",
        "BluetoothHidDevice" to when (s.support) {
            Support.CHECKING -> "Verificando"
            Support.SUPPORTED -> "Suportado"
            Support.UNSUPPORTED -> "Não suportado"
            Support.NO_BLUETOOTH -> "Sem Bluetooth"
        },
        "Registro do HID" to if (s.registered) "Registrado" else "Não registrado",
        "Computador conectado" to when (s.link) {
            Link.CONNECTED -> s.device?.name ?: "-"
            Link.CONNECTING -> "Conectando a ${s.device?.name}"
            Link.RECONNECTING -> "Reconectando a ${s.device?.name}"
            Link.IDLE -> "Nenhum"
        },
        "Relatórios por segundo (Bluetooth)" to s.reportsPerSecond.toString(),
        "Rolagem suave" to when {
            s.link != Link.CONNECTED -> "-"
            s.verticalHiRes && s.horizontalHiRes -> "Ativa"
            s.verticalHiRes -> "Ativa só na vertical"
            else -> "Inativa (o computador não ativou o multiplicador)"
        },
        "Último erro (Bluetooth)" to (s.lastError ?: "Nenhum"),
    )

    fun netRows(n: NetState): List<Pair<String, String>> = listOf(
        "Computador" to when (n.link) {
            Link.CONNECTED -> "${n.computer?.name} por ${n.route?.label}"
            Link.CONNECTING -> "Conectando a ${n.computer?.name}"
            Link.RECONNECTING -> "Reconectando a ${n.computer?.name}"
            Link.IDLE -> "Nenhum"
        },
        "Cabo" to (n.cable?.let { c -> "Ligado (${c.kind})" + (c.pcName?.let { ", $it" } ?: "") } ?: "Nenhum"),
        "Endereço na rede" to (n.host?.takeIf { n.link != Link.IDLE } ?: "-"),
        "Latência" to (n.rttMs?.let { "$it ms" } ?: "-"),
        "Relatórios por segundo" to n.reportsPerSecond.toString(),
        "Computadores na rede" to n.discovered.size.toString(),
    )
}
