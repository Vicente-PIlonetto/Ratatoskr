package app.ratatoskr.core.gesture

/** Um dedo na tela, em dp, relativo ao canto superior esquerdo da área de toque. */
data class Pointer(val id: Long, val x: Float, val y: Float)

enum class MouseButton(val mask: Int) { LEFT(0x01), RIGHT(0x02), MIDDLE(0x04) }

enum class SwipeDirection { UP, DOWN, LEFT, RIGHT }

data class GestureConfig(
    /** Movimento máximo (dp) para um toque ainda contar como toque. */
    val tapSlopDp: Float = 10f,
    /** Duração máxima (ms) de um toque. */
    val tapTimeoutMs: Long = 200,
    /** Janela (ms) depois de um toque em que um novo toque vira "toque duplo e segura". */
    val doubleTapWindowMs: Long = 260,
    /** Tempo (ms) segurando parado no segundo toque até começar o arrasto. */
    val dragHoldMs: Long = 180,
    /** Toques que começam a essa distância (dp) da borda são ignorados. */
    val edgeDeadZoneDp: Float = 12f,
    val tapToClick: Boolean = true,
    /** Mudança de distância entre os dedos (dp) para decidir que é pinça. */
    val pinchSlopDp: Float = 28f,
    /** Distância (dp) que três dedos precisam percorrer para disparar o atalho. */
    val swipeThresholdDp: Float = 60f,
)

sealed interface GestureEvent {
    /** Primeiro dedo encostou (serve para parar a inércia). */
    data object TouchStart : GestureEvent
    data class Move(val dx: Float, val dy: Float, val dtMs: Long) : GestureEvent
    data class Click(val button: MouseButton) : GestureEvent
    data object DragStart : GestureEvent
    data object DragEnd : GestureEvent
    data object ScrollStart : GestureEvent
    /** Deslocamento do centro dos dois dedos, em dp. */
    data class Scroll(val dx: Float, val dy: Float) : GestureEvent
    /** Velocidade final do arrasto com dois dedos, em dp/s. */
    data class ScrollEnd(val vx: Float, val vy: Float) : GestureEvent
    data object PinchStart : GestureEvent
    /** Razão entre a distância atual e a anterior dos dedos (>1 afastando). */
    data class Pinch(val scale: Float) : GestureEvent
    data object PinchEnd : GestureEvent
    data class Swipe(val direction: SwipeDirection) : GestureEvent
}
