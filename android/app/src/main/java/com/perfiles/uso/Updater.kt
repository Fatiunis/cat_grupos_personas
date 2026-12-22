package com.perfiles.uso

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Actualización con un toque. La app no se instala desde Google Play, así que Android no deja
 * actualizarla sin que la persona confirme. Lo más cerca posible: una vez al día se revisa
 * version.json en la versión "app" de GitHub; si hay una más nueva se descarga la APK de la misma
 * variante (semanal o completa) y se avisa. Al tocar "Actualizar", Android muestra su ventana de
 * confirmación y comprueba que la APK esté firmada con la misma llave.
 */
object Updater {
    const val BASE = "https://github.com/Fatiunis/cat_grupos_personas/releases/download/app/"
    private val APK = if (BuildConfig.VISTA_DIARIA) "perfiles-uso-completa.apk" else "perfiles-uso-semanal.apk"

    fun file(context: Context) = File(File(context.filesDir, "actualizacion").apply { mkdirs() }, "app.apk")

    /** Versión nueva ya descargada y lista para instalar, o null. */
    fun ready(context: Context): Int? {
        val code = Store(context).updateReady
        return code.takeIf { it > BuildConfig.VERSION_CODE && file(context).length() > 0 }
    }

    /** Tras actualizar, la APK descargada ya no sirve. */
    fun cleanup(context: Context) {
        if (Store(context).updateReady <= BuildConfig.VERSION_CODE) file(context).delete()
    }

    /** Devuelve la versión descargada si hay una nueva. Corre en segundo plano, con red. */
    fun check(context: Context): Int? {
        val remoto = JSONObject(get(URL(BASE + "version.json")).inputStream.bufferedReader().use { it.readText() }).optInt("versionCode", 0)
        if (remoto <= BuildConfig.VERSION_CODE) return null
        val store = Store(context)
        if (store.updateReady == remoto && file(context).length() > 0) return null // ya avisada
        val tmp = File(file(context).parentFile, "descarga.tmp")
        get(URL(BASE + APK)).inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        if (tmp.length() < 100_000 || !tmp.renameTo(file(context))) {
            tmp.delete()
            return null
        }
        store.updateReady = remoto
        return remoto
    }

    private fun get(url: URL): HttpURLConnection {
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.instanceFollowRedirects = true // GitHub redirige la descarga a otro dominio https
        if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
        return c
    }

    /** Android pide una sola vez que esta app pueda instalar sus propias actualizaciones. */
    fun canInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) = context.startActivity(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    /** Entrega la APK al instalador del sistema; la ventana de confirmación llega a UpdateResultReceiver. */
    fun install(context: Context) {
        val apk = file(context)
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setAppPackageName(context.packageName) }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            apk.inputStream().use { input -> s.openWrite("app.apk", 0, apk.length()).use { input.copyTo(it); s.fsync(it) } }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(context, 7, Intent(context, UpdateResultReceiver::class.java), flags)
            s.commit(pi.intentSender)
        }
    }

    fun notify(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("actualizacion", "Actualizaciones de la app", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, "actualizacion")
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle("Hay una versión nueva de la app")
            .setContentText("Toca para actualizar. Tarda menos de un minuto.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(3, n)
        } catch (e: SecurityException) {
            // Sin permiso de notificaciones: la tarjeta en Hoy sigue apareciendo
        }
    }
}

class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val store = Store(applicationContext)
        if (!store.consentGiven || store.left) return Result.success()
        Updater.cleanup(applicationContext)
        return try {
            if (Updater.check(applicationContext) != null) Updater.notify(applicationContext)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}

/** Respuesta del instalador: si necesita la confirmación de la persona, se abre su ventana. */
class UpdateResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999) == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
