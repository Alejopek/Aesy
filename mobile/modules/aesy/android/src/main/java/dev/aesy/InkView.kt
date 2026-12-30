package dev.aesy

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.view.View
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Pinta con la placa de video los contornos que calcula `ink.blood`. No sabe qué muestran. */
class AesyInk(context: Context, appContext: AppContext) : ExpoView(context, appContext) {
    private enum class Kind { MESH, STROKE, HOLED, ROUND, BAR }

    /** Guarda lugar de un cuadro al otro: por cuadro no se pide memoria. */
    private class Shape {
        var kind = Kind.MESH
        var color = 0
        var wide = 0f
        /** Dónde va: x, y, escala, giro y pivote. */
        val spot = FloatArray(5)
        /** Lo que mide un círculo o una barra. */
        val size = FloatArray(5)
        val path = Path()
        /** De qué salieron los triángulos de un trazo: si no cambió, sirven. */
        var text = ""
        var drawn = 0
        var thick = 0f
        /** A qué escala se calculó el borde de un píxel. */
        var zoom = 0f
        var points = FloatArray(0)
        var colors = IntArray(0)
        var corners = ShortArray(0)
        var pointCount = 0
        var cornerCount = 0

        fun room(points: Int, corners: Int) {
            val p = pointCount + points
            if (p * 2 > this.points.size) { this.points = this.points.copyOf(p * 4); colors = colors.copyOf(p * 2) }
            if (cornerCount + corners > this.corners.size) this.corners = this.corners.copyOf((cornerCount + corners) * 2)
        }

        fun point(x: Float, y: Float, color: Int) {
            points[pointCount * 2] = x
            points[pointCount * 2 + 1] = y
            colors[pointCount++] = color
        }

        fun triangle(a: Int, b: Int, c: Int) {
            corners[cornerCount++] = a.toShort()
            corners[cornerCount++] = b.toShort()
            corners[cornerCount++] = c.toShort()
        }
    }

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** El color va en cada punto; este se multiplica con él. */
    private val plain = Paint().apply { color = -1 }
    private val shapes = ArrayList<Shape>()
    private var count = 0
    private var art = ""
    private var at = 0
    /** El contorno que se está leyendo, y cuántos puntos tiene. */
    private var outline = FloatArray(512)
    private var outlined = 0
    private var round = false
    private var spare = FloatArray(512)
    private var line = FloatArray(128)
    private var lined = 0

    init {
        setWillNotDraw(false)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        // Antes de Android 10 la placa no acepta triángulos.
        if (Build.VERSION.SDK_INT < 29) setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setArt(value: String?) {
        art = value.orEmpty()
        read()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.scale(density, density)
        for (i in 0 until count) {
            val s = shapes[i]
            paint.color = s.color
            paint.style = if (s.wide > 0f) Paint.Style.STROKE else Paint.Style.FILL
            paint.strokeWidth = s.wide
            when (s.kind) {
                Kind.MESH -> triangles(canvas, s)
                Kind.STROKE -> {
                    canvas.save()
                    canvas.translate(s.spot[0], s.spot[1])
                    canvas.rotate(s.spot[3])
                    canvas.scale(s.spot[2], s.spot[2])
                    canvas.translate(-s.spot[4], -s.spot[4])
                    triangles(canvas, s)
                    canvas.restore()
                }
                Kind.HOLED -> canvas.drawPath(s.path, paint)
                Kind.ROUND -> canvas.drawCircle(s.size[0], s.size[1], s.size[2], paint)
                Kind.BAR -> canvas.drawRoundRect(s.size[0], s.size[1], s.size[2], s.size[3], s.size[4], s.size[4], paint)
            }
        }
    }

    private fun triangles(canvas: Canvas, s: Shape) {
        if (s.cornerCount > 0) canvas.drawVertices(Canvas.VertexMode.TRIANGLES, s.pointCount * 2, s.points, 0, null, 0, s.colors, 0, s.corners, 0, s.cornerCount, plain)
    }

    /**
     * Cada forma empieza con su letra y su color:
     * F agranda: contornos rellenos. E: un relleno con agujeros. O ancho x y radio: un círculo. R x0 y0 x1 y1 radio: una
     * barra. S ancho: trazos, con M x y, L x y y A radio … x y como en SVG, siempre absolutos.
     * T ubica a F y a S: x y escala giro pivote.
     * Un contorno es M o C, de cada punto cuánto se mueve en décimas desde el anterior, y Z; `=` es el último de nuevo.
     * Los triángulos salen sin buscar nada: C se ve entero desde su centro, y M tiene los puntos enfrentados de a pares (el
     * primero y el último, el segundo y el anteúltimo…).
     */
    private fun read() {
        at = 0
        count = 0
        outlined = 0
        while (at < art.length) {
            val letter = art[at++]
            val color = integer().toInt()
            when (letter) {
                'F' -> mesh(color)
                'S' -> stroke(color)
                'E' -> holed(next(Kind.HOLED, color))
                'O' -> next(Kind.ROUND, color).apply { wide = number(); for (i in 0..2) size[i] = number() }
                'R' -> next(Kind.BAR, color).apply { for (i in 0..4) size[i] = number() }
                else -> return
            }
        }
    }

    private fun next(kind: Kind, color: Int): Shape {
        if (count == shapes.size) shapes.add(Shape())
        return shapes[count++].also {
            it.kind = kind
            it.color = color
            it.wide = 0f
        }
    }

    private fun place(spot: FloatArray) {
        if (at < art.length && art[at] == 'T') { at++; for (i in 0..4) spot[i] = number() } else { spot.fill(0f); spot[2] = 1f }
    }

    private val meshSpot = FloatArray(5)

    private fun mesh(color: Int) {
        val grow = number()
        // Las que van seguidas viajan juntas.
        val s = if (count > 0 && shapes[count - 1].kind == Kind.MESH) shapes[count - 1] else next(Kind.MESH, 0).apply { pointCount = 0; cornerCount = 0; text = "" }
        place(meshSpot)
        while (at < art.length) {
            when (art[at]) {
                'M', 'C' -> { contour(); smooth(); fill(s, color, grow, 1f, meshSpot) }
                '=' -> { at++; fill(s, color, grow, 1f, meshSpot) }
                else -> break
            }
        }
    }

    private fun holed(s: Shape) {
        s.path.rewind()
        s.path.fillType = Path.FillType.EVEN_ODD
        while (at < art.length && (art[at] == 'M' || art[at] == 'C')) {
            contour()
            for (i in 0 until outlined) if (i == 0) s.path.moveTo(outline[0], outline[1]) else s.path.lineTo(outline[i * 2], outline[i * 2 + 1])
            s.path.close()
        }
    }

    private fun contour() {
        round = art[at++] == 'C'
        outlined = 0
        var x = 0
        var y = 0
        while (at < art.length && art[at] != 'Z') {
            // Algo que no es un número no avanza: se corta acá.
            val from = at
            x += whole()
            y += whole()
            if (at == from) return
            edge(x * 0.1f, y * 0.1f)
        }
        at++
    }

    /**
     * El doble de puntos, sobre la curva que pasa por los que llegaron: a un cuarto y a tres cuartos de cada lado. Empieza
     * después del medio del último, así siguen enfrentados de a pares.
     */
    private fun smooth() {
        val n = outlined
        if (n < 4) return
        if (spare.size < n * 4) spare = FloatArray(n * 4)
        for (i in 0 until n) {
            val a = (if (i == 0) n - 1 else i - 1) * 2
            val b = i * 2
            val c = (if (i + 1 == n) 0 else i + 1) * 2
            val d = (if (i + 2 >= n) i + 2 - n else i + 2) * 2
            for (k in 0..1) {
                val near = 0.8671875f * outline[b + k] + 0.2265625f * outline[c + k] - 0.0703125f * outline[a + k] - 0.0234375f * outline[d + k]
                val far = 0.2265625f * outline[b + k] + 0.8671875f * outline[c + k] - 0.0234375f * outline[a + k] - 0.0703125f * outline[d + k]
                spare[i * 4 + 2 + k] = near
                spare[(i * 4 + 4) % (n * 4) + k] = far
            }
        }
        val old = outline
        outline = spare
        spare = old
        outlined = n * 2
    }

    private fun edge(x: Float, y: Float) {
        if (outlined * 2 + 2 > outline.size) outline = outline.copyOf(outline.size * 2)
        outline[outlined * 2] = x
        outline[outlined * 2 + 1] = y
        outlined++
    }

    /** El borde se desvanece en un píxel: la placa no suaviza triángulos. `zoom`: a qué escala se va a pintar. */
    private fun fill(s: Shape, color: Int, grow: Float, zoom: Float, spot: FloatArray) {
        val n = outlined
        if (n < 4 || n % 2 != 0) return
        s.room(n * 2 + 1, n * 9)
        val turn = Math.toRadians(spot[3].toDouble())
        val across = cos(turn).toFloat() * spot[2]
        val down = sin(turn).toFloat() * spot[2]
        var area = 0f
        for (i in 0 until n) {
            val j = if (i + 1 == n) 0 else i + 1
            area += outline[i * 2] * outline[j * 2 + 1] - outline[j * 2] * outline[i * 2 + 1]
        }
        val side = if (area > 0f) 1f else -1f
        val half = 0.5f / (density * zoom)
        val base = s.pointCount
        val clear = color and 0xFFFFFF
        for (i in 0 until n) {
            val a = if (i == 0) n - 1 else i - 1
            val b = if (i + 1 == n) 0 else i + 1
            val ex = outline[b * 2] - outline[a * 2]
            val ey = outline[b * 2 + 1] - outline[a * 2 + 1]
            val dx = ex * across - ey * down
            val dy = ex * down + ey * across
            val len = maxOf(sqrt(dx * dx + dy * dy), 0.0001f) * side
            val nx = dy / len
            val ny = -dx / len
            val px = outline[i * 2] - spot[4]
            val py = outline[i * 2 + 1] - spot[4]
            val x = spot[0] + px * across - py * down
            val y = spot[1] + px * down + py * across
            s.point(x + nx * (grow - half), y + ny * (grow - half), color)
            s.point(x + nx * (grow + half), y + ny * (grow + half), clear)
        }
        for (i in 0 until n) {
            val j = if (i + 1 == n) 0 else i + 1
            s.triangle(base + i * 2, base + i * 2 + 1, base + j * 2)
            s.triangle(base + j * 2, base + i * 2 + 1, base + j * 2 + 1)
        }
        if (round) {
            var x = 0f
            var y = 0f
            for (i in 0 until n) { x += s.points[(base + i * 2) * 2]; y += s.points[(base + i * 2) * 2 + 1] }
            s.point(x / n, y / n, color)
            for (i in 0 until n) s.triangle(base + n * 2, base + i * 2, base + (if (i + 1 == n) 0 else i + 1) * 2)
            return
        }
        for (i in 0 until n / 2 - 1) {
            val a = base + i * 2
            val b = base + (n - 1 - i) * 2
            s.triangle(a, a + 2, b)
            s.triangle(a + 2, b - 2, b)
        }
    }

    private val still = floatArrayOf(0f, 0f, 1f, 0f, 0f)

    /** Un ícono no cambia de forma: sus triángulos se calculan una vez y después solo se ubican. */
    private fun stroke(color: Int) {
        val s = next(Kind.STROKE, color)
        val wide = number()
        place(s.spot)
        val from = at
        while (at < art.length && art[at] !in "FSEOR") at++
        val end = at
        // Entre un 90 y un 110 % de la escala el borde sigue siendo de un píxel a la vista.
        if (s.drawn == color && s.thick == wide && s.spot[2] in s.zoom * 0.9f..s.zoom * 1.1f && s.text.length == end - from && art.startsWith(s.text, from)) return
        s.text = art.substring(from, end)
        s.drawn = color
        s.thick = wide
        s.zoom = s.spot[2]
        s.pointCount = 0
        s.cornerCount = 0
        at = from
        lined = 0
        while (at < end) {
            when (art[at++]) {
                'M' -> { ribbon(s, color, wide / 2); lined = 0; knot(number(), number()) }
                'L' -> knot(number(), number())
                'A' -> { val r = number(); repeat(4) { number() }; arc(r, number(), number()) }
                else -> break
            }
        }
        ribbon(s, color, wide / 2)
        at = end
    }

    private fun knot(x: Float, y: Float) {
        if (lined * 2 + 2 > line.size) line = line.copyOf(line.size * 2)
        line[lined * 2] = x
        line[lined * 2 + 1] = y
        lined++
    }

    /** El arco corto de radio `r` hasta un punto, en el sentido del reloj. */
    private fun arc(r: Float, x1: Float, y1: Float) {
        if (lined == 0) return
        val x0 = line[lined * 2 - 2]
        val y0 = line[lined * 2 - 1]
        val dx = (x1 - x0) / 2
        val dy = (y1 - y0) / 2
        val half = hypot(dx, dy)
        if (half < 0.001f) return
        val radius = maxOf(r, half)
        val rise = sqrt(radius * radius - half * half) / half
        val cx = x0 + dx - dy * rise
        val cy = y0 + dy + dx * rise
        val from = atan2(y0 - cy, x0 - cx)
        val sweep = (atan2(y1 - cy, x1 - cx) - from + 2 * TURN) % TURN
        val steps = maxOf(2, ceil(sweep * 24 / TURN).toInt())
        for (i in 1..steps) knot(cx + radius * cos(from + sweep * i / steps), cy + radius * sin(from + sweep * i / steps))
    }

    /** El contorno de la línea leída, con las puntas redondas. */
    private fun ribbon(s: Shape, color: Int, half: Float) {
        if (lined < 2) return
        outlined = 0
        round = false
        for (side in 1 downTo -1 step 2) for (k in 0 until lined + 2 * CAP.size) {
            val i = if (side > 0) k else lined + 2 * CAP.size - 1 - k
            val at = (i - CAP.size).coerceIn(0, lined - 1)
            val a = maxOf(at - 1, 0) * 2
            val b = minOf(at + 1, lined - 1) * 2
            val dx = line[b] - line[a]
            val dy = line[b + 1] - line[a + 1]
            val len = maxOf(hypot(dx, dy), 0.0001f)
            // Más allá de cada punta, medio círculo.
            val out = if (i < CAP.size) -CAP[i] else if (i >= lined + CAP.size) CAP[lined + 2 * CAP.size - 1 - i] else 0f
            val reach = half * sqrt(1 - out * out) * side
            edge(line[at * 2] + dx / len * out * half + dy / len * reach, line[at * 2 + 1] + dy / len * out * half - dx / len * reach)
        }
        fill(s, color, 0f, s.spot[2], still)
    }

    private fun whole(): Int {
        val minus = at < art.length && art[at] == '-'
        if (minus || at < art.length && art[at] == ' ') at++
        val n = integer().toInt()
        return if (minus) -n else n
    }

    private fun integer(): Long {
        while (at < art.length && art[at] == ' ') at++
        var n = 0L
        while (at < art.length && art[at] in '0'..'9') n = n * 10 + (art[at++] - '0')
        return n
    }

    private fun number(): Float {
        while (at < art.length && art[at] == ' ') at++
        val minus = at < art.length && art[at] == '-'
        if (minus) at++
        var n = integer().toFloat()
        if (at < art.length && art[at] == '.') {
            at++
            var part = 0.1f
            while (at < art.length && art[at] in '0'..'9') { n += (art[at++] - '0') * part; part *= 0.1f }
        }
        return if (minus) -n else n
    }

    private companion object {
        const val TURN = 6.2831855f
        /** Hasta dónde llega cada escalón de una punta redonda, en radios. */
        val CAP = floatArrayOf(0.995f, 0.92f, 0.71f, 0.38f)
    }
}
