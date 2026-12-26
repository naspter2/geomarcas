package co.diro.geomarcas

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import kotlin.math.*

class MapView(ctx: Context) : View(ctx) {
    var onMove: () -> Unit = {}
    var onTap: (Item?) -> Unit = {}
    var onHold: (LatLng) -> Unit = {}

    var layer = LAYERS[0]
        set(v) { field = v; invalidate() }
    /** Mapa del celular que se usa donde el elegido no tenga nada guardado ni señal. */
    var fallback: Source? = null
        set(v) { field = v; invalidate() }
    var offline: Boolean
        get() = tiles.offline
        set(v) { tiles.offline = v; invalidate() }
    var items: List<Item> = emptyList()
        set(v) { field = v; invalidate() }
    var selected: String? = null
        set(v) { field = v; invalidate() }
    /** Figura que se está midiendo. */
    var draft: Item? = null
        set(v) { field = v; invalidate() }
    var me: LatLng? = null
    var meError = 0.0

    private var cx = 0.5
    private var cy = 0.5
    var zoom = 5.0
        private set

    val center get() = LatLng(yToLat(cy), xToLng(cx))

    private val density = resources.displayMetrics.density
    // Mosaicos algo más grandes que su tamaño real: equilibrio entre nitidez y letras legibles.
    private val tilePx = 256 * max(1f, density * 0.6f).toDouble()
    private val worldPx get() = tilePx * 2.0.pow(zoom)
    private val metersPerPx get() = 40_075_016.686 * cos(Math.toRadians(yToLat(cy))) / worldPx

    private val tiles = Tiles(ctx) { invalidate() }
    private val pins = HashMap<String, Bitmap>()
    private val room = Room()
    private val texts = ArrayList<Triple<String, Float, Float>>()
    private val pinned = ArrayList<Item>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * resources.displayMetrics.scaledDensity; textAlign = Paint.Align.CENTER }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dst = Rect()
    private val path = Path()
    private fun d(v: Number) = v.toFloat() * density

    private fun sx(x: Double) = ((x - cx) * worldPx + width / 2.0).toFloat()
    private fun sy(y: Double) = ((y - cy) * worldPx + height / 2.0).toFloat()

    init { contentDescription = "Mapa" }

    // ---------- Cámara ----------

    fun jumpTo(p: LatLng, z: Double = zoom) { set(lngToX(p.lng), latToY(p.lat), z) }

    fun flyTo(p: LatLng, z: Double = zoom) {
        scroller.forceFinished(true)
        val (x0, y0, z0) = Triple(cx, cy, zoom)
        val x1 = lngToX(p.lng); val y1 = latToY(p.lat)
        // Si queda a más de tres pantallas, salta: animarlo solo descargaría mapas de paso.
        if (max(abs(x1 - x0), abs(y1 - y0)) * worldPx > 3 * max(width, height)) return set(x1, y1, z)
        ValueAnimator.ofFloat(0f, 1f).setDuration(300).apply {
            interpolator = DecelerateInterpolator()
            addUpdateListener { val t = it.animatedValue as Float; set(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, z0 + (z - z0) * t) }
        }.start()
    }

    fun zoomBy(dz: Double) = flyTo(center, (zoom + dz).coerceIn(2.0, MAX_ZOOM))

    fun fit(pts: List<LatLng>, radius: Double = 0.0) {
        if (pts.isEmpty()) return
        val all = if (radius > 0) circlePoints(pts[0], radius, 8) else pts
        val xs = all.map { lngToX(it.lng) }; val ys = all.map { latToY(it.lat) }
        val span = max((xs.max() - xs.min()) / max(1, width), (ys.max() - ys.min()) / max(1, height)) * 1.3
        val z = if (span == 0.0) max(zoom, 17.0) else ln(1 / (span * tilePx)) / ln(2.0)
        flyTo(LatLng(yToLat((ys.max() + ys.min()) / 2), xToLng((xs.max() + xs.min()) / 2)), z.coerceIn(2.0, 18.5))
    }

    private fun set(x: Double, y: Double, z: Double) {
        cx = x - floor(x); cy = y.coerceIn(0.0, 1.0); zoom = z.coerceIn(2.0, MAX_ZOOM)
        invalidate(); onMove()
    }

    // ---------- Gestos ----------

    private val scroller = OverScroller(ctx)
    private var flingX = 0
    private var flingY = 0

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        set(cx + (scroller.currX - flingX) / worldPx, cy + (scroller.currY - flingY) / worldPx, zoom)
        flingX = scroller.currX; flingY = scroller.currY
    }

    private val scale = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean { zoomAt(ln(g.scaleFactor.toDouble()) / ln(2.0), g.focusX, g.focusY); return true }
    })

    /** Acerca o aleja dejando quieto el punto bajo los dedos. */
    private fun zoomAt(dz: Double, fx: Float, fy: Float) {
        val x = cx + (fx - width / 2.0) / worldPx
        val y = cy + (fy - height / 2.0) / worldPx
        val z = (zoom + dz).coerceIn(2.0, MAX_ZOOM)
        val w = tilePx * 2.0.pow(z)
        set(x - (fx - width / 2.0) / w, y - (fy - height / 2.0) / w, z)
    }

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); return true }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean { set(cx + dx / worldPx, cy + dy / worldPx, zoom); return true }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            flingX = 0; flingY = 0
            scroller.fling(0, 0, -vx.toInt(), -vy.toInt(), -50_000, 50_000, -50_000, 50_000)
            invalidate()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean { zoomAt(1.0, e.x, e.y); return true }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { performClick(); onTap(hit(e.x, e.y)); return true }
        override fun onLongPress(e: MotionEvent) {
            if (!scale.isInProgress) onHold(LatLng(yToLat(cy + (e.y - height / 2.0) / worldPx), xToLng(cx + (e.x - width / 2.0) / worldPx)))
        }
    })

    override fun performClick() = super.performClick()

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scale.onTouchEvent(e)
        gestures.onTouchEvent(e)
        return true
    }

    private fun hit(x: Float, y: Float): Item? {
        items.filter { it.type == Type.POINT }.map { it to hypot(sx(it.world[0]) - x, sy(it.world[1]) - d(20) - y) }
            .minByOrNull { it.second }?.let { if (it.second < d(26)) return it.first }
        val here = LatLng(yToLat(cy + (y - height / 2.0) / worldPx), xToLng(cx + (x - width / 2.0) / worldPx))
        return items.filter { it.type != Type.POINT }.filter { it ->
            val n = it.pts.size
            when (it.type) {
                Type.CIRCLE -> distance(it.pts[0], here) <= it.radius
                else -> {
                    val last = if (it.type == Type.POLYGON) n else n - 1
                    (0 until last).any { i -> distanceTo(segment(it, i, (i + 1) % n), x, y) < d(14) } || it.type == Type.POLYGON && inside(it, x, y)
                }
            }
        }.minByOrNull { it.area }
    }

    private fun inside(it: Item, x: Float, y: Float): Boolean {
        var odd = false
        var j = it.pts.size - 1
        for (i in it.pts.indices) {
            val yi = sy(it.world[i * 2 + 1]); val yj = sy(it.world[j * 2 + 1])
            val xi = sx(it.world[i * 2]); val xj = sx(it.world[j * 2])
            if (yi > y != yj > y && x < (xj - xi) * (y - yi) / (yj - yi) + xi) odd = !odd
            j = i
        }
        return odd
    }

    // ---------- Dibujo ----------

    override fun onDraw(c: Canvas) {
        c.drawColor(context.getColor(R.color.ground))
        layer.sources.forEachIndexed { i, s -> drawTiles(c, s, if (i == 0) fallback?.takeIf { it !== s } else null) }
        items.forEach { if (it.type != Type.POINT) drawShape(c, it, it.id == selected) }
        if (!clean) drawMe(c)
        drawPoints(c)
        drawTrack(c)
        draft?.let { drawDraft(c, it) }
        drawLabels(c)
        if (!clean && selected == null) drawCrosshair(c) // con algo elegido, la mira solo estorba
        drawScale(c)
    }

    private fun drawTiles(c: Canvas, s: Source, spare: Source?) {
        val z = floor(zoom + 0.35).toInt().coerceIn(0, s.maxZoom)
        val n = 1 shl z
        val size = tilePx * 2.0.pow(zoom - z)
        val x0 = cx * n - width / 2.0 / size
        val y0 = cy * n - height / 2.0 / size
        for (ty in max(0, floor(y0).toInt())..min(n - 1, floor(y0 + height / size).toInt()))
            for (tx in floor(x0).toInt()..floor(x0 + width / size).toInt()) {
                dst.set(((tx - x0) * size).roundToInt(), ((ty - y0) * size).roundToInt(), ((tx + 1 - x0) * size).roundToInt(), ((ty + 1 - y0) * size).roundToInt())
                val x = (tx % n + n) % n
                if (!drawTile(c, s, z, x, ty, if (spare == null) 7 else 3) && spare != null) drawTile(c, spare, z, x, ty, 7)
            }
    }

    /** Si falta el mosaico, amplía el pedazo que le toca de uno hasta [levels] niveles más lejano. Devuelve false si no hay nada que mostrar ni en camino. */
    private fun drawTile(c: Canvas, s: Source, z: Int, x: Int, y: Int, levels: Int): Boolean {
        var pending = false
        for (up in 0..min(z, levels)) {
            val b = tiles.cached(s, z - up, x shr up, y shr up)
            if (b != null) {
                val part = b.width shr up
                if (part == 0) return true
                val ox = (x and (1 shl up) - 1) * part; val oy = (y and (1 shl up) - 1) * part
                src.set(ox, oy, ox + part, oy + part)
                c.drawBitmap(b, src, dst, bitmapPaint)
                return true
            }
            if (!pending) pending = tiles.request(s, z - up, x shr up, y shr up)
        }
        return pending
    }

    // shortcut: el trazo se dibuja completo aunque se salga de la pantalla; con figuras de miles de km a zoom máximo habría que recortarlo.
    private fun drawShape(c: Canvas, it: Item, active: Boolean) {
        fill.color = it.color; fill.alpha = if (active) 90 else 55
        stroke.color = it.color; stroke.strokeWidth = d(if (active) 5 else 3)
        if (it.type == Type.CIRCLE) {
            val r = (it.radius / (40_075_016.686 * cos(Math.toRadians(it.pts[0].lat))) * worldPx).toFloat()
            c.drawCircle(sx(it.world[0]), sy(it.world[1]), r, fill)
            c.drawCircle(sx(it.world[0]), sy(it.world[1]), r, stroke)
            return
        }
        path.rewind()
        for (i in it.pts.indices) if (i == 0) path.moveTo(sx(it.world[0]), sy(it.world[1])) else path.lineTo(sx(it.world[i * 2]), sy(it.world[i * 2 + 1]))
        if (it.type == Type.POLYGON) { path.close(); c.drawPath(path, fill) }
        c.drawPath(path, stroke)
    }

    /** Nombres y distancias; lo demás sale al tocar. El letrero que no cabe sin tapar otro aparece al acercar el mapa. */
    private fun drawLabels(c: Canvas) {
        val chosen = items.firstOrNull { it.id == selected }
        // Las cortas primero: son las que tienen menos lugares donde escribir.
        val lines = items.filter { it.type == Type.LINE }.sortedWith(compareBy({ it !== chosen }, { it.length }))
        lines.forEach { if (it.pts.size <= 60) for (i in 1 until it.pts.size) room.lines += segment(it, i - 1, i) }
        // Debajo de los botones no se lee nada.
        if (!clean) (parent as? ViewGroup)?.let { p -> for (i in 0 until p.childCount) p.getChildAt(i).let { if (it !== this && it.visibility == VISIBLE) room.add(it.x + it.width / 2f, it.y + it.height / 2f, it.width.toFloat(), it.height.toFloat()) } }
        if (chosen?.type == Type.POINT) pointLabel(chosen)
        draft?.let(::spanLabels)
        if (pinned.size <= 150) pinned.forEach { if (it !== chosen) pointLabel(it) }
        lines.forEach(::lineLabel)
        lines.forEach { if (it.pts.size > 2 && !it.isRoute) spanLabels(it) } // en una ruta grabada, los tramos son solo lecturas del GPS
        if (chosen?.type == Type.POLYGON) spanLabels(chosen)
        texts.forEach { (t, x, y) -> drawLabel(c, t, x, y) }
        texts.clear(); room.clear(); pinned.clear()
    }

    /** Escribe la primera versión que quepa en un lugar libre. Con [overLines] puede quedar encima de una línea, pero nunca de otro letrero. */
    private fun put(options: List<List<String>>, overLines: Boolean, spots: (w: Float, h: Float) -> List<Pair<Float, Float>>) {
        for (over in if (overLines) listOf(false, true) else listOf(false)) for (o in options) {
            val w = o.maxOf { label.measureText(it) } + d(6); val h = o.size * d(16)
            val inside = spots(w, h).filter { (x, y) -> x > w / 2 && x < width - w / 2 && y > h / 2 && y < height - h / 2 }
            val (x, y) = room.place(inside, w, h, over) ?: continue
            o.forEachIndexed { i, t -> texts += Triple(t, x, y - h / 2 + d(16) * (i + 1) - d(4)) }
            return
        }
    }

    /** Al lado de estos segmentos, y no más cerca de otra línea: se leería como si fuera de esa. */
    private fun beside(own: List<FloatArray>) = { w: Float, h: Float ->
        own.flatMap { s ->
            (besideLine(s[0], s[1], s[2], s[3], w, h, d(4)) + besideLine(s[0], s[1], s[2], s[3], w, h, d(18)))
                .filter { (x, y) -> val near = distanceTo(s, x, y) - d(8); room.lines.none { distanceTo(it, x, y) < near && own.none { o -> o.contentEquals(it) } } }
        }
    }

    private fun cut(s: String) = if (s.length > 24) s.take(23) + "…" else s

    /** "Poste 1", y debajo el MT si tiene transformador. */
    private fun pointLabel(it: Item) {
        val name = it.title.ifBlank { null }?.let(::cut); val mt = it.fields[TRANSFORMER_MT]?.let { cut("MT $it") }
        val x = sx(it.world[0]); val y = sy(it.world[1]); val pin = pin(it.color, it.icon, it.id == selected)
        put(listOf(listOfNotNull(name, mt), listOfNotNull(name ?: mt)).filter { it.isNotEmpty() }.distinct(), overLines = true) { w, h ->
            // Primero encima del pin: las líneas salen de la punta y abajo se necesita el espacio.
            val side = w / 2 + pin.width * 0.42f; val mid = y - pin.height * 0.45f
            listOf(x to y - pin.height * 0.96f - h / 2, x to y + h / 2 + d(5), x + side to mid, x - side to mid)
        }
    }

    private fun segment(it: Item, i: Int, j: Int) = floatArrayOf(sx(it.world[i * 2]), sy(it.world[i * 2 + 1]), sx(it.world[j * 2]), sy(it.world[j * 2 + 1]))
    private fun size(s: FloatArray) = hypot(s[2] - s[0], s[3] - s[1])

    /** Distancia de cada tramo. */
    private fun spanLabels(it: Item) {
        val n = it.pts.size
        if (it.type == Type.POINT || it.type == Type.CIRCLE || n > 60) return
        for (i in 0 until if (it.type == Type.POLYGON && n > 2) n else n - 1) {
            val j = (i + 1) % n
            val s = segment(it, i, j); val t = formatLength(distance(it.pts[i], it.pts[j]))
            // Si el tramo es toda la línea, o hay un tramo parcial encima, esa distancia ya está escrita.
            val x = (s[0] + s[2]) / 2; val y = (s[1] + s[3]) / 2
            if (size(s) > d(30) && texts.none { (o, a, b) -> o.endsWith(t) && hypot(a - x, b - y) < d(80) }) put(listOf(listOf(t)), false, beside(listOf(s)))
        }
    }

    /** "Tramo 1 · 44,5 m" junto a los segmentos más largos que se vean, en dos renglones si no cabe en uno. */
    private fun lineLabel(it: Item) {
        val step = max(1, it.pts.size / 200) // en una ruta de miles de puntos basta con mirar algunos
        val seen = (0 until it.pts.size - step step step).map { i -> segment(it, i, i + step) }
            .filter { (x1, y1, x2, y2) -> (x1 + x2) / 2 in 0f..width.toFloat() && (y1 + y2) / 2 in 0f..height.toFloat() }
        if (seen.isEmpty() || it.id != selected && seen.sumOf { size(it).toDouble() } < d(24)) return
        val name = cut(it.name); val length = formatLength(it.length)
        put(listOf(listOf("$name · $length"), listOf(name, length)), false, beside(seen.sortedByDescending(::size).take(5)))
    }

    private fun drawPoints(c: Canvas) {
        val m = d(60)
        val visible = items.filter { it.type == Type.POINT && sx(it.world[0]) in -m..width + m && sy(it.world[1]) in -m..height + m }
            .sortedWith(compareBy({ it.id == selected }, { it.world[1] }))
        for (it in visible) {
            val x = sx(it.world[0]); val y = sy(it.world[1])
            if (visible.size > 400 && it.id != selected) {
                fill.color = it.color; c.drawCircle(x, y, d(5), fill)
                continue
            }
            val big = it.id == selected
            val b = pin(it.color, it.icon, big)
            c.drawBitmap(b, x - b.width / 2f, y - b.height, null)
            room.add(x, y - b.height / 2f, b.width * 0.8f, b.height * 0.9f); pinned += it
        }
    }

    private fun drawLabel(c: Canvas, t: String, x: Float, y: Float) {
        label.style = Paint.Style.STROKE; label.strokeWidth = d(3); label.color = 0xF2FFFFFF.toInt(); c.drawText(t, x, y, label)
        label.style = Paint.Style.FILL; label.color = 0xFF16202B.toInt(); c.drawText(t, x, y, label)
    }

    private fun pin(color: Int, icon: String, big: Boolean) = pins.getOrPut("$color$icon$big") { Icons.pin(color, icon, d(if (big) 46 else 34), density) }

    private fun drawTrack(c: Canvas) {
        val t = Recorder.track ?: return
        path.rewind()
        t.pts.forEachIndexed { i, p -> val x = sx(lngToX(p.lng)); val y = sy(latToY(p.lat)); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        stroke.color = COLORS[1]; stroke.strokeWidth = d(4); c.drawPath(path, stroke)
    }

    /** Imagen de lo que se ve en pantalla, sin la mira. */
    fun snapshot(): Bitmap {
        val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        clean = true; draw(Canvas(b)); clean = false
        return b
    }
    private var clean = false

    private fun drawDraft(c: Canvas, it: Item) {
        // El trazo punteado va del último vértice a la mira: muestra lo que se agregaría.
        val live = if (it.type == Type.CIRCLE) it.copy(radius = distance(it.pts[0], center)) else it
        drawShape(c, live, true)
        val x = sx(it.world[it.world.size - 2]); val y = sy(it.world.last())
        stroke.strokeWidth = d(2); stroke.pathEffect = DashPathEffect(floatArrayOf(d(7), d(6)), 0f)
        path.rewind(); path.moveTo(x, y); path.lineTo(width / 2f, height / 2f); c.drawPath(path, stroke)
        stroke.pathEffect = null
        for (i in it.pts.indices) {
            fill.color = -1; c.drawCircle(sx(it.world[i * 2]), sy(it.world[i * 2 + 1]), d(6), fill)
            fill.color = it.color; c.drawCircle(sx(it.world[i * 2]), sy(it.world[i * 2 + 1]), d(4), fill)
        }
    }

    private fun drawMe(c: Canvas) {
        val p = me ?: return
        val x = sx(lngToX(p.lng)); val y = sy(latToY(p.lat))
        fill.color = 0x332457C5; c.drawCircle(x, y, (meError / metersPerPx).toFloat(), fill)
        fill.color = -1; c.drawCircle(x, y, d(9), fill)
        fill.color = 0xFF2457C5.toInt(); c.drawCircle(x, y, d(6.5), fill)
    }

    private fun drawCrosshair(c: Canvas) {
        val x = width / 2f; val y = height / 2f
        for ((color, w) in listOf(-1 to 4f, 0xFF16202B.toInt() to 1.6f)) {
            stroke.color = color; stroke.strokeWidth = d(w)
            for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) c.drawLine(x + dx * d(5), y + dy * d(5), x + dx * d(18), y + dy * d(18), stroke)
        }
        fill.color = 0xFF16202B.toInt(); c.drawCircle(x, y, d(1.4), fill)
    }

    private fun drawScale(c: Canvas) {
        val maxM = metersPerPx * d(110)
        val unit = 10.0.pow(floor(log10(maxM)))
        val m = unit * when { maxM >= 5 * unit -> 5; maxM >= 2 * unit -> 2; else -> 1 }
        val w = (m / metersPerPx).toFloat()
        val x = d(12); val y = height - d(12)
        for ((color, sw) in listOf(-1 to 5f, 0xFF16202B.toInt() to 2f)) {
            stroke.color = color; stroke.strokeWidth = d(sw)
            c.drawLine(x, y, x + w, y, stroke); c.drawLine(x, y - d(5), x, y, stroke); c.drawLine(x + w, y - d(5), x + w, y, stroke)
        }
        drawLabel(c, if (m >= 1000) "%.0f km".format(ES, m / 1000) else if (m >= 1) "%.0f m".format(ES, m) else "%.1f m".format(ES, m), x + w / 2, y - d(8))
        val credit = (if (offline) "Solo mapas guardados · " else "") + layer.credit + if (fallback != null && "OpenStreetMap" !in layer.credit) " · © OpenStreetMap" else ""
        label.textAlign = Paint.Align.RIGHT; val size = label.textSize; label.textSize = d(10)
        label.style = Paint.Style.STROKE; label.strokeWidth = d(3); label.color = 0xF2FFFFFF.toInt(); c.drawText(credit, width - d(8), height - d(8), label)
        label.style = Paint.Style.FILL; label.color = 0xFF16202B.toInt(); c.drawText(credit, width - d(8), height - d(8), label)
        label.textAlign = Paint.Align.CENTER; label.textSize = size
    }

    companion object { const val MAX_ZOOM = 21.0 }
}
