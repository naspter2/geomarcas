package co.diro.geomarcas

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.Vibrator
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.concurrent.thread

private const val REQ_EDIT = 1
private const val REQ_LIST = 2
private const val REQ_SETTINGS = 3
private const val REQ_MAP_FILE = 4

class MainActivity : Activity(), LocationListener {
    private enum class Mode { IDLE, ITEM, MEASURE, CAPTURE, FOLDER }

    private lateinit var map: MapView
    private lateinit var panel: LinearLayout
    private lateinit var search: EditText
    private lateinit var searchBar: View
    private var layers = LAYERS
    private var routeLine: TextView? = null
    private lateinit var livePill: TextView
    private var syncedAt = 0L
    private var syncing = false
    private var online = true
    private lateinit var gps: LocationManager
    private var mode = Mode.IDLE
    private var last: Location? = null
    private val firstRun = Store.camera.isEmpty()
    private val clock = Handler(Looper.getMainLooper())

    // Textos que se actualizan solos mientras el panel está abierto.
    private var gpsLine: TextView? = null
    private var centerLine: TextView? = null
    private var measureLine: TextView? = null

    private var draftType = Type.LINE
    private val draftPts = ArrayList<LatLng>()

    private val fixes = ArrayList<Fix>()
    /** Qué hacer con el punto cuando termina la captura. */
    private var onCaptured: (Precise) -> Unit = {}
    /** A qué panel volver si se cancela. */
    private var onCaptureCancelled: () -> Unit = {}
    private var captureView: CaptureView? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        gps = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        map = MapView(this).apply {
            onMove = { centerLine?.text = centerText(); updateMeasure() }
            onTap = { tapped -> search.hideKeyboard(); search.clearFocus(); when {
                mode == Mode.MEASURE -> if (tapped?.type == Type.POINT) addVertex(tapped.pts[0])
                mode == Mode.CAPTURE -> Unit
                tapped != null -> showItem(tapped)
                mode == Mode.ITEM || mode == Mode.FOLDER -> showIdle()
            } }
            onHold = { if (mode == Mode.IDLE || mode == Mode.ITEM) edit(newItem(Type.POINT, listOf(it))) }
        }
        val cam = Store.camera.split(' ').mapNotNull { it.toDoubleOrNull() }
        if (cam.size == 3) map.jumpTo(LatLng(cam[0], cam[1]), cam[2]) else map.jumpTo(LatLng(5.5, -74.0), 5.5) // Colombia

        search = input("Lugar, punto o coordenadas", type = InputType.TYPE_CLASS_TEXT).apply {
            background = null; imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { v, _, _ -> v.hideKeyboard(); v.clearFocus(); find(text.toString().trim()); true }
        }
        searchBar = row(
            iconButton(R.drawable.ic_lista, "Lista de puntos") { startActivityForResult(Intent(this, ListActivity::class.java), REQ_LIST) },
            search.apply { layoutParams = lp(0, WRAP, 1f) },
            iconButton(R.drawable.ic_ajustes, "Ajustes") { startActivityForResult(Intent(this, SettingsActivity::class.java), REQ_SETTINGS) }
        ).apply { background = box(R.color.panel, 12); elevation = dp(3).toFloat(); isFocusableInTouchMode = true }

        fun tool(icon: Int, label: String, action: () -> Unit) = iconButton(icon, label) { action() }.apply {
            background = pressable(box(R.color.panel, 12), 12); elevation = dp(3).toFloat(); layoutParams = lp(48, 48, t = 8)
        }
        val tools = column(
            tool(R.drawable.ic_capas, "Cambiar mapa", ::pickLayer), tool(R.drawable.ic_ubicar, "Ir a mi ubicación", ::goToMe),
            tool(R.drawable.ic_mas, "Acercar") { map.zoomBy(1.0) }, tool(R.drawable.ic_menos, "Alejar") { map.zoomBy(-1.0) }
        ).apply { clipToPadding = false; clipChildren = false }

        livePill = text("", 14f, bold = true).apply {
            background = pressable(box(R.color.panel, 18), 18); elevation = dp(3).toFloat()
            gravity = Gravity.CENTER_VERTICAL; minHeight = dp(36); maxLines = 2; setPadding(dp(14), dp(6), dp(14), dp(6))
            setOnClickListener { Store.news?.let { n -> Store[n.id] }?.let(::focus) }
        }

        val stage = FrameLayout(this).apply {
            addView(map)
            addView(searchBar, at(MATCH, WRAP, Gravity.TOP, 10))
            addView(livePill, at(WRAP, WRAP, Gravity.TOP or Gravity.START, 10).apply { topMargin = dp(70); rightMargin = dp(70) })
            addView(tools, at(WRAP, WRAP, Gravity.TOP or Gravity.END, 10).apply { topMargin = dp(66) })
        }
        panel = column().apply { setPadding(dp(14), dp(12), dp(14), dp(14)) }
        setContentView(column(stage.apply { layoutParams = lp(MATCH, 0, 1f) }, panel))

        loadLayers()
        refresh()
        val saved = state?.getString("medida")
        if (saved != null) { draftType = typeOf(state.getString("tipo")!!); draftPts += decodePts(saved); showMeasure() } else showIdle()

        if (!hasPrecise()) askPermission()
        Recorder.unsaved(this)?.let { t ->
            AlertDialog.Builder(this).setTitle("Hay una ruta sin guardar").setMessage("La grabación se interrumpió con ${formatLength(t.meters)} y ${formatDuration(t.seconds)}.")
                .setPositiveButton("Guardarla") { _, _ -> editRoute(t) }.setNegativeButton("Descartar") { _, _ -> Recorder.forget(this) }.setCancelable(false).show()
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        if (mode == Mode.MEASURE) { out.putString("medida", encodePts(draftPts)); out.putString("tipo", draftType.key) }
    }

    override fun onResume() {
        super.onResume()
        startGps()
        clock.post(tick)
        Store.onRemote = {
            refresh(); updateLive()
            // Si cambió el punto que está abierto, se muestra la versión nueva: editar la vieja borraría la corrección.
            if (mode == Mode.IDLE) showIdle() else if (mode == Mode.FOLDER) showFolder() else if (mode == Mode.ITEM) map.selected?.let { Store[it] }.let { if (it == null) showIdle() else if (it != shown) showItem(it) }
        }
        updateLive()
        Recorder.onUpdate = { map.invalidate() }
    }

    override fun onPause() {
        super.onPause()
        gps.removeUpdates(this)
        clock.removeCallbacks(tick)
        Store.onRemote = {}; Recorder.onUpdate = {}
        map.center.let { Store.camera = "${it.lat} ${it.lng} ${map.zoom}" }
        if (mode == Mode.CAPTURE) { toast("Medición cancelada: la app dejó de estar en pantalla"); onCaptureCancelled() }
    }

    override fun onBackPressed() {
        when (mode) {
            Mode.IDLE -> super.onBackPressed()
            Mode.MEASURE -> if (draftPts.size > 1) confirm("¿Descartar la medida?", "Se pierden los ${draftPts.size} puntos marcados.", "Descartar", ::showIdle) else showIdle()
            Mode.CAPTURE -> onCaptureCancelled()
            Mode.ITEM, Mode.FOLDER -> showIdle()
        }
    }

    // ---------- En vivo ----------

    /** Con el mapa abierto: lo guardado sube enseguida y lo del equipo llega cada 30 segundos. */
    private fun syncIfDue() {
        if (syncing || Store.url.isBlank() || SystemClock.elapsedRealtime() - syncedAt < 30_000) return
        syncedAt = SystemClock.elapsedRealtime()
        if (!Store.team && Store.pendingCount() == 0) return
        syncing = true
        thread {
            val r = Sync.run()
            runOnUiThread { syncing = false; online = r.ok; updateLive(); if (mode == Mode.IDLE) showIdle() }
        }
    }
    private fun syncNow() { syncedAt = -30_000 }

    private fun updateLive() {
        livePill.visibility = if (Store.team && Store.url.isNotBlank() && searchBar.visibility == View.VISIBLE) View.VISIBLE else View.GONE
        val n = Store.news
        livePill.setTextColor(getColor(if (online) R.color.good else R.color.bad))
        livePill.text = "●  " + when {
            !online -> "Sin conexión con la hoja"
            n == null -> "En vivo"
            n.author.isBlank() || n.author == Store.user -> "${n.name} · corregido ${formatDate(n.updated).substring(11, 16)}"
            else -> "${n.name} · ${n.author} ${formatDate(n.updated).substring(11, 16)}"
        }
    }

    private fun refresh() {
        val shown = Store.items.groupBy { it.folder }.values.filter { Store.isShown(it[0]) }
        map.items = shown.flatten()
    }

    // ---------- GPS ----------

    private fun hasPrecise() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun askPermission() = requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, results: IntArray) {
        if (hasPrecise()) startGps()
        else if (results.isNotEmpty()) AlertDialog.Builder(this).setTitle("Falta la ubicación precisa")
            .setMessage("Sin el permiso de ubicación «precisa», Android entrega una zona aproximada de unos kilómetros y los puntos no sirven. Actívalo en Permisos > Ubicación > Usar ubicación precisa.")
            .setPositiveButton("Abrir permisos") { _, _ -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            .setNegativeButton("Ahora no", null).show()
        updateGpsLine()
    }

    private fun startGps() {
        if (!hasPrecise()) return
        if (LocationManager.GPS_PROVIDER !in gps.allProviders) return
        // Solo satélites: la ubicación mezclada con WiFi y antenas puede saltar decenas de metros sin avisar.
        gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
        if (last == null) gps.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { map.me = LatLng(it.latitude, it.longitude); map.meError = it.accuracy.toDouble(); map.invalidate() }
    }

    private val tick = object : Runnable {
        override fun run() {
            updateGpsLine(); updateRoute(); syncIfDue()
            ColombiaMap.progress(this@MainActivity, ::downloadEnded)
            if (fixes.isNotEmpty() && ageSeconds() > 4) captureView?.hint?.text = "Se perdió la señal del GPS. Espera quieto o busca cielo abierto."
            clock.postDelayed(this, 1000)
        }
    }

    private fun ageSeconds() = last?.let { (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000_000 } ?: Long.MAX_VALUE

    override fun onLocationChanged(l: Location) {
        val first = last == null
        last = l
        map.me = LatLng(l.latitude, l.longitude); map.meError = l.accuracy.toDouble(); map.invalidate()
        if (first && firstRun) map.flyTo(map.me!!, 17.0)
        if (mode == Mode.CAPTURE && !l.isFromMockProvider && l.hasAccuracy()) {
            fixes += Fix(l.latitude, l.longitude, l.accuracy.toDouble(), if (l.hasAltitude()) l.altitude else null, if (l.hasSpeed()) l.speed.toDouble() else 0.0)
            updateCapture()
        }
        updateGpsLine()
    }

    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = updateGpsLine()
    override fun onProviderDisabled(provider: String) = updateGpsLine()

    private fun updateGpsLine() {
        val v = gpsLine ?: return
        val l = last
        val (s, color) = when {
            !hasPrecise() -> "Falta el permiso de ubicación precisa. Toca aquí" to R.color.bad
            !gps.isProviderEnabled(LocationManager.GPS_PROVIDER) -> "El GPS está apagado. Toca aquí para encenderlo" to R.color.bad
            l == null || ageSeconds() > 10 -> "Buscando satélites. Sal a cielo abierto…" to R.color.muted
            l.isFromMockProvider -> "Ubicación simulada por otra app: no se usa para medir" to R.color.bad
            else -> {
                val sats = l.extras?.getInt("satellites") ?: 0
                "GPS ${meters(l.accuracy.toDouble())} · ${qualityWord(l.accuracy.toDouble())}" + (if (sats > 0) " · $sats satélites" else "") to qualityColor(l.accuracy.toDouble())
            }
        }
        v.text = "●  $s"
        v.setTextColor(getColor(color))
    }

    private fun gpsTapped() {
        if (!hasPrecise()) askPermission()
        else if (!gps.isProviderEnabled(LocationManager.GPS_PROVIDER)) startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
    }

    private fun gpsReady(): Boolean {
        val ok = hasPrecise() && gps.isProviderEnabled(LocationManager.GPS_PROVIDER)
        if (!ok) gpsTapped()
        return ok
    }

    private fun goToMe() {
        if (!gpsReady()) return
        map.me?.let { map.flyTo(it, maxOf(map.zoom, 17.5)) } ?: toast("Todavía no hay señal de GPS")
    }

    // ---------- Paneles ----------

    private fun open(m: Mode, vararg views: View) {
        mode = m
        gpsLine = null; centerLine = null; measureLine = null; captureView = null; routeLine = null
        // Midiendo o capturando no se puede salir a la lista: se perdería lo que va.
        searchBar.visibility = if (m == Mode.IDLE || m == Mode.ITEM || m == Mode.FOLDER) View.VISIBLE else View.GONE
        updateLive()
        if (m != Mode.ITEM) map.selected = null
        if (m != Mode.MEASURE) map.draft = null
        if (m == Mode.CAPTURE) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        panel.removeAllViews()
        views.forEach(panel::addView)
    }

    private fun gpsStatus() = text("", 14f, bold = true).apply {
        minHeight = dp(32); gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { gpsTapped() }
    }

    private fun centerText() = "Mira: " + formatCoords(map.center, Store.format)

    // ---------- Carpetas ----------

    private fun folderName(f: String) = when (f) { Store.ALL -> "Todas las carpetas"; "" -> "Recorrido sin guardar"; else -> f.replace("/", " / ") }

    /** Siempre visible: dice en qué recorrido se está trabajando. */
    private fun folderBar() = row(
        ImageView(this).apply { setImageDrawable(icon(R.drawable.ic_carpeta, R.color.accent, 22)); layoutParams = lp(22, 22, r = 10) },
        text("${folderName(Store.openFolder)} · ${map.items.size}", 15f, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE; layoutParams = lp(0, WRAP, 1f) },
        text("Carpetas", 14f, R.color.accent, bold = true)
    ).apply {
        background = pressable(box(R.color.ground, 10), 10); minimumHeight = dp(44); setPadding(dp(12), 0, dp(12), 0)
        contentDescription = "Carpeta abierta: ${folderName(Store.openFolder)}"; isFocusable = true
        setOnClickListener { showFolder() }
    }

    private fun showFolder() {
        val here = Store.openFolder
        open(
            Mode.FOLDER,
            row(text(folderName(here), 18f, bold = true).apply { maxLines = 2; layoutParams = lp(0, WRAP, 1f) }, iconButton(R.drawable.ic_cerrar, "Cerrar") { showIdle() }),
            text(listOf(Store.mtOf(here).let { if (it.isBlank() || here == Store.ALL) "" else "MT $it" }, summary(map.items)).filter { it.isNotEmpty() }.joinToString(" · "), 14f, R.color.muted),
            button("Guardar en carpeta", R.drawable.ic_guardar, primary = true) { saveInFolder() }.apply { layoutParams = lp(MATCH, WRAP, t = 10); visibility = if (here == Store.ALL) View.GONE else View.VISIBLE },
            button("Crear nueva carpeta", R.drawable.ic_mas) { newFolder() }.apply { layoutParams = lp(MATCH, WRAP, t = 8) },
            button("Abrir carpeta", R.drawable.ic_carpeta) { pickFolder() }.apply { layoutParams = lp(MATCH, WRAP, t = 8) }
        )
    }

    private fun openFolder(f: String) {
        Store.openFolder = f
        refresh(); showIdle()
        map.fit(map.items.flatMap { if (it.type == Type.CIRCLE) circlePoints(it.pts[0], it.radius, 8) else it.pts })
    }

    private fun askName(title: String, initial: String, mt: String, yes: String, onOk: (String, String) -> Unit) {
        val name = AutoCompleteTextView(this).also {
            input("Ej.: HT 5501", initial, into = it)
            it.threshold = 1; it.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, Store.folders))
        }
        val transformer = input("MT de este trabajo (opcional)", mt)
        AlertDialog.Builder(this).setTitle(title).setNegativeButton("Cancelar", null)
            .setView(column(name, transformer.apply { layoutParams = lp(MATCH, WRAP, t = 10) }).apply { setPadding(dp(20), dp(12), dp(20), 0) })
            .setPositiveButton(yes) { _, _ ->
                val f = cleanFolder(name.text.toString())
                if (f.isEmpty() || f == Store.ALL) return@setPositiveButton toast("Escribe un nombre para la carpeta")
                onOk(f, transformer.text.toString())
            }.show()
    }

    private fun newFolder() = askName("Crear nueva carpeta", "", "", "Crear") { f, mt ->
        val exists = f in Store.folders
        if (mt.isNotBlank()) Store.setMt(f, mt)
        openFolder(f)
        toast(if (exists) "Esa carpeta ya existía: la abrí" else "Mapa limpio. Lo que tomes queda en «$f»")
    }

    /** Todo se guarda solo al tomarlo; esto le pone nombre al recorrido y deja empezar otro. */
    private fun saveInFolder() {
        val here = Store.openFolder
        if (map.items.isEmpty()) return toast("Este recorrido todavía no tiene puntos")
        askName("Guardar ${map.items.size} elementos en", here, Store.mtOf(here), "Guardar") { to, mt ->
            fun done() {
                if (to != here) { Store.moveFolder(here, to); Sync.schedule(this); syncNow() }
                if (mt.isNotBlank() || to == here) Store.setMt(to, mt)
                openFolder(to)
                AlertDialog.Builder(this).setTitle("Guardado en «$to»").setMessage(summary(map.items) + "\n\nLo puedes consultar cuando quieras en Abrir carpeta.")
                    .setPositiveButton("Empezar otro recorrido") { _, _ -> newFolder() }.setNegativeButton("Seguir en este", null).show()
            }
            val there = Store.items.count { it.isIn(to) }
            if (to != here && there > 0) confirm("«$to» ya tiene $there elementos", "Los de este recorrido se van a juntar con esos.", "Juntar", ::done) else done()
        }
    }

    private fun pickFolder() {
        val list = Store.folders.map { f -> f to Store.items.filter { it.isIn(f) } }.sortedByDescending { (_, l) -> l.maxOf { it.updated } }
        val loose = Store.items.filter { it.folder.isEmpty() }
        val options = (if (loose.isEmpty()) emptyList() else listOf("" to loose)) + list + if (list.isEmpty()) emptyList() else listOf(Store.ALL to Store.items.toList())
        if (options.isEmpty()) return toast("Todavía no hay carpetas guardadas")
        choose("Abrir carpeta", options.map { (f, l) -> "${folderName(f)}\n${summary(l)} · ${formatDate(l.maxOf { it.updated }).take(10)}" }) { openFolder(options[it].first) }
    }

    private fun showIdle() {
        val status = gpsStatus()
        val center = text(centerText(), 14f, R.color.muted).apply { minHeight = dp(32); gravity = Gravity.CENTER_VERTICAL; setOnClickListener { copy(formatCoords(map.center, Store.format)) } }
        open(
            Mode.IDLE, folderBar(), status, center,
            button("Tomar punto GPS preciso", R.drawable.ic_ubicar, primary = true) { captureNew() }.apply { layoutParams = lp(MATCH, 54, t = 6) },
            row(
                button("En la mira", R.drawable.ic_mira) { edit(newItem(Type.POINT, listOf(map.center))) }.apply { contentDescription = "Marcar en la mira"; layoutParams = lp(0, WRAP, 1.3f, r = 6) },
                button("Medir", R.drawable.ic_medir) { pickMeasure() }.apply { layoutParams = lp(0, WRAP, 1f, r = 6) },
                button("Ruta", R.drawable.ic_grabar) { startRoute() }.apply { contentDescription = "Grabar ruta"; layoutParams = lp(0, WRAP, 1f) }
            ).apply { layoutParams = lp(MATCH, WRAP, t = 8) }
        )
        val pending = if (Store.url.isBlank()) 0 else Store.pendingCount()
        if (pending > 0) panel.addView(text("$pending cambios por subir al Google Sheet", 13f, R.color.muted).apply { setPadding(0, dp(8), 0, 0) })
        gpsLine = status; centerLine = center
        if (Recorder.track != null) {
            val line = text("", 15f, R.color.bad, bold = true).apply { layoutParams = lp(0, WRAP, 1f) }
            panel.addView(row(line, button("Detener ruta", R.drawable.ic_detener) { stopRoute() }), 0, lp(MATCH, WRAP, b = 4))
            routeLine = line
        }
        updateGpsLine(); updateRoute()
    }

    // ---------- Captura precisa ----------

    private class CaptureView(val error: TextView, val detail: TextView, val hint: TextView, val bar: ProgressBar, val save: View)

    private fun captureNew() = capture("Quédate quieto sobre el punto", ::showIdle) { p ->
        showIdle()
        edit(newItem(Type.POINT, listOf(p.pos)).copy(err = p.err, alt = p.alt, samples = p.used))
    }

    private fun capture(title: String, cancel: () -> Unit, then: (Precise) -> Unit) {
        if (!gpsReady()) return
        fixes.clear()
        onCaptured = then
        onCaptureCancelled = cancel
        val error = text("± —", 34f, bold = true)
        val detail = text("Esperando la primera lectura…", 14f, R.color.muted)
        val hint = text("", 14f)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = Store.readings }
        val save = button("Usar este punto", R.drawable.ic_listo, primary = true) { average(fixes)?.let(onCaptured) }
        open(
            Mode.CAPTURE, text(title, 16f, bold = true), error, detail, bar.apply { layoutParams = lp(MATCH, WRAP, t = 8, b = 4) }, hint,
            row(button("Cancelar", R.drawable.ic_cerrar) { cancel() }.apply { layoutParams = lp(0, WRAP, 1f, r = 8) }, save.apply { layoutParams = lp(0, WRAP, 1f) })
                .apply { layoutParams = lp(MATCH, WRAP, t = 8) }
        )
        captureView = CaptureView(error, detail, hint, bar, save)
        map.me?.let { map.flyTo(it, maxOf(map.zoom, 18.0)) }
        updateCapture()
    }

    private fun updateCapture() {
        val v = captureView ?: return
        val p = average(fixes)
        // Menos de 5 lecturas no alcanzan para reconocer un salto del GPS.
        v.save.isEnabled = fixes.size >= 5; v.save.alpha = if (v.save.isEnabled) 1f else 0.4f
        v.bar.progress = minOf(fixes.size, Store.readings)
        if (p == null) return
        v.error.text = meters(p.err); v.error.setTextColor(getColor(qualityColor(p.err)))
        v.detail.text = (if (fixes.size < Store.readings) "${fixes.size} de ${Store.readings} lecturas" else "${fixes.size} lecturas") + if (p.discarded > 0) " · ${p.discarded} descartadas" else ""
        val done = fixes.size >= Store.readings
        v.hint.text = when {
            p.moving -> "Te estás moviendo: así el promedio no sirve. Quédate quieto."
            !done -> "Sostén el celular alto y sin taparlo con el cuerpo."
            p.err <= 5 -> "Listo. Ya puedes guardarlo."
            else -> "No bajó de 5 m. Aléjate de paredes, árboles o techos y repite, o guárdalo con ese error anotado."
        }
        if (fixes.size == Store.readings) @Suppress("DEPRECATION") (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).vibrate(300)
        map.jumpTo(p.pos)
    }

    // ---------- Grabar ruta ----------

    private fun startRoute() {
        if (Recorder.track != null) return toast("Ya se está grabando una ruta")
        if (!gpsReady()) return
        // Sin este permiso (Android 13 en adelante) graba igual, pero no se ve el aviso.
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2)
        Recorder.start(this)
        showIdle()
    }

    private fun updateRoute() {
        val t = Recorder.track ?: return
        routeLine?.text = if (t.pts.isEmpty()) "Esperando GPS para la ruta" else "${formatLength(t.meters)} · ${formatDuration(t.seconds)}"
    }

    private fun stopRoute() {
        val t = Recorder.stop(this)
        map.invalidate(); showIdle()
        if (t == null || t.pts.size < 2) { Recorder.forget(this); return toast("La ruta no tiene movimiento: no hay nada que guardar") }
        editRoute(t)
    }

    private fun editRoute(t: Track) =
        edit(newItem(Type.LINE, simplify(t.pts, MAX_VERTICES)).copy(title = "Ruta ${formatDate(t.start).take(16)}", fields = t.stats(), created = t.start))

    // ---------- Medir ----------

    private fun pickMeasure() {
        choose("¿Qué vas a medir?", listOf(
            "Tramo de línea completo: une todos los postes de la carpeta, en orden",
            "Tramo de línea parcial: tú tocas los postes que quieres unir", "Área y perímetro", "Radio de un círculo"
        )) {
            if (it == 0) return@choose fullLine()
            draftType = listOf(Type.LINE, Type.POLYGON, Type.CIRCLE)[it - 1]; draftPts.clear(); showMeasure()
        }
    }

    private fun fullLine() {
        val folders = Store.items.filter { it.isSupport }.groupBy { it.folder }.filter { it.value.size > 1 }.toList().sortedByDescending { (_, l) -> l.maxOf { it.created } }
        // La carpeta abierta va primero: es en la que se está trabajando.
        if (Store.openFolder != Store.ALL && supports(Store.items, Store.openFolder).size > 1) return fullLine(Store.openFolder)
        when (folders.size) {
            0 -> toast("Primero guarda dos postes en la misma carpeta")
            1 -> fullLine(folders[0].first)
            else -> choose("¿De cuál carpeta?", folders.map { (f, l) -> "${f.ifBlank { "Sin carpeta" }} · ${l.size} postes" }) { fullLine(folders[it].first) }
        }
    }

    private fun fullLine(folder: String) {
        Store.items.firstOrNull { it.isFullLine && it.folder == folder }?.let { focus(it); return toast("Esta carpeta ya tiene su línea completa") }
        val pts = supports(Store.items, folder).map { it.pts[0] }
        edit(newItem(Type.LINE, pts).copy(id = FULL_LINE + java.util.UUID.randomUUID(), title = "Línea completa", folder = folder))
    }

    /** Después de guardar un poste: si la carpeta ya tiene línea dice cuánto va; si no, ofrece crearla una sola vez. */
    private fun afterSupport(item: Item) {
        Store.items.firstOrNull { it.isFullLine && item.isIn(it.folder) }?.let { return toast("${it.name}: ${formatLength(it.length)} en ${it.pts.size - 1} tramos") }
        if (item.folder in Store.noLine || Store.items.count { it.isSupport && it.folder == item.folder } < 2) return
        AlertDialog.Builder(this).setTitle("¿Unir los postes con una línea?")
            .setMessage("Une los de «${item.folder.ifBlank { "Sin carpeta" }}» en el orden en que los tomaste, y sigue creciendo sola con cada poste nuevo. Si la red tiene derivaciones, usa mejor Medir > Tramo parcial.")
            .setPositiveButton("Sí, unirlos") { _, _ -> fullLine(item.folder) }
            .setNegativeButton("Ahora no") { _, _ -> Store.noLine = Store.noLine + item.folder }.show()
    }

    private fun showMeasure() {
        val line = text("", 17f, bold = true).apply { minHeight = dp(32) }
        val circle = draftType == Type.CIRCLE
        open(
            Mode.MEASURE, line,
            row(
                button(if (circle) "Fijar centro" else "Agregar mira", R.drawable.ic_mira, primary = true) { addVertex(map.center) }.apply { layoutParams = lp(0, WRAP, 1f, r = 8) },
                button("Mi GPS", R.drawable.ic_ubicar) { capture("Quédate quieto en el vértice", ::showMeasure) { p -> addVertex(p.pos); map.jumpTo(p.pos); showMeasure() } }.apply { layoutParams = lp(0, WRAP, 1f) }
            ).apply { layoutParams = lp(MATCH, WRAP, t = 6) },
            row(
                button("Deshacer", R.drawable.ic_deshacer) { if (draftPts.isNotEmpty()) draftPts.removeAt(draftPts.size - 1); updateMeasure() }.apply { layoutParams = lp(0, WRAP, 1f, r = 8) },
                button("Guardar", R.drawable.ic_guardar) { saveMeasure() }.apply { layoutParams = lp(0, WRAP, 1f, r = 8) },
                iconButton(R.drawable.ic_cerrar, "Cancelar medida") { onBackPressed() }
            ).apply { layoutParams = lp(MATCH, WRAP, t = 8) }
        )
        measureLine = line
        updateMeasure()
    }

    private fun addVertex(p: LatLng) {
        if (draftType == Type.CIRCLE) draftPts.clear()
        // Dos toques sobre el mismo poste no son un tramo.
        if (draftPts.lastOrNull().let { it == null || distance(it, p) > 0.5 }) draftPts += p
        updateMeasure()
    }

    private fun updateMeasure() {
        val v = measureLine ?: return
        val d = if (draftPts.isEmpty()) null else Item(type = draftType, pts = draftPts.toList(), color = COLORS[4])
        map.draft = d
        v.text = when {
            d == null -> if (draftType == Type.CIRCLE) "Toca un marcador o pon la mira en el centro" else "Toca el primer marcador, o usa la mira"
            draftType == Type.CIRCLE -> distance(d.pts[0], map.center).let { r -> "Radio ${formatLength(r)}\nÁrea ${formatArea(Math.PI * r * r)}" }
            draftType == Type.POLYGON && d.pts.size > 2 -> "Área ${formatArea(d.area)}\nPerímetro ${formatLength(d.length)}"
            d.pts.size == 1 -> "Desde ${nameAt(d.pts[0])}: toca el siguiente marcador\nHasta la mira ${formatLength(distance(d.pts[0], map.center))}"
            else -> (if (d.pts.size > 2) "Total ${formatLength(pathLength(d.pts))} · ${d.pts.size - 1} tramos\n" else "") + span(d.pts[d.pts.size - 2], d.pts.last())
        }
    }

    /** El marcador que está justo en ese vértice, si el vértice se puso tocándolo. */
    private fun markerAt(p: LatLng) = Store.items.firstOrNull { it.type == Type.POINT && it.pts[0] == p }
    private fun nameAt(p: LatLng) = markerAt(p)?.name ?: "la mira"

    private fun span(a: LatLng, b: LatLng): String {
        val ma = markerAt(a); val mb = markerAt(b)
        val names = if (ma != null || mb != null) "${ma?.name ?: "punto"} → ${mb?.name ?: "punto"}: " else "Último tramo: "
        val error = if (ma?.err != null && mb?.err != null) " " + meters(distanceError(ma.err, mb.err)) else ""
        return names + formatLength(distance(a, b)) + error
    }

    private fun saveMeasure() {
        val needed = when (draftType) { Type.CIRCLE -> 1; Type.LINE -> 2; else -> 3 }
        if (draftPts.size < needed) return toast("Faltan puntos: mínimo $needed")
        val radius = if (draftType == Type.CIRCLE) distance(draftPts[0], map.center) else 0.0
        if (draftType == Type.CIRCLE && radius < 0.5) return toast("Aleja la mira del centro para definir el radio")
        val folder = markerAt(draftPts.first())?.folder ?: Store.lastFolder
        edit(newItem(draftType, draftPts.toList()).copy(radius = radius, folder = folder, title = if (draftType == Type.LINE) nextSpanName(Store.items, folder) else ""))
    }

    // ---------- Elemento seleccionado ----------

    private var shown: Item? = null

    private fun showItem(item: Item) {
        val info = column()
        fun line(s: String, color: Int = R.color.muted) = info.addView(text(s, 14f, color).apply { setPadding(0, dp(2), 0, dp(2)) })
        Icons.label(item).let { if (it.isNotEmpty()) info.addView(text(it, 15f, R.color.accent, bold = true)) }
        if (item.folder.isNotBlank()) line(item.folder)
        if (item.type == Type.POINT) {
            info.addView(text(formatCoords(item.pts[0], Store.format), 16f).apply { minHeight = dp(40); gravity = Gravity.CENTER_VERTICAL; setOnClickListener { copy(text.toString()) } })
            if (item.err != null) line("Error estimado ${meters(item.err)} · ${item.samples} lecturas" + (item.alt?.let { " · altura %.0f m".format(ES, it) } ?: ""), qualityColor(item.err))
            else line("Puesto a mano en el mapa: sin error medido")
        } else {
            if (item.type == Type.LINE && !item.isRoute) {
                val ends = listOf(item.pts.first(), item.pts.last()).map(::markerAt)
                if (ends.any { it != null }) line("De ${ends[0]?.name ?: "un punto"} a ${ends[1]?.name ?: "un punto"} · ${item.pts.size - 1} tramo${if (item.pts.size > 2) "s" else ""}")
            }
            line((if (item.type == Type.CIRCLE) "Radio ${formatLength(item.radius)}" else (if (item.type == Type.LINE) "Distancia " else "Perímetro ") + formatLength(item.length)) +
                (if (item.area > 0) "\nÁrea ${formatArea(item.area)}" else ""), R.color.ink)
        }
        map.me?.let { line("A ${formatLength(distance(it, item.pts[0]))} de ti") }
        if (item.desc.isNotBlank()) line(item.desc, R.color.ink)
        val types = Store.fields.associate { it.name to it.type }
        item.fields.forEach { (k, v) ->
            val action: (() -> Unit)? = when (types[k]) {
                FieldType.PHONE -> ({ call(v) })
                FieldType.EMAIL -> ({ launch(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(v)))) })
                FieldType.LINK -> ({ launch(Intent(Intent.ACTION_VIEW, Uri.parse(if (v.startsWith("http")) v else "https://$v"))) })
                else -> null
            }
            if (action == null) line("$k: $v" + (CONDUCTORS[v]?.takeIf { k == MATERIAL }?.let { " (${it.substringBefore('.').lowercase()})" } ?: ""), R.color.ink)
            else info.addView(text("$k: $v", 15f, R.color.accent, bold = true).apply { minHeight = dp(44); gravity = Gravity.CENTER_VERTICAL; setOnClickListener { action() } })
        }
        line(listOf(item.author, formatDate(item.updated)).filter { it.isNotBlank() }.joinToString(" · "))
        if (item.photos.isNotEmpty()) info.addView(HorizontalScrollView(this).apply { addView(row(*item.photos.map { photo(it) }.toTypedArray())) }, lp(MATCH, WRAP, t = 6))

        val scroll = object : ScrollView(this) {
            // Que una descripción larga no tape el mapa.
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(resources.displayMetrics.heightPixels / 3, MeasureSpec.AT_MOST))
        }.apply { addView(info) }

        open(
            Mode.ITEM,
            row(text(item.name, 18f, bold = true).apply { maxLines = 2; layoutParams = lp(0, WRAP, 1f) }, iconButton(R.drawable.ic_cerrar, "Cerrar") { showIdle() }), scroll,
            row(
                button("Cómo llegar", R.drawable.ic_ir, primary = true) { navigate(item) }.apply { layoutParams = lp(0, WRAP, 1f, r = 8) },
                button("Medir desde aquí", R.drawable.ic_medir) { draftType = Type.LINE; draftPts.clear(); draftPts += item.pts[0]; showMeasure() }.apply { layoutParams = lp(0, WRAP, 1f); visibility = if (item.type == Type.POINT) View.VISIBLE else View.GONE }
            ).apply { layoutParams = lp(MATCH, WRAP, t = 8) },
            row(
                iconButton(R.drawable.ic_editar, "Editar") { edit(item) },
                iconButton(R.drawable.ic_compartir, "Compartir") { share(item) },
                iconButton(R.drawable.ic_mover, "Corregir posición") { relocate(item) }.apply { visibility = if (item.type == Type.POINT) View.VISIBLE else View.GONE },
                iconButton(R.drawable.ic_borrar, "Borrar", R.color.bad) {
                    confirm("¿Borrar «${item.name}»?", "No se puede deshacer.", "Borrar") { Store.delete(listOf(item)); Sync.schedule(this); syncNow(); refresh(); showIdle() }
                }
            ).apply { setGravity(Gravity.CENTER); layoutParams = lp(MATCH, WRAP, t = 4) }
        )
        map.selected = item.id
        shown = item
        if (item.type == Type.POINT) map.flyTo(item.pts[0])
    }

    private fun photo(name: String) = ImageView(this).apply {
        val f = File(photosDir(this@MainActivity), name)
        setImageBitmap(decode(f, 160)); scaleType = ImageView.ScaleType.CENTER_CROP
        contentDescription = "Ver foto"
        layoutParams = lp(84, 84, r = 8)
        setOnClickListener { launch(Intent(Intent.ACTION_VIEW).setDataAndType(shareUri(f), "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
    }

    private fun call(number: String) = choose(number, listOf("Llamar", "Mandar SMS")) {
        launch(if (it == 0) Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))) else Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))))
    }

    private fun relocate(item: Item) {
        fun apply(p: LatLng, q: Precise?) {
            val moved = item.copy(pts = listOf(p), err = q?.err, alt = q?.alt, samples = q?.used ?: 0, updated = System.currentTimeMillis())
            Store.save(listOf(moved)); Sync.schedule(this); syncNow(); refresh(); showItem(moved)
        }
        choose("Corregir la posición de «${item.name}»", listOf("Medir con GPS: estoy parado en el punto", "Llevarlo a donde está la mira")) {
            if (it == 0) capture("Quédate quieto sobre «${item.name}»", { showItem(item) }) { q -> apply(q.pos, q) }
            else {
                showIdle()
                toast("Pon la mira en el sitio y toca Mover aquí")
                panel.addView(button("Mover aquí", R.drawable.ic_listo, primary = true) { apply(map.center, null) }, 0, lp(MATCH, WRAP, b = 8))
            }
        }
    }

    private fun navigate(item: Item) {
        val p = "%.7f,%.7f".format(Locale.US, item.pts[0].lat, item.pts[0].lng)
        launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$p?q=$p(${Uri.encode(item.name)})")))
    }

    private fun share(item: Item) {
        val c = item.columns()
        val s = listOfNotNull(
            item.name, item.desc.takeIf { it.isNotBlank() }, formatCoords(item.pts[0], Store.format), item.err?.let { "Error estimado ${meters(it)}" },
            if (item.type == Type.POINT) null else formatLength(item.length) + if (item.area > 0) " · " + formatArea(item.area) else ""
        ) + item.fields.map { "${it.key}: ${it.value}" } + c["enlace"].toString()
        launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s.joinToString("\n")), "Compartir punto"))
    }

    private fun launch(i: Intent) = try { startActivity(i) } catch (e: ActivityNotFoundException) { toast("No hay ninguna app instalada que pueda abrir esto") }

    private fun copy(s: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Coordenadas", s))
        toast("Coordenadas copiadas")
    }

    // ---------- Buscar y capas ----------

    private fun find(q: String) {
        if (q.isEmpty()) return
        parseCoords(q)?.let { map.flyTo(it, maxOf(map.zoom, 17.0)); return }
        val mine = Store.items.filter { it.matches(q) }.take(30)
        if (mine.isNotEmpty()) {
            choose("Tus puntos", mine.map { it.name + if (it.folder.isNotBlank()) "  ·  ${it.folder}" else "" } + "Buscar «$q» en el mapa") {
                if (it < mine.size) { focus(mine[it]) } else geocode(q)
            }
        } else geocode(q)
    }

    private fun geocode(q: String) {
        thread {
            val found = try { Geocoder(this, ES).getFromLocationName(q, 8) ?: emptyList() } catch (e: IOException) { null }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                when {
                    found == null -> toast("La búsqueda de lugares necesita internet")
                    found.isEmpty() -> toast("No encontré «$q». Prueba con la ciudad, o pega las coordenadas")
                    found.size == 1 -> map.flyTo(LatLng(found[0].latitude, found[0].longitude), 16.0)
                    else -> choose("Lugares", found.map { it.getAddressLine(0) ?: it.featureName ?: q }) { map.flyTo(LatLng(found[it].latitude, found[it].longitude), 16.0) }
                }
            }
        }
    }

    private fun loadLayers() {
        val own = mapFiles(this).mapNotNull {
            try { offlineLayer(this, it) } catch (e: Exception) { null } // un archivo dañado no debe impedir abrir la app
        }
        layers = LAYERS + own
        map.layer = layers.firstOrNull { it.name == Store.layer } ?: layers[0]
        map.fallback = own.firstOrNull { it.sources[0].key.endsWith(".map") }?.sources?.get(0)
    }

    private fun pickLayer() {
        val progress = ColombiaMap.progress(this, ::downloadEnded)
        val actions = ArrayList<Pair<String, () -> Unit>>()
        for (l in layers) actions += (if (l === map.layer) "✓  " else "     ") + l.name to { Store.layer = l.name; map.layer = l }
        actions += (if (map.offline) "Volver a usar internet" else "Ver como si no hubiera señal") to {
            map.offline = !map.offline
            toast(if (map.offline) "Así se verá sin señal. Lo borroso o vacío no está guardado" else "Mapa con internet")
        }
        if (progress != null) actions += "Bajando Colombia: $progress. Cancelar" to { ColombiaMap.cancel(this); toast("Descarga cancelada") }
        else if (!ColombiaMap.exists(this)) actions += "Descargar Colombia (calles, sin internet)" to {
            choose("El mapa pesa unos 350 MB", listOf("Bajar solo con WiFi", "Bajar también con datos móviles")) { ColombiaMap.start(this, mobileData = it == 1); toast("Bajando. Puedes seguir usando la app") }
        }
        actions += "Agregar mapa desde un archivo" to {
            try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_MAP_FILE) } catch (e: ActivityNotFoundException) { toast("Este celular no tiene explorador de archivos") }
        }
        val files = mapFiles(this)
        if (files.isNotEmpty()) actions += "Quitar un mapa descargado" to {
            choose("¿Cuál quitar?", files.map { "${it.nameWithoutExtension} (${it.length() / 1_000_000} MB)" }) { files[it].delete(); loadLayers() }
        }
        actions += "Compartir imagen del mapa" to ::shareSnapshot
        choose("Mapa", actions.map { it.first }) { actions[it].second() }
    }

    private fun downloadEnded(error: String?) {
        if (error != null) return toast(error)
        loadLayers(); toast("Mapa de Colombia listo: funciona sin señal")
    }

    private fun addMapFile(uri: Uri) {
        toast("Copiando el mapa…")
        thread {
            val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "mapa"
            val type = if (name.endsWith(".map", true)) ".map" else ".mbtiles"
            val f = File(mapsDir(this), name.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} _-]"), "_") + type)
            val error = try {
                contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
                offlineLayer(this, f)
                null
            } catch (e: Exception) { f.delete(); if (e is IllegalArgumentException) e.message else "El archivo no es un mapa MBTiles ni Mapsforge (.map)" }
            runOnUiThread { if (error != null) toast(error) else { Store.layer = f.nameWithoutExtension; loadLayers(); toast("Mapa agregado: funciona sin internet") } }
        }
    }

    private fun shareSnapshot() {
        val f = File(exportDir(this), "Mapa_${System.currentTimeMillis()}.png")
        f.outputStream().use { map.snapshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val i = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, shareUri(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri("", shareUri(f))
        launch(Intent.createChooser(i, "Compartir mapa"))
    }

    // ---------- Editar y volver ----------

    private fun newItem(type: Type, pts: List<LatLng>) =
        Item(type = type, pts = pts.map(LatLng::rounded), folder = Store.lastFolder, icon = Store.lastIcon, color = parseColor(if (type == Type.LINE) Store.lastLineColor else Store.lastColor) ?: COLORS[0], author = Store.user)

    private fun edit(item: Item) {
        Draft.write(this, item)
        startActivityForResult(Intent(this, EditActivity::class.java), REQ_EDIT)
    }

    private fun focus(item: Item) {
        Store.hidden = Store.hidden - ancestors(item.folder).toSet()
        if (!Store.isShown(item)) Store.openFolder = item.folder
        refresh()
        if (item.type == Type.POINT) map.jumpTo(item.pts[0], maxOf(map.zoom, 17.0)) else map.fit(item.pts, item.radius)
        showItem(item)
    }

    override fun onActivityResult(req: Int, result: Int, data: Intent?) {
        if (req == REQ_MAP_FILE) { data?.data?.takeIf { result == RESULT_OK }?.let(::addMapFile); return }
        if (req == REQ_EDIT) Recorder.forget(this)
        refresh(); syncNow()
        data?.getStringExtra("folder")?.let { return openFolder(it) }
        val item = data?.getStringExtra("id")?.let { Store[it] }
        when {
            item != null -> { draftPts.clear(); focus(item); if (req == REQ_EDIT && item.isSupport) afterSupport(item) }
            req != REQ_EDIT -> showIdle()
        }
    }
}
