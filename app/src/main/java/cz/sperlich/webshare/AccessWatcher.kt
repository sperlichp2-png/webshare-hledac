package cz.sperlich.webshare

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Na pozadí (zhruba co 15 minut) zkontroluje nové žádosti o přístup a upozorní správce. */
class AccessWatchWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val key = Storage(ctx).adminKey
        Access.loadServer(ctx)
        if (key.isEmpty() || Access.server.isEmpty()) return Result.success()
        val list = Access.adminList(key) ?: return Result.retry()
        val prefs = ctx.getSharedPreferences("pristup", Context.MODE_PRIVATE)
        val seen = prefs.getStringSet("oznameno", emptySet()) ?: emptySet()
        val pending = list.filter { it.status == "pending" }
        val fresh = pending.filter { it.code !in seen }
        prefs.edit().putStringSet("oznameno", pending.map { it.code }.toSet()).apply()
        if (fresh.isNotEmpty()) notify(ctx, fresh)
        return Result.success()
    }

    private fun notify(ctx: Context, fresh: List<Access.Req>) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("zadosti", "Žádosti o přístup", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val names = fresh.joinToString(", ") { r -> Access.alias(ctx, r.code).ifEmpty { r.name.ifEmpty { r.code } } }
        val n = NotificationCompat.Builder(ctx, "zadosti")
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(if (fresh.size == 1) "Nová žádost o přístup" else "Nové žádosti o přístup (${fresh.size})")
            .setContentText(names + " – otevři Účet → Přístup do appky")
            .setStyle(NotificationCompat.BigTextStyle().bigText(names + "\nOtevři Účet → Přístup do appky a schval."))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(4711, n)
    }
}

object AccessWatcher {
    private const val NAME = "kontrola-zadosti"

    fun schedule(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<AccessWatchWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun cancel(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork(NAME)
    }
}
