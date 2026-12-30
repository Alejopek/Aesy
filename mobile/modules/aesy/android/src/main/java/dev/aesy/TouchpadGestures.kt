package dev.aesy

import kotlin.math.hypot

sealed interface TouchpadAction {
    data class Move(val dx: Float, val dy: Float) : TouchpadAction
    data class Scroll(val dx: Float, val dy: Float) : TouchpadAction
    data class Click(val button: Button) : TouchpadAction
    data object Hold : TouchpadAction
    data object Release : TouchpadAction
}

enum class Button { LEFT, DOUBLE, RIGHT, MIDDLE }

data class TouchPoint(val id: Int, val x: Float, val y: Float)

/** Cuántos dedos hubo a la vez decide el gesto. [slop] es lo que un toque puede temblar sin ser un movimiento. */
class TouchpadGestures(private val slop: Float) {
    private var most = 0
    private var moved = false
    private var held = false
    private var second = false
    private var downAt = 0L
    private var baseX = 0f
    private var baseY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var tapAt: Long? = null
    private var tapX = 0f
    private var tapY = 0f
    private val actions = mutableListOf<TouchpadAction>()

    fun down(points: List<TouchPoint>, atMs: Long) {
        if (points.isEmpty()) return
        if (points.size == 1) {
            val tap = tapAt
            second = tap != null && atMs - tap <= DOUBLE_MS && hypot(points[0].x - tapX, points[0].y - tapY) <= slop * 4
            if (tap != null && !second) actions += TouchpadAction.Click(Button.LEFT)
            tapAt = null
            most = 1
            moved = false
            downAt = atMs
        } else {
            // Otro dedo termina el arrastre: el botón de la PC no puede quedar apretado.
            if (held) actions += TouchpadAction.Release
            else if (second) actions += TouchpadAction.Click(Button.LEFT)
            held = false
            second = false
            most = maxOf(most, points.size)
        }
        rebase(points)
    }

    fun move(points: List<TouchPoint>, atMs: Long) {
        // Al levantar los dedos de a uno, el centro salta: lo que queda apoyado no mueve nada.
        if (most == 0 || points.size != most) return
        val x = points.map { it.x }.average().toFloat()
        val y = points.map { it.y }.average().toFloat()
        val dx = x - lastX
        val dy = y - lastY
        if (dx == 0f && dy == 0f) return
        if (!moved && atMs - downAt < TAP_MS && hypot(x - baseX, y - baseY) < slop) return
        moved = true
        lastX = x
        lastY = y
        if (most == 1) {
            if (second && !held) { actions += TouchpadAction.Hold; held = true }
            actions += TouchpadAction.Move(dx, dy)
        } else if (most == 2) {
            // El contenido acompaña a los dedos. En KDE Connect, positivo es hacia arriba.
            actions += TouchpadAction.Scroll(-dx, dy)
        }
    }

    fun up(remaining: List<TouchPoint>, atMs: Long) {
        if (most == 0 || remaining.isNotEmpty()) return
        val tap = !moved && atMs - downAt <= TAP_MS
        when {
            held -> actions += TouchpadAction.Release
            second -> actions += TouchpadAction.Click(if (tap) Button.DOUBLE else Button.LEFT)
            !tap -> Unit
            most == 1 -> { tapAt = atMs; tapX = baseX; tapY = baseY }
            most == 2 -> actions += TouchpadAction.Click(Button.RIGHT)
            else -> actions += TouchpadAction.Click(Button.MIDDLE)
        }
        reset()
    }

    fun cancel() {
        if (held) actions += TouchpadAction.Release
        tapAt = null
        reset()
    }

    /** Pasada la espera de un segundo toque, el primero era un clic. */
    fun advance(atMs: Long) {
        val tap = tapAt ?: return
        if (atMs - tap < DOUBLE_MS) return
        actions += TouchpadAction.Click(Button.LEFT)
        tapAt = null
    }

    fun drain(): List<TouchpadAction> = actions.toList().also { actions.clear() }

    private fun reset() { most = 0; held = false; second = false }

    private fun rebase(points: List<TouchPoint>) {
        baseX = points.map { it.x }.average().toFloat()
        baseY = points.map { it.y }.average().toFloat()
        lastX = baseX
        lastY = baseY
    }

    companion object {
        const val TAP_MS = 250L
        const val DOUBLE_MS = 200L
    }
}

/** Con el motor lento, los movimientos seguidos se suman en vez de encolarse. Los botones conservan su lugar. */
class TouchpadPacketQueue(
    private val send: (String, String) -> Unit,
) : AutoCloseable {
    private sealed interface Item {
        data class Packet(val device: String, val json: String) : Item
        data class Move(val device: String, val scroll: Boolean, var dx: Float, var dy: Float) : Item
    }
    private val lock = Object()
    private val items = ArrayDeque<Item>()
    private var closing = false
    private val worker = Thread({ runWorker() }, "aesy-touchpad").apply { isDaemon = true; start() }

    fun packet(device: String, json: String): Boolean = synchronized(lock) {
        if (closing) return false
        items.addLast(Item.Packet(device, json))
        lock.notifyAll()
        true
    }

    fun move(device: String, dx: Float, dy: Float, scroll: Boolean = false): Boolean = synchronized(lock) {
        if (closing) return false
        val last = items.lastOrNull()
        if (last is Item.Move && last.device == device && last.scroll == scroll) {
            last.dx += dx
            last.dy += dy
        } else items.addLast(Item.Move(device, scroll, dx, dy))
        lock.notifyAll()
        true
    }

    private fun runWorker() {
        while (true) {
            val item = synchronized(lock) {
                while (items.isEmpty() && !closing) lock.wait()
                if (items.isEmpty() && closing) return
                items.removeFirst()
            }
            when (item) {
                is Item.Packet -> send(item.device, item.json)
                is Item.Move -> send(item.device, "{${if (item.scroll) "\"scroll\":true," else ""}\"dx\":${item.dx},\"dy\":${item.dy}}")
            }
        }
    }

    fun join() { worker.join(2500) }

    override fun close() {
        synchronized(lock) { closing = true; lock.notifyAll() }
    }
}

fun confirmedTextChunks(text: String, limit: Int = 256): List<String> {
    require(limit >= 2)
    val chunks = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        var end = minOf(start + limit, text.length)
        if (end < text.length && end > start && Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) end--
        chunks += text.substring(start, end)
        start = end
    }
    return chunks
}
