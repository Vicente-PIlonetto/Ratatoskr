package app.ratatoskr

import app.ratatoskr.core.gesture.AccelerationCurve
import app.ratatoskr.core.gesture.ScrollInertia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccelerationCurveTest {
    @Test
    fun `sem aceleracao o ganho e constante`() {
        val c = AccelerationCurve(speed = 1f, acceleration = 0f)
        assertEquals(c.gain(0f), c.gain(5f), 1e-5f)
        assertEquals(AccelerationCurve.BASE_COUNTS_PER_DP, c.gain(1f), 1e-5f)
    }

    @Test
    fun `ganho nunca diminui com a velocidade`() {
        val c = AccelerationCurve(speed = 1.3f, acceleration = 0.8f)
        var prev = 0f
        var v = 0f
        while (v < 10f) {
            val g = c.gain(v)
            assertTrue(g >= prev)
            prev = g
            v += 0.05f
        }
    }

    @Test
    fun `devagar fica mais preciso e rapido fica mais rapido`() {
        val linear = AccelerationCurve(1f, 0f)
        val accel = AccelerationCurve(1f, 1f)
        assertTrue(accel.gain(0.05f) < linear.gain(0.05f))
        assertTrue(accel.gain(3f) > 2.5f * linear.gain(3f))
    }

    @Test
    fun `velocidade escala o ganho`() {
        assertEquals(2f * AccelerationCurve(1f, 0.5f).gain(1f), AccelerationCurve(2f, 0.5f).gain(1f), 1e-4f)
    }

    @Test
    fun `apply mantem a direcao`() {
        val (x, y) = AccelerationCurve(1f, 0.5f).apply(3f, -4f, 10)
        assertEquals(-4f / 3f, y / x, 1e-4f)
    }

    @Test
    fun `inercia desacelera e para`() {
        val i = ScrollInertia()
        i.start(0f, 30f)
        val first = i.step(16f).second
        val second = i.step(16f).second
        assertTrue(first > second && second > 0f)
        var total = first + second
        repeat(500) { total += i.step(16f).second }
        assertFalse(i.active)
        assertEquals(30f * 0.325f, total, 0.5f) // integral de v·e^(-t/τ) = v·τ
    }
}
