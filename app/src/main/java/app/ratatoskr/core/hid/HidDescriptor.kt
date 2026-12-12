package app.ratatoskr.core.hid

/**
 * Descritor HID composto:
 * - Relatório 1: mouse com 3 botões, X/Y relativos de 16 bits, roda vertical e
 *   horizontal (AC Pan), cada roda com Resolution Multiplier (relatório de feature 1).
 * - Relatório 2: teclado (modificadores + 6 teclas), só para os atalhos dos gestos.
 */
object HidDescriptor {
    const val MOUSE_REPORT_ID = 1
    const val KEYBOARD_REPORT_ID = 2
    const val MOUSE_REPORT_SIZE = 7
    const val KEYBOARD_REPORT_SIZE = 8
    const val FEATURE_REPORT_SIZE = 1

    /** Quantas unidades de roda equivalem a um "clique" quando o multiplicador está ativo. */
    const val WHEEL_MULTIPLIER = 12

    val bytes: ByteArray = intArrayOf(
        // ---- Mouse ----
        0x05, 0x01,       // Usage Page (Generic Desktop)
        0x09, 0x02,       // Usage (Mouse)
        0xA1, 0x01,       // Collection (Application)
        0x85, MOUSE_REPORT_ID,
        0x09, 0x01,       //   Usage (Pointer)
        0xA1, 0x00,       //   Collection (Physical)
        0x05, 0x09,       //     Usage Page (Button)
        0x19, 0x01, 0x29, 0x03,
        0x15, 0x00, 0x25, 0x01,
        0x95, 0x03, 0x75, 0x01,
        0x81, 0x02,       //     Input (Data, Var, Abs) - 3 botões
        0x95, 0x01, 0x75, 0x05,
        0x81, 0x03,       //     Input (Const) - preenchimento
        0x05, 0x01,       //     Usage Page (Generic Desktop)
        0x09, 0x30, 0x09, 0x31, // Usage (X), Usage (Y)
        0x16, 0x01, 0x80, //     Logical Minimum (-32767)
        0x26, 0xFF, 0x7F, //     Logical Maximum (32767)
        0x75, 0x10, 0x95, 0x02,
        0x81, 0x06,       //     Input (Data, Var, Rel)
        0xA1, 0x02,       //     Collection (Logical)
        0x09, 0x48,       //       Usage (Resolution Multiplier)
        0x15, 0x00, 0x25, 0x01,
        0x35, 0x01, 0x45, WHEEL_MULTIPLIER,
        0x75, 0x02, 0x95, 0x01,
        0xB1, 0x02,       //       Feature (Data, Var, Abs)
        0x09, 0x38,       //       Usage (Wheel)
        0x35, 0x00, 0x45, 0x00,
        0x15, 0x81, 0x25, 0x7F,
        0x75, 0x08, 0x95, 0x01,
        0x81, 0x06,       //       Input (Data, Var, Rel)
        0xC0,             //     End Collection
        0xA1, 0x02,       //     Collection (Logical)
        0x09, 0x48,       //       Usage (Resolution Multiplier)
        0x15, 0x00, 0x25, 0x01,
        0x35, 0x01, 0x45, WHEEL_MULTIPLIER,
        0x75, 0x02, 0x95, 0x01,
        0xB1, 0x02,       //       Feature (Data, Var, Abs)
        0x35, 0x00, 0x45, 0x00,
        0x75, 0x04, 0x95, 0x01,
        0xB1, 0x03,       //       Feature (Const) - preenchimento
        0x05, 0x0C,       //       Usage Page (Consumer)
        0x0A, 0x38, 0x02, //       Usage (AC Pan)
        0x15, 0x81, 0x25, 0x7F,
        0x75, 0x08, 0x95, 0x01,
        0x81, 0x06,       //       Input (Data, Var, Rel)
        0xC0,             //     End Collection
        0xC0,             //   End Collection
        0xC0,             // End Collection

        // ---- Teclado ----
        0x05, 0x01,       // Usage Page (Generic Desktop)
        0x09, 0x06,       // Usage (Keyboard)
        0xA1, 0x01,       // Collection (Application)
        0x85, KEYBOARD_REPORT_ID,
        0x05, 0x07,       //   Usage Page (Keyboard)
        0x19, 0xE0, 0x29, 0xE7,
        0x15, 0x00, 0x25, 0x01,
        0x75, 0x01, 0x95, 0x08,
        0x81, 0x02,       //   Input (Data, Var, Abs) - modificadores
        0x95, 0x01, 0x75, 0x08,
        0x81, 0x01,       //   Input (Const) - reservado
        0x95, 0x06, 0x75, 0x08,
        0x15, 0x00, 0x25, 0x65,
        0x05, 0x07,
        0x19, 0x00, 0x29, 0x65,
        0x81, 0x00,       //   Input (Data, Array) - teclas
        0xC0,             // End Collection
    ).map { it.toByte() }.toByteArray()
}
