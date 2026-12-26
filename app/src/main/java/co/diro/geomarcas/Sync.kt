package co.diro.geomarcas

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class SyncResult(val ok: Boolean, val message: String, val retry: Boolean = false)

object Http {
    /** Envía a Apps Script. Google responde con una redirección que hay que seguir con GET, por eso se hace a mano. */
    fun post(address: String, body: String): String {
        var c = open(address)
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.outputStream.use { it.write(body.toByteArray()) }
        repeat(5) {
            val code = c.responseCode
            if (code !in listOf(301, 302, 303, 307, 308)) {
                val text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                if (code >= 500) throw IOException("El servidor respondió $code")
                return text
            }
            val next = URL(URL(address), c.getHeaderField("Location") ?: throw IOException("Redirección sin destino"))
            if (next.host == "accounts.google.com") return "LOGIN"
            c.disconnect()
            c = open(next.toString())
        }
        throw IOException("Demasiadas redirecciones")
    }

    private fun open(address: String) = (URL(address).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        connectTimeout = 15_000
        readTimeout = 60_000
    }
}

object Sync {
    private const val BATCH = 100

    /** Sube todo lo pendiente. Se llama fuera del hilo principal. */
    @Synchronized
    fun run(): SyncResult {
        val r = try { upload() } catch (e: IOException) { SyncResult(false, "Sin conexión con Google Sheet: se reintenta solo (${e.message})", retry = true) }
        catch (e: IllegalArgumentException) { SyncResult(false, "La dirección del script no es válida") }
        Store.syncStatus = formatDate(System.currentTimeMillis()) + " · " + r.message
        return r
    }

    private fun upload(): SyncResult {
        if (!isScriptUrl(Store.url)) return SyncResult(false, "Falta la dirección del script. Empieza por https://script.google.com/ y termina en /exec")
        if (Store.user.isBlank()) return SyncResult(false, "Escribe tu nombre arriba: así se sabe quién tomó cada punto")
        var sent = 0
        val team = Store.team
        var cursor = Store.cursor
        val names = Store.fields.map { it.name }
        val main = Handler(Looper.getMainLooper())
        while (true) {
            val batch = Store.pending(BATCH)
            val body = JSONObject().put("clave", Store.key).put("campos", JSONArray(names))
                // Los campos vacíos también se mandan, para que se borren en la hoja.
                .put("puntos", JSONArray(batch.map { i -> JSONObject(names.associateWith { "" } + i.columns()) }))
            // Se repiten los últimos dos minutos: si dos celulares escriben a la vez, no se pierde ningún cambio. Lo repetido se ignora.
            if (team) body.put("desde", if (sent == 0 && cursor == Store.cursor) maxOf(0, cursor - 120_000) else cursor)
            val answer = Http.post(Store.url, body.toString())
            if (answer == "LOGIN") return SyncResult(false, "El script pide iniciar sesión: publícalo con acceso para cualquier persona, sin pedir cuenta de Google")
            val json = try { JSONObject(answer) } catch (e: JSONException) {
                return SyncResult(false, "La dirección no respondió como el script de GeoMarcas. Revisa que termine en /exec")
            }
            if (!json.optBoolean("ok")) return SyncResult(false, json.optString("error", "Error desconocido del script"), json.optBoolean("reintentar"))
            Store.markUploaded(batch)
            sent += batch.size
            var more = false
            json.optJSONArray("puntos")?.takeIf { team }?.let { rows ->
                cursor = maxOf(cursor, json.getLong("cursor"))
                more = json.optBoolean("mas")
                val next = cursor
                val changes = List(rows.length()) { rows.getJSONObject(it) }.mapNotNull(::remote)
                val last = !more
                main.post { Store.receive(changes, next, last) }
            }
            if (batch.size < BATCH && !more)
                return SyncResult(true, (if (sent == 0) "Conectado. Todo está al día" else "Se subieron $sent cambios") + if (team) " · mapa del equipo actualizado" else "")
        }
    }

    private fun remote(j: JSONObject): Remote? {
        val row = j.keys().asSequence().filter { !j.isNull(it) }.associateWith { j.get(it).toString() }
        val id = row["id"].orEmpty().ifEmpty { return null }
        val time = parseDate(row["modificado"].orEmpty()) ?: return null
        if (row["estado"] == "ELIMINADO") return Remote(id, time, null)
        return Remote(id, time, itemFrom(row) ?: return null)
    }

    fun isScriptUrl(s: String) = s.endsWith("/exec") && (s.startsWith("https://script.google.com/") || Store.debug && s.startsWith("http://10.0.2.2:"))

    /** Deja programada la subida: Android la lanza cuando haya internet, aunque la app esté cerrada. */
    fun schedule(ctx: Context) {
        if (Store.url.isBlank()) return
        val job = JobInfo.Builder(1, ComponentName(ctx, SyncJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
            .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build()
        (ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).schedule(job)
    }
}

class SyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread { jobFinished(params, Sync.run().retry) }
        return true
    }
    override fun onStopJob(params: JobParameters) = true
}
