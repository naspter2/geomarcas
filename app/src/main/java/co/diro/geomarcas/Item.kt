package co.diro.geomarcas

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round

enum class Type(val key: String, val label: String) {
    POINT("punto", "Punto"), LINE("linea", "Línea"), POLYGON("poligono", "Polígono"), CIRCLE("circulo", "Círculo")
}

data class Item(
    val id: String = UUID.randomUUID().toString(),
    val type: Type = Type.POINT,
    val title: String = "",
    val desc: String = "",
    val folder: String = "",
    val color: Int = COLORS[0],
    val icon: String = "map-marker",
    val pts: List<LatLng>,
    val radius: Double = 0.0,
    val alt: Double? = null,
    /** Error estimado en metros. Null si el punto se puso a mano en el mapa. */
    val err: Double? = null,
    val samples: Int = 0,
    val fields: Map<String, String> = emptyMap(),
    val photos: List<String> = emptyList(),
    val author: String = "",
    val created: Long = System.currentTimeMillis(),
    val updated: Long = System.currentTimeMillis(),
    val deleted: Boolean = false
) {
    /** Coordenadas Mercator [x0, y0, x1, y1...], calculadas una vez para dibujar rápido. */
    val world: DoubleArray by lazy { DoubleArray(pts.size * 2) { if (it % 2 == 0) lngToX(pts[it / 2].lng) else latToY(pts[it / 2].lat) } }

    val name get() = title.ifBlank { type.label + " sin nombre" }

    // Se calculan una vez: el mapa los escribe en cada cuadro.
    val length by lazy { when (type) {
        Type.POINT -> 0.0
        Type.LINE -> pathLength(pts)
        Type.POLYGON -> pathLength(pts, closed = true)
        Type.CIRCLE -> 2 * PI * radius
    } }
    val area by lazy { when (type) {
        Type.POLYGON -> polygonArea(pts)
        Type.CIRCLE -> PI * radius * radius
        else -> 0.0
    } }

    /** Una ruta grabada caminando o en carro, no una línea eléctrica. */
    val isRoute get() = type == Type.LINE && "Duración" in fields
    /** Línea completa: va por todos los postes de su carpeta y crece sola. Se marca en el id para que lo conserve en la hoja y en los archivos. */
    val isFullLine get() = type == Type.LINE && id.startsWith(FULL_LINE)
    /** Puntos por los que pasa la línea; una retenida o un medidor no lo son. */
    val isSupport get() = type == Type.POINT && icon in SUPPORTS
    /** "3 fases · ACSR 1/0 AWG" */
    val conductor get() = listOf(fields[PHASES], listOfNotNull(fields[MATERIAL], fields[CALIBER]).joinToString(" ")).filter { !it.isNullOrBlank() }.joinToString(" · ")

    fun matches(q: String) = title.contains(q, true) || desc.contains(q, true) || folder.contains(q, true) ||
        fields.values.any { it.contains(q, true) }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("type", type.key).put("title", title).put("desc", desc).put("folder", folder)
        .put("color", hex(color)).put("icon", icon).put("pts", encodePts(pts)).put("radius", radius)
        .put("alt", alt).put("err", err).put("samples", samples)
        .put("fields", JSONObject(fields)).put("photos", JSONArray(photos))
        .put("author", author).put("created", created).put("updated", updated).put("deleted", deleted)

    companion object {
        fun fromJson(j: JSONObject): Item {
            val f = j.getJSONObject("fields")
            val ph = j.getJSONArray("photos")
            return Item(
                j.getString("id"), typeOf(j.getString("type")), j.getString("title"), j.getString("desc"), j.getString("folder"),
                parseColor(j.getString("color")) ?: COLORS[0], j.getString("icon"), decodePts(j.getString("pts")), j.getDouble("radius"),
                if (j.isNull("alt")) null else j.getDouble("alt"), if (j.isNull("err")) null else j.getDouble("err"), j.getInt("samples"),
                f.keys().asSequence().associateWith { f.getString(it) }, List(ph.length()) { ph.getString(it) },
                j.getString("author"), j.getLong("created"), j.getLong("updated"), j.getBoolean("deleted")
            )
        }
    }
}

val COLORS = listOf(0xD03C08, 0xC2261B, 0xD81B60, 0x7B3FA0, 0x2457C5, 0x00789A, 0x1B7F4B, 0x5F7A00, 0x9A6700, 0x4A5560)
    .map { it or (0xFF shl 24) }

fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
fun parseColor(s: String): Int? = s.removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)?.or(0xFF shl 24)
fun typeOf(s: String) = Type.values().firstOrNull { it.key == s.trim().lowercase() } ?: Type.POINT

fun encodePts(p: List<LatLng>) = p.joinToString(";") { "%.7f %.7f".format(Locale.US, it.lat, it.lng) }
fun decodePts(s: String): List<LatLng> = s.split(';').mapNotNull { pair ->
    val n = pair.trim().split(' ').mapNotNull { it.toDoubleOrNull() }
    if (n.size == 2) validLatLng(n[0], n[1]) else null
}

private const val DATE = "yyyy-MM-dd HH:mm:ss"
fun formatDate(t: Long): String = SimpleDateFormat(DATE, Locale.US).format(Date(t))
fun parseDate(s: String): Long? = try { SimpleDateFormat(DATE, Locale.US).parse(s)?.time } catch (e: java.text.ParseException) { null }

/** Siete decimales, 1 cm: igual que en la base, la hoja y los archivos, para que un vértice siga siendo idéntico a su poste. */
fun LatLng.rounded() = LatLng(lat.to(7), lng.to(7))

private fun Double.to(decimals: Int) = 10.0.pow(decimals).let { round(this * it) / it }

/** Columnas de un elemento. Son las mismas en el CSV y en el Google Sheet, así el Sheet descargado como CSV se puede volver a importar. */
fun Item.columns(): LinkedHashMap<String, Any?> = linkedMapOf<String, Any?>(
    "id" to id, "tipo" to type.key, "titulo" to title, "descripcion" to desc, "carpeta" to folder,
    "latitud" to pts[0].lat.to(7), "longitud" to pts[0].lng.to(7),
    "error_m" to err?.to(1), "lecturas" to samples.takeIf { it > 0 }, "altitud_m" to alt?.to(1),
    "radio_m" to radius.to(2).takeIf { type == Type.CIRCLE },
    "distancia_m" to length.to(2).takeIf { type != Type.POINT },
    "area_m2" to area.to(2).takeIf { area > 0 },
    "coordenadas" to if (type == Type.LINE || type == Type.POLYGON) encodePts(simplify(pts, MAX_CELL_POINTS)) else "",
    "color" to hex(color), "icono" to icon.takeIf { type == Type.POINT }, "fotos" to photos.size,
    "creado" to formatDate(created), "modificado" to formatDate(updated), "usuario" to author,
    "estado" to if (deleted) "ELIMINADO" else "ACTIVO",
    "enlace" to "https://maps.google.com/?q=%.7f,%.7f".format(Locale.US, pts[0].lat, pts[0].lng)
).also { it.putAll(fields) }

/** Lista de archivos de foto dentro de un KMZ. */
const val PHOTO_FILES = "archivos_fotos"
val RESERVED: Set<String> = Item(pts = listOf(LatLng(0.0, 0.0))).columns().keys + PHOTO_FILES + "version"

// ---------- Carpetas: "Zona Norte/Postes" es Postes dentro de Zona Norte ----------

fun cleanFolder(s: String) = s.split('/').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/")
fun ancestors(folder: String): List<String> = folder.split('/').let { p -> p.indices.map { p.take(it + 1).joinToString("/") } }
/** La carpeta "" (sin carpeta) solo contiene lo que está suelto. */
fun Item.isIn(path: String) = folder == path || path.isNotEmpty() && folder.startsWith("$path/")
fun mtName(mt: String): String = mt.trim().let { if (it.isEmpty() || it.startsWith("MT", true)) it else "MT $it" }

/** Lo que va escrito en la foto. "GPS" solo si la posición se midió; si se puso a mano, no se dice que es del GPS. */
fun stampLines(it: Item, mt: String): List<String> = listOf(
    listOf(mtName(mt), it.name).filter { s -> s.isNotEmpty() }.joinToString(" · "),
    if (it.err != null) "GPS ${formatCoords(it.pts[0], 0)} · ±%.1f m".format(ES, it.err) else "Punto ${formatCoords(it.pts[0], 0)} · puesto a mano"
)

/** "HT 5501_MT 12345_Juan Poveda": identifica el archivo sin abrirlo. Solo letras, números, espacio, punto y guiones. */
fun exportName(folder: String, mt: String, inspector: String): String =
    listOf(folder.replace("/", " - ").ifBlank { "GeoMarcas" }, mtName(mt), inspector)
        .map { it.replace(Regex("[^\\p{L}\\p{N} ._-]+"), " ").replace(Regex(" +"), " ").trim(' ', '.') }.filter { it.isNotEmpty() }.joinToString("_").take(120)

/** La carpeta que contiene todo: "A" si hay cosas en A y en A/B; vacía si son de varias. */
fun commonFolder(items: List<Item>): String =
    items.map { ancestors(it.folder) }.reduceOrNull { a, b -> a.filter { it in b } }?.lastOrNull().orEmpty()

/** Resumen de un recorrido: "3 postes · 2 con transformador · 216,7 m de línea". */
fun summary(items: List<Item>): String {
    val poles = items.count { it.isSupport }
    val trafos = items.count { it.isSupport && (it.icon == "poste-transformador" || TRANSFORMER in splitOptions(it.fields[EQUIPMENT].orEmpty()) || "transformador" in it.icon) }
    val others = items.count { it.type == Type.POINT } - poles
    val lines = items.filter { it.type == Type.LINE && !it.isRoute }
    return listOfNotNull(
        if (poles == 1) "1 poste" else "$poles postes", trafos.takeIf { it > 0 }?.let { "$it con transformador" }, others.takeIf { it > 0 }?.let { if (it == 1) "1 punto más" else "$it puntos más" },
        // La línea completa ya incluye los tramos: sumarlos contaría la red dos veces.
        lines.takeIf { it.isNotEmpty() }?.let { l -> formatLength((l.firstOrNull { it.isFullLine }?.length) ?: l.sumOf { it.length }) + " de línea" }
    ).joinToString(" · ")
}

fun Item.moved(from: String, to: String) = copy(folder = cleanFolder(to + "/" + folder.removePrefix(from)), updated = System.currentTimeMillis())

// ---------- Campos propios ----------

enum class FieldType(val label: String) {
    TEXT("Texto"), NUMBER("Número"), DATE("Fecha"), PHONE("Teléfono"), EMAIL("Correo"), LINK("Enlace"), YESNO("Sí o no"), CHOICE("Lista: una opción"), MULTI("Lista: varias opciones")
}
/** [groups]: grupos de iconos en los que sale el campo; vacío, en todos. */
data class Field(val name: String, val type: FieldType, val options: List<String> = emptyList(), val groups: List<String> = emptyList())

// ---------- Líneas ----------

const val FULL_LINE = "completa-"
private val SUPPORTS = setOf("poste-concreto", "poste-transformador", "poste-madera", "poste-metalico", "estructura-h", "transmission-tower", "camara-subterranea",
    "transformador", "transformador-monofasico", "transformador-trifasico", "banco-transformadores", "transformador-pedestal", "subestacion")

/** Los postes de una carpeta en el orden en que se tomaron. Se compara por segundos porque así viaja la fecha en la hoja. */
fun supports(items: List<Item>, folder: String) =
    items.filter { it.isSupport && it.isIn(folder) }.sortedWith(compareBy({ it.created / 1000 }, { it.id }))

/** Líneas completas que ya no coinciden con sus postes, corregidas. */
fun followSupports(items: List<Item>): List<Item> = items.filter { it.isFullLine }.mapNotNull { line ->
    val pts = supports(items, line.folder).map { it.pts[0] }
    if (pts.size < 2 || pts == line.pts) null else line.copy(pts = pts, updated = System.currentTimeMillis())
}

/** Al corregir un poste, los tramos que llegaban a él se mueven con él. */
fun moveVertices(items: List<Item>, from: LatLng, to: LatLng): List<Item> =
    items.filter { (it.type == Type.LINE || it.type == Type.POLYGON) && !it.isFullLine && !it.isRoute && from in it.pts }
        .map { it.copy(pts = it.pts.map { p -> if (p == from) to else p }, updated = System.currentTimeMillis()) }

fun nextSpanName(items: List<Item>, folder: String): String =
    "Tramo " + ((items.filter { it.type == Type.LINE && it.folder == folder }.mapNotNull { Regex("Tramo (\\d{1,6})").matchEntire(it.title)?.groupValues?.get(1)?.toInt() }.maxOrNull() ?: 0) + 1)

const val LINES = "Líneas"
const val PHASES = "Fases de la línea"
const val MATERIAL = "Material del conductor"
const val CALIBER = "Calibre del conductor"

/** Lo que lee el inspector al elegir el material. */
val CONDUCTORS = linkedMapOf(
    "ACSR" to "Aluminio con alma de acero. El más fuerte: vanos largos y zona rural",
    "AAAC" to "Aleación de aluminio en todos los hilos, sin acero. Aguanta mejor la corrosión: zona costera",
    "AAC" to "Aluminio puro, sin refuerzo. Vanos cortos y zona urbana",
    "ACAR" to "Aluminio con alma de aleación de aluminio. Más fuerte que el AAC y sin acero",
    "CU" to "Cobre. Rojizo cuando es nuevo, café o verdoso cuando envejece",
    "Sin verificar" to "No se alcanza a distinguir desde el piso"
)
private val AWG = listOf("4 AWG", "2 AWG", "1/0 AWG", "2/0 AWG", "3/0 AWG", "4/0 AWG")
private val KCMIL = listOf("266.8 kcmil", "336.4 kcmil", "397.5 kcmil", "477 kcmil")
/** Calibres usuales en media tensión. El AAAC se vende por kcmil; entre paréntesis va su equivalente en ACSR. */
val CALIBERS = mapOf(
    "ACSR" to AWG + KCMIL,
    "AAAC" to listOf("48.69 kcmil (eq. 4 AWG)", "77.47 kcmil (eq. 2 AWG)", "123.3 kcmil (eq. 1/0)", "155.4 kcmil (eq. 2/0)", "195.7 kcmil (eq. 3/0)",
        "246.9 kcmil (eq. 4/0)", "312.8 kcmil (eq. 266.8)", "394.5 kcmil (eq. 336.4)", "465.4 kcmil (eq. 397.5)", "559.5 kcmil (eq. 477)"),
    "AAC" to AWG + KCMIL,
    "ACAR" to listOf("1/0 AWG", "2/0 AWG", "4/0 AWG", "266.8 kcmil", "336.4 kcmil", "350 kcmil", "397.5 kcmil", "477 kcmil", "500 kcmil"),
    "CU" to listOf("6 AWG") + AWG + listOf("250 kcmil", "300 kcmil", "350 kcmil", "500 kcmil"),
    "Sin verificar" to AWG + KCMIL
)
private val LINE_FIELDS = listOf(
    Field(PHASES, FieldType.CHOICE, listOf("1 fase", "2 fases", "3 fases"), listOf(LINES)),
    Field(MATERIAL, FieldType.CHOICE, CONDUCTORS.keys.toList(), listOf(LINES)),
    Field(CALIBER, FieldType.CHOICE, groups = listOf(LINES))
)
/** Agrega los campos de línea a una lista guardada antes de que existieran. */
fun withLineFields(f: List<Field>) =
    f.map { if (it.name == VOLTAGE && it.groups.isNotEmpty() && LINES !in it.groups) it.copy(groups = it.groups + LINES) else it } + LINE_FIELDS.filter { l -> f.none { it.name == l.name } }

const val POLES = "Postes y estructuras"
const val TRANSFORMERS = "Transformadores"
const val EQUIPMENT = "Equipos en el poste"
const val TRANSFORMER = "Transformador"
const val TRANSFORMER_MT = "MT del transformador"
const val VOLTAGE = "Nivel de tensión"

/** Campos con los que arranca la app, para levantamiento de red eléctrica. */
val ELECTRIC_FIELDS = listOf(
    Field("Código", FieldType.TEXT),
    Field("Condición", FieldType.CHOICE, listOf("Bueno", "Regular", "Malo", "Urgente")),
    Field(EQUIPMENT, FieldType.MULTI, listOf(TRANSFORMER, "Cortacircuito", "Pararrayos", "Reconectador", "Seccionador", "Banco de capacitores", "Regulador de tensión",
        "Luminaria", "Retenida", "Puesta a tierra", "Macromedidor", "Caja de medidores", "Redes de telecomunicaciones"), listOf(POLES)),
    Field("Altura del poste", FieldType.CHOICE, listOf("8 m", "10 m", "12 m", "14 m", "16 m", "Otra"), listOf(POLES)),
    Field(TRANSFORMER_MT, FieldType.TEXT, groups = listOf(TRANSFORMERS)),
    Field("Capacidad kVA", FieldType.CHOICE, listOf("5", "10", "15", "25", "30", "37.5", "45", "50", "75", "112.5", "150", "225", "300", "500", "Otra"), listOf(TRANSFORMERS)),
    Field("Fases", FieldType.CHOICE, listOf("Monofásico", "Bifásico", "Trifásico"), listOf(TRANSFORMERS)),
    Field(VOLTAGE, FieldType.CHOICE, listOf("Baja tensión", "13.2 kV", "34.5 kV", "Otro"), listOf(POLES, TRANSFORMERS, "Protecciones y maniobra", "Conductores y accesorios", LINES)),
    Field("Medidor", FieldType.TEXT, groups = listOf("Medición y usuarios")), Field("NIC", FieldType.TEXT, groups = listOf("Medición y usuarios"))
) + LINE_FIELDS

fun splitOptions(s: String) = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }

/** Si el campo aplica a un punto con ese icono y esos equipos. Un poste con transformador pide también los datos del transformador. */
fun Field.appliesTo(group: String?, equipment: String) =
    groups.isEmpty() || group in groups || TRANSFORMERS in groups && TRANSFORMER in splitOptions(equipment)

fun encodeFields(f: List<Field>): String = JSONArray(f.map { JSONObject().put("n", it.name).put("t", it.type.name).put("o", JSONArray(it.options)).put("g", JSONArray(it.groups)) }).toString()
fun decodeFields(s: String): List<Field> = if (s.isBlank()) emptyList() else JSONArray(s).let { a ->
    List(a.length()) { i ->
        val j = a.getJSONObject(i)
        fun list(k: String) = j.optJSONArray(k)?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
        Field(j.getString("n"), FieldType.values().firstOrNull { it.name == j.getString("t") } ?: FieldType.TEXT, list("o"), list("g"))
    }
}

// ---------- Duplicados ----------

enum class Same(val label: String) { PLACE("Mismo sitio (a menos de 3 m)"), TITLE("Mismo título"), DESC("Misma descripción"), FIELDS("Mismos campos propios") }

/** Los que sobran: de cada grupo igual en todo lo elegido se conserva el más reciente. */
fun duplicates(items: List<Item>, by: Set<Same>): List<Item> {
    val kept = ArrayList<Item>()
    return items.sortedByDescending { it.updated }.filter { a ->
        val repeated = kept.any { b ->
            a.type == b.type && a.pts.size == b.pts.size &&
                (Same.TITLE !in by || a.title.trim().equals(b.title.trim(), true)) &&
                (Same.DESC !in by || a.desc.trim().equals(b.desc.trim(), true)) &&
                (Same.FIELDS !in by || a.fields == b.fields) &&
                (Same.PLACE !in by || abs(a.pts[0].lat - b.pts[0].lat) < 1e-4 && a.pts.indices.all { distance(a.pts[it], b.pts[it]) < 3 })
        }
        if (!repeated) kept += a
        repeated
    }
}
