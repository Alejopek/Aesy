package dev.aesy

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object TouchpadTest {
    @JvmStatic fun main(args: Array<String>) {
        gestures()
        println("OK gestos: dedos, toques, desplazamiento y 20000 secuencias al azar sin un botón trabado")
        queue()
        println("OK cola lenta: movimientos agrupados y orden de botones")
        text()
        println("OK texto: trozos de 256 sin separar pares sustitutos")
    }

    private const val SLOP = 20f
    private val one = listOf(p(0, 0f, 0f))
    private val two = listOf(p(0, 0f, 0f), p(1, 100f, 0f))
    private val three = two + p(2, 200f, 0f)
    private fun shift(points: List<TouchPoint>, dx: Float, dy: Float) = points.map { TouchPoint(it.id, it.x + dx, it.y + dy) }

    private fun expect(what: String, vararg wanted: TouchpadAction, play: TouchpadGestures.() -> Unit) {
        val got = TouchpadGestures(SLOP).apply(play).drain()
        check(got == wanted.toList()) { "$what: $got" }
    }

    private fun gestures() {
        val left = TouchpadAction.Click(Button.LEFT)
        expect("mover", TouchpadAction.Move(24f, 4f), TouchpadAction.Move(1f, 0f)) {
            down(one, 0); move(shift(one, 24f, 4f), 10); move(shift(one, 25f, 4f), 20); up(emptyList(), 30); advance(900)
        }
        expect("ajuste fino: pasado el tiempo de un toque ya no hay umbral", TouchpadAction.Move(1f, 0f)) {
            down(one, 0); move(shift(one, 1f, 0f), 260); up(emptyList(), 300); advance(900)
        }
        expect("un toque que tiembla es un clic", left) {
            down(one, 0); move(shift(one, 9f, 9f), 20); up(emptyList(), 60); advance(259); check(drain().isEmpty()); advance(260)
        }
        expect("dejar el dedo apoyado no hace clic") { down(one, 0); up(emptyList(), 2000); advance(9000) }
        expect("doble toque", TouchpadAction.Click(Button.DOUBLE)) {
            down(one, 0); up(emptyList(), 50); down(one, 150); up(emptyList(), 200); advance(900)
        }
        expect("doble toque y arrastrar", TouchpadAction.Hold, TouchpadAction.Move(30f, 0f), TouchpadAction.Release) {
            down(one, 0); up(emptyList(), 50); down(one, 150); move(shift(one, 30f, 0f), 170); up(emptyList(), 400); advance(900)
        }
        expect("tocar y mover enseguida en otro lado: el clic sale antes", left, TouchpadAction.Move(30f, 0f)) {
            down(one, 0); up(emptyList(), 50); down(shift(one, 300f, 0f), 100); move(shift(one, 330f, 0f), 120); up(emptyList(), 200); advance(900)
        }
        expect("dos dedos: el contenido acompaña", TouchpadAction.Scroll(-3f, 40f)) {
            down(one, 0); down(two, 10); move(shift(two, 3f, 40f), 30); up(one, 40); move(shift(one, 3f, 40f), 45); up(emptyList(), 50); advance(900)
        }
        expect("dos dedos que se levantan de a uno: clic derecho", TouchpadAction.Click(Button.RIGHT)) {
            down(one, 0); down(two, 10); up(one, 60); move(one, 65); up(emptyList(), 80); advance(900)
        }
        expect("tres dedos", TouchpadAction.Click(Button.MIDDLE)) {
            down(one, 0); down(two, 5); down(three, 9); up(two, 60); up(one, 65); up(emptyList(), 70); advance(900)
        }
        expect("deslizar tres dedos no hace nada") {
            down(one, 0); down(two, 5); down(three, 9); move(shift(three, 0f, 90f), 60); up(two, 65); up(one, 66); up(emptyList(), 70); advance(900)
        }
        expect("otro dedo que cae mientras se mueve no hace clic", TouchpadAction.Move(30f, 0f)) {
            down(one, 0); move(shift(one, 30f, 0f), 20); down(shift(two, 30f, 0f), 40); up(shift(one, 30f, 0f), 60); up(emptyList(), 70); advance(900)
        }
        // Lo grave: el botón de la PC nunca queda apretado.
        val drag: TouchpadGestures.() -> Unit = { down(one, 0); up(emptyList(), 50); down(one, 150); move(shift(one, 30f, 0f), 170) }
        val pressed = arrayOf(TouchpadAction.Hold, TouchpadAction.Move(30f, 0f), TouchpadAction.Release)
        expect("arrastre cancelado", *pressed) { drag(); cancel(); cancel() }
        expect("arrastre con otro dedo que cae", *pressed) { drag(); down(shift(two, 30f, 0f), 200); up(one, 210); up(emptyList(), 220) }
        val random = java.util.Random(7)
        repeat(20000) {
            val g = TouchpadGestures(SLOP)
            var at = 0L
            var fingers = 0
            var held = false
            fun follow() = g.drain().forEach { a ->
                if (a == TouchpadAction.Hold) { check(!held); held = true }
                if (a == TouchpadAction.Release) { check(held); held = false }
            }
            repeat(1 + random.nextInt(14)) {
                at += random.nextInt(260)
                val here = { shift(three.take(fingers), random.nextInt(60).toFloat(), 0f) }
                when (random.nextInt(4)) {
                    0 -> if (fingers < 3) { fingers++; g.down(here(), at) }
                    1 -> if (fingers > 0) { fingers--; g.up(here(), at) }
                    2 -> if (fingers > 0) g.move(here(), at)
                    else -> g.advance(at)
                }
                follow()
                if (fingers == 0) check(!held)
            }
            g.cancel(); follow(); check(!held)
        }
    }

    private fun queue() {
        val sent = mutableListOf<String>()
        val entered = CountDownLatch(1)
        val queue = TouchpadPacketQueue { _, json ->
            synchronized(sent) { sent += json }
            if (json == "slow") { entered.countDown(); Thread.sleep(120) }
        }
        queue.packet("d", "slow")
        check(entered.await(2, TimeUnit.SECONDS))
        queue.move("d", 1f, 2f)
        queue.move("d", 3f, 4f)
        queue.packet("d", "{\"singlehold\":true}")
        queue.move("d", 5f, 6f)
        queue.packet("d", "{\"singlerelease\":true}")
        repeat(2) { queue.move("d", 1f, 2f, scroll = true) }
        queue.close()
        queue.join()
        check(sent == listOf("slow", "{\"dx\":4.0,\"dy\":6.0}", "{\"singlehold\":true}", "{\"dx\":5.0,\"dy\":6.0}", "{\"singlerelease\":true}", "{\"scroll\":true,\"dx\":2.0,\"dy\":4.0}"))
    }

    private fun text() {
        val value = "a".repeat(255) + "😀" + "b".repeat(260)
        val chunks = confirmedTextChunks(value)
        check(chunks.joinToString("") == value)
        check(chunks.all { it.length <= 256 })
        check(chunks.first().length == 255)
        check(chunks[1].startsWith("😀"))
    }

    private fun p(id: Int, x: Float, y: Float) = TouchPoint(id, x, y)
}
