package app.trackpad.ui

import android.os.Build
import androidx.compose.ui.graphics.Color
import app.trackpad.bt.HidState
import app.trackpad.bt.Link
import app.trackpad.bt.Support
import app.trackpad.net.NetState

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
        "Wi-Fi: computador" to when (n.link) {
            Link.CONNECTED -> n.computer?.name ?: "-"
            Link.CONNECTING -> "Conectando a ${n.computer?.name}"
            Link.RECONNECTING -> "Reconectando a ${n.computer?.name}"
            Link.IDLE -> "Nenhum"
        },
        "Wi-Fi: endereço" to (n.host?.takeIf { n.link != Link.IDLE } ?: "-"),
        "Wi-Fi: latência" to (n.rttMs?.let { "$it ms" } ?: "-"),
        "Wi-Fi: relatórios por segundo" to n.reportsPerSecond.toString(),
        "Wi-Fi: computadores encontrados" to n.discovered.size.toString(),
    )
}
