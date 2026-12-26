package co.diro.geomarcas

import android.app.DownloadManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.mapsforge.core.model.Tile
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.layer.labels.MapDataStoreLabelStore
import org.mapsforge.map.layer.renderer.DatabaseRenderer
import org.mapsforge.map.layer.renderer.RendererJob
import org.mapsforge.map.model.DisplayModel
import org.mapsforge.map.reader.MapFile
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes
import org.mapsforge.map.rendertheme.rule.RenderThemeFuture
import java.io.File
import kotlin.concurrent.thread

fun mapsDir(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "mapas").apply { mkdirs() }
fun mapFiles(ctx: Context) = mapsDir(ctx).listFiles().orEmpty().filter { it.extension == "map" || it.extension == "mbtiles" }.sortedBy { it.name }

/** Un mapa guardado en el celular. Falla con una excepción si el archivo no sirve. */
fun offlineLayer(ctx: Context, f: File): Layer {
    val (zoom, draw) = if (f.extension == "map") mapsforge(ctx, f) else mbtiles(f)
    return Layer(f.nameWithoutExtension, if (f.extension == "map") "© OpenStreetMap · Mapsforge" else "Mapa sin conexión", Source("local-" + f.name, zoom, draw))
}

/** Mapsforge: calles, construcciones y nombres de un país entero, dibujados en el celular. */
private fun mapsforge(ctx: Context, f: File): Pair<Int, (Int, Int, Int) -> Bitmap?> {
    AndroidGraphicFactory.createInstance(ctx.applicationContext)
    val g = AndroidGraphicFactory.INSTANCE
    val map = MapFile(f, "es")
    val display = DisplayModel()
    val theme = RenderThemeFuture(g, MapsforgeThemes.DEFAULT, display)
    thread { theme.run() }
    val renderer = DatabaseRenderer(map, g, null, MapDataStoreLabelStore(map, theme, 1f, display, g), true, false, null)
    return 20 to { z, x, y ->
        val tile = Tile(x, y, z.toByte(), 512)
        if (!map.supportsTile(tile)) null else renderer.executeJob(RendererJob(tile, map, theme, display, 1f, false, false))?.let(AndroidGraphicFactory::getBitmap)
    }
}

/** MBTiles: una base SQLite con las imágenes ya hechas, por ejemplo desde QGIS. */
private fun mbtiles(f: File): Pair<Int, (Int, Int, Int) -> Bitmap?> {
    val db = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
    val format = db.rawQuery("SELECT value FROM metadata WHERE name='format'", null).use { if (it.moveToFirst()) it.getString(0) else "" }
    require(format != "pbf") { "Es un MBTiles vectorial; la app usa los de imagen (PNG o JPG)" }
    val zoom = db.rawQuery("SELECT MAX(zoom_level) FROM tiles", null).use { if (it.moveToFirst() && !it.isNull(0)) it.getInt(0) else throw IllegalArgumentException("El archivo no trae mapas") }
    return zoom to { z, x, y ->
        // MBTiles cuenta las filas de sur a norte.
        db.rawQuery("SELECT tile_data FROM tiles WHERE zoom_level=$z AND tile_column=$x AND tile_row=${(1 shl z) - 1 - y}", null)
            .use { if (it.moveToFirst()) it.getBlob(0) else null }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }
}

/** Baja el mapa de calles de Colombia con el gestor de descargas de Android: sigue aunque se cierre la app. */
object ColombiaMap {
    private const val PARTIAL = "colombia.map.parcial"
    private fun url() = if (Store.debug) "http://10.0.2.2:8080/colombia.map" else "https://download.mapsforge.org/maps/v5/south-america/colombia.map"
    private fun file(ctx: Context) = File(mapsDir(ctx), "Colombia sin internet.map")
    private fun manager(ctx: Context) = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun exists(ctx: Context) = file(ctx).exists()

    fun start(ctx: Context, mobileData: Boolean) {
        File(mapsDir(ctx), PARTIAL).delete()
        Store.download = manager(ctx).enqueue(
            DownloadManager.Request(Uri.parse(url())).setTitle("Mapa de Colombia").setDescription("GeoMarcas").setAllowedOverMetered(mobileData).setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(ctx, "mapas", PARTIAL)
        )
    }

    fun cancel(ctx: Context) { manager(ctx).remove(Store.download); Store.download = 0 }

    /** Null si no hay descarga en curso. Al terminar deja el archivo en su sitio y llama a [onEnd] con el error, o null si salió bien. */
    fun progress(ctx: Context, onEnd: (String?) -> Unit = {}): String? {
        if (Store.download == 0L) return null
        manager(ctx).query(DownloadManager.Query().setFilterById(Store.download)).use { c ->
            fun long(n: String) = c.getLong(c.getColumnIndexOrThrow(n))
            val status = if (c.moveToFirst()) long(DownloadManager.COLUMN_STATUS).toInt() else DownloadManager.STATUS_FAILED
            when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    Store.download = 0
                    val ok = File(mapsDir(ctx), PARTIAL).renameTo(file(ctx))
                    onEnd(if (ok) null else "No se pudo guardar el mapa")
                }
                DownloadManager.STATUS_FAILED -> { cancel(ctx); onEnd("No se pudo bajar el mapa. Revisa el internet y el espacio libre") }
                else -> {
                    val total = long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                    if (total <= 0) return if (status == DownloadManager.STATUS_RUNNING) "empezando" else "esperando internet"
                    return "${long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR) * 100 / total} % de ${total / 1_000_000} MB" + if (status == DownloadManager.STATUS_PAUSED) ", en pausa" else ""
                }
            }
        }
        return null
    }
}
