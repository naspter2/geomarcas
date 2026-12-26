package co.diro.geomarcas

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout

/** Más de 7.000 iconos en una sola fuente (Material Design Icons, licencia Apache 2.0). */
object Icons {
    class Icon(val name: String, val glyph: String, val categories: List<String>, val words: String)

    private lateinit var app: Context
    private val font by lazy { Typeface.createFromAsset(app.assets, "icons.ttf") }
    private val cache = LruCache<String, Bitmap>(400)

    fun open(ctx: Context) { app = ctx }

    val all: Map<String, Icon> by lazy {
        app.assets.open("icons.tsv").bufferedReader().useLines { lines ->
            lines.map { it.split('\t') }.associateTo(LinkedHashMap(10_000)) { (name, code, cats, words) ->
                name to Icon(name, String(Character.toChars(code.toInt(16))), cats.split('|'), "${name.replace('-', ' ')} $words ${SPANISH[name].orEmpty()}")
            }
        }
    }

    fun draw(c: Canvas, name: String, x: Float, y: Float, size: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = size; textAlign = Paint.Align.CENTER; this.color = color }
        // En esta fuente el centro del dibujo queda 0,375 em por encima de la línea base.
        c.drawText((all[name] ?: all.getValue("map-marker")).glyph, x, y + size * 0.375f, p)
    }

    fun bitmap(name: String, size: Int, color: Int): Bitmap = "$name $size $color".let { k ->
        cache.get(k) ?: Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), name, size / 2f, size / 2f, size.toFloat(), color); cache.put(k, it) }
    }

    /** Pin con punta abajo. [s] es el diámetro y [u] el grosor base, en píxeles. */
    fun pin(color: Int, icon: String, s: Float, u: Float): Bitmap {
        val b = Bitmap.createBitmap((s + u * 4).toInt(), (s * 1.28f + u * 3).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val x = b.width / 2f; val r = s / 2; val y = r + u * 2
        val shape = Path().apply { arcTo(x - r, y - r, x + r, y + r, 140f, 260f, true); lineTo(x, b.height - u); close() }
        c.drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = -1; style = Paint.Style.STROKE; strokeWidth = u * 3; strokeJoin = Paint.Join.ROUND })
        c.drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        draw(c, icon, x, y, s * 0.64f, -1)
        return b
    }

    /** Los de uso diario, con nombre en español; salen de primeros. */
    val SPANISH = linkedMapOf(
        "map-marker" to "Marcador", "sign-pole" to "Poste", "meter-electric" to "Medidor", "transmission-tower" to "Torre", "lightning-bolt" to "Rayo energía",
        "current-ac" to "Transformador corriente", "electric-switch" to "Interruptor", "fuse" to "Fusible", "outdoor-lamp" to "Lámpara alumbrado", "power-plug" to "Enchufe",
        "home" to "Casa", "home-city" to "Edificio", "store" to "Tienda local", "factory" to "Fábrica industria", "water" to "Agua", "pipe" to "Tubo tubería", "meter-gas" to "Medidor de gas",
        "tree" to "Árbol", "sprout" to "Cultivo", "cow" to "Ganado vaca", "alert" to "Alerta peligro", "wrench" to "Herramienta reparación", "fire" to "Fuego", "camera" to "Cámara",
        "cctv" to "Cámara de vigilancia", "wifi" to "WiFi", "account" to "Persona cliente", "package-variant" to "Paquete", "car" to "Carro", "motorbike" to "Moto", "truck" to "Camión",
        "road-variant" to "Vía carretera", "bridge" to "Puente", "parking" to "Parqueadero", "gas-station" to "Gasolina", "hospital-box" to "Salud hospital", "school" to "Escuela colegio",
        "church" to "Iglesia", "bank" to "Banco", "silverware-fork-knife" to "Comida restaurante", "flag" to "Bandera", "star" to "Estrella", "heart" to "Corazón",
        "check-bold" to "Bien listo", "close-thick" to "Mal equis", "help" to "Duda pregunta"
    )
}

fun Activity.pickIcon(onPick: (String) -> Unit) {
    val categories = listOf("Todas las categorías") + Icons.all.values.flatMap { it.categories }.distinct().sorted()
    var category = 0
    var shown = emptyList<Icons.Icon>()
    val first = Icons.SPANISH.keys.mapNotNull { Icons.all[it] }
    val search = input("Buscar: poste, casa, truck, pump…")
    val grid = GridView(this).apply { numColumns = GridView.AUTO_FIT; columnWidth = dp(56); layoutParams = lp(MATCH, 0, 1f, t = 8) }
    val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View = (old as ImageView? ?: ImageView(this@pickIcon).apply { scaleType = ImageView.ScaleType.CENTER; minimumHeight = dp(56) }).apply {
            setImageBitmap(Icons.bitmap(shown[i].name, dp(32), getColor(R.color.ink)))
            contentDescription = Icons.SPANISH[shown[i].name] ?: shown[i].name.replace('-', ' ')
        }
    }
    fun filter() {
        val q = search.text.toString().trim()
        shown = (first + Icons.all.values).distinct().filter { (category == 0 || categories[category] in it.categories) && it.words.contains(q, true) }
        adapter.notifyDataSetChanged()
    }
    lateinit var categoryButton: LinearLayout
    categoryButton = button(categories[0], R.drawable.ic_ordenar) {
        choose("Categoría", categories) { category = it; (categoryButton.getChildAt(1) as android.widget.TextView).text = categories[it]; filter() }
    }
    search.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        override fun afterTextChanged(s: Editable?) = filter()
    })
    grid.adapter = adapter
    filter()
    val body = column(search, categoryButton.apply { layoutParams = lp(MATCH, WRAP, t = 8) }, grid).apply { setPadding(dp(16), dp(12), dp(16), 0); minimumHeight = dp(480) }
    val dialog = AlertDialog.Builder(this).setTitle("Elige un icono").setView(body).setNegativeButton("Cancelar", null).show()
    grid.setOnItemClickListener { _, _, i, _ -> onPick(shown[i].name); dialog.dismiss() }
}
