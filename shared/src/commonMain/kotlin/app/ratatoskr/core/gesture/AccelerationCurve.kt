package app.ratatoskr.core.gesture

import kotlin.math.hypot

/**
 * Curva de aceleração do ponteiro.
 * - [speed]: multiplicador geral (0,25 a 3).
 * - [acceleration]: 0 = linear; 1 = bem mais lento devagar e bem mais rápido rápido.
 * O ganho é contínuo e nunca diminui quando a velocidade do dedo aumenta.
 */
class AccelerationCurve(val speed: Float = 1f, val acceleration: Float = 0.5f) {

    /** Ganho em contagens HID por dp para uma velocidade de dedo em dp/ms. */
    fun gain(velocityDpPerMs: Float): Float {
        val x = (velocityDpPerMs / HALF_VELOCITY).coerceAtLeast(0f)
        val s = x * x / (1f + x * x) // 0 parado, tende a 1 rápido
        val factor = (1f - SLOW_REDUCTION * acceleration) + acceleration * BOOST * s
        return BASE_COUNTS_PER_DP * speed * factor
    }

    fun apply(dx: Float, dy: Float, dtMs: Long): Pair<Float, Float> {
        val v = hypot(dx, dy) / dtMs.coerceAtLeast(1L)
        val g = gain(v)
        return dx * g to dy * g
    }

    companion object {
        const val BASE_COUNTS_PER_DP = 2.0f
        const val HALF_VELOCITY = 0.8f
        const val SLOW_REDUCTION = 0.4f
        const val BOOST = 3.0f
    }
}
