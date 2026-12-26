package co.diro.geomarcas

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

class Imported(val items: List<Item>, val skipped: Int)

// ---------- CSV ----------

/** [excel] usa ; y coma decimal: es lo que espera Excel en español. Con punto decimal, Excel daña las coordenadas. */
fun toCsv(items: List<Item>, excel: Boolean): String {
    val rows = items.map { it.columns() }
    val header = rows.flatMapTo(LinkedHashSet()) { it.keys }
    val sep = if (excel) ";" else ","
    fun cell(v: Any?): String {
        val s = when (v) {
            null -> ""
            is Double -> java.math.BigDecimal.valueOf(v).toPlainString().let { if (excel) it.replace('.', ',') else it }
            is Number -> v.toString()
            else -> guard(v.toString())
        }
        return if (s.any { it in ";,\"\n\r\t" }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }
    // El BOM hace que Excel lea bien las tildes.
    return "\uFEFF" + (listOf(header.joinToString(sep, transform = ::cell)) + rows.map { r -> header.joinToString(sep) { cell(r[it]) } })
        .joinToString("\r\n", postfix = "\r\n")
}

// Un texto que empieza por = + - @ se ejecuta como fórmula al abrirlo en Excel o Sheets.
private val FORMULA = Regex("""'?[=+\-@].*""", RegexOption.DOT_MATCHES_ALL)
private val PLAIN_NUMBER = Regex("""[+\-]?[\d\s.,]+""")
private fun guard(s: String) = if (FORMULA.matches(s) && !PLAIN_NUMBER.matches(s)) "'$s" else s
private fun unguard(s: String) = if (s.startsWith("'") && FORMULA.matches(s.drop(1))) s.drop(1) else s

fun parseCsvRows(text: String): List<List<String>> {
    val t = text.removePrefix("\uFEFF")
    val head = t.lineSequence().firstOrNull().orEmpty()
    val sep = listOf(';', '\t', ',').maxByOrNull { c -> head.count { it == c } }!!
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    fun endCell() { row.add(cell.toString()); cell.setLength(0) }
    fun endRow() { endCell(); if (row.any { it.isNotBlank() }) rows.add(row); row = ArrayList() }
    while (i < t.length) {
        val c = t[i]
        when {
            quoted && c == '"' && t.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
            c == '"' && (quoted || cell.isEmpty()) -> quoted = !quoted
            quoted -> cell.append(c)
            c == sep -> endCell()
            c == '\n' -> endRow()
            c != '\r' -> cell.append(c)
        }
        i++
    }
    endRow()
    return rows
}

private val SYNONYMS = mapOf(
    "latitude" to "latitud", "lat" to "latitud", "y" to "latitud",
    "longitude" to "longitud", "lng" to "longitud", "lon" to "longitud", "long" to "longitud", "x" to "longitud",
    "name" to "titulo", "title" to "titulo", "nombre" to "titulo", "título" to "titulo",
    "description" to "descripcion", "descripción" to "descripcion", "folder" to "carpeta"
)

fun fromCsv(text: String): Imported {
    val rows = parseCsvRows(text)
    if (rows.isEmpty()) return Imported(emptyList(), 0)
    val header = rows[0].map { h -> h.trim().let { k -> SYNONYMS[k.lowercase()] ?: k.lowercase().takeIf { it in RESERVED } ?: k } }
    require("latitud" in header && "longitud" in header) { "El CSV no tiene columnas de latitud y longitud" }
    val items = rows.drop(1).mapNotNull { r -> itemFrom(header.zip(r).toMap()) }
    return Imported(items, rows.size - 1 - items.size)
}

private fun number(s: String?): Double? = s?.trim()?.let { if ('.' in it) it else it.replace(',', '.') }?.toDoubleOrNull()

val PHOTO_NAME = Regex("[A-Za-z0-9-]+\\.jpg")

fun itemFrom(c: Map<String, String>, geometry: List<LatLng>? = null): Item? {
    fun s(k: String) = unguard(c[k].orEmpty())
    val type = typeOf(s("tipo"))
    val pts = geometry?.let { simplify(it, MAX_VERTICES) }
        ?: decodePts(s("coordenadas")).takeIf { type == Type.LINE || type == Type.POLYGON }
        ?: listOfNotNull(validLatLng(number(c["latitud"]) ?: return null, number(c["longitud"]) ?: return null))
    val radius = number(c["radio_m"]) ?: 0.0
    val needed = when (type) { Type.POINT, Type.CIRCLE -> 1; Type.LINE -> 2; Type.POLYGON -> 3 }
    if (pts.size < needed || (type == Type.CIRCLE && radius <= 0) || s("estado") == "ELIMINADO") return null
    val now = System.currentTimeMillis()
    val base = Item(pts = pts)
    return base.copy(
        id = s("id").ifBlank { base.id }, type = type, title = s("titulo"), desc = s("descripcion"), folder = cleanFolder(s("carpeta")),
        color = parseColor(s("color")) ?: COLORS[0], icon = s("icono").ifBlank { "map-marker" }, radius = radius,
        alt = number(c["altitud_m"]), err = number(c["error_m"]), samples = number(c["lecturas"])?.toInt() ?: 0, author = s("usuario"),
        created = parseDate(s("creado")) ?: now, updated = parseDate(s("modificado")) ?: now,
        fields = c.filter { (k, v) -> k.isNotBlank() && k !in RESERVED && v.isNotBlank() }.mapValues { unguard(it.value) },
        // Solo nombres creados por la app: un KMZ ajeno no puede apuntar a otra carpeta.
        photos = c[PHOTO_FILES].orEmpty().split(';').filter { PHOTO_NAME.matches(it) }
    )
}

// ---------- KML ----------

private fun xml(s: String) = buildString {
    for (c in s) when {
        c == '&' -> append("&amp;")
        c == '<' -> append("&lt;")
        c == '>' -> append("&gt;")
        c == '"' -> append("&quot;")
        c >= ' ' || c == '\n' || c == '\t' -> append(c) // los demás caracteres de control rompen el XML
    }
}

private fun kmlColor(c: Int, alpha: Int = 255) = "%02x%02x%02x%02x".format(alpha, c and 255, c shr 8 and 255, c shr 16 and 255)

private val NOT_IN_KML = setOf("latitud", "longitud", "coordenadas", "carpeta", "enlace")
private const val PADDLE = "http://maps.google.com/mapfiles/kml/paddle/wht-blank.png"

fun pinFile(it: Item) = "files/pin_${hex(it.color).drop(1)}_${it.icon}.png"

/** Lo que muestra Google Earth al tocar el punto. */
private fun balloon(it: Item, photos: Boolean) = buildString {
    if (it.desc.isNotBlank()) append("<p>").append(xml(it.desc).replace("\n", "<br>")).append("</p>")
    append("<table>")
    fun line(k: String, v: String) { append("<tr><td><b>").append(xml(k)).append("</b></td><td>").append(xml(v)).append("</td></tr>") }
    it.fields.forEach { (k, v) -> line(k, v) }
    if (it.type == Type.POINT || it.type == Type.CIRCLE) line("Coordenadas", formatCoords(it.pts[0], 0))
    it.err?.let { e -> line("Error estimado", "±%.1f m".format(ES, e)) }
    it.alt?.let { a -> line("Altura", "%.0f m".format(ES, a)) }
    if (it.type == Type.CIRCLE) line("Radio", formatLength(it.radius))
    if (it.type != Type.POINT) line(if (it.type == Type.LINE) "Distancia" else "Perímetro", formatLength(it.length))
    if (it.area > 0) line("Área", formatArea(it.area))
    if (it.author.isNotBlank()) line("Tomado por", it.author)
    line("Fecha", formatDate(it.created))
    append("</table>")
    if (photos) it.photos.forEach { p -> append("<p><img src=\"files/").append(p).append("\" width=\"420\"></p>") }
}

/** [kmz]: los pines y las fotos van dentro del archivo, en files/. [kind]: nombre del icono de cada punto, o vacío. */
fun toKml(items: List<Item>, kmz: Boolean = false, title: String = "GeoMarcas", kind: (Item) -> String = { "" }): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n<Document><name>").append(xml(title)).append("</name>\n")
    fun folder(path: String, inside: List<Item>) {
        inside.filter { it.folder == path }.forEach { placemark(it, kmz, kind(it)) }
        val prefix = if (path.isEmpty()) "" else "$path/"
        for ((name, list) in inside.filter { it.folder != path }.groupBy { it.folder.removePrefix(prefix).substringBefore('/') }) {
            append("<Folder><name>").append(xml(name)).append("</name>\n")
            folder(prefix + name, list)
            append("</Folder>\n")
        }
    }
    folder("", items)
    append("</Document></kml>\n")
}

private fun StringBuilder.placemark(it: Item, kmz: Boolean, kind: String) {
    val powerLine = it.type == Type.LINE && !it.isRoute
    append("<Placemark><name>").append(xml(it.name + if (powerLine) " · " + formatLength(it.length) else "")).append("</name><description>").append(xml(balloon(it, kmz))).append("</description>")
    append("<Style><IconStyle>")
    // El pin propio ya viene pintado; el de Google es blanco y toma el color.
    // Google Earth no escribe el nombre de una línea: se le pone un punto invisible en la mitad para que se lea.
    if (powerLine) append("<scale>0</scale>")
    else if (kmz) append("<scale>1.3</scale><Icon><href>").append(xml(pinFile(it))).append("</href></Icon>")
    else append("<color>").append(kmlColor(it.color)).append("</color><Icon><href>").append(PADDLE).append("</href></Icon>")
    if (!powerLine) append("<hotSpot x=\"0.5\" y=\"0\" xunits=\"fraction\" yunits=\"fraction\"/>")
    append("</IconStyle>")
    append("<LineStyle><color>").append(kmlColor(it.color)).append("</color><width>3</width></LineStyle>")
    append("<PolyStyle><color>").append(kmlColor(it.color, 70)).append("</color></PolyStyle>")
    // El nombre del icono va a la derecha del título.
    if (kind.isNotEmpty()) append("<BalloonStyle><text>").append(xml("<table width=\"100%\"><tr><td><b><font size=\"+1\">$[name]</font></b></td><td align=\"right\"><b>${xml(kind)}</b></td></tr></table><br>$[description]<br>$[geDirections]")).append("</text></BalloonStyle>")
    append("</Style><ExtendedData>")
    // Con estos datos la app reconstruye el punto completo al importarlo.
    for ((k, v) in it.columns() + if (kmz) mapOf(PHOTO_FILES to it.photos.joinToString(";")) else emptyMap()) {
        if (k in NOT_IN_KML || v == null || v == "") continue
        append("<Data name=\"").append(xml(k)).append("\"><value>").append(xml(v.toString())).append("</value></Data>")
    }
    append("</ExtendedData>")
    fun coords(p: List<LatLng>) = p.joinToString(" ") { "%.7f,%.7f".format(Locale.US, it.lng, it.lat) }
    fun ring(p: List<LatLng>) = "<Polygon><outerBoundaryIs><LinearRing><coordinates>${coords(p + p[0])}</coordinates></LinearRing></outerBoundaryIs></Polygon>"
    append(when (it.type) {
        Type.POINT -> "<Point><coordinates>${coords(it.pts)}</coordinates></Point>"
        Type.LINE -> (if (powerLine) "<MultiGeometry><Point><coordinates>${coords(listOf(middle(it.pts)))}</coordinates></Point>" else "") + "<LineString><tessellate>1</tessellate><coordinates>${coords(it.pts)}</coordinates></LineString>" + if (powerLine) "</MultiGeometry>" else ""
        Type.POLYGON -> ring(it.pts)
        Type.CIRCLE -> ring(circlePoints(it.pts[0], it.radius))
    })
    append("</Placemark>\n")
}

/** KMZ para Google Earth. [pin] dibuja el pin en PNG y [photo] abre una foto, o null si ya no existe. */
fun writeKmz(out: OutputStream, items: List<Item>, title: String = "GeoMarcas", kind: (Item) -> String = { "" }, pin: (Item) -> ByteArray, photo: (String) -> InputStream?) {
    ZipOutputStream(out).use { z ->
        fun entry(name: String, write: () -> Unit) { z.putNextEntry(ZipEntry(name)); write(); z.closeEntry() }
        // Google Earth abre el primer .kml que encuentre.
        entry("doc.kml") { z.write(toKml(items, kmz = true, title, kind).toByteArray()) }
        items.filter { it.type == Type.POINT }.distinctBy(::pinFile).forEach { i -> entry(pinFile(i)) { z.write(pin(i)) } }
        items.flatMap { it.photos }.distinct().forEach { name -> photo(name)?.use { input -> entry("files/$name") { input.copyTo(z) } } }
    }
}

/** Saca de un KMZ solo las fotos pedidas. */
fun extractPhotos(kmz: InputStream, wanted: Set<String>, save: (String, InputStream) -> Unit) = ZipInputStream(kmz).use { z ->
    generateSequence { z.nextEntry }.forEach { e -> e.name.substringAfterLast('/').let { if (it in wanted) save(it, z) } }
}

private val TAG = Regex("<[^>]*>")
private fun plain(html: String) = html.replace(Regex("(?i)<br */?>|</p>"), "\n").replace(TAG, "").replace("&nbsp;", " ").replace("&amp;", "&").trim()

private fun Node.elements(tag: String): List<Element> {
    val list = if (this is org.w3c.dom.Document) getElementsByTagName(tag) else (this as Element).getElementsByTagName(tag)
    return List(list.length) { list.item(it) as Element }
}
private fun Element.child(tag: String): Element? =
    generateSequence(firstChild) { it.nextSibling }.firstOrNull { it is Element && it.tagName == tag } as Element?
private fun Element.childText(tag: String) = child(tag)?.textContent?.trim().orEmpty()

/** Lee KML o KMZ. */
fun fromKml(bytes: ByteArray): Imported {
    val kml = if (bytes.size > 1 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            generateSequence { z.nextEntry }.firstOrNull { it.name.endsWith(".kml", true) } ?: throw IllegalArgumentException("El KMZ no trae un KML adentro")
            z.readBytes()
        }
    } else bytes
    val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(kml))
    val styles = doc.elements("Style").filter { it.hasAttribute("id") }.associateBy { it.getAttribute("id") }
    val maps = doc.elements("StyleMap").associate { m ->
        m.getAttribute("id") to m.elements("Pair").firstOrNull { it.childText("key") == "normal" }?.childText("styleUrl").orEmpty().removePrefix("#")
    }
    val items = ArrayList<Item>()
    var skipped = 0
    for (pm in doc.elements("Placemark")) {
        val data = pm.elements("Data").associateTo(HashMap()) { it.getAttribute("name") to it.childText("value") }
        val url = pm.childText("styleUrl").removePrefix("#")
        val style = pm.child("Style") ?: styles[maps[url] ?: url]
        if ("color" !in data) style?.elements("color")?.firstOrNull()?.textContent?.trim()?.takeIf { it.length == 8 }
            ?.let { data["color"] = "#" + it.substring(6, 8) + it.substring(4, 6) + it.substring(2, 4) }
        // Si el archivo es de la app, el título y la descripción originales vienen en los datos.
        if (data["id"].isNullOrEmpty()) { data["titulo"] = pm.childText("name"); data["descripcion"] = plain(pm.childText("description")) }
        data["carpeta"] = generateSequence(pm.parentNode) { it.parentNode }.filter { it is Element && it.tagName == "Folder" }
            .map { (it as Element).childText("name").replace('/', '-') }.toList().asReversed().joinToString("/")

        val found = ArrayList<Item?>()
        for ((tag, type) in listOf("Point" to Type.POINT, "LineString" to Type.LINE, "Polygon" to Type.POLYGON)) for (g in pm.elements(tag)) {
            if (type == Type.POINT && data["tipo"] == Type.LINE.key) continue // el punto invisible que lleva el nombre
            val pts = g.elements("coordinates").firstOrNull()?.textContent.orEmpty().trim().split(Regex("\\s+")).mapNotNull { t ->
                val n = t.split(',').mapNotNull { it.toDoubleOrNull() }
                if (n.size >= 2) validLatLng(n[1], n[0]) else null
            }
            found += if (type == Type.POLYGON && data["tipo"] == Type.CIRCLE.key && pts.size > 2) {
                // Un círculo se exporta como polígono; el centro es el punto medio de dos vértices opuestos.
                val b = pts[(pts.size - 1) / 2]
                itemFrom(data, listOf(LatLng((pts[0].lat + b.lat) / 2, (pts[0].lng + b.lng) / 2)))
            } else {
                val open = if (type == Type.POLYGON && pts.size > 1 && pts.first() == pts.last()) pts.dropLast(1) else pts
                itemFrom(data + ("tipo" to type.key), open)
            }
        }
        val ok = found.filterNotNull()
        if (ok.isEmpty()) skipped++
        // Un Placemark con varias figuras se separa: cada una necesita su propio id.
        items += ok.mapIndexed { i, it -> if (i == 0) it else it.copy(id = Item(pts = it.pts).id) }
    }
    return Imported(items, skipped)
}
