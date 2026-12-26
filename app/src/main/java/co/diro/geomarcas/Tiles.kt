package co.diro.geomarcas

import android.content.Context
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

/** [local] dibuja el mosaico sin internet; si es null, se baja de [url]. */
class Source(val key: String, val maxZoom: Int, val local: ((z: Int, x: Int, y: Int) -> Bitmap?)? = null, val url: (z: Int, x: Int, y: Int) -> String = { _, _, _ -> "" })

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

/** Mosaicos del mapa. Lo guardado en el celular se muestra de una; la red va aparte, para que una señal mala no lo frene. */
class Tiles(ctx: Context, private val onReady: () -> Unit) {
    private val dir = File(ctx.noBackupFilesDir, "tiles")
    private val main = Handler(Looper.getMainLooper())
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** Último momento en que se pidió cada mosaico en vuelo: si ya salió de la pantalla no se descarga. */
    private val wanted = ConcurrentHashMap<String, Long>()
    private val failed = ConcurrentHashMap<String, Long>()
    private val disk = pool(2)
    private val net = pool(4)

    /** Usa solo lo guardado, para revisar qué se vería en un sitio sin señal. */
    @Volatile var offline = false
        set(v) { field = v; failed.clear() }

    init { disk.execute(::prune) }

    // El último pedido va primero: lo que se está mirando ahora.
    private fun pool(n: Int) = ThreadPoolExecutor(n, n, 20, TimeUnit.SECONDS, object : LinkedBlockingDeque<Runnable>() {
        override fun offer(e: Runnable) = offerFirst(e)
    }).apply { allowCoreThreadTimeOut(true) }

    fun cached(s: Source, z: Int, x: Int, y: Int): Bitmap? = memory.get(key(s, z, x, y))

    /** Devuelve false si ya falló hace poco. */
    fun request(s: Source, z: Int, x: Int, y: Int): Boolean {
        val k = key(s, z, x, y)
        val now = SystemClock.elapsedRealtime()
        failed[k]?.let { if (now < it) return false else failed.remove(k) }
        if (wanted.put(k, now) == null) disk.execute { read(s, z, x, y, k) }
        return true
    }

    private fun read(s: Source, z: Int, x: Int, y: Int, k: String) {
        val f = File(dir, k)
        val b = if (s.local != null) s.local.invoke(z, x, y) else if (f.exists()) BitmapFactory.decodeFile(f.path) else null
        if (b != null) memory.put(k, b)
        val fresh = System.currentTimeMillis() - f.lastModified() < 30L * 24 * 3600 * 1000
        if (s.local == null && !offline && (b == null || !fresh)) {
            net.execute { if (b != null || SystemClock.elapsedRealtime() - (wanted[k] ?: 0) < 3000) download(s, z, x, y, k, f, b != null); done(k) }
            if (b != null) main.post(onReady)
            return
        }
        if (b == null) failed[k] = SystemClock.elapsedRealtime() + if (s.local != null) 3_600_000 else 20_000
        done(k)
    }

    private fun done(k: String) { wanted.remove(k); main.post(onReady) }

    private fun download(s: Source, z: Int, x: Int, y: Int, k: String, f: File, saved: Boolean) {
        var retryIn = 20_000L
        try {
            val c = URL(s.url(z, x, y)).openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", "GeoMarcas/1.0 (Android; co.diro.geomarcas)")
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            try {
                if (c.responseCode == 200) {
                    val bytes = c.inputStream.use { it.readBytes() }
                    val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (b != null) {
                        f.parentFile!!.mkdirs()
                        val tmp = File(f.path + "." + Thread.currentThread().id)
                        tmp.writeBytes(bytes)
                        tmp.renameTo(f)
                        memory.put(k, b)
                        return
                    }
                } else if (c.responseCode == 404) retryIn = 3_600_000
            } finally { c.disconnect() }
        } catch (e: IOException) { /* sin señal: queda lo guardado, aunque sea viejo */ }
        if (!saved) failed[k] = SystemClock.elapsedRealtime() + retryIn
    }

    private fun prune() {
        val files = dir.walk().filter { it.isFile }.sortedBy { it.lastModified() }.toList()
        var size = files.sumOf { it.length() }
        for (f in files) { if (size < 1_500_000_000) break; size -= f.length(); f.delete() }
    }

    private fun key(s: Source, z: Int, x: Int, y: Int) = "${s.key}/$z/$x/$y"
}
