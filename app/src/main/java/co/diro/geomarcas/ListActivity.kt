package co.diro.geomarcas

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.concurrent.thread

private const val REQ_IMPORT = 1
private const val REQ_SAVE = 2

class ListActivity : Activity() {
    /** [items] incluye los de las subcarpetas. */
    private class Folder(val path: String, val depth: Int, val items: List<Item>)

    private lateinit var filter: EditText
    private lateinit var empty: TextView
    private val rows = ArrayList<Any>()
    private val closed = HashSet<String>()
    private var sort = 0
    /** Ids elegidos con toque largo. Mientras haya alguno, la barra muestra las acciones en lote. */
    private val picked = LinkedHashSet<String>()
    private lateinit var normalBar: View
    private lateinit var pickBar: View
    private lateinit var pickCount: TextView
    private var me: LatLng? = null
    /** Archivo ya generado que espera a que el usuario elija dónde guardarlo. */
    private var saving: String? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        saving = state?.getString("guardando")
        me = try {
            (getSystemService(Context.LOCATION_SERVICE) as LocationManager).getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { LatLng(it.latitude, it.longitude) }
        } catch (e: SecurityException) { null }

        filter = input("Filtrar por título, campo o carpeta")
        filter.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) = rebuild()
        })
        empty = text("", 15f, R.color.muted).apply { setPadding(dp(24), dp(40), dp(24), 0) }
        val list = ListView(this).apply {
            adapter = this@ListActivity.adapter; divider = null; layoutParams = lp(MATCH, 0, 1f)
            setOnItemClickListener { _, _, i, _ ->
                when (val r = rows[i]) {
                    is Folder -> { if (!closed.add(r.path)) closed.remove(r.path); rebuild() }
                    is Item -> if (picked.isEmpty()) { setResult(RESULT_OK, Intent().putExtra("id", r.id)); finish() } else pick(r)
                }
            }
            setOnItemLongClickListener { _, _, i, _ -> when (val r = rows[i]) { is Item -> pick(r); is Folder -> folderMenu(r) }; true }
        }
        normalBar = topBar("Recorridos guardados", iconButton(R.drawable.ic_opciones, "Ordenar y más opciones") { more() })
        pickCount = text("", 17f, bold = true).apply { layoutParams = lp(0, WRAP, 1f, l = 4) }
        pickBar = row(
            iconButton(R.drawable.ic_cerrar, "Dejar de elegir") { picked.clear(); rebuild() }, pickCount,
            iconButton(R.drawable.ic_todos, "Elegir todos") { picked += shown().map { it.id }; rebuild() },
            iconButton(R.drawable.ic_carpeta, "Mover a otra carpeta") { relocate(copy = false) },
            iconButton(R.drawable.ic_copia, "Copiar a otra carpeta") { relocate(copy = true) },
            iconButton(R.drawable.ic_exportar, "Exportar elegidos") { export(pickedItems()) },
            iconButton(R.drawable.ic_borrar, "Borrar elegidos", R.color.bad) { remove(pickedItems(), "¿Borrar ${picked.size} elementos?") }
        ).apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }
        setContentView(column(
            normalBar, pickBar,
            row(button("Exportar", R.drawable.ic_exportar, primary = true) { export(if (picked.isEmpty()) shown() else pickedItems()) }.apply { layoutParams = lp(0, WRAP, 1f, r = 8) },
                button("Importar", R.drawable.ic_importar) { pickFile() }.apply { layoutParams = lp(0, WRAP, 1f) }).apply { layoutParams = lp(MATCH, WRAP, l = 14, r = 14) },
            filter.apply { layoutParams = lp(MATCH, WRAP, l = 14, t = 8, r = 14, b = 8) },
            empty, list
        ).apply { isFocusableInTouchMode = true })
        rebuild()
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("guardando", saving) }

    private fun shown() = filter.text.toString().trim().let { q -> if (q.isEmpty()) Store.items.toList() else Store.items.filter { it.matches(q) } }

    private fun rebuild() {
        val here = me
        val order: Comparator<Item> = when {
            sort == 1 -> compareByDescending { it.updated }
            sort == 2 && here != null -> compareBy { distance(here, it.pts[0]) }
            else -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        }
        rows.clear()
        fun branch(path: String, depth: Int, inside: List<Item>) {
            rows.add(Folder(path, depth, inside))
            if (path in closed) return
            val (own, deeper) = inside.partition { it.folder == path }
            deeper.groupBy { it.folder.removePrefix("$path/").substringBefore('/') }.toList().sortedBy { it.first.lowercase() }.forEach { (n, l) -> branch("$path/$n", depth + 1, l) }
            rows.addAll(own.sortedWith(order))
        }
        shown().groupBy { it.folder.substringBefore('/') }.toList().sortedBy { it.first.lowercase() }.forEach { (n, l) -> branch(n, 0, l) }
        picked.retainAll(Store.items.map { it.id }.toSet())
        normalBar.visibility = if (picked.isEmpty()) View.VISIBLE else View.GONE
        pickBar.visibility = if (picked.isEmpty()) View.GONE else View.VISIBLE
        pickCount.text = "${picked.size}"
        pickCount.contentDescription = "${picked.size} elegidos"
        empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        empty.text = if (Store.items.isEmpty()) "Aún no tienes puntos. Vuelve al mapa y toca «Tomar punto GPS preciso», o importa un KML, KMZ o CSV." else "Ningún punto coincide con el filtro."
        adapter.notifyDataSetChanged()
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(i: Int) = if (rows[i] is Folder) 0 else 1

        override fun getView(i: Int, old: View?, parent: ViewGroup): View = when (val r = rows[i]) {
            is Folder -> folderRow(r)
            else -> itemRow(r as Item, old as LinearLayout?)
        }
    }

    private fun label(f: Folder) = f.path.substringAfterLast('/').ifBlank { "Sin carpeta" }

    private fun folderRow(f: Folder): View {
        val inherited = Store.isHidden(f.path)
        val label = label(f)
        // Los botones no toman el foco: si lo tomaran, ListView dejaría de avisar los toques en la fila.
        return row(
            ImageView(this).apply { setImageDrawable(icon(R.drawable.ic_carpeta, R.color.muted, 24)); layoutParams = lp(24, 24, l = 16 + 20 * f.depth, r = 12) },
            text("$label  ·  ${f.items.size}", 15f, bold = true).apply { layoutParams = lp(0, WRAP, 1f) },
            iconButton(if (inherited) R.drawable.ic_ocultar else R.drawable.ic_ver, if (inherited) "Mostrar $label en el mapa" else "Ocultar $label del mapa", if (inherited) R.color.muted else R.color.ink) {
                Store.hidden = if (inherited) Store.hidden - ancestors(f.path).toSet() else Store.hidden + f.path
                adapter.notifyDataSetChanged()
            }.apply { isFocusable = false },
            iconButton(R.drawable.ic_opciones, "Opciones de $label") { folderMenu(f) }.apply { isFocusable = false }
        ).apply { minimumHeight = dp(56); setBackgroundColor(getColor(R.color.ground)) }
    }

    private fun itemRow(it: Item, old: LinearLayout?): View {
        val v = old ?: row(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER; layoutParams = lp(36, 36, l = 14, r = 12) },
            column(text("", 16f), text("", 13f, R.color.muted)).apply { layoutParams = lp(0, WRAP, 1f, r = 14) }).apply { minimumHeight = dp(64) }
        (v.getChildAt(0) as ImageView).apply {
            val name = when (it.type) { Type.POINT -> it.icon; Type.LINE -> "vector-polyline"; Type.POLYGON -> "vector-polygon"; Type.CIRCLE -> "vector-circle" }
            setImageBitmap(Icons.bitmap(if (it.id in picked) "check-bold" else name, dp(22), -1))
            background = GradientDrawable().apply { setColor(it.color); setCornerRadius(dp(18).toFloat()) }
        }
        v.setBackgroundColor(if (it.id in picked) getColor(R.color.accent) and 0xFFFFFF or (0x28 shl 24) else 0)
        v.setPadding(dp(20 * it.folder.count { c -> c == '/' }), 0, 0, 0)
        val texts = v.getChildAt(1) as LinearLayout
        (texts.getChildAt(0) as TextView).text = it.name
        (texts.getChildAt(1) as TextView).text = listOfNotNull(
            if (it.type == Type.POINT) it.err?.let(::meters) ?: "a mano" else formatLength(it.length),
            me?.let { m -> "a " + formatLength(distance(m, it.pts[0])) }, formatDate(it.updated).take(16)
        ).joinToString(" · ")
        return v
    }

    // ---------- Acciones en lote ----------

    private fun pick(it: Item) { if (!picked.add(it.id)) picked.remove(it.id); rebuild() }
    private fun pickedItems() = Store.items.filter { it.id in picked }

    override fun onBackPressed() { if (picked.isEmpty()) super.onBackPressed() else { picked.clear(); rebuild() } }

    private fun changed(list: List<Item>) { Store.save(list); Sync.schedule(this); picked.clear(); rebuild() }

    private fun remove(list: List<Item>, question: String) = confirm(question, "No se puede deshacer.", "Borrar ${list.size}") {
        Store.delete(list); Sync.schedule(this); picked.clear(); rebuild()
    }

    private fun more() = choose("Mis puntos", listOf("Ordenar por nombre", "Ordenar por más reciente", "Ordenar por más cerca de mí", "Buscar duplicados", "Elegir todos")) {
        when (it) {
            3 -> findDuplicates()
            4 -> { picked += shown().map { i -> i.id }; rebuild() }
            else -> { if (it == 2 && me == null) toast("Todavía no hay ubicación del GPS"); sort = it; rebuild() }
        }
    }

    private fun askFolder(title: String, initial: String, yes: String, onOk: (String) -> Unit) {
        val name = AutoCompleteTextView(this).also {
            input("Carpeta. Con / haces subcarpetas", initial, into = it)
            it.threshold = 1; it.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, Store.folders))
        }
        AlertDialog.Builder(this).setTitle(title).setView(column(name).apply { setPadding(dp(20), dp(12), dp(20), 0) })
            .setPositiveButton(yes) { _, _ -> onOk(cleanFolder(name.text.toString())) }.setNegativeButton("Cancelar", null).show()
    }

    private fun relocate(copy: Boolean) = askFolder((if (copy) "Copiar" else "Mover") + " ${picked.size} elementos a", "", if (copy) "Copiar" else "Mover") { to ->
        val now = System.currentTimeMillis()
        changed(pickedItems().map {
            if (!copy) it.copy(folder = to, updated = now)
            // La copia lleva sus propias fotos: así borrar una no daña la otra.
            else it.copy(id = UUID.randomUUID().toString(), folder = to, created = now, updated = now, photos = it.photos.mapNotNull { p ->
                val from = File(photosDir(this), p)
                (UUID.randomUUID().toString() + ".jpg").takeIf { n -> from.exists() && from.copyTo(File(photosDir(this), n)).exists() }
            })
        })
    }

    private fun findDuplicates() {
        val marks = booleanArrayOf(true, false, false, false)
        AlertDialog.Builder(this).setTitle("Buscar repetidos. Queda el más reciente")
            .setMultiChoiceItems(Same.values().map { it.label }.toTypedArray(), marks) { _, i, on -> marks[i] = on }
            .setPositiveButton("Buscar") { _, _ ->
                val by = Same.values().filterIndexed { i, _ -> marks[i] }.toSet()
                if (by.isEmpty()) return@setPositiveButton toast("Elige al menos una condición")
                val extra = duplicates(shown(), by)
                if (extra.isEmpty()) toast("No hay duplicados")
                // Quedan elegidos, no borrados: se revisan antes de borrar.
                else { picked.clear(); picked += extra.map { it.id }; rebuild(); toast("Elegidos ${extra.size} repetidos. Revísalos y toca borrar") }
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun folderMenu(f: Folder) = choose(label(f), listOf("Abrir en el mapa", "Exportar esta carpeta", "Cambiar nombre o mover", "Borrar carpeta y lo que tiene adentro")) {
        when (it) {
            0 -> { setResult(RESULT_OK, Intent().putExtra("folder", f.path)); finish() }
            1 -> export(f.items)
            2 -> askFolder("Cambiar nombre o mover", f.path, "Guardar") { to ->
                Store.moveFolder(f.path, to)
                if (Store.openFolder == f.path) Store.openFolder = to
                Sync.schedule(this); picked.clear(); rebuild()
            }
            else -> remove(f.items, "¿Borrar «${label(f)}» y sus ${f.items.size} elementos?")
        }
    }

    // ---------- Exportar e importar ----------

    private fun export(items: List<Item>) {
        if (items.isEmpty()) return toast("No hay puntos para exportar")
        choose("Exportar ${items.size} elementos", listOf("KMZ con fotos (Google Earth)", "KML (Google Earth, Maps, QGIS)", "CSV para Excel en español", "CSV estándar (Google Sheets, QGIS)")) { f ->
            askOwner(items) { title -> write(items, f, title) }
        }
    }

    /** Inspector y MT para el nombre del archivo, ya llenos con lo que se sabe del recorrido. */
    private fun askOwner(items: List<Item>, onOk: (String) -> Unit) {
        val folder = commonFolder(items)
        // Quien exporta puede ser el supervisor: el inspector es el que más puntos tomó.
        val author = items.map { it.author }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: Store.user
        val inspector = input("Ej.: Juan Poveda", author, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val mt = input("Ej.: 12345", Store.mtOf(folder))
        AlertDialog.Builder(this).setTitle("Datos para el nombre del archivo")
            .setView(column(labeled("Nombre del inspector", inspector), labeled("MT del trabajo", mt)).apply { setPadding(dp(20), 0, dp(20), 0) })
            .setNegativeButton("Cancelar", null).setPositiveButton("Continuar") { _, _ ->
                val m = mt.text.toString().trim()
                if (folder.isNotEmpty() || items.all { it.folder.isEmpty() }) Store.setMt(folder, m)
                if (Store.user.isBlank() && author.isBlank()) Store.user = inspector.text.toString().trim()
                onOk(exportName(folder, m, inspector.text.toString()))
            }.show()
    }

    private fun write(items: List<Item>, f: Int, title: String) {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
        val file = File(exportDir(this), title + "_" + stamp + listOf(".kmz", ".kml", ".csv", ".csv")[f])
        thread {
            exportDir(this).listFiles()?.forEach { it.delete() }
            when (f) {
                0 -> file.outputStream().use { out -> writeKmz(out, items, title.replace("_", " · "), Icons::label, ::pinPng) { name -> File(photosDir(this), name).takeIf { it.exists() }?.inputStream() } }
                1 -> file.writeText(toKml(items, title = title.replace("_", " · "), kind = Icons::label))
                else -> file.writeText(toCsv(items, excel = f == 2))
            }
            val earth = if (f < 2) listOf("Abrir en Google Earth") else emptyList()
            runOnUiThread { if (!isFinishing) choose(file.name, listOf("Enviar (WhatsApp, correo, Drive…)", "Guardar en el celular") + earth) { when (it) { 0 -> send(file); 1 -> saveAs(file); else -> openEarth(file) } } }
        }
    }

    private fun mime(f: File) = when (f.extension) { "kmz" -> "application/vnd.google-earth.kmz"; "kml" -> "application/vnd.google-earth.kml+xml"; else -> "text/csv" }

    private fun pinPng(it: Item) = ByteArrayOutputStream().also { o -> Icons.pin(it.color, it.icon, 72f, 2f).compress(Bitmap.CompressFormat.PNG, 100, o) }.toByteArray()

    private fun openEarth(f: File) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(shareUri(f), mime(f)).setPackage("com.google.earth").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(i) } catch (e: ActivityNotFoundException) { toast("Instala Google Earth desde Play Store y vuelve a intentar") }
    }

    private fun send(f: File) {
        val i = Intent(Intent.ACTION_SEND).setType(mime(f)).putExtra(Intent.EXTRA_STREAM, shareUri(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri("", shareUri(f))
        startActivity(Intent.createChooser(i, "Enviar ${f.name}"))
    }

    private fun saveAs(f: File) {
        saving = f.name
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime(f)).putExtra(Intent.EXTRA_TITLE, f.name), REQ_SAVE)
        } catch (e: ActivityNotFoundException) { toast("Este celular no tiene explorador de archivos. Usa Enviar") }
    }

    private fun pickFile() = try {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_IMPORT)
    } catch (e: ActivityNotFoundException) { toast("Este celular no tiene explorador de archivos") }

    override fun onActivityResult(req: Int, result: Int, data: Intent?) {
        val uri = data?.data
        if (result != RESULT_OK || uri == null) return
        if (req == REQ_SAVE) {
            val f = File(exportDir(this), saving ?: return)
            val ok = try { contentResolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } } != null } catch (e: IOException) { false }
            toast(if (ok) "Guardado: ${f.name}" else "No se pudo guardar el archivo")
        } else read(uri)
    }

    private fun read(uri: Uri) {
        thread {
            val r = try {
                val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                val head = String(bytes, 0, minOf(bytes.size, 200)).trimStart('\uFEFF', ' ', '\n', '\r')
                if (head.startsWith("<") || head.startsWith("PK")) fromKml(bytes) else fromCsv(String(bytes))
            } catch (e: Exception) { // un archivo ajeno puede fallar de mil formas y ninguna debe cerrar la app
                runOnUiThread { toast("No se pudo leer el archivo: ${e.message ?: e.javaClass.simpleName}") }
                return@thread
            }
            runOnUiThread { if (!isFinishing) ask(r, uri) }
        }
    }

    private fun ask(r: Imported, uri: Uri) {
        // Lo que ya está en el celular solo se reemplaza si el archivo trae una versión más nueva.
        val fresh = r.items.filter { i -> Store[i.id].let { it == null || it.updated / 1000 < i.updated / 1000 } }
        if (fresh.isEmpty()) return toast(if (r.items.isEmpty()) "El archivo no trae puntos con coordenadas válidas" else "Ya tienes todos los puntos de ese archivo")
        val notes = listOfNotNull(
            (r.items.size - fresh.size).takeIf { it > 0 }?.let { "$it ya los tienes y se dejan igual." },
            r.skipped.takeIf { it > 0 }?.let { "$it filas no tienen coordenadas válidas y se omiten." }
        )
        confirm("¿Importar ${fresh.size} elementos?", notes.joinToString("\n").ifEmpty { "Se agregan a los que ya tienes." }, "Importar") {
            thread {
                val dir = photosDir(this)
                val wanted = fresh.flatMap { it.photos }.filter { !File(dir, it).exists() }.toSet()
                try {
                    if (wanted.isNotEmpty()) extractPhotos(contentResolver.openInputStream(uri)!!, wanted) { n, i -> File(dir, n).outputStream().use { i.copyTo(it) } }
                } catch (e: IOException) { /* los puntos se importan igual, sin las fotos que falten */ }
                val ready = fresh.map { i -> i.copy(photos = (Store[i.id]?.photos.orEmpty() + i.photos).distinct().filter { File(dir, it).exists() }) }
                runOnUiThread { changed(ready); toast("Importados ${ready.size}") }
            }
        }
    }
}
