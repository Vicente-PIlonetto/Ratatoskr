package app.ratatoskr.core.gesture

import kotlin.math.abs
import kotlin.math.exp

/** Rolagem que continua depois de soltar os dedos, desacelerando de forma exponencial. */
class ScrollInertia(private val timeConstantMs: Float = 325f, private val stopSpeed: Float = 0.6f) {
    private var vx = 0f
    private var vy = 0f

    val active: Boolean get() = vx != 0f || vy != 0f

    /** Velocidades em unidades por segundo (o chamador escolhe a unidade). */
    fun start(vx: Float, vy: Float) {
        this.vx = vx
        this.vy = vy
    }

    fun stop() {
        vx = 0f
        vy = 0f
    }

    /** Avança [dtMs] e devolve o deslocamento nesse intervalo. */
    fun step(dtMs: Float): Pair<Float, Float> {
        if (!active) return 0f to 0f
        val decay = exp(-dtMs / timeConstantMs)
        // Integral de v·e^(-t/τ) no intervalo.
        val k = timeConstantMs / 1000f * (1f - decay)
        val dx = vx * k
        val dy = vy * k
        vx *= decay
        vy *= decay
        if (abs(vx) < stopSpeed && abs(vy) < stopSpeed) stop()
        return dx to dy
    }
}
