package app.ratatoskr

import app.ratatoskr.core.gesture.GestureConfig
import app.ratatoskr.core.gesture.GestureEvent
import app.ratatoskr.core.gesture.GestureEvent.Click
import app.ratatoskr.core.gesture.GestureRecognizer
import app.ratatoskr.core.gesture.MouseButton
import app.ratatoskr.core.gesture.Pointer
import app.ratatoskr.core.gesture.SwipeDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GestureRecognizerTest {
    private lateinit var r: GestureRecognizer
    private val events = mutableListOf<GestureEvent>()

    @Before
    fun setUp() {
        r = GestureRecognizer(GestureConfig(edgeDeadZoneDp = 12f))
        r.areaWidth = 900f
        r.areaHeight = 400f
        events.clear()
    }

    private fun frame(t: Long, vararg p: Pointer) { events += r.process(t, p.toList()) }
    private fun p(id: Long, x: Float, y: Float) = Pointer(id, x, y)
    private inline fun <reified T> ofType() = events.filterIsInstance<T>()

    @Test
    fun `toque com um dedo e clique esquerdo`() {
        frame(0, p(1, 300f, 200f))
        frame(50, p(1, 302f, 201f))
        frame(100)
        assertEquals(listOf(Click(MouseButton.LEFT)), ofType<Click>())
        assertTrue(ofType<GestureEvent.Move>().isEmpty())
    }

    @Test
    fun `toque longo demais nao clica`() {
        frame(0, p(1, 300f, 200f))
        frame(400)
        assertTrue(ofType<Click>().isEmpty())
    }

    @Test
    fun `toque com dois dedos e clique direito mesmo soltando em tempos diferentes`() {
        frame(0, p(1, 300f, 200f))
        frame(20, p(1, 300f, 200f), p(2, 400f, 200f))
        frame(90, p(2, 401f, 202f))
        frame(120)
        assertEquals(listOf(Click(MouseButton.RIGHT)), ofType<Click>())
    }

    @Test
    fun `toque com tres dedos e clique do meio`() {
        frame(0, p(1, 300f, 200f), p(2, 380f, 200f), p(3, 460f, 200f))
        frame(100)
        assertEquals(listOf(Click(MouseButton.MIDDLE)), ofType<Click>())
    }

    @Test
    fun `toque para clicar desligado nao gera cliques`() {
        r.config = r.config.copy(tapToClick = false)
        frame(0, p(1, 300f, 200f))
        frame(80)
        assertTrue(ofType<Click>().isEmpty())
    }

    @Test
    fun `arrastar um dedo move o ponteiro e nao clica`() {
        frame(0, p(1, 300f, 200f))
        frame(16, p(1, 320f, 200f))
        frame(32, p(1, 340f, 210f))
        frame(48)
        val moves = ofType<GestureEvent.Move>()
        assertEquals(40f, moves.sumOf { it.dx.toDouble() }.toFloat(), 0.01f)
        assertEquals(10f, moves.sumOf { it.dy.toDouble() }.toFloat(), 0.01f)
        assertTrue(ofType<Click>().isEmpty())
    }

    @Test
    fun `toque duplo e segura arrasta ate soltar`() {
        frame(0, p(1, 300f, 200f))
        frame(80)
        frame(200, p(1, 300f, 200f))
        frame(230, p(1, 330f, 200f))
        frame(260, p(1, 360f, 200f))
        frame(300)
        val kinds = events.map { it::class.simpleName }
        assertEquals(listOf(Click(MouseButton.LEFT)), ofType<Click>())
        assertTrue(kinds.indexOf("DragStart") in 0 until kinds.indexOf("DragEnd"))
        assertEquals(60f, ofType<GestureEvent.Move>().sumOf { it.dx.toDouble() }.toFloat(), 0.01f)
    }

    @Test
    fun `toque duplo e segura parado comeca o arrasto pelo tempo`() {
        frame(0, p(1, 300f, 200f))
        frame(80)
        frame(200, p(1, 300f, 200f))
        events += r.tick(300)
        assertFalse(GestureEvent.DragStart in events) // ainda dentro do tempo de espera
        events += r.tick(390)
        assertTrue(GestureEvent.DragStart in events)
        frame(410, p(1, 340f, 200f))
        frame(430)
        assertTrue(GestureEvent.DragEnd in events)
    }

    @Test
    fun `toque duplo rapido vira dois cliques`() {
        frame(0, p(1, 300f, 200f))
        frame(80)
        frame(150, p(1, 300f, 200f))
        frame(220)
        assertEquals(2, ofType<Click>().size)
        assertFalse(GestureEvent.DragStart in events)
    }

    @Test
    fun `dois dedos arrastando rolam e geram inercia`() {
        frame(0, p(1, 300f, 100f), p(2, 400f, 100f))
        var t = 0L
        var y = 100f
        repeat(8) { t += 16; y += 15f; frame(t, p(1, 300f, y), p(2, 400f, y)) }
        frame(t + 16)
        assertTrue(GestureEvent.ScrollStart in events)
        val total = ofType<GestureEvent.Scroll>().sumOf { it.dy.toDouble() }.toFloat()
        assertEquals(120f, total, 0.01f)
        val end = ofType<GestureEvent.ScrollEnd>().single()
        assertTrue("velocidade ${end.vy}", end.vy > 500f)
        assertTrue(ofType<Click>().isEmpty())
    }

    @Test
    fun `rolagem trava no eixo dominante`() {
        frame(0, p(1, 300f, 100f), p(2, 400f, 100f))
        frame(16, p(1, 302f, 130f), p(2, 402f, 130f))
        frame(32, p(1, 306f, 160f), p(2, 406f, 160f))
        assertTrue(ofType<GestureEvent.Scroll>().all { it.dx == 0f })
    }

    @Test
    fun `pinca afastando gera zoom maior que um`() {
        frame(0, p(1, 400f, 200f), p(2, 500f, 200f))
        frame(16, p(1, 370f, 200f), p(2, 530f, 200f))
        frame(32, p(1, 340f, 200f), p(2, 560f, 200f))
        frame(48)
        assertTrue(GestureEvent.PinchStart in events)
        assertTrue(GestureEvent.PinchEnd in events)
        val scale = ofType<GestureEvent.Pinch>().fold(1f) { acc, e -> acc * e.scale }
        assertEquals(220f / 160f, scale, 0.01f) // após a decisão, da distância 160 até 220
        assertTrue(ofType<GestureEvent.Scroll>().isEmpty())
    }

    @Test
    fun `tres dedos nas quatro direcoes`() {
        fun swipe(dx: Float, dy: Float): SwipeDirection {
            setUp()
            frame(0, p(1, 300f, 200f), p(2, 380f, 200f), p(3, 460f, 200f))
            frame(30, p(1, 300f + dx, 200f + dy), p(2, 380f + dx, 200f + dy), p(3, 460f + dx, 200f + dy))
            frame(60)
            assertTrue(ofType<Click>().isEmpty())
            return ofType<GestureEvent.Swipe>().single().direction
        }
        assertEquals(SwipeDirection.UP, swipe(0f, -80f))
        assertEquals(SwipeDirection.DOWN, swipe(5f, 80f))
        assertEquals(SwipeDirection.LEFT, swipe(-90f, 10f))
        assertEquals(SwipeDirection.RIGHT, swipe(90f, 0f))
    }

    @Test
    fun `toque na zona morta da borda e ignorado`() {
        frame(0, p(1, 5f, 200f))
        frame(16, p(1, 60f, 200f))
        frame(80)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `palma na borda nao atrapalha o dedo no meio`() {
        frame(0, p(9, 3f, 300f), p(1, 400f, 200f))
        frame(50, p(9, 3f, 300f), p(1, 401f, 200f))
        frame(90, p(9, 3f, 300f))
        assertEquals(listOf(Click(MouseButton.LEFT)), ofType<Click>())
    }

    @Test
    fun `um dedo movendo e segundo dedo encostando vira rolagem`() {
        frame(0, p(1, 300f, 200f))
        frame(16, p(1, 330f, 200f))
        frame(32, p(1, 330f, 200f), p(2, 430f, 200f))
        frame(48, p(1, 330f, 230f), p(2, 430f, 230f))
        assertTrue(GestureEvent.ScrollStart in events)
    }
}
