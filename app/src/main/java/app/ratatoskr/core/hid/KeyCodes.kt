package app.ratatoskr.core.hid

/** Códigos de uso HID (página Keyboard/Keypad) usados nos atalhos. */
object KeyCodes {
    const val MOD_CTRL = 0x01
    const val MOD_SHIFT = 0x02
    const val MOD_ALT = 0x04
    const val MOD_GUI = 0x08

    const val A = 0x04
    const val D = 0x07
    const val W = 0x1A
    const val ESC = 0x29
    const val TAB = 0x2B
    const val PAGE_UP = 0x4B
    const val PAGE_DOWN = 0x4E
    const val RIGHT = 0x4F
    const val LEFT = 0x50
    const val DOWN = 0x51
    const val UP = 0x52
}

/** Combinação de teclas. [key] = 0 quando é só modificador (ex.: Super sozinho). */
data class KeyCombo(val modifiers: Int, val key: Int) {
    /** Sequência de relatórios: modificadores, modificadores + tecla, modificadores, nada. */
    fun reports(): List<HidReport> = buildList {
        if (modifiers != 0) add(HidReports.keyboard(modifiers))
        if (key != 0) {
            add(HidReports.keyboard(modifiers, key))
            if (modifiers != 0) add(HidReports.keyboard(modifiers))
        }
        add(HidReports.keyboard(0))
    }
}
