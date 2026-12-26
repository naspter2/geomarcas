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

    val length get() = when (type) {
        Type.POINT -> 0.0
        Type.LINE -> pathLength(pts)
        Type.POLYGON -> pathLength(pts, closed = true)
        Type.CIRCLE -> 2 * PI * radius
    }
    val area get() = when (type) {
        Type.POLYGON -> polygonArea(pts)
        Type.CIRCLE -> PI * radius * radius
        else -> 0.0
    }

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
fun Item.moved(from: String, to: String) = copy(folder = cleanFolder(to + "/" + folder.removePrefix(from)), updated = System.currentTimeMillis())

// ---------- Campos propios ----------

enum class FieldType(val label: String) {
    TEXT("Texto"), NUMBER("Número"), DATE("Fecha"), PHONE("Teléfono"), EMAIL("Correo"), LINK("Enlace"), YESNO("Sí o no"), CHOICE("Lista: una opción"), MULTI("Lista: varias opciones")
}
/** [groups]: grupos de iconos en los que sale el campo; vacío, en todos. */
data class Field(val name: String, val type: FieldType, val options: List<String> = emptyList(), val groups: List<String> = emptyList())

const val POLES = "Postes y estructuras"
const val TRANSFORMERS = "Transformadores"
const val EQUIPMENT = "Equipos en el poste"
const val TRANSFORMER = "Transformador"

/** Campos con los que arranca la app, para levantamiento de red eléctrica. */
val ELECTRIC_FIELDS = listOf(
    Field("Código", FieldType.TEXT),
    Field("Condición", FieldType.CHOICE, listOf("Bueno", "Regular", "Malo", "Urgente")),
    Field(EQUIPMENT, FieldType.MULTI, listOf(TRANSFORMER, "Cortacircuito", "Pararrayos", "Reconectador", "Seccionador", "Banco de capacitores", "Regulador de tensión",
        "Luminaria", "Retenida", "Puesta a tierra", "Macromedidor", "Caja de medidores", "Redes de telecomunicaciones"), listOf(POLES)),
    Field("Altura del poste", FieldType.CHOICE, listOf("8 m", "10 m", "12 m", "14 m", "16 m", "Otra"), listOf(POLES)),
    Field("MT del transformador", FieldType.TEXT, groups = listOf(TRANSFORMERS)),
    Field("Capacidad kVA", FieldType.CHOICE, listOf("5", "10", "15", "25", "30", "37.5", "45", "50", "75", "112.5", "150", "225", "300", "500", "Otra"), listOf(TRANSFORMERS)),
    Field("Fases", FieldType.CHOICE, listOf("Monofásico", "Bifásico", "Trifásico"), listOf(TRANSFORMERS)),
    Field("Nivel de tensión", FieldType.CHOICE, listOf("Baja tensión", "13.2 kV", "34.5 kV", "Otro"), listOf(POLES, TRANSFORMERS, "Protecciones y maniobra", "Conductores y accesorios")),
    Field("Medidor", FieldType.TEXT, groups = listOf("Medición y usuarios")), Field("NIC", FieldType.TEXT, groups = listOf("Medición y usuarios"))
)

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
