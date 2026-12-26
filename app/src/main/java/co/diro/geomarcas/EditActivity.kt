package co.diro.geomarcas

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import kotlin.concurrent.thread
import org.json.JSONObject

private const val REQ_CAMERA = 1
private const val REQ_GALLERY = 2

/** El punto que se está editando pasa por un archivo: una ruta larga no cabe en un Intent (límite de 1 MB). */
object Draft {
    private fun file(ctx: Context) = File(ctx.filesDir, "borrador.json")
    fun write(ctx: Context, it: Item) = file(ctx).writeText(it.toJson().toString())
    fun read(ctx: Context) = Item.fromJson(JSONObject(file(ctx).readText()))
}

class EditActivity : Activity() {
    /** Null si el punto es nuevo. */
    private var original: Item? = null
    private lateinit var item: Item
    private var cameraFile: String? = null

    private lateinit var title: EditText
    private lateinit var desc: EditText
    private lateinit var folder: AutoCompleteTextView
    private var radius: EditText? = null
    private val fields = LinkedHashMap<String, EditText>()
    private val fieldRows = LinkedHashMap<Field, View>()
    private lateinit var colorRow: LinearLayout
    private lateinit var iconRow: LinearLayout
    private lateinit var groupRow: LinearLayout
    private var group = ""
    private lateinit var photoRow: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // La cámara puede hacer que Android cierre esta pantalla: el borrador trae lo último que se escribió.
        item = Draft.read(this)
        original = Store[item.id]
        cameraFile = state?.getString("foto")

        title = input("Ej.: Poste 14, Medidor 00123", item.title)
        desc = input("Notas del sitio", item.desc, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES).apply { minLines = 2 }
        folder = AutoCompleteTextView(this).also { f ->
            input("Sin carpeta", item.folder, into = f)
            f.threshold = 1
            f.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, Store.folders))
        }
        colorRow = row(); iconRow = row().apply { setGravity(Gravity.TOP) }; groupRow = row(); photoRow = row()
        group = Icons.groupOf(item.icon) ?: "Generales"

        val form = column(labeled("Título", title), labeled("Descripción", desc), labeled("Carpeta", folder, "Nueva o existente. Con / haces subcarpetas: Zona Norte/Postes"))
        if (item.type == Type.CIRCLE) {
            radius = input("Metros", "%.2f".format(Locale.US, item.radius), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            form.addView(labeled("Radio en metros", radius!!))
        }
        val defined = when {
            item.type == Type.POINT -> Store.fields.filter { it.groups != listOf(LINES) }
            item.type == Type.LINE && !item.isRoute -> Store.fields.filter { LINES in it.groups }
            else -> emptyList()
        }
        for (f in defined + item.fields.keys.filter { k -> defined.none { it.name == k } }.map { Field(it, FieldType.TEXT) }) {
            fields[f.name] = fieldInput(f, item.fields[f.name].orEmpty())
            fieldRows[f] = labeled(f.name, fields[f.name]!!)
        }
        val fieldBox = column(*fieldRows.values.toTypedArray())
        if (item.type != Type.POINT) form.addView(fieldBox, 1)
        if (item.isFullLine) form.addView(text("Une todos los postes de su carpeta en el orden en que se tomaron, y crece sola con cada poste nuevo.", 14f, R.color.muted).apply { setPadding(0, dp(8), 0, 0) }, 0)
        form.addView(labeled("Color", HorizontalScrollView(this).apply { addView(colorRow) }))
        if (item.type == Type.POINT) form.addView(labeled("Icono", column(HorizontalScrollView(this).apply { addView(groupRow); isHorizontalScrollBarEnabled = false }, HorizontalScrollView(this).apply { addView(iconRow) },
            button("Buscar entre ${Icons.all.size} iconos", R.drawable.ic_buscar) { pickIcon { group = Icons.groupOf(it) ?: group; pickedIcon(it) } }.apply { layoutParams = lp(MATCH, WRAP, t = 6) })))
        // Primero qué es, y debajo los datos de eso.
        if (item.type == Type.POINT) form.addView(fieldBox)
        form.addView(labeled("Fotos", column(
            HorizontalScrollView(this).apply { addView(photoRow) },
            row(button("Tomar foto", R.drawable.ic_camara) { askMt() }.apply { layoutParams = lp(0, WRAP, 1f, r = 8) },
                button("De la galería", R.drawable.ic_galeria) { pickPhoto() }.apply { layoutParams = lp(0, WRAP, 1f) })
        ), "Las que tomes aquí llevan escrito el MT y el punto GPS. Quedan en este celular y salen en el KMZ; al Google Sheet no suben."))
        form.setPadding(dp(16), 0, dp(16), dp(24))

        val what = item.type.label.lowercase()
        setContentView(column(
            topBar(if (original == null) "Guardar $what" else "Editar $what"),
            ScrollView(this).apply { addView(form); layoutParams = lp(MATCH, 0, 1f) },
            button("Guardar", R.drawable.ic_guardar, primary = true) { save() }.apply { layoutParams = lp(MATCH, 52, l = 14, t = 8, r = 14, b = 14) }
        ))
        drawColors(); drawPhotos()
        pickedIcon(item.icon)
    }

    private fun fieldInput(f: Field, value: String): EditText {
        val text = InputType.TYPE_CLASS_TEXT
        val e = input("", value, when (f.type) {
            FieldType.NUMBER -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            FieldType.PHONE -> InputType.TYPE_CLASS_PHONE
            FieldType.EMAIL -> text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            FieldType.LINK -> text or InputType.TYPE_TEXT_VARIATION_URI
            else -> text or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        })
        fun picker(open: () -> Unit) { e.hint = "Toca para elegir"; e.isFocusable = false; e.setOnClickListener { open() } }
        fun options(list: List<String>, about: Map<String, String> = emptyMap(), then: () -> Unit = {}) {
            choose(f.name, list.map { o -> about[o]?.let { "$o: $it" } ?: o } + "Dejar vacío") {
                val v = list.getOrElse(it) { "" }
                if (v == "Otro" || v == "Otra") askOther(f.name) { s -> e.setText(s); then() } else { e.setText(v); then() }
            }
        }
        when (f.type) {
            FieldType.YESNO -> picker { options(listOf("Sí", "No")) }
            FieldType.CHOICE -> picker {
                val material = fields[MATERIAL]?.text?.toString().orEmpty()
                when (f.name) {
                    // Cada material viene en sus propios calibres: al cambiarlo, el calibre anterior ya no vale.
                    MATERIAL -> options(f.options, CONDUCTORS) { fields[CALIBER]?.let { c -> if (c.text.toString() !in CALIBERS[e.text.toString()].orEmpty()) c.setText("") } }
                    CALIBER -> if (material.isEmpty()) toast("Primero elige el material") else options((CALIBERS[material] ?: CALIBERS.getValue("ACSR")) + "Otro")
                    else -> options(f.options)
                }
            }
            FieldType.MULTI -> picker {
                val now = splitOptions(e.text.toString())
                val all = (f.options + now).distinct()
                val marks = BooleanArray(all.size) { all[it] in now }
                AlertDialog.Builder(this).setTitle(f.name).setMultiChoiceItems(all.toTypedArray(), marks) { _, i, on -> marks[i] = on }
                    .setPositiveButton("Listo") { _, _ -> e.setText(all.filterIndexed { i, _ -> marks[i] }.joinToString(", ")); equipmentChanged(f) }
                    .setNegativeButton("Cancelar", null).show()
            }
            FieldType.DATE -> picker {
                val c = Calendar.getInstance()
                DatePickerDialog(this, { _, y, m, d -> e.setText("%04d-%02d-%02d".format(Locale.US, y, m + 1, d)) }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
            }
            else -> Unit
        }
        return e
    }

    private fun current() = item.copy(
        title = title.text.toString().trim(), desc = desc.text.toString().trim(), folder = cleanFolder(folder.text.toString()),
        radius = radius?.text?.toString()?.toDoubleOrNull() ?: item.radius,
        fields = fields.mapValues { it.value.text.toString().trim() }.filterValues { it.isNotEmpty() }
    )

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        Draft.write(this, current())
        out.putString("foto", cameraFile)
    }

    private fun askOther(title: String, onOk: (String) -> Unit) {
        val value = input("Escribe cuál")
        AlertDialog.Builder(this).setTitle(title).setView(column(value).apply { setPadding(dp(20), dp(12), dp(20), 0) })
            .setPositiveButton("Listo") { _, _ -> onOk(value.text.toString().trim()) }.setNegativeButton("Cancelar", null).show()
    }

    /** Al marcar Transformador en un poste, el icono pasa a ser el de poste con transformador, y al quitarlo vuelve. */
    private fun equipmentChanged(f: Field) {
        if (f.name != EQUIPMENT) return
        val has = TRANSFORMER in splitOptions(fields.getValue(EQUIPMENT).text.toString())
        if (has && item.icon in listOf("poste-concreto", "poste-madera", "poste-metalico")) { poleIcon = item.icon; item = item.copy(icon = "poste-transformador") }
        else if (!has && item.icon == "poste-transformador") item = item.copy(icon = poleIcon)
        drawIcons()
    }
    private var poleIcon = "poste-concreto"

    private fun showFields() {
        val equipment = fields[EQUIPMENT]?.text?.toString().orEmpty()
        val g = Icons.groupOf(item.icon)
        for ((f, row) in fieldRows)
            row.visibility = if (item.type != Type.POINT || f.appliesTo(g, equipment) || fields.getValue(f.name).text.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun drawColors() {
        colorRow.removeAllViews()
        for (c in COLORS) colorRow.addView(View(this).apply {
            background = GradientDrawable().apply { setShape(GradientDrawable.OVAL); setColor(c); if (c == item.color) setStroke(dp(4), getColor(R.color.ink)) }
            contentDescription = "Color ${hex(c)}" + if (c == item.color) ", elegido" else ""
            isFocusable = true
            setOnClickListener { item = item.copy(color = c); drawColors(); drawIcons() }
        }, lp(44, 44, r = 8))
    }

    /** Elegir el icono de poste con transformador marca también el equipo, para que el dato quede en la tabla. */
    private fun pickedIcon(name: String) {
        item = item.copy(icon = name)
        fields[EQUIPMENT]?.let { e ->
            val now = splitOptions(e.text.toString())
            if (name == "poste-transformador" && TRANSFORMER !in now) e.setText((listOf(TRANSFORMER) + now).joinToString(", "))
        }
        drawIcons()
    }

    private fun drawIcons() {
        groupRow.removeAllViews()
        for (g in Icons.GROUPS.keys) groupRow.addView(text(g, 14f, if (g == group) R.color.on_accent else R.color.ink, bold = true).apply {
            gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(14), 0, dp(14), 0)
            background = pressable(box(if (g == group) R.color.accent else R.color.ground, 22), 22)
            contentDescription = "Grupo $g" + if (g == group) ", elegido" else ""
            isFocusable = true
            setOnClickListener { group = g; drawIcons() }
        }, lp(WRAP, WRAP, r = 8, b = 8))

        // Que el grupo elegido se vea, aunque sea el último.
        groupRow.post { (groupRow.parent as HorizontalScrollView).smoothScrollTo(groupRow.getChildAt(Icons.GROUPS.keys.indexOf(group)).left - dp(24), 0) }

        iconRow.removeAllViews()
        val icons = Icons.GROUPS.getValue(group)
        val shown = if (icons.any { it.first == item.icon }) icons else listOf(item.icon to (Icons.LABELS[item.icon] ?: "Elegido")) + icons
        for ((name, label) in shown) {
            val on = name == item.icon
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageBitmap(Icons.bitmap(name, dp(30), if (on) -1 else getColor(R.color.ink)))
                if (on) background = GradientDrawable().apply { setColor(item.color); setCornerRadius(dp(12).toFloat()) }
            }
            iconRow.addView(column().apply {
                setGravity(Gravity.CENTER_HORIZONTAL)
                addView(image, lp(48, 48))
                addView(text(label, 12f, if (on) R.color.ink else R.color.muted, bold = on).apply { gravity = Gravity.CENTER_HORIZONTAL; maxLines = 2 }, lp(MATCH, WRAP, t = 2))
                contentDescription = "Icono $label" + if (on) ", elegido" else ""
                isFocusable = true
                setOnClickListener { pickedIcon(name) }
            }, lp(84, WRAP, r = 2))
        }
        showFields()
    }

    private fun drawPhotos() {
        photoRow.removeAllViews()
        for (name in item.photos) photoRow.addView(ImageView(this).apply {
            setImageBitmap(decode(File(photosDir(this@EditActivity), name), 160)); scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Foto. Toca para quitarla"
            setOnClickListener { confirm("¿Quitar esta foto?", "Se quita del punto cuando guardes.", "Quitar") { item = item.copy(photos = item.photos - name); drawPhotos() } }
        }, lp(84, 84, r = 8, b = 8))
    }

    /** El MT va escrito en la foto: si la carpeta no lo tiene, se pide antes de abrir la cámara. */
    private fun askMt() {
        val f = cleanFolder(folder.text.toString())
        if (Store.mtOf(f).isNotBlank()) return takePhoto()
        val mt = input("Ej.: 12345")
        AlertDialog.Builder(this).setTitle("¿Qué MT estás trabajando?").setMessage("Sale escrito en las fotos y en el nombre del archivo. Queda guardado para ${if (f.isEmpty()) "este recorrido" else "«$f»"}.")
            .setView(column(mt).apply { setPadding(dp(20), dp(8), dp(20), 0) })
            .setNegativeButton("Seguir sin MT") { _, _ -> takePhoto() }
            .setPositiveButton("Continuar") { _, _ -> mt.text.toString().let { if (it.isNotBlank()) Store.setMt(f, it) }; takePhoto() }.show()
    }

    private fun takePhoto() {
        cameraFile = "tomada-" + UUID.randomUUID() + ".jpg"
        val uri = shareUri(File(exportDir(this), cameraFile!!))
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri("", uri)
        try { startActivityForResult(i, REQ_CAMERA) } catch (e: ActivityNotFoundException) { toast("Este celular no tiene app de cámara") }
    }

    private fun pickPhoto() = try {
        startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), REQ_GALLERY)
    } catch (e: ActivityNotFoundException) { toast("No hay ninguna app para elegir fotos") }

    override fun onActivityResult(req: Int, result: Int, data: Intent?) {
        if (result != RESULT_OK) return
        val shot = cameraFile?.takeIf { req == REQ_CAMERA }?.let { File(exportDir(this), it) }
        val uri: Uri = shot?.let(::shareUri) ?: data?.data ?: return
        thread {
            val name = importPhoto(this, uri, if (shot != null) CAMERA_PHOTO else "")
            shot?.delete()
            runOnUiThread { if (name == null) toast("No se pudo leer la foto") else { item = item.copy(photos = item.photos + name); drawPhotos() } }
        }
    }

    private fun save() {
        val c = current()
        if (c.type == Type.CIRCLE && c.radius <= 0) return toast("El radio debe ser mayor que cero")
        val done = c.copy(updated = System.currentTimeMillis())
        Store.save(listOf(done))
        // Si se guardó en otra carpeta, se sigue trabajando en esa.
        if (Store.openFolder != Store.ALL && !done.isIn(Store.openFolder)) Store.openFolder = done.folder else Store.lastFolder = done.folder
        if (done.type == Type.LINE) Store.lastLineColor = hex(done.color) else Store.lastColor = hex(done.color)
        // El transformador no se hereda: el siguiente poste saldría marcado con uno que no tiene.
        if (done.type == Type.POINT) Store.lastIcon = if (done.icon == "poste-transformador") poleIcon else done.icon
        (original?.photos.orEmpty() - done.photos).forEach { File(photosDir(this), it).delete() }
        // Al guardar y no al tomarla: ahí ya se sabe el nombre y la carpeta definitivos.
        val fresh = (done.photos - original?.photos.orEmpty()).filter { it.startsWith(CAMERA_PHOTO) }.map { File(photosDir(this), it) }
        val lines = stampLines(done, Store.mtOf(done.folder))
        if (fresh.isNotEmpty()) thread { fresh.forEach { stamp(it, lines) } }
        Sync.schedule(this)
        setResult(RESULT_OK, Intent().putExtra("id", done.id))
        finish()
    }

    override fun onBackPressed() {
        val new = original == null
        if (!new && current() == original) return finish()
        AlertDialog.Builder(this).setTitle("¿Salir sin guardar?").setMessage(if (new) "Se pierden la posición y lo que escribiste." else "Se pierden los cambios.")
            .setPositiveButton("Seguir editando", null).setNegativeButton("Salir") { _, _ -> finish() }.show()
    }
}
