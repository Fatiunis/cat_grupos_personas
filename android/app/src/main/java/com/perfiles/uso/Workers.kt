package com.perfiles.uso

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Muestra de batería y tipo de red cada 15 minutos. */
class BatteryWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val store = Store(applicationContext)
        if (!store.consentGiven || store.paused) return Result.success()
        val i = applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return Result.success()
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val plugged = if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) 1 else 0
        val cm = applicationContext.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val net = when {
            caps == null -> "ninguna"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "movil"
            else -> "otra"
        }
        store.batteryLog.appendText("${System.currentTimeMillis()},$level,$plugged,$net\n")
        return Result.success()
    }
}

/** Arma el resumen de los días pendientes (hasta 6 atrás), lo encola y lo envía. */
class DailyWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val store = Store(applicationContext)
        if (store.left) {
            // Salió del estudio: solo se envían los días que ya estaban armados y se limpia el teléfono
            if (!upload(store)) return Result.retry()
            store.clearLocalLogs()
            return Result.success()
        }
        if (!store.consentGiven || store.paused) return Result.success()
        val today = LocalDate.now()
        val now = LocalDateTime.now()
        for (d in 6 downTo 1) {
            val date = today.minusDays(d.toLong())
            if (store.wasSent(date) || File(store.queueDir, "$date.json").exists()) continue
            // El sueño se mide hasta las 14:00 del día siguiente; antes de eso el día no está cerrado
            if (now.isBefore(date.plusDays(1).atTime(14, 0))) continue
            val json = DailySummary(applicationContext).build(date)
            File(store.queueDir, "$date.json").writeText(json.toString())
            store.saveHistory(date, json)
        }
        trimRawLogs(store)
        return if (upload(store)) Result.success() else Result.retry()
    }

    /** Los registros crudos de batería y notificaciones se recortan a 8 días. */
    private fun trimRawLogs(store: Store) {
        val limite = System.currentTimeMillis() - Duration.ofDays(8).toMillis()
        listOf(store.batteryLog, store.notificationLog).filter { it.exists() }.forEach { f ->
            val keep = f.readLines().filter { (it.substringBefore(",").toLongOrNull() ?: 0) > limite }
            f.writeText(if (keep.isEmpty()) "" else keep.joinToString("\n", postfix = "\n"))
        }
    }

    private fun upload(store: Store): Boolean {
        if (BuildConfig.INGEST_URL.isEmpty()) return true // modo solo local: la cola no sale del teléfono
        var ok = true
        store.queueDir.listFiles()?.sortedBy { it.name }?.forEach { f ->
            try {
                val conn = URL(BuildConfig.INGEST_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 15_000
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                if (BuildConfig.INGEST_TOKEN.isNotEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer ${BuildConfig.INGEST_TOKEN}")
                }
                conn.outputStream.use { it.write(f.readBytes()) }
                if (conn.responseCode in 200..299) {
                    store.markSent(LocalDate.parse(f.nameWithoutExtension))
                    f.delete()
                } else ok = false
                conn.disconnect()
            } catch (e: Exception) {
                ok = false
            }
        }
        return ok
    }
}

/**
 * Pide al servidor borrar los datos: DELETE <base>/participantes/<id>, donde <base> es
 * INGEST_URL sin "/ingest". Reintenta hasta que el servidor responda 2xx o 404.
 */
/**
 * Pregunta diaria: aviso a las 19:00 y recordatorio a las 20:30 solo si aún no respondió.
 * Se usa AlarmManager con una ventana de 10 minutos (un trabajo periódico de WorkManager se
 * corría hasta horas). Cada alarma programa la del día siguiente.
 */
object DailyAlarms {
    const val AVISO = "com.perfiles.uso.AVISO_PREGUNTA"
    const val RECORDATORIO = "com.perfiles.uso.RECORDATORIO_PREGUNTA"
    private const val VENTANA_MS = 10 * 60 * 1000L

    fun schedule(context: Context) {
        set(context, AVISO, 19, 0)
        set(context, RECORDATORIO, 20, 30)
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java)
        listOf(AVISO, RECORDATORIO).forEach { am.cancel(pending(context, it)) }
    }

    fun set(context: Context, accion: String, hora: Int, minuto: Int) {
        val ahora = LocalDateTime.now()
        var t = ahora.toLocalDate().atTime(hora, minuto)
        if (!t.isAfter(ahora)) t = t.plusDays(1)
        val ms = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        context.getSystemService(AlarmManager::class.java)
            .setWindow(AlarmManager.RTC_WAKEUP, ms, VENTANA_MS, pending(context, accion))
    }

    private fun pending(context: Context, accion: String) = PendingIntent.getBroadcast(
        context, accion.hashCode(), Intent(context, DailyQuestionReceiver::class.java).setAction(accion),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Reinicio del teléfono o actualización de la app: las alarmas se pierden y se vuelven a poner. */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val store = Store(context)
        if (store.consentGiven && !store.left) Scheduler.start(context)
    }
}

class DailyQuestionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = Store(context)
        val activo = store.consentGiven && !store.left
        when (intent.action) {
            DailyAlarms.AVISO -> {
                if (activo) DailyAlarms.set(context, DailyAlarms.AVISO, 19, 0)
                if (activo && !store.paused && !respondida(store)) notify(context, "¿Cómo te fue hoy?", "Responde dos preguntas cortas sobre tu día.")
            }
            DailyAlarms.RECORDATORIO -> {
                if (activo) DailyAlarms.set(context, DailyAlarms.RECORDATORIO, 20, 30)
                if (activo && !store.paused && !respondida(store)) notify(context, "Recordatorio: pregunta de hoy", "Aún no respondes cómo te fue hoy. Son dos preguntas cortas.")
            }
        }
    }

    private fun respondida(store: Store) = store.dailyAnswer(LocalDate.now()).first != null

    private fun notify(context: Context, titulo: String, texto: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("diaria", "Pregunta diaria", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, "diaria")
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(1, n) // el recordatorio reemplaza al aviso
        } catch (e: SecurityException) {
            // Sin permiso de notificaciones: la persona puede responder abriendo la app
        }
    }
}

object Scheduler {
    fun start(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(
            "bateria", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<BatteryWorker>(15, TimeUnit.MINUTES).build(),
        )
        wm.enqueueUniquePeriodicWork(
            "diario", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DailyWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(delayUntil(15), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
        // Versiones anteriores tenían un recordatorio periódico de WorkManager a las 21:00
        wm.cancelUniqueWork("recordatorio")
        DailyAlarms.schedule(context)
        val conRed = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        wm.enqueueUniquePeriodicWork(
            "actualizacion", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS).setConstraints(conRed).build(),
        )
    }

    /** Al abrir la app también se revisa si hay versión nueva. */
    fun checkUpdate(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "actualizacion-ahora", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<UpdateWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }

    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelAllWork()
        DailyAlarms.cancel(context)
    }

    /**
     * Salir del estudio: deja de registrar y envía los días que ya estaban armados.
     * Los datos en el servidor se conservan; si alguien pide borrarlos, lo hace el equipo.
     */
    fun leave(context: Context) {
        stop(context)
        WorkManager.getInstance(context).enqueueUniqueWork(
            "salida", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<DailyWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }

    /** Minutos hasta la próxima vez que el reloj marque la hora indicada. */
    private fun delayUntil(hour: Int): Long {
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(hour, 0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return Duration.between(now, next).toMinutes()
    }
}
