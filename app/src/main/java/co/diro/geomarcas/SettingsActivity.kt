package co.diro.geomarcas

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import org.json.JSONObject
import kotlin.concurrent.thread

class SettingsActivity : Activity() {
    private lateinit var user: EditText
    private lateinit var mt: EditText
    private lateinit var fieldList: LinearLayout
    private lateinit var team: Switch
    private lateinit var url: EditText
    private lateinit var key: EditText
    private lateinit var status: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val plain = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        user = input("Ej.: Juan Poveda", Store.user, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        mt = input("Ej.: 12345", Store.mtOf(Store.openFolder))
        fieldList = column()
        team = Switch(this).apply {
            text = "Ver los puntos de todo el equipo"; textSize = 16f; isChecked = Store.team; minimumHeight = dp(48)
            setTextColor(getColor(R.color.ink)); layoutParams = lp(MATCH, WRAP, t = 14)
        }
        url = input("https://script.google.com/macros/s/…/exec", Store.url, plain or InputType.TYPE_TEXT_VARIATION_URI)
        key = input("La misma CLAVE del script", Store.key, plain or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        status = text("", 14f, R.color.muted).apply { setPadding(0, dp(10), 0, 0) }

        val readingOptions = listOf(15, 30, 60, 120)
        val readings = button("", R.drawable.ic_ubicar) {}
        val format = button("", R.drawable.ic_mira) {}
        fun label() {
            (readings.getChildAt(1) as TextView).text = "${Store.readings} lecturas (${Store.readings} segundos)"
            (format.getChildAt(1) as TextView).text = COORD_FORMATS[Store.format]
            readings.contentDescription = "Lecturas por punto: ${Store.readings}"; format.contentDescription = "Formato: ${COORD_FORMATS[Store.format]}"
        }
        readings.setOnClickListener { choose("Lecturas por punto", readingOptions.map { "$it (unos $it segundos)" }) { Store.readings = readingOptions[it]; label() } }
        format.setOnClickListener { choose("Formato de coordenadas", COORD_FORMATS) { Store.format = it; label() } }
        label()

        fun head(s: String) = text(s, 17f, bold = true).apply { setPadding(0, dp(28), 0, 0) }
        val form = column(
            head("Tomar puntos"),
            labeled("Nombre del inspector", user, "Queda anotado en cada punto y en el nombre de los archivos que exportes."),
            labeled(if (Store.openFolder.isEmpty()) "MT del recorrido sin guardar" else "MT de la carpeta «${Store.openFolder}»", mt, "Va en el nombre del archivo al exportar. Cada carpeta tiene el suyo.")
                .apply { visibility = if (Store.openFolder == Store.ALL) View.GONE else View.VISIBLE },
            labeled("Campos propios", column(fieldList, button("Agregar campo", R.drawable.ic_mas) { editField(null) },
                button("Poner los campos de red eléctrica", R.drawable.ic_lista) { electricFields() }.apply { layoutParams = lp(MATCH, WRAP, t = 8) }), "Salen en el formulario, en el Google Sheet y en las exportaciones."),
            labeled("Lecturas para el punto preciso", readings, "Más lecturas quitan saltos, pero no bajan el error por debajo de lo que da el chip."),
            labeled("Formato de coordenadas", format),
            head("Google Sheet"),
            labeled("Dirección del script", url, "Los pasos para crearlo están en LEEME.md."),
            labeled("Clave", key),
            team, text("Con el mapa abierto ves en vivo lo que mapean los demás y lo que se corrija en la hoja.", 13f, R.color.muted),
            button("Probar y subir ahora", R.drawable.ic_nube, primary = true) { test() }.apply { layoutParams = lp(MATCH, 50, t = 16) },
            status,
            head("Configurar otro celular"),
            text("Manda la dirección, la clave y los campos por WhatsApp. Quien la reciba copia el mensaje completo y toca Pegar configuración. Lleva la clave: mándala solo a tu equipo.", 14f, R.color.muted).apply { setPadding(0, dp(8), 0, dp(12)) },
            row(button("Compartir", R.drawable.ic_compartir) { shareConfig() }.apply { contentDescription = "Compartir configuración"; layoutParams = lp(0, WRAP, 1f, r = 8) },
                button("Pegar configuración", R.drawable.ic_copiar) { pasteConfig() }.apply { layoutParams = lp(0, WRAP, 1.4f) }),
            button("Acerca de GeoMarcas", R.drawable.ic_info) { startActivity(Intent(this, AboutActivity::class.java)) }.apply { layoutParams = lp(MATCH, WRAP, t = 28) }
        ).apply { setPadding(dp(16), 0, dp(16), dp(32)) }
        setContentView(column(topBar("Ajustes"), ScrollView(this).apply { addView(form); layoutParams = lp(MATCH, 0, 1f) }))
        showStatus(); drawFields()
    }

    // ---------- Campos propios ----------

    private fun drawFields() {
        fieldList.removeAllViews()
        for (f in Store.fields) fieldList.addView(row(
            column(text(f.name, 16f), text(f.type.label + (if (f.options.isNotEmpty()) ": " + f.options.joinToString(", ") else "") + (if (f.groups.isNotEmpty()) "\nSale en: " + f.groups.joinToString(", ") else ""), 13f, R.color.muted)).apply { layoutParams = lp(0, WRAP, 1f) },
            iconButton(R.drawable.ic_editar, "Editar campo ${f.name}") { editField(f) },
            iconButton(R.drawable.ic_borrar, "Quitar campo ${f.name}", R.color.bad) {
                confirm("¿Quitar «${f.name}»?", "Los puntos que ya lo tienen conservan el dato.", "Quitar") { Store.fields = Store.fields - f; drawFields() }
            }
        ).apply { minimumHeight = dp(56); setPadding(0, dp(6), 0, dp(6)) })
    }

    private fun electricFields() {
        val missing = ELECTRIC_FIELDS.filter { f -> Store.fields.none { it.name.equals(f.name, true) } }
        if (missing.isEmpty()) return toast("Ya los tienes todos")
        confirm("¿Agregar ${missing.size} campos?", missing.joinToString(", ") { it.name } + ". Después los puedes cambiar o quitar.", "Agregar") { Store.fields = Store.fields + missing; drawFields() }
    }

    private fun editField(old: Field?) = choose("Tipo de campo", FieldType.values().map { it.label }) { t ->
        val type = FieldType.values()[t]
        val name = input("Nombre. Ej.: NIC", old?.name.orEmpty())
        val options = input("Opciones separadas por coma", old?.options.orEmpty().joinToString(", "))
        val body = column(name).apply { setPadding(dp(20), dp(12), dp(20), 0) }
        val list = type == FieldType.CHOICE || type == FieldType.MULTI
        if (list) body.addView(options, lp(MATCH, WRAP, t = 10))
        AlertDialog.Builder(this).setTitle(type.label).setView(body).setNegativeButton("Cancelar", null).setPositiveButton("Guardar") { _, _ ->
            val f = Field(name.text.toString().trim(), type, if (list) splitOptions(options.text.toString()) else emptyList(), old?.groups.orEmpty())
            val others = Store.fields.filter { it.name != old?.name }
            when {
                f.name.isEmpty() -> toast("El campo necesita un nombre")
                f.name.lowercase() in RESERVED -> toast("La app ya usa «${f.name}». Elige otro nombre")
                others.any { it.name.equals(f.name, true) } -> toast("Ya hay un campo «${f.name}»")
                list && f.options.size < 2 -> toast("Escribe al menos dos opciones, separadas por coma")
                else -> { Store.fields = if (old == null) others + f else Store.fields.map { if (it.name == old.name) f else it }; drawFields() }
            }
        }.show()
    }

    // ---------- Pasar la configuración a otro celular ----------

    private fun shareConfig() {
        store()
        if (!Sync.isScriptUrl(Store.url)) return toast("Primero conecta tu Google Sheet")
        val j = JSONObject().put("url", Store.url).put("clave", Store.key).put("campos", encodeFields(Store.fields)).put("equipo", Store.team)
        val code = Base64.encodeToString(j.toString().toByteArray(), Base64.NO_WRAP)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,
            "Configuración de GeoMarcas. Copia todo este mensaje, abre la app y toca Ajustes > Pegar configuración.\n\nGEOMARCAS:$code"), "Compartir configuración"))
    }

    private fun pasteConfig() {
        val clip = (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val code = Regex("GEOMARCAS:([A-Za-z0-9+/=]+)").find(clip)?.groupValues?.get(1) ?: return toast("Primero copia el mensaje completo de configuración")
        try {
            val j = JSONObject(String(Base64.decode(code, Base64.DEFAULT)))
            require(Sync.isScriptUrl(j.getString("url")))
            val f = withLineFields(decodeFields(j.getString("campos")))
            url.setText(j.getString("url")); key.setText(j.getString("clave")); team.isChecked = j.getBoolean("equipo"); Store.fields = f
        } catch (e: Exception) { return toast("El mensaje está incompleto. Cópialo otra vez") }
        store(); drawFields(); showStatus()
        if (Store.user.isBlank()) { user.requestFocus(); toast("Listo. Ahora escribe tu nombre") } else toast("Configuración lista")
    }

    override fun onPause() { super.onPause(); store() }

    private fun store() {
        Store.user = user.text.toString().trim()
        if (Store.openFolder != Store.ALL && mt.text.toString().trim() != Store.mtOf(Store.openFolder)) Store.setMt(Store.openFolder, mt.text.toString())
        Store.key = key.text.toString().trim()
        val u = url.text.toString().trim()
        if (u != Store.url || team.isChecked && !Store.team) { Store.url = u; Store.restartSync() }
        Store.team = team.isChecked
        Sync.schedule(this)
    }

    private fun showStatus() {
        status.text = if (Store.url.isBlank()) "Sin conectar. Los puntos quedan solo en este celular."
        else "${Store.pendingCount()} cambios por subir\n${Store.syncStatus}"
    }

    private fun test() {
        store(); url.hideKeyboard(); status.text = "Conectando…"
        thread { val r = Sync.run(); runOnUiThread { showStatus(); if (!r.ok) status.text = r.message; status.setTextColor(getColor(if (r.ok) R.color.good else R.color.bad)) } }
    }
}
