package app.ratatoskr

import app.ratatoskr.core.gesture.MouseButton
import app.ratatoskr.core.hid.HidDescriptor
import app.ratatoskr.core.hid.HidReport
import app.ratatoskr.core.hid.HidReports
import app.ratatoskr.core.hid.KeyCodes
import app.ratatoskr.core.hid.KeyCombo
import app.ratatoskr.core.hid.ReportAggregator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HidReportsTest {

    /** Lê o descritor e soma os bits de entrada e de feature por ID de relatório. */
    private fun parse(desc: ByteArray): Triple<Map<Int, Int>, Map<Int, Int>, Int> {
        val input = mutableMapOf<Int, Int>()
        val feature = mutableMapOf<Int, Int>()
        var size = 0; var count = 0; var id = 0; var depth = 0
        var i = 0
        while (i < desc.size) {
            val prefix = desc[i].toInt() and 0xFF
            val len = when (prefix and 0x03) { 3 -> 4; else -> prefix and 0x03 }
            var value = 0
            for (k in 0 until len) value = value or ((desc[i + 1 + k].toInt() and 0xFF) shl (8 * k))
            when (prefix and 0xFC) {
                0x74 -> size = value
                0x94 -> count = value
                0x84 -> id = value
                0x80 -> input[id] = (input[id] ?: 0) + size * count
                0xB0 -> feature[id] = (feature[id] ?: 0) + size * count
                0xA0 -> depth++
                0xC0 -> depth--
            }
            i += 1 + len
        }
        return Triple(input, feature, depth)
    }

    @Test
    fun `descritor tem os tamanhos certos e colecoes fechadas`() {
        val (input, feature, depth) = parse(HidDescriptor.bytes)
        assertEquals(0, depth)
        assertEquals(HidDescriptor.MOUSE_REPORT_SIZE * 8, input[1])
        assertEquals(HidDescriptor.KEYBOARD_REPORT_SIZE * 8, input[2])
        assertEquals(HidDescriptor.FEATURE_REPORT_SIZE * 8, feature[1])
    }

    @Test
    fun `relatorio de mouse em little endian com sinal`() {
        val r = HidReports.mouse(buttons = 0x03, dx = -2, dy = 300, wheel = -1, pan = 5)
        assertEquals(1, r.id)
        assertArrayEquals(byteArrayOf(0x03, 0xFE.toByte(), 0xFF.toByte(), 0x2C, 0x01, 0xFF.toByte(), 0x05), r.data)
    }

    @Test
    fun `relatorio de mouse limita os valores`() {
        val r = HidReports.mouse(0, 100_000, -100_000, 500, -500)
        assertArrayEquals(byteArrayOf(0, 0xFF.toByte(), 0x7F, 0x01, 0x80.toByte(), 127, -127), r.data)
    }

    @Test
    fun `relatorio de teclado`() {
        val r = HidReports.keyboard(KeyCodes.MOD_GUI, KeyCodes.TAB)
        assertEquals(2, r.id)
        assertArrayEquals(byteArrayOf(0x08, 0, 0x2B, 0, 0, 0, 0, 0), r.data)
    }

    @Test
    fun `feature do multiplicador ida e volta`() {
        val bytes = HidReports.multiplierFeature(vertical = true, horizontal = true)
        assertArrayEquals(byteArrayOf(0x05), bytes)
        assertEquals(true to true, HidReports.parseMultiplierFeature(1, bytes))
        assertEquals(true to false, HidReports.parseMultiplierFeature(1, byteArrayOf(0x01)))
        assertEquals(false to true, HidReports.parseMultiplierFeature(1, byteArrayOf(0x01, 0x04)))
    }

    @Test
    fun `agregador guarda a fracao do movimento`() {
        val a = ReportAggregator()
        a.addMotion(1.6f, -0.4f)
        assertEquals(listOf(HidReports.mouse(0, 1, 0, 0, 0)), a.nextReports())
        a.addMotion(0.6f, -0.7f)
        assertEquals(listOf(HidReports.mouse(0, 1, -1, 0, 0)), a.nextReports())
        assertTrue(a.nextReports().isEmpty())
    }

    @Test
    fun `clique sai em dois ciclos separados`() {
        val a = ReportAggregator()
        a.addMotion(5f, 0f)
        a.click(MouseButton.LEFT)
        assertEquals(listOf(HidReports.mouse(0, 5, 0, 0, 0), HidReports.mouse(1, 0, 0, 0, 0)), a.nextReports())
        assertEquals(listOf(HidReports.mouse(0, 0, 0, 0, 0)), a.nextReports())
        assertTrue(a.nextReports().isEmpty())
    }

    @Test
    fun `movimento com botao segurado leva o botao`() {
        val a = ReportAggregator()
        a.setButton(MouseButton.LEFT, true)
        a.nextReports()
        a.addMotion(0f, 3f)
        assertEquals(listOf(HidReports.mouse(1, 0, 3, 0, 0)), a.nextReports())
    }

    @Test
    fun `roda usa o multiplicador quando o computador ativa`() {
        val a = ReportAggregator()
        a.addScroll(1f, 0f)
        assertEquals(listOf(HidReports.mouse(0, 0, 0, 1, 0)), a.nextReports())
        a.verticalHiRes = true
        a.addScroll(0.5f, 0f)
        assertEquals(listOf(HidReports.mouse(0, 0, 0, HidDescriptor.WHEEL_MULTIPLIER / 2, 0)), a.nextReports())
        a.addScroll(0f, -0.25f)
        assertEquals(listOf(HidReports.mouse(0, 0, 0, 0, 0)), a.nextReports().ifEmpty { listOf(HidReports.mouse(0, 0, 0, 0, 0)) })
    }

    @Test
    fun `atalho sai em ordem, um relatorio por ciclo, antes do movimento seguinte`() {
        val a = ReportAggregator()
        a.combo(KeyCombo(KeyCodes.MOD_CTRL or KeyCodes.MOD_GUI, KeyCodes.RIGHT))
        a.addMotion(4f, 0f)
        val sent = mutableListOf<HidReport>()
        repeat(6) { sent += a.nextReports() }
        assertEquals(
            listOf(
                HidReports.keyboard(0x09),
                HidReports.keyboard(0x09, KeyCodes.RIGHT),
                HidReports.keyboard(0x09),
                HidReports.keyboard(0),
                HidReports.mouse(0, 4, 0, 0, 0),
            ),
            sent,
        )
    }

    @Test
    fun `zoom com ctrl solta o ctrl so depois da roda`() {
        val a = ReportAggregator()
        a.keyboard(HidReports.keyboard(KeyCodes.MOD_CTRL))
        a.addScroll(2f, 0f)
        a.keyboard(HidReports.keyboard(0))
        val sent = mutableListOf<HidReport>()
        repeat(4) { sent += a.nextReports() }
        assertEquals(
            listOf(HidReports.keyboard(1), HidReports.mouse(0, 0, 0, 2, 0), HidReports.keyboard(0)),
            sent,
        )
    }
}
