package co.diro.geomarcas

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class Source(val key: String, val maxZoom: Int, val local: SQLiteDatabase? = null, val url: (z: Int, x: Int, y: Int) -> String)
fun mapsDir(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "mapas").apply { mkdirs() }

/** Mapa sin conexión en formato MBTiles (una base SQLite con las imágenes). Falla si el archivo no sirve. */
fun offlineLayer(f: File): Layer {
    val db = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
    val format = db.rawQuery("SELECT value FROM metadata WHERE name='format'", null).use { if (it.moveToFirst()) it.getString(0) else "" }
    require(format != "pbf") { "Es un MBTiles vectorial; la app usa los de imagen (PNG o JPG)" }
    val zoom = db.rawQuery("SELECT MAX(zoom_level) FROM tiles", null).use { if (it.moveToFirst() && !it.isNull(0)) it.getInt(0) else throw IllegalArgumentException("El archivo no trae mapas") }
    return Layer(f.nameWithoutExtension, "Mapa sin conexión", Source("local-" + f.name, zoom, db) { _, _, _ -> "" })
}

class Layer(val name: String, val credit: String, vararg val sources: Source)

private fun esri(service: String) = { z: Int, x: Int, y: Int ->
    // blankTile=false: responde 404 donde no hay foto, en vez de una imagen gris que taparía el mapa.
    "https://server.arcgisonline.com/ArcGIS/rest/services/$service/MapServer/tile/$z/$y/$x?blankTile=false"
}
private val IMAGERY = Source("esri", 19, url = esri("World_Imagery"))

val LAYERS = listOf(
    Layer("Calles", "© OpenStreetMap", Source("osm", 19) { z, x, y -> "https://tile.openstreetmap.org/$z/$x/$y.png" }),
    Layer("Satélite", "Esri, Maxar, Earthstar Geographics", IMAGERY),
    Layer("Satélite con nombres", "Esri, Maxar, Earthstar Geographics", IMAGERY,
        Source("esri-vias", 19, url = esri("Reference/World_Transportation")), Source("esri-nombres", 19, url = esri("Reference/World_Boundaries_and_Places"))),
    Layer("Topográfico", "© OpenStreetMap, SRTM · OpenTopoMap (CC-BY-SA)", Source("topo", 17) { z, x, y -> "https://tile.opentopomap.org/$z/$x/$y.png" })
)

/** Mosaicos del mapa: memoria, disco (sirve sin señal en las zonas ya vistas) y red. */
class Tiles(ctx: Context, private val onReady: () -> Unit) {
    private val dir = File(ctx.noBackupFilesDir, "tiles")
    private val main = Handler(Looper.getMainLooper())
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** Último momento en que se pidió cada mosaico en vuelo: si ya salió de la pantalla no se descarga. */
    private val wanted = ConcurrentHashMap<String, Long>()
    private val failed = ConcurrentHashMap<String, Long>()

    // El último pedido va primero: lo que se está mirando ahora.
    private val pool = ThreadPoolExecutor(4, 4, 20, TimeUnit.SECONDS, object : LinkedBlockingDeque<Runnable>() {
        override fun offer(e: Runnable) = offerFirst(e)
    }).apply { allowCoreThreadTimeOut(true) }

    init { pool.execute(::prune) }

    fun cached(s: Source, z: Int, x: Int, y: Int): Bitmap? = memory.get(key(s, z, x, y))

    /** Devuelve false si ya falló hace poco. */
    fun request(s: Source, z: Int, x: Int, y: Int): Boolean {
        val k = key(s, z, x, y)
        val now = SystemClock.elapsedRealtime()
        failed[k]?.let { if (now < it) return false else failed.remove(k) }
        if (wanted.put(k, now) == null) pool.execute {
            try {
                if (SystemClock.elapsedRealtime() - (wanted[k] ?: 0) < 3000) load(s, z, x, y, k)
            } finally { wanted.remove(k) }
            main.post(onReady)
        }
        return true
    }

    private fun load(s: Source, z: Int, x: Int, y: Int, k: String) {
        if (s.local != null) {
            // MBTiles cuenta las filas de sur a norte.
            val bytes = s.local.rawQuery("SELECT tile_data FROM tiles WHERE zoom_level=$z AND tile_column=$x AND tile_row=${(1 shl z) - 1 - y}", null).use { if (it.moveToFirst()) it.getBlob(0) else null }
            val b = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            if (b != null) memory.put(k, b) else failed[k] = SystemClock.elapsedRealtime() + 3_600_000
            return
        }
        val f = File(dir, k)
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 30L * 24 * 3600 * 1000
        var retryIn = 20_000L
        if (!fresh) try {
            val c = URL(s.url(z, x, y)).openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", "GeoMarcas/1.0 (Android; co.diro.geomarcas)")
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            try {
                if (c.responseCode == 200) {
                    f.parentFile!!.mkdirs()
                    val tmp = File(f.path + "." + Thread.currentThread().id)
                    c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                    tmp.renameTo(f)
                } else if (c.responseCode == 404) retryIn = 3_600_000
            } finally { c.disconnect() }
        } catch (e: IOException) { /* sin señal: se usa lo guardado, aunque sea viejo */ }
        val bmp = if (f.exists()) BitmapFactory.decodeFile(f.path) else null
        if (bmp != null) memory.put(k, bmp)
        else {
            f.delete()
            failed[k] = SystemClock.elapsedRealtime() + retryIn
        }
    }

    private fun prune() {
        val files = dir.walk().filter { it.isFile }.sortedBy { it.lastModified() }.toList()
        var size = files.sumOf { it.length() }
        for (f in files) { if (size < 400_000_000) break; size -= f.length(); f.delete() }
    }

    private fun key(s: Source, z: Int, x: Int, y: Int) = "${s.key}/$z/$x/$y"
}
