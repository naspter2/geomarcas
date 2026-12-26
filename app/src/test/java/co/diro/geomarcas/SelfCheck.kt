package co.diro.geomarcas

import org.json.JSONObject
import java.util.Random
import kotlin.math.abs

/** Pruebas sin dependencias: `main` falla con una excepción si algo está mal. */
fun main() {
    fun near(a: Double, b: Double, tol: Double, what: String) = check(abs(a - b) <= tol) { "$what: $a, se esperaba $b" }
    val v = LatLng(10.4631, -73.2532)

    // Distancias contra valores WGS84 conocidos: 1' de latitud en el ecuador = 1842,90 m; 1° de longitud = 111319,49 m.
    near(distance(LatLng(-1 / 120.0, 0.0), LatLng(1 / 120.0, 0.0)), 1842.90, 0.05, "minuto de latitud")
    near(distance(LatLng(0.0, 0.0), LatLng(0.0, 0.5)) * 2, 111319.49, 0.1, "grado de longitud")
    near(distance(LatLng(4.711, -74.0721), LatLng(10.4631, -73.2532)), 642_531.6, 100.0, "Bogotá-Valledupar") // GeographicLib
    near(distance(v, LatLng(10.4731, -73.2432)), 1556.290, 0.005, "1,5 km en Valledupar")
    val (mLat, mLng) = metersPerDegree(v.lat)
    fun off(dx: Double, dy: Double) = LatLng(v.lat + dy / mLat, v.lng + dx / mLng)
    val square = listOf(v, off(100.0, 0.0), off(100.0, 100.0), off(0.0, 100.0))
    near(polygonArea(square), 10_000.0, 1.0, "área")
    near(pathLength(square, true), 400.0, 0.05, "perímetro")
    near(polygonArea(circlePoints(v, 50.0, 720)), Math.PI * 2500, 1.0, "círculo")
    near(yToLat(latToY(v.lat)), v.lat, 1e-10, "mercator lat"); near(xToLng(lngToX(v.lng)), v.lng, 1e-10, "mercator lng")

    // Promedio: 60 lecturas con ruido de 3 m, 8 iniciales malas (30 m) y 3 saltos de 80 m.
    val r = Random(7)
    fun fix(dx: Double, dy: Double, acc: Double, sp: Double = 0.1) = off(dx, dy).let { Fix(it.lat, it.lng, acc, 170 + r.nextGaussian(), sp) }
    val fixes = List(8) { fix(25.0, 25.0, 30.0) } + List(60) { fix(r.nextGaussian() * 2, r.nextGaussian() * 2, 3.8 + r.nextDouble()) } + List(3) { fix(80.0, -10.0, 4.0) }
    val p = average(fixes)!!
    check(distance(p.pos, v) < 0.8) { "promedio a ${distance(p.pos, v)} m" }
    check(p.discarded >= 11 && p.used >= 50) { "usadas ${p.used}, botadas ${p.discarded}" }
    check(p.err in 3.5..5.0) { "el error no puede prometer más que el chip: ${p.err}" }
    check(!p.moving && average(fixes + List(5) { fix(0.0, 0.0, 4.0, 1.6) })!!.moving)
    check(average(emptyList()) == null && average(listOf(Fix(1.0, 1.0, 0.0, null, 0.0))) == null)
    average(listOf(Fix(1.0, 2.0, 5.0, null, 0.0)))!!.let { check(it.pos == LatLng(1.0, 2.0) && it.alt == null && it.err == 5.0) }
    // Promediar no arregla un sesgo común a todas las lecturas: el error informado debe seguir cubriéndolo.
    average(List(60) { fix(4.0, 0.0, 4.5) })!!.let { check(it.err >= distance(it.pos, v)) }

    near(distanceError(3.0, 4.0), 5.0, 1e-9, "error de una distancia")
    check(ELECTRIC_FIELDS.none { it.name.lowercase() in RESERVED } && decodeFields(encodeFields(ELECTRIC_FIELDS)) == ELECTRIC_FIELDS)
    check(ELECTRIC_FIELDS.all { f -> f.options.none { ',' in it } }) // la coma separa las opciones marcadas
    fun shown(group: String, equipment: String = "") = ELECTRIC_FIELDS.filter { it.appliesTo(group, equipment) }.map { it.name }
    check("Capacidad kVA" !in shown(POLES) && "Capacidad kVA" in shown(POLES, "Pararrayos, Transformador") && "MT del transformador" in shown(TRANSFORMERS))
    check("Altura del poste" !in shown("Medición y usuarios") && "NIC" in shown("Medición y usuarios") && "NIC" !in shown(POLES, TRANSFORMER))

    // Coordenadas
    check(formatCoords(v, 0) == "10.463100, -73.253200")
    check(formatCoords(v, 2) == "10° 27' 47.16\" N, 73° 15' 11.52\" W") { formatCoords(v, 2) }
    check(formatCoords(LatLng(9.99999999, -0.99999999), 2) == "10° 00' 00.00\" N, 1° 00' 00.00\" W") { formatCoords(LatLng(9.99999999, -0.99999999), 2) }
    for (s in listOf("10.4631, -73.2532", "10.4631 -73.2532", "10,4631; -73,2532", "10,4631, -73,2532", formatCoords(v, 1), formatCoords(v, 2), "10°27'47.16\"N 73°15'11.52\"O"))
        parseCoords(s).let { check(it != null && distance(it, v) < 0.3) { "$s -> $it" } }
    for (s in listOf("Valledupar", "calle 16 9-30", "95.0, 10.0", "10.46", "", "10°N 20°N")) check(parseCoords(s) == null) { s }

    // Ida y vuelta
    val t = 1_766_700_000_000L
    val items = listOf(
        Item(id = "a", title = "Poste \"7\"; ñandú, <b>&", desc = "línea 1\nlínea 2", folder = "Zona/Norte", color = COLORS[4], icon = "sign-pole", pts = listOf(v),
            alt = 169.5, err = 3.8, samples = 30, fields = mapOf("Medidor" to "00123", "Nota" to "=HYPERLINK(1)", "Tel" to "+57 300 1"), author = "Juan", photos = listOf("ab-1.jpg"), created = t, updated = t),
        Item(id = "b", type = Type.POLYGON, title = "Lote", pts = square, created = t, updated = t),
        Item(id = "c", type = Type.LINE, title = "Red", folder = "Zona", pts = square.take(3), created = t, updated = t),
        Item(id = "d", type = Type.CIRCLE, title = "Radio", pts = listOf(v), radius = 50.0, created = t, updated = t)
    )
    fun same(back: Imported, what: String) {
        check(back.skipped == 0 && back.items.size == 4) { "$what: ${back.items.size} elementos, ${back.skipped} omitidos" }
        val m = back.items.associateBy { it.id }
        for (o in items) {
            val n = m.getValue(o.id)
            check(n.copy(pts = o.pts, photos = o.photos) == o) { "$what cambió:\n$o\n$n" }
            check(n.pts.size == o.pts.size && n.pts.zip(o.pts).all { (x, y) -> distance(x, y) < 0.05 }) { "$what movió los puntos de ${o.id}" }
        }
    }
    same(fromCsv(toCsv(items, true)), "CSV Excel"); same(fromCsv(toCsv(items, false)), "CSV estándar"); same(fromKml(toKml(items).toByteArray()), "KML")
    for (o in items) Item.fromJson(JSONObject(o.toJson().toString())).let { check(it == o.copy(pts = it.pts) && it.pts.size == o.pts.size) { "JSON $it" } }
    check("'=HYPERLINK" in toCsv(items, true) && "\"10,4631\";\"-73,2532\"" in toCsv(items, true)) { toCsv(items, true) }

    // Archivos ajenos
    val other = fromCsv("Name,Latitude,Longitude,NIC\nCasa,10.1,-73.1,555\nMala,abc,1,\nFuera,99,1,\n")
    check(other.items.size == 1 && other.skipped == 2 && other.items[0].fields == mapOf("NIC" to "555") && other.items[0].title == "Casa")
    check(runCatching { fromCsv("a,b\n1,2\n") }.exceptionOrNull() is IllegalArgumentException)
    val g = fromKml("""<?xml version="1.0"?><kml><Document><Style id="s"><IconStyle><color>ff0000ff</color></IconStyle></Style><StyleMap id="m"><Pair><key>normal</key><styleUrl>#s</styleUrl></Pair></StyleMap>
        <Folder><name>A</name><Folder><name>B</name><Placemark><name>X</name><styleUrl>#m</styleUrl><MultiGeometry><Point><coordinates>-73.1,10.1,0</coordinates></Point><LineString><coordinates>-73.1,10.1,0 -73.2,10.2,0</coordinates></LineString></MultiGeometry></Placemark></Folder></Folder>
        <Placemark><name>vacío</name></Placemark></Document></kml>""".toByteArray())
    check(g.items.size == 2 && g.skipped == 1 && g.items[0].folder == "A/B" && hex(g.items[0].color) == "#FF0000" && g.items[0].id != g.items[1].id) { g.items }
    // KMZ: pines y fotos adentro, y de vuelta en la app sin perder nada
    val kmz = java.io.ByteArrayOutputStream().also { writeKmz(it, items, pin = { byteArrayOf(1) }) { n -> n.byteInputStream() } }.toByteArray()
    val names = java.util.zip.ZipInputStream(kmz.inputStream()).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
    check(names == listOf("doc.kml", "files/pin_2457C5_sign-pole.png", "files/ab-1.jpg")) { names }
    fromKml(kmz).let { back -> same(back, "KMZ"); check(back.items.single { it.id == "a" }.photos == listOf("ab-1.jpg")) }
    var photo = ""
    extractPhotos(kmz.inputStream(), setOf("ab-1.jpg")) { n, i -> photo = n + String(i.readBytes()) }
    check(photo == "ab-1.jpgab-1.jpg") { photo }
    check(itemFrom(mapOf("latitud" to "1", "longitud" to "1", PHOTO_FILES to "../x.jpg;/etc/a.jpg;b.jpg"))!!.photos == listOf("b.jpg"))
    val named = toKml(items, kmz = true, kind = { if (it.type == Type.POINT) "Poste & trafo" else "" })
    check("&lt;b&gt;Poste &amp;amp; trafo&lt;/b&gt;" in named && named.split("<BalloonStyle>").size - 1 == items.count { it.type == Type.POINT }); same(fromKml(named.toByteArray()), "KML con nombre del icono")
    java.io.File("/tmp/prueba.kml").takeIf { System.getenv("GUARDAR_KML") != null }?.writeText(named)

    // Carpetas
    check(ancestors("A/B/C") == listOf("A", "A/B", "A/B/C") && cleanFolder(" A / /B/ ") == "A/B")
    items[0].let { check(it.isIn("Zona") && it.isIn("Zona/Norte") && !it.isIn("Zon") && !it.isIn("") && items[1].isIn("")) }
    check(items[0].moved("Zona", "Sur/Vieja").folder == "Sur/Vieja/Norte" && items[0].moved("Zona/Norte", "").folder == "")

    // Duplicados: sobra el más viejo; a 5 m ya es otro sitio
    val twin = items[0].copy(id = "a2", pts = listOf(off(1.0, 1.0)), updated = t + 5000)
    check(duplicates(items + twin, setOf(Same.PLACE)).map { it.id } == listOf("a"))
    check(duplicates(items + twin.copy(pts = listOf(off(5.0, 0.0))), setOf(Same.PLACE)).isEmpty())
    check(duplicates(items + twin.copy(title = "otro"), setOf(Same.PLACE, Same.TITLE)).isEmpty())

    // Ruta: 1 km recto a 10 m/s, luego 5 min parado con ruido, un salto de 3 km y lecturas malas
    val track = Track()
    for (i in 0..100) track.add(off(i * 10.0, r.nextGaussian()), 4.0, 100.0 + i / 10.0, 10.0, t + i * 1000L)
    for (i in 1..300) track.add(off(1000 + r.nextGaussian() * 1.2, r.nextGaussian() * 1.2), 5.0, 110.0, 0.2, t + 100_000 + i * 1000L)
    check(!track.add(off(4000.0, 0.0), 5.0, 110.0, 10.0, t + 401_000) && !track.add(off(1100.0, 0.0), 60.0, 110.0, 10.0, t + 402_000))
    near(track.meters, 1000.0, 25.0, "ruta"); near(track.maxSpeed, 10.0, 0.01, "velocidad máxima"); near(track.climb, 10.0, 0.01, "altura")
    check(track.stats()["Duración"] == "0:06:41") { track.stats() }

    // Una ruta larga cabe en una celda y casi no cambia de largo
    val long = List(6000) { off(it * 5.0, 300 * Math.sin(it / 60.0) + r.nextGaussian()) }
    val short = simplify(long, MAX_CELL_POINTS)
    check(short.size in 200..MAX_CELL_POINTS && short.first() == long.first() && short.last() == long.last() && encodePts(short).length < 32_767) { short.size }
    check(long.all { p -> short.zipWithNext().any { (a, b) -> distance(a, p) + distance(p, b) - distance(a, b) < 6 } })
    check(simplify(square, 1300) === square)

    val defs = listOf(Field("Tensión", FieldType.CHOICE, listOf("13,2 kV", "34,5 kV")), Field("Tel", FieldType.PHONE))
    check(decodeFields(encodeFields(defs)) == defs && decodeFields("").isEmpty())
    check(fromKml("<kml><Placemark><name>Z</name><description>&lt;p&gt;Hola&lt;br&gt;mundo&lt;/p&gt;</description><Point><coordinates>-73,10</coordinates></Point></Placemark></kml>".toByteArray()).items[0].desc == "Hola\nmundo")
    // Línea completa: sigue a los postes de su carpeta en orden, crece, y no toma medidores ni otras carpetas
    fun pole(id: String, x: Double, secs: Int, icon: String = "poste-concreto", folder: String = "HT 1") =
        Item(id = id, icon = icon, folder = folder, pts = listOf(off(x, 0.0).rounded()), created = t + secs * 1000L, updated = t)
    val poles = listOf(pole("p2", 40.0, 60), pole("p1", 0.0, 0), pole("m", 20.0, 30, "meter-electric"), pole("p3", 90.0, 90, "poste-transformador", "HT 1/Norte"), pole("x", 500.0, 10, folder = "HT 10"))
    check(supports(poles, "HT 1").map { it.id } == listOf("p1", "p2", "p3"))
    val full = Item(id = FULL_LINE + "1", type = Type.LINE, folder = "HT 1", title = "Línea completa", pts = supports(poles, "HT 1").take(2).map { it.pts[0] },
        fields = mapOf(PHASES to "3 fases", MATERIAL to "ACSR", CALIBER to "1/0 AWG"), created = t, updated = t)
    val grown = followSupports(poles + full).single()
    near(grown.length, 90.0, 0.05, "línea completa"); check(grown.pts.size == 3 && grown.isFullLine && grown.conductor == "3 fases · ACSR 1/0 AWG") { grown }
    check(followSupports(poles + grown).isEmpty()) { "no debe reescribirse si nada cambió" }
    check(followSupports(listOf(poles[0], full)).isEmpty()) { "con un solo poste se conserva la línea" }
    // Tramo parcial: se mueve con el poste corregido; las rutas no
    val part = Item(id = "t", type = Type.LINE, title = "Tramo 4", folder = "HT 1", pts = listOf(poles[1].pts[0], poles[0].pts[0]))
    val route = part.copy(id = "r", fields = mapOf("Duración" to "0:01:00"))
    check(moveVertices(listOf(part, route, full), poles[0].pts[0], v).single().let { it.id == "t" && it.pts[1] == v })
    check(nextSpanName(listOf(part), "HT 1") == "Tramo 5" && nextSpanName(listOf(part), "HT 2") == "Tramo 1")
    near(distance(middle(grown.pts), off(45.0, 0.0)), 0.0, 0.05, "mitad")
    for (text in listOf(toKml(listOf(grown)), toKml(listOf(grown), kmz = true))) fromKml(text.toByteArray()).let { b -> check(b.items.single().copy(pts = grown.pts) == grown.copy(updated = grown.updated / 1000 * 1000)) { b.items } }
    fromCsv(toCsv(listOf(grown), true)).items.single().let { check(it.isFullLine && it.pts == grown.pts && it.fields == grown.fields) { it } }
    check(summary(poles.filter { it.isIn("HT 1") } + grown + part) == "3 postes · 1 con transformador · 1 punto más · 90,0 m de línea") { summary(poles.filter { it.isIn("HT 1") } + grown + part) }
    check(exportName("Valledupar/HT 5501", "12345", " Juan  Poveda ") == "Valledupar - HT 5501_MT 12345_Juan Poveda" && exportName("", "MT-9/8", "") == "GeoMarcas_MT-9 8") { exportName("", "MT-9/8", "") }
    check(commonFolder(poles) == "" && commonFolder(poles.filter { it.isIn("HT 1") }) == "HT 1" && commonFolder(listOf(poles[3])) == "HT 1/Norte")
    check("<Document><name>HT 1 · MT 5 &amp; 6</name>" in toKml(poles, title = "HT 1 · MT 5 & 6"))
    val post = Item(pts = listOf(LatLng(10.470222, -73.293781)), title = "Poste 1", err = 1.8)
    check(stampLines(post, "E123") == listOf("MT E123 · Poste 1", "GPS 10.470222, -73.293781 · ±1,8 m")) { stampLines(post, "E123") }
    check(stampLines(post.copy(err = null), "") == listOf("Poste 1", "Punto 10.470222, -73.293781 · puesto a mano"))
    check(PHOTO_NAME.matches("camara-" + java.util.UUID.randomUUID() + ".jpg"))
    // Letreros: al lado de la línea, y nunca uno encima de otro
    check(besideLine(0f, 0f, 100f, 0f, 40f, 16f, 4f).take(2) == listOf(50f to -12f, 50f to 12f)) { besideLine(0f, 0f, 100f, 0f, 40f, 16f, 4f) }
    check(besideLine(0f, 100f, 0f, 0f, 40f, 16f, 4f).take(2) == listOf(24f to 50f, -24f to 50f)) { besideLine(0f, 100f, 0f, 0f, 40f, 16f, 4f) }
    val room = Room().apply { add(50f, -12f, 40f, 16f) }
    val spots = besideLine(0f, 0f, 100f, 0f, 40f, 16f, 4f)
    check(room.place(spots, 40f, 16f) == 50f to 12f && room.place(spots, 40f, 16f) == null) { "dos letreros montados" }
    room.clear(); room.lines += floatArrayOf(0f, -12f, 100f, -12f)
    check(room.place(spots.take(1), 40f, 16f) == null && room.place(spots, 40f, 16f) == 50f to 12f && room.place(spots.take(1), 40f, 16f, overLines = true) == 50f to -12f) { "letrero sobre una línea" }
    check(distanceTo(floatArrayOf(0f, 0f, 10f, 0f), 13f, 4f) == 5f && distanceTo(floatArrayOf(0f, 0f, 10f, 0f), 5f, 4f) == 4f && distanceTo(floatArrayOf(1f, 1f, 1f, 1f), 1f, 3f) == 2f)
    check(crosses(floatArrayOf(0f, 0f, 10f, 10f), 4f, 4f, 6f, 6f) && !crosses(floatArrayOf(0f, 0f, 10f, 10f), 6f, 0f, 9f, 3f) && !crosses(floatArrayOf(0f, 0f, 3f, 3f), 4f, 4f, 6f, 6f))
    java.io.File("/tmp/linea.kml").takeIf { System.getenv("GUARDAR_KML") != null }?.writeText(toKml(listOf(grown), kmz = true))
    check(CONDUCTORS.keys == CALIBERS.keys && CALIBERS.values.flatten().none { ',' in it })
    val old = listOf(Field("NIC", FieldType.TEXT), Field(VOLTAGE, FieldType.CHOICE, listOf("13.2 kV"), listOf(POLES)))
    withLineFields(old).let { f -> check(f.map { it.name } == listOf("NIC", VOLTAGE, PHASES, MATERIAL, CALIBER) && LINES in f[1].groups && withLineFields(f) == f) { f } }

    println("OK: todas las pruebas pasaron")
}
