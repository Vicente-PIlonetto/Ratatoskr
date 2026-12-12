package app.ratatoskr.core.hid

/** Um relatório pronto para BluetoothHidDevice.sendReport(device, id, data). */
class HidReport(val id: Int, val data: ByteArray) {
    override fun equals(other: Any?) = other is HidReport && other.id == id && other.data.contentEquals(data)
    override fun hashCode() = id * 31 + data.contentHashCode()
    override fun toString() = "HidReport($id, ${data.joinToString(" ") { app.ratatoskr.core.net.hex2(it).uppercase() }})"
}

object HidReports {
    fun mouse(buttons: Int, dx: Int, dy: Int, wheel: Int, pan: Int): HidReport {
        val x = dx.coerceIn(-32767, 32767)
        val y = dy.coerceIn(-32767, 32767)
        return HidReport(
            HidDescriptor.MOUSE_REPORT_ID,
            byteArrayOf(
                (buttons and 0x07).toByte(),
                (x and 0xFF).toByte(), ((x shr 8) and 0xFF).toByte(),
                (y and 0xFF).toByte(), ((y shr 8) and 0xFF).toByte(),
                wheel.coerceIn(-127, 127).toByte(),
                pan.coerceIn(-127, 127).toByte(),
            ),
        )
    }

    fun keyboard(modifiers: Int, vararg keys: Int): HidReport {
        val data = ByteArray(HidDescriptor.KEYBOARD_REPORT_SIZE)
        data[0] = (modifiers and 0xFF).toByte()
        keys.filter { it != 0 }.take(6).forEachIndexed { i, k -> data[2 + i] = k.toByte() }
        return HidReport(HidDescriptor.KEYBOARD_REPORT_ID, data)
    }

    /** Valor do relatório de feature com o estado dos dois multiplicadores. */
    fun multiplierFeature(vertical: Boolean, horizontal: Boolean): ByteArray =
        byteArrayOf(((if (vertical) 1 else 0) or (if (horizontal) 1 shl 2 else 0)).toByte())

    /** Lê o relatório de feature enviado pelo computador: (vertical ativo, horizontal ativo). */
    fun parseMultiplierFeature(reportId: Int, data: ByteArray): Pair<Boolean, Boolean>? {
        if (reportId != HidDescriptor.MOUSE_REPORT_ID || data.isEmpty()) return null
        // Alguns pilhas incluem o ID do relatório no começo dos dados.
        val b = if (data.size >= 2 && data[0].toInt() == reportId) data[1].toInt() else data[0].toInt()
        return ((b and 0x03) == 1) to (((b shr 2) and 0x03) == 1)
    }
}
