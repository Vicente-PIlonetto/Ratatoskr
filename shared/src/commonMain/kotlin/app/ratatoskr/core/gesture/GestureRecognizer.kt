package app.ratatoskr.core.gesture

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Transforma quadros de toque (lista de dedos encostados num instante) em gestos.
 * Não depende do Android: recebe tempo em ms e posições em dp.
 * Deve ser usado sempre na mesma thread.
 */
class GestureRecognizer(var config: GestureConfig = GestureConfig()) {

    private enum class Mode { IDLE, PENDING, DRAG_PENDING, LIFTING, MOVING, DRAGGING, SCROLLING, PINCHING, DONE }

    private class Track(val sx: Float, val sy: Float, val ignored: Boolean) {
        var x = sx
        var y = sy
    }

    private val tracks = LinkedHashMap<Long, Track>()
    private var mode = Mode.IDLE
    private var gestureStart = 0L
    private var lastTime = 0L
    private var maxFingers = 0
    private var tapEligible = true
    private var lastTapUp = Long.MIN_VALUE / 2
    private var primaryId = -1L

    // Dois ou três dedos
    private var refCx = 0f
    private var refCy = 0f
    private var refDist = 0f
    private var lastCx = 0f
    private var lastCy = 0f
    private var lastDist = 0f
    private var axisLock = 0 // 0 livre, 1 horizontal, 2 vertical
    private val samples = ArrayDeque<FloatArray>() // [t, dx, dy, dt]

    var areaWidth = 0f
    var areaHeight = 0f

    val isIdle: Boolean get() = mode == Mode.IDLE

    fun process(time: Long, pointers: List<Pointer>): List<GestureEvent> {
        val out = ArrayList<GestureEvent>(2)
        val current = pointers.associateBy { it.id }

        if (mode == Mode.IDLE && pointers.any { !tracks.containsKey(it.id) && !inDeadZone(it.x, it.y) }) {
            startGesture(time, out)
        }

        // 1. Atualiza dedos que continuam na tela e trata o movimento.
        val before = activeCount()
        for ((id, t) in tracks) {
            val p = current[id] ?: continue
            t.x = p.x
            t.y = p.y
        }
        if (before > 0) onMove(time, out)

        // 2. Dedos novos.
        var added = false
        for (p in pointers) {
            if (tracks.containsKey(p.id)) continue
            val ignored = inDeadZone(p.x, p.y)
            tracks[p.id] = Track(p.x, p.y, ignored)
            if (!ignored) added = true
        }
        if (added) onFingersAdded(out)

        // 3. Dedos que saíram.
        val removed = tracks.keys.filter { it !in current }
        if (removed.isNotEmpty()) {
            val removedActive = removed.count { tracks[it]?.ignored == false }
            val primaryLifted = primaryId in removed
            removed.forEach { tracks.remove(it) }
            if (removedActive > 0) onFingersRemoved(time, primaryLifted, out)
            if (activeCount() == 0 && mode != Mode.IDLE) finishAll(time, out)
        }
        lastTime = time
        return out
    }

    /** Chamado periodicamente mesmo sem eventos de toque (dedo parado). */
    fun tick(time: Long): List<GestureEvent> {
        if (mode == Mode.DRAG_PENDING && time - gestureStart >= config.dragHoldMs) {
            mode = Mode.DRAGGING
            tapEligible = false
            primary()?.let { primaryLastX = it.x; primaryLastY = it.y }
            return listOf(GestureEvent.DragStart)
        }
        return emptyList()
    }

    fun cancel(): List<GestureEvent> {
        val out = ArrayList<GestureEvent>(1)
        when (mode) {
            Mode.DRAGGING -> out += GestureEvent.DragEnd
            Mode.SCROLLING -> out += GestureEvent.ScrollEnd(0f, 0f)
            Mode.PINCHING -> out += GestureEvent.PinchEnd
            else -> Unit
        }
        tracks.clear()
        mode = Mode.IDLE
        return out
    }

    // ---------------------------------------------------------------------

    private fun startGesture(time: Long, out: MutableList<GestureEvent>) {
        gestureStart = time
        lastTime = time
        maxFingers = 0
        tapEligible = true
        primaryId = -1L
        samples.clear()
        val secondTouch = config.tapToClick && time - lastTapUp <= config.doubleTapWindowMs
        mode = if (secondTouch) Mode.DRAG_PENDING else Mode.PENDING
        out += GestureEvent.TouchStart
    }

    private fun active(): List<Track> = tracks.values.filter { !it.ignored }
    private fun activeCount() = tracks.values.count { !it.ignored }

    private fun inDeadZone(x: Float, y: Float): Boolean {
        val e = config.edgeDeadZoneDp
        if (e <= 0f || areaWidth <= 0f || areaHeight <= 0f) return false
        return x < e || y < e || x > areaWidth - e || y > areaHeight - e
    }

    private fun anyBeyondSlop(): Boolean =
        active().any { hypot(it.x - it.sx, it.y - it.sy) > config.tapSlopDp }

    private fun centroid(list: List<Track>): Pair<Float, Float> {
        var x = 0f
        var y = 0f
        list.forEach { x += it.x; y += it.y }
        return x / list.size to y / list.size
    }

    private fun spread(list: List<Track>): Float =
        if (list.size < 2) 0f else hypot(list[0].x - list[1].x, list[0].y - list[1].y)

    private fun resetMultiRefs() {
        val a = active()
        if (a.isEmpty()) return
        val (cx, cy) = centroid(a)
        refCx = cx; refCy = cy; lastCx = cx; lastCy = cy
        refDist = spread(a); lastDist = refDist
    }

    private fun primary(): Track? = tracks[primaryId]?.takeIf { !it.ignored }

    private var primaryLastX = 0f
    private var primaryLastY = 0f

    private fun onMove(time: Long, out: MutableList<GestureEvent>) {
        val a = active()
        val n = a.size
        val dt = (time - lastTime).coerceAtLeast(1L)
        if (anyBeyondSlop()) tapEligible = false

        when (mode) {
            Mode.PENDING -> when (n) {
                1 -> if (!tapEligible) {
                    val p = primary() ?: return
                    mode = Mode.MOVING
                    out += GestureEvent.Move(p.x - p.sx, p.y - p.sy, dt)
                    primaryLastX = p.x; primaryLastY = p.y
                }
                2 -> {
                    val (cx, cy) = centroid(a)
                    val disp = hypot(cx - refCx, cy - refCy)
                    val distChange = abs(spread(a) - refDist)
                    if (distChange > config.pinchSlopDp && distChange > disp) {
                        mode = Mode.PINCHING
                        tapEligible = false
                        out += GestureEvent.PinchStart
                        lastDist = spread(a)
                    } else if (disp > config.tapSlopDp) {
                        mode = Mode.SCROLLING
                        tapEligible = false
                        val dx = cx - refCx
                        val dy = cy - refCy
                        axisLock = when {
                            abs(dy) > 2f * abs(dx) -> 2
                            abs(dx) > 2f * abs(dy) -> 1
                            else -> 0
                        }
                        out += GestureEvent.ScrollStart
                        emitScroll(time, dx, dy, dt, out)
                        lastCx = cx; lastCy = cy
                    }
                }
                3 -> {
                    val (cx, cy) = centroid(a)
                    val dx = cx - refCx
                    val dy = cy - refCy
                    if (hypot(dx, dy) > config.swipeThresholdDp) {
                        val dir = if (abs(dx) > abs(dy)) {
                            if (dx > 0) SwipeDirection.RIGHT else SwipeDirection.LEFT
                        } else {
                            if (dy > 0) SwipeDirection.DOWN else SwipeDirection.UP
                        }
                        out += GestureEvent.Swipe(dir)
                        mode = Mode.DONE
                        tapEligible = false
                    }
                }
                else -> Unit
            }
            Mode.DRAG_PENDING -> if (!tapEligible) {
                val p = primary() ?: return
                mode = Mode.DRAGGING
                out += GestureEvent.DragStart
                out += GestureEvent.Move(p.x - p.sx, p.y - p.sy, dt)
                primaryLastX = p.x; primaryLastY = p.y
            }
            Mode.MOVING, Mode.DRAGGING -> {
                val p = primary() ?: return
                val dx = p.x - primaryLastX
                val dy = p.y - primaryLastY
                primaryLastX = p.x; primaryLastY = p.y
                if (dx != 0f || dy != 0f) out += GestureEvent.Move(dx, dy, dt)
            }
            Mode.SCROLLING -> if (n >= 2) {
                val (cx, cy) = centroid(a)
                emitScroll(time, cx - lastCx, cy - lastCy, dt, out)
                lastCx = cx; lastCy = cy
            }
            Mode.PINCHING -> if (n >= 2) {
                val d = spread(a)
                if (lastDist > 1f && d > 1f && d != lastDist) out += GestureEvent.Pinch(d / lastDist)
                lastDist = d
            }
            Mode.IDLE, Mode.LIFTING, Mode.DONE -> Unit
        }
    }

    private fun emitScroll(time: Long, rawDx: Float, rawDy: Float, dt: Long, out: MutableList<GestureEvent>) {
        val dx = if (axisLock == 2) 0f else rawDx
        val dy = if (axisLock == 1) 0f else rawDy
        if (dx == 0f && dy == 0f) return
        out += GestureEvent.Scroll(dx, dy)
        samples.addLast(floatArrayOf(time.toFloat(), dx, dy, dt.toFloat()))
        while (samples.isNotEmpty() && time - samples.first()[0] > VELOCITY_WINDOW_MS) samples.removeFirst()
    }

    private fun scrollVelocity(time: Long): Pair<Float, Float> {
        if (samples.isEmpty() || time - samples.last()[0] > STOP_GAP_MS) return 0f to 0f
        var sx = 0f; var sy = 0f; var st = 0f
        for (s in samples) {
            if (time - s[0] > VELOCITY_WINDOW_MS) continue
            sx += s[1]; sy += s[2]; st += s[3]
        }
        if (st <= 0f) return 0f to 0f
        return sx / st * 1000f to sy / st * 1000f
    }

    private fun onFingersAdded(out: MutableList<GestureEvent>) {
        val n = activeCount()
        maxFingers = maxOf(maxFingers, n)
        if (primaryId < 0) primaryId = tracks.entries.first { !it.value.ignored }.key
        when (mode) {
            Mode.PENDING, Mode.DRAG_PENDING -> {
                if (n > 1) mode = Mode.PENDING
                if (n >= 4) { mode = Mode.DONE; tapEligible = false }
                resetMultiRefs()
            }
            Mode.MOVING -> if (n == 2) {
                // Começou movendo e encostou o segundo dedo: passa a ser rolagem.
                mode = Mode.PENDING
                tapEligible = false
                resetMultiRefs()
            }
            Mode.SCROLLING -> { out += GestureEvent.ScrollEnd(0f, 0f); mode = Mode.DONE }
            Mode.PINCHING -> { out += GestureEvent.PinchEnd; mode = Mode.DONE }
            Mode.LIFTING -> { mode = Mode.DONE; tapEligible = false }
            else -> Unit
        }
    }

    private fun onFingersRemoved(time: Long, primaryLifted: Boolean, out: MutableList<GestureEvent>) {
        if (activeCount() == 0) return // tratado em finishAll
        when (mode) {
            Mode.PENDING -> mode = Mode.LIFTING
            Mode.DRAG_PENDING -> mode = Mode.LIFTING
            Mode.SCROLLING -> {
                val (vx, vy) = scrollVelocity(time)
                out += GestureEvent.ScrollEnd(vx, vy)
                mode = Mode.DONE
            }
            Mode.PINCHING -> { out += GestureEvent.PinchEnd; mode = Mode.DONE }
            Mode.DRAGGING -> if (primaryLifted) { out += GestureEvent.DragEnd; mode = Mode.DONE }
            Mode.MOVING -> if (primaryLifted) mode = Mode.DONE
            else -> Unit
        }
    }

    private fun finishAll(time: Long, out: MutableList<GestureEvent>) {
        when (mode) {
            Mode.PENDING, Mode.DRAG_PENDING, Mode.LIFTING -> {
                val quick = time - gestureStart <= config.tapTimeoutMs
                if (config.tapToClick && tapEligible && quick && maxFingers in 1..3) {
                    val button = when (maxFingers) {
                        1 -> MouseButton.LEFT
                        2 -> MouseButton.RIGHT
                        else -> MouseButton.MIDDLE
                    }
                    out += GestureEvent.Click(button)
                    lastTapUp = if (maxFingers == 1) time else Long.MIN_VALUE / 2
                } else {
                    lastTapUp = Long.MIN_VALUE / 2
                }
            }
            Mode.DRAGGING -> { out += GestureEvent.DragEnd; lastTapUp = Long.MIN_VALUE / 2 }
            Mode.SCROLLING -> {
                val (vx, vy) = scrollVelocity(time)
                out += GestureEvent.ScrollEnd(vx, vy)
                lastTapUp = Long.MIN_VALUE / 2
            }
            Mode.PINCHING -> { out += GestureEvent.PinchEnd; lastTapUp = Long.MIN_VALUE / 2 }
            else -> lastTapUp = Long.MIN_VALUE / 2
        }
        mode = Mode.IDLE
        primaryId = -1L
    }

    private companion object {
        const val VELOCITY_WINDOW_MS = 100L
        const val STOP_GAP_MS = 60L
    }
}
