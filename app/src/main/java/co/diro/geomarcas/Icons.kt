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

/** Los de red eléctrica son dibujos propios; los demás, más de 7.000, vienen en una sola fuente (Material Design Icons, Apache 2.0). */
object Icons {
    class Icon(val name: String, val glyph: String, val drawable: Int, val categories: List<String>, val words: String)

    private lateinit var app: Context
    private val font by lazy { Typeface.createFromAsset(app.assets, "icons.ttf") }
    private val cache = LruCache<String, Bitmap>(400)

    fun open(ctx: Context) { app = ctx }

    val all: Map<String, Icon> by lazy {
        fun icon(name: String, glyph: String, drawable: Int, cats: List<String>, words: String) =
            Icon(name, glyph, drawable, listOfNotNull(groupOf(name)) + cats, "${name.replace('-', ' ')} $words ${LABELS[name].orEmpty()} ${groupOf(name).orEmpty()}")
        val map = LinkedHashMap<String, Icon>(10_000)
        OWN.forEach { (n, id) -> map[n] = icon(n, "", id, emptyList(), "") }
        app.assets.open("icons.tsv").bufferedReader().useLines { lines ->
            lines.map { it.split('\t') }.forEach { (n, code, cats, words) -> map[n] = icon(n, String(Character.toChars(code.toInt(16))), 0, cats.split('|'), words) }
        }
        map
    }

    fun draw(c: Canvas, name: String, x: Float, y: Float, size: Float, color: Int) {
        val i = all[name] ?: all.getValue("map-marker")
        if (i.drawable != 0) {
            val h = size / 2
            app.getDrawable(i.drawable)!!.mutate().apply { setTint(color); setBounds((x - h).toInt(), (y - h).toInt(), (x + h).toInt(), (y + h).toInt()) }.draw(c)
            return
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = size; textAlign = Paint.Align.CENTER; this.color = color }
        // En esta fuente el centro del dibujo queda 0,375 em por encima de la línea base.
        c.drawText(i.glyph, x, y + size * 0.375f, p)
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

    private val OWN = listOf(
        "poste-concreto" to R.drawable.red_poste_concreto, "poste-madera" to R.drawable.red_poste_madera, "poste-metalico" to R.drawable.red_poste_metalico,
        "estructura-h" to R.drawable.red_estructura_h, "retenida" to R.drawable.red_retenida, "cruceta" to R.drawable.red_cruceta,
        "luminaria" to R.drawable.red_luminaria, "camara-subterranea" to R.drawable.red_camara_subterranea, "transformador" to R.drawable.red_transformador,
        "poste-transformador" to R.drawable.red_poste_transformador, "transformador-monofasico" to R.drawable.red_transformador_monofasico, "transformador-trifasico" to R.drawable.red_transformador_trifasico,
        "banco-transformadores" to R.drawable.red_banco_transformadores, "transformador-pedestal" to R.drawable.red_transformador_pedestal, "subestacion" to R.drawable.red_subestacion,
        "regulador-tension" to R.drawable.red_regulador_tension, "cortacircuito" to R.drawable.red_cortacircuito, "pararrayos" to R.drawable.red_pararrayos,
        "reconectador" to R.drawable.red_reconectador, "seccionador" to R.drawable.red_seccionador, "interruptor-potencia" to R.drawable.red_interruptor_potencia,
        "puesta-tierra" to R.drawable.red_puesta_tierra, "capacitores" to R.drawable.red_capacitores, "tablero" to R.drawable.red_tablero,
        "linea-aerea" to R.drawable.red_linea_aerea, "conductor" to R.drawable.red_conductor, "cable-subterraneo" to R.drawable.red_cable_subterraneo,
        "empalme" to R.drawable.red_empalme, "aislador" to R.drawable.red_aislador, "derivacion" to R.drawable.red_derivacion,
        "acometida" to R.drawable.red_acometida, "macromedidor" to R.drawable.red_macromedidor, "caja-medidores" to R.drawable.red_caja_medidores,
        "poste-inclinado" to R.drawable.red_poste_inclinado, "poste-partido" to R.drawable.red_poste_partido, "linea-caida" to R.drawable.red_linea_caida,
        "arbol-en-red" to R.drawable.red_arbol_en_red
    )

    /** Los que salen en el formulario, por grupos y con nombre. */
    val GROUPS = linkedMapOf(
        "Postes y estructuras" to listOf(
            "poste-concreto" to "Poste de concreto", "poste-transformador" to "Poste con transformador", "poste-madera" to "Poste de madera", "poste-metalico" to "Poste metálico",
            "estructura-h" to "Estructura en H", "cruceta" to "Cruceta", "retenida" to "Retenida o templete", "transmission-tower" to "Torre",
            "luminaria" to "Luminaria", "camara-subterranea" to "Cámara subterránea"
        ),
        "Transformadores" to listOf(
            "transformador" to "Transformador", "transformador-monofasico" to "Transformador monofásico", "transformador-trifasico" to "Transformador trifásico", "banco-transformadores" to "Banco de transformadores",
            "transformador-pedestal" to "Transformador pedestal", "subestacion" to "Subestación", "regulador-tension" to "Regulador de tensión"
        ),
        "Protecciones y maniobra" to listOf(
            "cortacircuito" to "Cortacircuito (cañuela)", "pararrayos" to "Pararrayos (DPS)", "reconectador" to "Reconectador", "seccionador" to "Seccionador",
            "interruptor-potencia" to "Interruptor", "fuse" to "Fusible", "puesta-tierra" to "Puesta a tierra", "capacitores" to "Banco de capacitores",
            "tablero" to "Tablero"
        ),
        "Conductores y accesorios" to listOf(
            "linea-aerea" to "Línea aérea", "conductor" to "Conductor o cable", "cable-subterraneo" to "Cable subterráneo", "aislador" to "Aislador",
            "empalme" to "Empalme", "derivacion" to "Derivación", "acometida" to "Acometida"
        ),
        "Medición y usuarios" to listOf(
            "meter-electric" to "Medidor", "macromedidor" to "Macromedidor", "caja-medidores" to "Caja de medidores", "radio-tower" to "Concentrador o antena",
            "home" to "Residencial", "store" to "Comercial", "factory" to "Industrial", "office-building" to "Edificio",
            "account" to "Usuario"
        ),
        "Novedades en la red" to listOf(
            "poste-inclinado" to "Poste inclinado", "poste-partido" to "Poste partido", "linea-caida" to "Línea caída", "arbol-en-red" to "Árbol en la red",
            "power-plug-off" to "Conexión ilegal", "flash-alert" to "Riesgo eléctrico", "thermometer-alert" to "Punto caliente", "oil" to "Fuga de aceite",
            "lightbulb-off" to "Sin servicio", "home-alert" to "Casa muy cerca de la red", "account-hard-hat" to "Cuadrilla trabajando", "wrench" to "Por reparar",
            "check-bold" to "Revisado"
        ),
        "Generales" to listOf(
            "map-marker" to "Marcador", "alert" to "Alerta", "flag" to "Bandera", "star" to "Estrella",
            "help" to "Duda", "close-thick" to "Descartado", "camera" to "Foto", "package-variant" to "Bodega o paquete",
            "car" to "Carro", "motorbike" to "Moto", "truck" to "Camión", "parking" to "Parqueadero",
            "gas-station" to "Gasolina", "road-variant" to "Vía", "bridge" to "Puente", "tree" to "Árbol",
            "sprout" to "Cultivo", "cow" to "Ganado", "water" to "Agua", "pipe" to "Tubería",
            "meter-gas" to "Medidor de gas", "hospital-box" to "Hospital", "school" to "Colegio", "church" to "Iglesia",
            "bank" to "Banco", "silverware-fork-knife" to "Restaurante", "home-city" to "Barrio", "cctv" to "Cámara de vigilancia",
            "wifi" to "WiFi", "fire" to "Fuego"
        )
    )
    val LABELS: Map<String, String> = GROUPS.values.flatten().toMap()
    /** "Poste de madera"; vacío si es uno de los del catálogo en inglés o no es un punto. */
    fun label(it: Item): String = LABELS[it.icon].orEmpty().takeIf { _ -> it.type == Type.POINT }.orEmpty()
    private val GROUP_OF = GROUPS.flatMap { (g, l) -> l.map { it.first to g } }.toMap()
    fun groupOf(icon: String): String? = GROUP_OF[icon]
}

fun Activity.pickIcon(onPick: (String) -> Unit) {
    val categories = listOf("Todas las categorías") + Icons.GROUPS.keys + (Icons.all.values.flatMap { it.categories }.distinct() - Icons.GROUPS.keys).sorted()
    var category = 0
    var shown = emptyList<Icons.Icon>()
    val first = Icons.LABELS.keys.mapNotNull { Icons.all[it] }
    val search = input("Buscar: poste, casa, truck, pump…")
    val grid = GridView(this).apply { numColumns = GridView.AUTO_FIT; columnWidth = dp(56); layoutParams = lp(MATCH, 0, 1f, t = 8) }
    val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View = (old as ImageView? ?: ImageView(this@pickIcon).apply { scaleType = ImageView.ScaleType.CENTER; minimumHeight = dp(56) }).apply {
            setImageBitmap(Icons.bitmap(shown[i].name, dp(32), getColor(R.color.ink)))
            contentDescription = Icons.LABELS[shown[i].name] ?: shown[i].name.replace('-', ' ')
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
