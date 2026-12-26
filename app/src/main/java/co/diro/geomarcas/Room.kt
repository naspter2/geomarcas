package co.diro.geomarcas

import kotlin.math.abs
import kotlin.math.hypot

/** Espacio que ya ocupan los pines y letreros del mapa. Las posiciones son del centro. */
class Room {
    private val taken = ArrayList<FloatArray>()

    fun clear() = taken.clear()

    fun add(x: Float, y: Float, w: Float, h: Float) { taken += floatArrayOf(x - w / 2, y - h / 2, x + w / 2, y + h / 2) }

    /** El primer lugar libre, que queda ocupado; null si no hay. */
    fun place(spots: List<Pair<Float, Float>>, w: Float, h: Float): Pair<Float, Float>? =
        spots.firstOrNull { (x, y) -> taken.none { (l, t, r, b) -> x - w / 2 < r && x + w / 2 > l && y - h / 2 < b && y + h / 2 > t } }?.also { (x, y) -> add(x, y, w, h) }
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
