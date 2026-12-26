package co.diro.geomarcas

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.ImageView
import android.widget.ScrollView

private const val AUTHOR = "Juan Daniel Poveda"
private const val WHATSAPP = "573177385354"
private const val SUGGESTION = "Hola, tengo una sugerencia de GeoMarcas para ti"

/** Si cambia qué datos guarda o a dónde los envía la app, este texto tiene que cambiar también. */
private val PRIVACY = listOf(
    "GeoMarcas no tiene publicidad ni rastreadores.",
    "Usa el GPS para tomar puntos, mostrar dónde estás y grabar las rutas que tú inicies. No envía tu ubicación en vivo a nadie.",
    "Los puntos, las líneas y las fotos se guardan en este celular. Android puede incluirlos en la copia de seguridad de tu cuenta de Google.",
    "Si conectas un Google Sheet, los puntos y las líneas se envían a esa hoja, con sus datos, sus coordenadas y el nombre del inspector. Los puede ver quien tenga acceso a la hoja o la clave. Las fotos no se envían.",
    "Los mapas se piden a OpenStreetMap, Esri, OpenTopoMap y Mapsforge, y las búsquedas de lugares, al servicio de ubicación del celular. Esos servicios reciben la zona o el lugar que consultas y tu dirección de internet.",
    "Los archivos que exportas y compartes llevan coordenadas, datos y, en el KMZ, las fotos.",
    "Si anotas datos de otras personas, trátalos como pide la Ley 1581 de 2012 de Colombia.",
    "Al desinstalar la app se borra lo guardado en el celular. Lo que ya se envió al Google Sheet sigue en la hoja."
)

private val LEGAL = listOf(
    "Las distancias y posiciones son aproximadas, según el error del GPS. No reemplazan un levantamiento topográfico.",
    "Mapas: © colaboradores de OpenStreetMap (ODbL). Topográfico: OpenTopoMap (CC-BY-SA) y SRTM. Satélite: Esri, Maxar y Earthstar Geographics.",
    "Mapas sin internet: Mapsforge, con licencia LGPL v3. Su código está en github.com/mapsforge/mapsforge",
    "Iconos: Material Design Icons, de Pictogrammers (Apache 2.0). Dibujo de vectores: AndroidSVG (Apache 2.0).",
    "Android, Google Earth, Google Sheets y WhatsApp son marcas de sus dueños. GeoMarcas no está afiliada a ellas."
)

class AboutActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        fun head(s: String) = text(s, 17f, bold = true).apply { setPadding(0, dp(28), 0, 0) }
        fun line(s: String) = text(s, 14f, R.color.muted).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.15f) }
        val content = column(
            row(ImageView(this).apply { setImageDrawable(getDrawable(R.mipmap.ic_launcher)); layoutParams = lp(64, 64, r = 16) },
                column(text(getString(R.string.app_name), 22f, bold = true), text("Versión $version", 15f, R.color.muted))),
            text("Creado por $AUTHOR", 15f).apply { setPadding(0, dp(16), 0, dp(12)) },
            button("Enviar una sugerencia por WhatsApp", R.drawable.ic_mensaje, primary = true) { suggest() }.apply { layoutParams = lp(MATCH, 50) },
            head("Información de privacidad"), *PRIVACY.map(::line).toTypedArray(),
            head("Derechos de autor"), line("© 2026 $AUTHOR. Todos los derechos reservados."),
            line("Los mapas, los iconos y las librerías de terceros son de sus autores y conservan sus propias licencias."),
            head("Menciones legales"), *LEGAL.map(::line).toTypedArray()
        ).apply { setPadding(dp(16), dp(12), dp(16), dp(32)) }
        setContentView(column(topBar("Acerca de"), ScrollView(this).apply { addView(content); layoutParams = lp(MATCH, 0, 1f) }))
    }

    private fun suggest() = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$WHATSAPP?text=" + Uri.encode(SUGGESTION))))
    } catch (e: ActivityNotFoundException) { toast("No hay ninguna app instalada que pueda abrir WhatsApp") }
}
