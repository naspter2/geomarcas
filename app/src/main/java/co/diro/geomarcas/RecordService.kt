package co.diro.geomarcas

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import java.io.File

/** La ruta que se está grabando. Cada lectura se escribe en un archivo: si el celular se apaga, no se pierde. */
object Recorder {
    var track: Track? = null
        private set
    var onUpdate: () -> Unit = {}

    private fun file(ctx: Context) = File(ctx.filesDir, "ruta.csv")

    fun start(ctx: Context) {
        file(ctx).delete()
        track = Track()
        ctx.startForegroundService(Intent(ctx, RecordService::class.java))
    }

    /** Detiene la grabación. El archivo queda hasta que la ruta se guarde o se descarte con [forget]. */
    fun stop(ctx: Context): Track? = track.also { track = null; ctx.stopService(Intent(ctx, RecordService::class.java)) }

    fun forget(ctx: Context) { if (track == null) file(ctx).delete() }

    fun unsaved(ctx: Context): Track? {
        if (track != null || !file(ctx).exists()) return null
        val t = Track()
        file(ctx).forEachLine { l ->
            val n = l.split(',').map { it.toDoubleOrNull() }
            if (n.size == 6 && n[0] != null && n[1] != null && n[2] != null && n[5] != null) t.add(LatLng(n[0]!!, n[1]!!), n[2]!!, n[3], n[4] ?: 0.0, n[5]!!.toLong())
        }
        if (t.pts.size < 2) { file(ctx).delete(); return null }
        return t
    }

    fun add(ctx: Context, l: Location) {
        val t = track ?: return
        val alt = if (l.hasAltitude()) l.altitude else null
        val speed = if (l.hasSpeed()) l.speed.toDouble() else 1.0
        t.add(LatLng(l.latitude, l.longitude), l.accuracy.toDouble(), alt, speed, l.time)
        file(ctx).appendText("${l.latitude},${l.longitude},${l.accuracy},${alt ?: ""},$speed,${l.time}\n")
        onUpdate()
    }
}

/** Mantiene vivo el GPS con la pantalla apagada mientras se graba una ruta. */
class RecordService : Service(), LocationListener {
    private lateinit var wake: PowerManager.WakeLock
    private var shownAt = 0L

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        getSystemService(Context.NOTIFICATION_SERVICE).let { it as NotificationManager }
            .createNotificationChannel(NotificationChannel("ruta", "Grabación de rutas", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, notification("Buscando satélites…"))
        try {
            (getSystemService(Context.LOCATION_SERVICE) as LocationManager).requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
        } catch (e: SecurityException) { stopSelf() }
        return START_NOT_STICKY // si Android la mata, al abrir la app se ofrece recuperar la ruta
    }

    override fun onCreate() {
        super.onCreate()
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "geomarcas:ruta")
        wake.acquire(24 * 3600 * 1000L)
    }

    override fun onDestroy() {
        (getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(this)
        if (wake.isHeld) wake.release()
        super.onDestroy()
    }

    override fun onLocationChanged(l: Location) {
        if (l.isFromMockProvider || !l.hasAccuracy()) return
        Recorder.add(this, l)
        if (l.time - shownAt < 5000) return
        shownAt = l.time
        Recorder.track?.let { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(1, notification("${formatLength(it.meters)} · ${formatDuration(it.seconds)}")) }
    }

    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    private fun notification(s: String) = Notification.Builder(this, "ruta").setSmallIcon(R.drawable.ic_notificacion).setContentTitle("Grabando ruta").setContentText(s)
        .setOngoing(true).setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)).build()
}
