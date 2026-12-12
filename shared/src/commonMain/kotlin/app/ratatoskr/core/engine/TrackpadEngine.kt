package app.ratatoskr.core.engine

import app.ratatoskr.core.Lock
import app.ratatoskr.core.withLock
import app.ratatoskr.core.gesture.AccelerationCurve
import app.ratatoskr.core.gesture.GestureEvent
import app.ratatoskr.core.gesture.MouseButton
import app.ratatoskr.core.gesture.ScrollInertia
import app.ratatoskr.core.gesture.SwipeDirection
import app.ratatoskr.core.hid.HidReports
import app.ratatoskr.core.hid.KeyCodes
import app.ratatoskr.core.hid.KeyCombo
import app.ratatoskr.core.hid.ReportAggregator
import kotlin.math.ln

enum class Feedback { LEFT_CLICK, RIGHT_CLICK, MIDDLE_CLICK, DRAG_START, DRAG_END, SWIPE }

data class EngineSettings(
    val pointerSpeed: Float = 1f,
    val pointerAcceleration: Float = 0.5f,
    val scrollSpeed: Float = 1f,
    val inertia: Boolean = true,
    val naturalVertical: Boolean = true,
    val naturalHorizontal: Boolean = true,
)

/**
 * Aplica as preferências aos gestos e os transforma em ações HID.
 * [shortcut] devolve o atalho do gesto de três dedos para o computador atual.
 */
class TrackpadEngine(
    private val out: ReportAggregator,
    private val shortcut: (SwipeDirection) -> KeyCombo?,
    private val feedback: (Feedback) -> Unit = {},
) {
    @kotlin.concurrent.Volatile var settings = EngineSettings()
        set(value) {
            field = value
            curve = AccelerationCurve(value.pointerSpeed, value.pointerAcceleration)
        }

    @kotlin.concurrent.Volatile private var curve = AccelerationCurve(settings.pointerSpeed, settings.pointerAcceleration)
    private val inertia = ScrollInertia()
    private val inertiaLock = Lock()
    private var zoomAccumulator = 0f
    private var pinching = false

    /** dp de arrasto com dois dedos que equivalem a um degrau da roda. */
    private val dpPerDetent get() = BASE_DP_PER_DETENT / settings.scrollSpeed.coerceAtLeast(0.1f)

    fun handle(events: List<GestureEvent>) = events.forEach(::handle)

    fun handle(event: GestureEvent) {
        when (event) {
            GestureEvent.TouchStart -> inertiaLock.withLock { inertia.stop() }
            is GestureEvent.Move -> {
                val (x, y) = curve.apply(event.dx, event.dy, event.dtMs)
                out.addMotion(x, y)
            }
            is GestureEvent.Click -> {
                out.click(event.button)
                feedback(
                    when (event.button) {
                        MouseButton.LEFT -> Feedback.LEFT_CLICK
                        MouseButton.RIGHT -> Feedback.RIGHT_CLICK
                        MouseButton.MIDDLE -> Feedback.MIDDLE_CLICK
                    },
                )
            }
            GestureEvent.DragStart -> {
                out.setButton(MouseButton.LEFT, true)
                feedback(Feedback.DRAG_START)
            }
            GestureEvent.DragEnd -> {
                out.setButton(MouseButton.LEFT, false)
                feedback(Feedback.DRAG_END)
            }
            GestureEvent.ScrollStart -> inertiaLock.withLock { inertia.stop() }
            is GestureEvent.Scroll -> {
                val (v, h) = toDetents(event.dx, event.dy)
                out.addScroll(v, h)
            }
            is GestureEvent.ScrollEnd -> if (settings.inertia) {
                val (v, h) = toDetents(event.vx, event.vy)
                if (kotlin.math.hypot(v, h) > MIN_FLING_DETENTS_PER_S) {
                    inertiaLock.withLock { inertia.start(h, v) }
                }
            }
            GestureEvent.PinchStart -> {
                pinching = true
                zoomAccumulator = 0f
                out.keyboard(HidReports.keyboard(KeyCodes.MOD_CTRL))
            }
            is GestureEvent.Pinch -> if (pinching) {
                zoomAccumulator += ln(event.scale) * ZOOM_DETENTS_PER_LN
                val whole = zoomAccumulator.toInt()
                if (whole != 0) {
                    zoomAccumulator -= whole
                    out.addScroll(whole.toFloat(), 0f)
                }
            }
            GestureEvent.PinchEnd -> {
                pinching = false
                out.keyboard(HidReports.keyboard(0))
            }
            is GestureEvent.Swipe -> {
                val combo = shortcut(event.direction) ?: return
                out.combo(combo)
                feedback(Feedback.SWIPE)
            }
        }
    }

    /** Botões físicos da tela. */
    fun screenButton(button: MouseButton, down: Boolean) {
        out.setButton(button, down)
        if (down) feedback(if (button == MouseButton.RIGHT) Feedback.RIGHT_CLICK else Feedback.LEFT_CLICK)
    }

    /** Chamado a cada ciclo de envio, para a inércia da rolagem. */
    fun tick(dtMs: Float) {
        val (h, v) = inertiaLock.withLock {
            if (!inertia.active) return
            inertia.step(dtMs)
        }
        out.addScroll(v, h)
    }

    fun stopInertia() = inertiaLock.withLock { inertia.stop() }

    /** Converte deslocamento do dedo (dp) em degraus de roda (vertical, horizontal) com o sinal HID. */
    fun toDetents(dx: Float, dy: Float): Pair<Float, Float> {
        val k = dpPerDetent
        // HID: roda positiva = rolar para cima; AC Pan positivo = rolar para a direita.
        // Natural: o conteúdo acompanha os dedos.
        val v = (if (settings.naturalVertical) dy else -dy) / k
        val h = (if (settings.naturalHorizontal) -dx else dx) / k
        return v to h
    }

    companion object {
        const val BASE_DP_PER_DETENT = 40f
        const val MIN_FLING_DETENTS_PER_S = 4f
        /** Degraus de zoom por "dobrar" a distância entre os dedos ≈ 4. */
        const val ZOOM_DETENTS_PER_LN = 5.8f
    }
}
