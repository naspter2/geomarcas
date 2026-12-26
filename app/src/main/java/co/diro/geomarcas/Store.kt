package co.diro.geomarcas

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject
import java.io.File

/** Un cambio leído del Google Sheet. Sin [item] significa que lo borraron. */
class Remote(val id: String, val updated: Long, val item: Item?)

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.debug = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        Store.open(this)
        Icons.open(this)
    }
}

/** Los puntos viven en SQLite; [items] es la copia en memoria y solo se toca desde el hilo principal. */
object Store {
    lateinit var prefs: SharedPreferences
        private set
    private lateinit var db: SQLiteDatabase
    private lateinit var photos: File
    /** Solo en las compilaciones de prueba: deja conectarse a una hoja simulada. */
    var debug = false
    /** Lo último que llegó de otro celular o de la hoja. */
    var news: Item? = null
        private set
    /** Avisa a la pantalla abierta que llegaron puntos del equipo. */
    var onRemote: () -> Unit = {}
    val items = ArrayList<Item>()

    fun open(ctx: Context) {
        photos = photosDir(ctx)
        prefs = ctx.getSharedPreferences("ajustes", Context.MODE_PRIVATE)
        db = object : SQLiteOpenHelper(ctx, "geomarcas.db", null, 1) {
            override fun onCreate(d: SQLiteDatabase) {
                // pending: falta subir el último cambio. uploaded: ya existe en el Google Sheet.
                d.execSQL("CREATE TABLE items(id TEXT PRIMARY KEY, json TEXT NOT NULL, updated INTEGER NOT NULL, deleted INTEGER NOT NULL, pending INTEGER NOT NULL, uploaded INTEGER NOT NULL)")
            }
            override fun onUpgrade(d: SQLiteDatabase, from: Int, to: Int) = Unit
        }.writableDatabase
        if (fieldJson.isNotBlank() && !prefs.contains("campos_linea")) fields = withLineFields(fields)
        prefs.edit().putBoolean("campos_linea", true).apply()
        db.rawQuery("SELECT json FROM items WHERE deleted=0", null).use { while (it.moveToNext()) items += Item.fromJson(JSONObject(it.getString(0))) }
    }

    operator fun get(id: String) = items.firstOrNull { it.id == id }

    fun save(changed: List<Item>) {
        val list = changed.map { it.copy(pts = it.pts.map(LatLng::rounded)) }
        val moved = list.filter { it.type == Type.POINT && !it.deleted }.mapNotNull { n -> this[n.id]?.let { it.pts[0] to n.pts[0] } }.filter { it.first != it.second }
        store(list)
        for ((from, to) in moved) store(moveVertices(items, from, to))
        store(followSupports(items))
    }

    private fun store(changed: List<Item>) {
        if (changed.isEmpty()) return
        db.beginTransaction()
        try {
            changed.forEach { write(it, pending = true) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        val byId = changed.associateBy { it.id }
        items.removeAll { it.id in byId }
        items += changed.filter { !it.deleted }
    }

    private fun write(it: Item, pending: Boolean) {
        val v = ContentValues().apply {
            put("json", it.toJson().toString()); put("updated", it.updated); put("deleted", if (it.deleted) 1 else 0); put("pending", if (pending) 1 else 0)
            if (!pending) put("uploaded", 1)
        }
        if (db.update("items", v, "id=?", arrayOf(it.id)) == 0) {
            v.put("id", it.id)
            if (pending) v.put("uploaded", 0)
            db.insertOrThrow("items", null, v)
        }
    }

    fun delete(list: List<Item>) {
        val now = System.currentTimeMillis()
        save(list.map { it.copy(deleted = true, updated = now, photos = emptyList()) })
        list.forEach(::deletePhotos)
        // Lo que nunca subió no necesita avisarle al Sheet que se borró.
        db.delete("items", "deleted=1 AND uploaded=0", null)
    }

    private fun deletePhotos(it: Item) = it.photos.forEach { p -> File(photos, p).delete() }

    /** Aplica lo que vino del Google Sheet. Gana siempre la versión más nueva. [last]: no faltan más páginas por llegar. */
    fun receive(changes: List<Remote>, cursor: Long, last: Boolean) {
        var applied = false
        db.beginTransaction()
        try {
            for (r in changes) {
                val local = this[r.id]
                if (local != null && local.updated / 1000 >= r.updated / 1000) continue
                // Borrado aquí y todavía sin subir: no debe revivir.
                val gone = db.rawQuery("SELECT 1 FROM items WHERE id=? AND deleted=1 AND updated>=?", arrayOf(r.id, r.updated.toString())).use { it.count > 0 }
                if (gone) continue
                applied = true
                items.removeAll { it.id == r.id }
                if (r.item == null) {
                    db.delete("items", "id=?", arrayOf(r.id))
                    local?.let(::deletePhotos)
                } else {
                    val item = r.item.copy(photos = local?.photos ?: emptyList())
                    write(item, pending = false)
                    items += item
                    news = item
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        this.cursor = cursor
        // Con la carpeta a medias la línea se acortaría: se espera a tener todos los postes.
        if (applied && last) store(followSupports(items))
        if (applied) onRemote()
    }

    fun pending(limit: Int): List<Item> =
        db.rawQuery("SELECT json FROM items WHERE pending=1 LIMIT $limit", null).use { c ->
            generateSequence { if (c.moveToNext()) Item.fromJson(JSONObject(c.getString(0))) else null }.toList()
        }

    fun pendingCount(): Int = db.rawQuery("SELECT COUNT(*) FROM items WHERE pending=1", null).use { it.moveToFirst(); it.getInt(0) }

    /** Compara la fecha para no dar por subido un cambio hecho mientras se enviaba. */
    fun markUploaded(list: List<Item>) {
        list.forEach {
            db.execSQL("UPDATE items SET uploaded=1, pending=CASE WHEN updated=? THEN 0 ELSE 1 END WHERE id=?", arrayOf<Any>(it.updated, it.id))
        }
        db.delete("items", "deleted=1 AND pending=0", null)
    }

    /** Hoja nueva: hay que mandarle todo y traer todo. */
    fun restartSync() { db.execSQL("UPDATE items SET pending=1"); cursor = 0; syncStatus = "" }

    // ---------- Ajustes ----------
    var user by Pref("usuario", "")
    var url by Pref("url", "")
    var key by Pref("clave", "")
    private var fieldJson by Pref("campos", "")
    var lastFolder by Pref("ultima_carpeta", "")
    var lastIcon by Pref("ultimo_icono", "poste-concreto")
    var lastColor by Pref("ultimo_color", hex(COLORS[0]))
    var camera by Pref("camara", "")
    var syncStatus by Pref("estado_nube", "")
    var format: Int
        get() = prefs.getInt("formato", 0)
        set(v) = prefs.edit().putInt("formato", v).apply()
    var readings: Int
        get() = prefs.getInt("lecturas", 30)
        set(v) = prefs.edit().putInt("lecturas", v).apply()
    var layer by Pref("capa", "")
    /** Hasta dónde se ha leído la hoja del equipo. */
    var cursor: Long
        get() = prefs.getLong("cursor", 0)
        set(v) = prefs.edit().putLong("cursor", v).apply()
    /** Descarga de mapa en curso, 0 si no hay. */
    var download: Long
        get() = prefs.getLong("descarga", 0)
        set(v) = prefs.edit().putLong("descarga", v).apply()
    var team: Boolean
        get() = prefs.getBoolean("equipo", false)
        set(v) = prefs.edit().putBoolean("equipo", v).apply()
    var hidden: Set<String>
        get() = prefs.getStringSet("ocultas", null)?.toSet() ?: emptySet()
        set(v) = prefs.edit().putStringSet("ocultas", v).apply()

    /** Carpeta que muestra el mapa y donde caen los puntos nuevos. Vacía: el recorrido que aún no tiene carpeta. */
    var openFolder: String
        get() = prefs.getString("carpeta_abierta", null) ?: lastFolder
        set(v) { prefs.edit().putString("carpeta_abierta", v).apply(); if (v != ALL) lastFolder = v }
    const val ALL = "*"
    fun isShown(it: Item) = if (openFolder == ALL) !isHidden(it.folder) else it.isIn(openFolder)

    /** El MT del trabajo de cada carpeta. Va por carpeta y no uno para toda la app: así un recorrido viejo no sale con el MT del último. */
    private var mts by Pref("mt_por_carpeta", "{}")
    fun mtOf(folder: String): String = JSONObject(mts).let { j -> ancestors(folder).asReversed().firstNotNullOfOrNull { f -> j.optString(f).takeIf { it.isNotBlank() } }.orEmpty() }
    fun setMt(folder: String, mt: String) { mts = JSONObject(mts).put(folder, mt.trim()).toString() }

    /** Pasa todo lo de una carpeta a otra. */
    fun moveFolder(from: String, to: String) {
        mtOf(from).let { if (it.isNotBlank() && mtOf(to).isBlank()) setMt(to, it) }
        if (from.isEmpty()) setMt("", "") // el recorrido sin carpeta empieza de cero
        val all = items.filter { it.isIn(from) }
        // Dos líneas completas en la misma carpeta seguirían los mismos postes: se deja la que ya estaba.
        val (extra, list) = all.partition { l -> l.isFullLine && items.any { it.isFullLine && it.folder == to && it.id != l.id } }
        if (extra.isNotEmpty()) delete(extra)
        save(list.map { it.moved(from, to) })
    }

    /** Carpetas en las que ya se dijo que no a la línea completa. */
    var noLine: Set<String>
        get() = prefs.getStringSet("sin_linea", null)?.toSet() ?: emptySet()
        set(v) = prefs.edit().putStringSet("sin_linea", v).apply()
    var lastLineColor by Pref("ultimo_color_linea", hex(COLORS[4]))

    fun isHidden(folder: String) = hidden.let { h -> h.isNotEmpty() && ancestors(folder).any { it in h } }

    var fields: List<Field>
        get() = if (fieldJson.isBlank()) ELECTRIC_FIELDS else decodeFields(fieldJson)
        set(v) { fieldJson = encodeFields(v) }
    val folders: List<String> get() = items.flatMap { ancestors(it.folder) }.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase() }

    private class Pref(val name: String, val default: String) {
        operator fun getValue(o: Any?, p: kotlin.reflect.KProperty<*>): String = prefs.getString(name, default) ?: default
        operator fun setValue(o: Any?, p: kotlin.reflect.KProperty<*>, v: String) = prefs.edit().putString(name, v).apply()
    }
}
