package co.diro.geomarcas

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import kotlin.math.max

fun photosDir(ctx: Context) = File(ctx.filesDir, "photos").apply { mkdirs() }
fun exportDir(ctx: Context) = File(ctx.cacheDir, "export").apply { mkdirs() }

fun shareUri(f: File): Uri = Uri.parse("content://co.diro.geomarcas.files/${f.parentFile!!.name}/${Uri.encode(f.name)}")

/** Entrega fotos y exportaciones a otras apps (cámara, WhatsApp...) solo con el permiso puntual de cada envío. */
class FilesProvider : ContentProvider() {
    override fun onCreate() = true

    private fun file(uri: Uri): File {
        val s = uri.pathSegments
        val dir = when (s.firstOrNull()) { "photos" -> photosDir(context!!); "export" -> exportDir(context!!); else -> null }
        if (dir == null || s.size != 2 || s[1].contains('/') || s[1].startsWith(".")) throw FileNotFoundException(uri.toString())
        return File(dir, s[1])
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.parseMode(mode))

    override fun getType(uri: Uri) = when (uri.lastPathSegment?.substringAfterLast('.')) {
        "jpg" -> "image/jpeg"
        "kml" -> "application/vnd.google-earth.kml+xml"
        "kmz" -> "application/vnd.google-earth.kmz"
        "csv" -> "text/csv"
        "png" -> "image/png"
        else -> "application/octet-stream"
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?) =
        file(uri).let { f ->
            val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            MatrixCursor(cols).apply {
                addRow(cols.map { when (it) { OpenableColumns.DISPLAY_NAME -> f.name; OpenableColumns.SIZE -> f.length(); else -> null } }.toTypedArray<Any?>())
            }
        }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}

/** Copia una foto al almacenamiento de la app, derecha y a máximo 1600 px. Devuelve null si no es una imagen legible. */
fun importPhoto(ctx: Context, uri: Uri): String? {
    val tmp = File(ctx.cacheDir, UUID.randomUUID().toString())
    try {
        ctx.contentResolver.openInputStream(uri)?.use { i -> tmp.outputStream().use { i.copyTo(it) } } ?: return null
        val bmp = decode(tmp, 1600) ?: return null
        val degrees = when (ExifInterface(tmp.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        val scale = minOf(1f, 1600f / max(bmp.width, bmp.height))
        val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postScale(scale, scale); postRotate(degrees) }, true)
        val name = UUID.randomUUID().toString() + ".jpg"
        File(photosDir(ctx), name).outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return name
    } catch (e: java.io.IOException) {
        return null
    } catch (e: SecurityException) {
        return null
    } finally { tmp.delete() }
}

/** Decodifica reducida: el lado mayor queda entre [size] y el doble. */
fun decode(f: File, size: Int): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    var sample = 1
    while (max(o.outWidth, o.outHeight) / (sample * 2) >= size) sample *= 2
    return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
}
