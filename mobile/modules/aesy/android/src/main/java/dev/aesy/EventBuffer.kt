package dev.aesy

// Tope de 256 novedades: si se llena, se descartan las más viejas menos la última de `devices`.
class EventBuffer(private val cap: Int = 256) {
    private val queue = ArrayDeque<String>()
    private var lastDevices: String? = null

    @Synchronized
    fun push(line: String, isDevices: Boolean) {
        if (isDevices) lastDevices = line
        while (queue.size >= cap) {
            val dropped = queue.removeFirst()
            if (dropped == lastDevices && queue.none { it == lastDevices }) {
                queue.addFirst(dropped)
                val second = if (queue.size > 1) {
                    val saved = queue.removeFirst()
                    val victim = queue.removeFirst()
                    queue.addFirst(saved)
                    victim
                } else {
                    break
                }
                if (second == dropped) continue
            }
        }
        queue.addLast(line)
    }

    @Synchronized
    fun drainJson(): String {
        val sb = StringBuilder("[")
        var first = true
        while (queue.isNotEmpty()) {
            if (!first) sb.append(',')
            first = false
            sb.append(queue.removeFirst())
        }
        sb.append(']')
        return sb.toString()
    }
}
