package co.diro.geomarcas

import java.util.Locale
import kotlin.math.*

data class LatLng(val lat: Double, val lng: Double)

val ES: Locale = Locale("es", "CO")

/** Metros por grado de latitud y de longitud sobre el elipsoide WGS84. */
fun metersPerDegree(lat: Double): Pair<Double, Double> {
    val a = 6378137.0
    val e2 = 0.00669437999014
    val phi = Math.toRadians(lat)
    val w = 1 - e2 * sin(phi).pow(2)
    val meridian = a * (1 - e2) / w.pow(1.5)
    val normal = a / sqrt(w)
    return meridian * PI / 180 to normal * cos(phi) * PI / 180
}

fun distance(a: LatLng, b: LatLng): Double {
    val dLat = b.lat - a.lat
    val dLng = b.lng - a.lng
    if (abs(dLat) < 10 && abs(dLng) < 10) {
        val (mLat, mLng) = metersPerDegree((a.lat + b.lat) / 2)
        return hypot(dLat * mLat, dLng * mLng)
    }
    val h = sin(Math.toRadians(dLat) / 2).pow(2) +
        cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(Math.toRadians(dLng) / 2).pow(2)
    return 2 * 6371008.8 * asin(min(1.0, sqrt(h)))
}

/** El punto que queda a la mitad del recorrido. */
fun middle(pts: List<LatLng>): LatLng {
    var left = pathLength(pts) / 2
    for ((a, b) in pts.zipWithNext()) {
        val d = distance(a, b)
        if (d >= left && d > 0) return LatLng(a.lat + (b.lat - a.lat) * left / d, a.lng + (b.lng - a.lng) * left / d)
        left -= d
    }
    return pts.last()
}

/** Error de una distancia entre dos puntos medidos con GPS: los dos errores se combinan. */
fun distanceError(a: Double, b: Double) = hypot(a, b)

fun pathLength(pts: List<LatLng>, closed: Boolean = false): Double =
    pts.zipWithNext(::distance).sum() + if (closed && pts.size > 2) distance(pts.last(), pts.first()) else 0.0

// shortcut: plano local, exacto para predios y barrios; para áreas de más de ~100 km usar área geodésica.
fun polygonArea(pts: List<LatLng>): Double {
    if (pts.size < 3) return 0.0
    val o = pts[0]
    val (mLat, mLng) = metersPerDegree(pts.sumOf { it.lat } / pts.size)
    var sum = 0.0
    for (i in pts.indices) {
        val p = pts[i]
        val q = pts[(i + 1) % pts.size]
        sum += (p.lng - o.lng) * mLng * (q.lat - o.lat) * mLat - (q.lng - o.lng) * mLng * (p.lat - o.lat) * mLat
    }
    return abs(sum) / 2
}

fun circlePoints(c: LatLng, radius: Double, n: Int = 72): List<LatLng> {
    val (mLat, mLng) = metersPerDegree(c.lat)
    return List(n) {
        val t = 2 * PI * it / n
        LatLng(c.lat + radius * cos(t) / mLat, c.lng + radius * sin(t) / mLng)
    }
}

// Mercator web: el mundo entero va de 0 a 1 en cada eje.
fun lngToX(lng: Double) = (lng + 180) / 360
fun latToY(lat: Double): Double {
    val s = sin(Math.toRadians(lat.coerceIn(-85.05, 85.05)))
    return 0.5 - ln((1 + s) / (1 - s)) / (4 * PI)
}
fun xToLng(x: Double) = x * 360 - 180
fun yToLat(y: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))

// ---------- Punto preciso ----------

class Fix(val lat: Double, val lng: Double, val acc: Double, val alt: Double?, val speed: Double)

class Precise(val pos: LatLng, val err: Double, val alt: Double?, val used: Int, val discarded: Int, val moving: Boolean)

private fun median(v: List<Double>): Double {
    val s = v.sorted()
    return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
}

/** Junta lecturas tomadas quieto en un solo punto: bota las malas y los saltos, y promedia dando más peso a las mejores. */
fun average(fixes: List<Fix>): Precise? {
    val valid = fixes.filter { it.acc > 0 }
    if (valid.isEmpty()) return null
    val best = valid.minOf { it.acc }
    val settled = valid.filter { it.acc <= best * 2 }
    val mid = LatLng(median(settled.map { it.lat }), median(settled.map { it.lng }))
    val off = settled.map { distance(mid, LatLng(it.lat, it.lng)) }
    val limit = max(1.0, 3 * median(off))
    val good = settled.filterIndexed { i, _ -> off[i] <= limit }

    fun mean(list: List<Fix>, f: (Fix) -> Double) = list.sumOf { f(it) / it.acc.pow(2) } / list.sumOf { 1 / it.acc.pow(2) }
    val pos = LatLng(mean(good) { it.lat }, mean(good) { it.lng })
    val withAlt = good.filter { it.alt != null }
    // El error del GPS se repite de un segundo al otro, así que NO se divide por la raíz del número de lecturas:
    // eso daría una precisión falsa. Se informa el peor entre lo que reporta el chip y la dispersión real.
    val spread = good.map { distance(pos, LatLng(it.lat, it.lng)) }.sorted()[((good.size - 1) * 0.68).roundToInt()]
    return Precise(
        pos, max(median(good.map { it.acc }), spread),
        if (withAlt.isEmpty()) null else mean(withAlt) { it.alt!! },
        good.size, fixes.size - good.size,
        fixes.takeLast(5).count { it.speed > 1.0 } >= 3
    )
}

// ---------- Textos ----------

fun formatLength(m: Double): String = if (m < 1000) "%.1f m".format(ES, m) else "%,.3f km".format(ES, m / 1000)

fun formatArea(m2: Double): String = when {
    m2 < 1_000_000 -> "%,.0f m² (%,.3f ha)".format(ES, m2, m2 / 10_000)
    else -> "%,.3f km² (%,.1f ha)".format(ES, m2 / 1_000_000, m2 / 10_000)
}

val COORD_FORMATS = listOf("Decimal", "Grados y minutos", "Grados, minutos y segundos")

fun formatCoords(p: LatLng, format: Int): String {
    if (format == 0) return "%.6f, %.6f".format(Locale.US, p.lat, p.lng)
    fun one(v: Double, pos: String, neg: String): String {
        val hemi = if (v < 0) neg else pos
        // Se redondea en la unidad más pequeña para que nunca salga 60' ni 60".
        return if (format == 1) {
            val t = (abs(v) * 60 * 10_000).roundToLong()
            "%d° %.4f' %s".format(Locale.US, t / 600_000, t % 600_000 / 10_000.0, hemi)
        } else {
            val t = (abs(v) * 3600 * 100).roundToLong()
            "%d° %02d' %05.2f\" %s".format(Locale.US, t / 360_000, t % 360_000 / 6_000, t % 6_000 / 100.0, hemi)
        }
    }
    return one(p.lat, "N", "S") + ", " + one(p.lng, "E", "W")
}

private val DECIMAL = Regex("""\s*(-?\d{1,3}(?:\.\d+)?)\s*[,;\s]\s*(-?\d{1,3}(?:\.\d+)?)\s*""")
private val DECIMAL_COMMA = Regex("""\s*(-?\d{1,3},\d+)\s*[,;\s]\s*(-?\d{1,3},\d+)\s*""")
private val SEXAGESIMAL = Regex("""(\d{1,3})\s*°\s*(?:(\d{1,2}(?:[.,]\d+)?)\s*['′’]\s*)?(?:(\d{1,2}(?:[.,]\d+)?)\s*(?:"|″|”|'')\s*)?([NSEWO])""", RegexOption.IGNORE_CASE)

fun parseCoords(s: String): LatLng? {
    fun num(t: String) = t.replace(',', '.').toDouble()
    (DECIMAL_COMMA.matchEntire(s) ?: DECIMAL.matchEntire(s))?.let {
        return validLatLng(num(it.groupValues[1]), num(it.groupValues[2]))
    }
    val parts = SEXAGESIMAL.findAll(s).toList()
    if (parts.size != 2) return null
    var lat: Double? = null
    var lng: Double? = null
    for (m in parts) {
        val (d, min, sec, h) = m.destructured
        val v = d.toDouble() + (if (min.isEmpty()) 0.0 else num(min)) / 60 + (if (sec.isEmpty()) 0.0 else num(sec)) / 3600
        when (h.uppercase()) {
            "N" -> lat = v
            "S" -> lat = -v
            "E" -> lng = v
            else -> lng = -v
        }
    }
    return validLatLng(lat ?: return null, lng ?: return null)
}

fun validLatLng(lat: Double, lng: Double): LatLng? =
    if (lat in -90.0..90.0 && lng in -180.0..180.0) LatLng(lat, lng) else null

// Una celda de Excel admite 32.767 letras y una de Google Sheets 50.000: con más vértices se cortaría el dato.
const val MAX_CELL_POINTS = 1300
// SQLite en Android no puede leer una fila de más de 2 MB: 20.000 vértices ocupan unos 0,5 MB.
const val MAX_VERTICES = 20_000

/** Quita vértices que casi no cambian la forma (Douglas-Peucker), subiendo la tolerancia hasta que quepan en [max]. */
fun simplify(pts: List<LatLng>, max: Int): List<LatLng> {
    var tolerance = 1.0
    var out = pts
    while (out.size > max) { out = simplifyBy(pts, tolerance); tolerance *= 1.6 }
    return out
}

private fun simplifyBy(pts: List<LatLng>, tolerance: Double): List<LatLng> {
    val (mLat, mLng) = metersPerDegree(pts[0].lat)
    fun x(i: Int) = (pts[i].lng - pts[0].lng) * mLng
    fun y(i: Int) = (pts[i].lat - pts[0].lat) * mLat
    val keep = BooleanArray(pts.size)
    keep[0] = true; keep[pts.size - 1] = true
    val stack = arrayListOf(0 to pts.size - 1)
    while (stack.isNotEmpty()) {
        val (a, b) = stack.removeAt(stack.size - 1)
        val dx = x(b) - x(a); val dy = y(b) - y(a)
        val len2 = dx * dx + dy * dy
        var far = -1; var worst = tolerance
        for (i in a + 1 until b) {
            val t = if (len2 == 0.0) 0.0 else (((x(i) - x(a)) * dx + (y(i) - y(a)) * dy) / len2).coerceIn(0.0, 1.0)
            val d = hypot(x(a) + t * dx - x(i), y(a) + t * dy - y(i))
            if (d > worst) { worst = d; far = i }
        }
        if (far > 0) { keep[far] = true; stack += a to far; stack += far to b }
    }
    return pts.filterIndexed { i, _ -> keep[i] }
}

// ---------- Ruta grabada ----------

/** Va armando una ruta con las lecturas del GPS y descarta las que no son movimiento real. */
class Track {
    val pts = ArrayList<LatLng>()
    var meters = 0.0; private set
    var maxSpeed = 0.0; private set
    var start = 0L; private set
    var end = 0L; private set
    private var lowest = Double.MAX_VALUE
    private var highest = -Double.MAX_VALUE
    /** Última lectura creíble, se haya movido o no. */
    private var lastGood = 0L

    val seconds get() = (end - start) / 1000
    val averageSpeed get() = if (end > start) meters / ((end - start) / 1000.0) else 0.0
    val climb get() = if (highest >= lowest) highest - lowest else 0.0

    fun add(p: LatLng, acc: Double, alt: Double?, speed: Double, time: Long): Boolean {
        if (acc <= 0 || acc > 25) return false
        val last = pts.lastOrNull()
        if (last == null) start = time
        end = time
        if (last != null) {
            val d = distance(last, p)
            // Parado, el GPS se pasea unos metros: sin este mínimo la ruta sumaría distancia sola.
            if (d < if (speed < 0.5) max(15.0, acc * 2) else max(4.0, acc / 2)) { lastGood = time; return false }
            // Más de 250 km/h es un salto del GPS, no un viaje.
            if (d / max(1.0, (time - lastGood) / 1000.0) > 70) return false
            meters += d
        }
        lastGood = time
        pts += p
        if (speed < 70) maxSpeed = max(maxSpeed, speed)
        if (alt != null) { lowest = min(lowest, alt); highest = max(highest, alt) }
        return true
    }

    fun stats(): Map<String, String> = linkedMapOf(
        "Duración" to formatDuration(seconds), "Velocidad media" to formatSpeed(averageSpeed),
        "Velocidad máxima" to formatSpeed(maxSpeed), "Variación de altura" to "%.0f m".format(ES, climb)
    )
}

fun formatDuration(s: Long) = "%d:%02d:%02d".format(ES, s / 3600, s / 60 % 60, s % 60)
fun formatSpeed(ms: Double) = "%.1f km/h".format(ES, ms * 3.6)
