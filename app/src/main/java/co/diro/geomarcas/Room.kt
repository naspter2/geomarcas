package co.diro.geomarcas

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Espacio que ya ocupan los pines, letreros y [lines] (x1, y1, x2, y2) del mapa. Las posiciones son del centro. */
class Room {
    private val taken = ArrayList<FloatArray>()
    val lines = ArrayList<FloatArray>()

    fun clear() { taken.clear(); lines.clear() }

    fun add(x: Float, y: Float, w: Float, h: Float) { taken += floatArrayOf(x - w / 2, y - h / 2, x + w / 2, y + h / 2) }

    /** El primer lugar libre, que queda ocupado; null si no hay. */
    fun place(spots: List<Pair<Float, Float>>, w: Float, h: Float, overLines: Boolean = false): Pair<Float, Float>? = spots.firstOrNull { (x, y) ->
        val l = x - w / 2; val t = y - h / 2; val r = x + w / 2; val b = y + h / 2
        taken.none { l < it[2] && r > it[0] && t < it[3] && b > it[1] } && (overLines || lines.none { crosses(it, l, t, r, b) })
    }?.also { (x, y) -> add(x, y, w, h) }
}

/** Si el segmento [s] pasa por el rectángulo. */
fun crosses(s: FloatArray, l: Float, t: Float, r: Float, b: Float): Boolean {
    val x1 = s[0]; val y1 = s[1]; val x2 = s[2]; val y2 = s[3]
    if (max(x1, x2) < l || min(x1, x2) > r || max(y1, y2) < t || min(y1, y2) > b) return false
    // Lo pisa si las cuatro esquinas no quedan todas al mismo lado de la recta.
    fun side(x: Float, y: Float) = (x2 - x1) * (y - y1) - (y2 - y1) * (x - x1)
    val lt = side(l, t); val rt = side(r, t); val lb = side(l, b); val rb = side(r, b)
    return !(lt > 0 && rt > 0 && lb > 0 && rb > 0 || lt < 0 && rt < 0 && lb < 0 && rb < 0)
}

/** Del punto al segmento [s]. */
fun distanceTo(s: FloatArray, x: Float, y: Float): Float {
    val dx = s[2] - s[0]; val dy = s[3] - s[1]; val len = dx * dx + dy * dy
    val t = if (len == 0f) 0f else (((x - s[0]) * dx + (y - s[1]) * dy) / len).coerceIn(0f, 1f)
    return hypot(x - s[0] - dx * t, y - s[1] - dy * t)
}

/** Centros para un letrero pegado a la línea sin pisarla: arriba (o a la derecha) y al otro lado, desde la mitad. */
fun besideLine(x1: Float, y1: Float, x2: Float, y2: Float, w: Float, h: Float, gap: Float): List<Pair<Float, Float>> {
    val len = hypot(x2 - x1, y2 - y1)
    if (len == 0f) return emptyList()
    var nx = (y2 - y1) / len; var ny = (x1 - x2) / len
    if (ny > 0 || ny == 0f && nx < 0) { nx = -nx; ny = -ny }
    val off = abs(nx) * w / 2 + abs(ny) * h / 2 + gap
    return listOf(0.5f, 0.3f, 0.7f).flatMap { t ->
        val x = x1 + (x2 - x1) * t; val y = y1 + (y2 - y1) * t
        listOf(x + nx * off to y + ny * off, x - nx * off to y - ny * off)
    }
}
