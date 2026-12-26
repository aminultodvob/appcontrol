package com.appcontrol.family.parent

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.appcontrol.family.MainActivity
import com.appcontrol.family.R
import com.appcontrol.family.core.ActivityEvent
import com.appcontrol.family.core.EventType
import java.util.concurrent.TimeUnit

/** Every 15 minutes: delivers waiting rules, collects activity and warns about things worth knowing. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = ParentRepository.get(applicationContext)
        for (child in repo.state.value.children) {
            val events = runCatching { repo.sync(child.id) }.getOrNull() ?: continue
            if (repo.state.value.alerts) summary(events)?.let { notify(child, it) }
        }
        return Result.success()
    }

    private fun notify(child: Child, text: String) {
        if (Build.VERSION.SDK_INT >= 33 && applicationContext
                .checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Alerts about your kids' devices", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            applicationContext, 0, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            child.id.hashCode(),
            Notification.Builder(applicationContext, CHANNEL).setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(child.name).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build(),
        )
    }

    companion object {
        private const val CHANNEL = "alerts"

        fun summary(events: List<ActivityEvent>): String? {
            val alerts = events.filter { it.type == EventType.ALERT }.map { it.title }.distinct()
            val attempts = events.filter { it.blocked && it.type != EventType.ALERT }.map {
                if (it.type == EventType.VIDEO && it.detail.isNotBlank()) it.detail else it.title
            }.distinct()
            val lines = alerts.takeLast(3) + if (attempts.isEmpty()) emptyList() else listOf(
                "Blocked: " + attempts.take(3).joinToString() + if (attempts.size > 3) " and ${attempts.size - 3} more" else "",
            )
            return lines.joinToString("\n").ifEmpty { null }
        }

        fun schedule(context: Context) {
            val work = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}
