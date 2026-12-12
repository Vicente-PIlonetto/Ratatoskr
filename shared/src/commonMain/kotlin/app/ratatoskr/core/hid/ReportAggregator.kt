package app.ratatoskr.core.hid

import app.ratatoskr.core.Lock
import app.ratatoskr.core.withLock
import app.ratatoskr.core.gesture.MouseButton

/**
 * Junta os eventos de toque e entrega relatórios HID num ritmo fixo.
 * O movimento é acumulado (com a parte fracionária guardada para o próximo envio);
 * mudanças de botão e de teclado entram numa fila ordenada e cada uma encerra o envio
 * do ciclo, para que pressionar e soltar nunca caiam no mesmo relatório.
 * Seguro para uso de várias threads.
 */
class ReportAggregator {
    private val lock = Lock()
    private var buttons = 0
    private var accX = 0f
    private var accY = 0f
    private var accWheel = 0f
    private var accPan = 0f
    private val queue = ArrayDeque<Pair<HidReport, Boolean>>() // relatório, encerra o ciclo

    @kotlin.concurrent.Volatile var verticalHiRes = false
    @kotlin.concurrent.Volatile var horizontalHiRes = false

    val heldButtons: Int get() = lock.withLock { buttons }

    fun addMotion(dx: Float, dy: Float) = lock.withLock {
        accX += dx
        accY += dy
    }

    /** Rolagem em "cliques" de roda (1 = um degrau). Positivo: para cima / para a direita. */
    fun addScroll(verticalDetents: Float, horizontalDetents: Float) = lock.withLock {
        accWheel += verticalDetents * (if (verticalHiRes) HidDescriptor.WHEEL_MULTIPLIER else 1)
        accPan += horizontalDetents * (if (horizontalHiRes) HidDescriptor.WHEEL_MULTIPLIER else 1)
    }

    fun setButton(button: MouseButton, down: Boolean) = lock.withLock {
        val next = if (down) buttons or button.mask else buttons and button.mask.inv()
        if (next == buttons) return@withLock
        seal()
        buttons = next
        queue.addLast(HidReports.mouse(buttons, 0, 0, 0, 0) to true)
    }

    fun click(button: MouseButton) {
        setButton(button, true)
        setButton(button, false)
    }

    fun keyboard(report: HidReport) = lock.withLock {
        seal()
        queue.addLast(report to true)
    }

    fun combo(combo: KeyCombo) = lock.withLock {
        seal()
        combo.reports().forEach { queue.addLast(it to true) }
    }

    /** Relatórios a enviar neste ciclo, na ordem. */
    fun nextReports(): List<HidReport> = lock.withLock {
        val out = ArrayList<HidReport>(2)
        while (queue.isNotEmpty()) {
            val (report, barrier) = queue.removeFirst()
            out += report
            if (barrier) return@withLock out
        }
        takeMotion()?.let { out += it }
        out
    }

    fun reset() = lock.withLock {
        buttons = 0
        accX = 0f; accY = 0f; accWheel = 0f; accPan = 0f
        queue.clear()
    }

    /** Relatório que solta tudo (usado ao desconectar ou cancelar). */
    fun releaseAll(): List<HidReport> = listOf(HidReports.mouse(0, 0, 0, 0, 0), HidReports.keyboard(0))

    private fun seal() {
        takeMotion()?.let { queue.addLast(it to false) }
    }

    private fun takeMotion(): HidReport? {
        val x = accX.toInt().coerceIn(-32767, 32767)
        val y = accY.toInt().coerceIn(-32767, 32767)
        val w = accWheel.toInt().coerceIn(-127, 127)
        val p = accPan.toInt().coerceIn(-127, 127)
        if (x == 0 && y == 0 && w == 0 && p == 0) return null
        accX -= x; accY -= y; accWheel -= w; accPan -= p
        return HidReports.mouse(buttons, x, y, w, p)
    }
}
