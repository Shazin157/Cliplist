package com.cliplist.app.data.local

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cliplist.app.MainActivity
import com.cliplist.app.data.ClipListRepository
import kotlinx.coroutines.CancellationException

class ModelDownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val kind = inputData.getString(KEY_KIND).orEmpty()
        val tierKey = inputData.getString(KEY_TIER_KEY).orEmpty()
        val runId = inputData.getLong(KEY_RUN_ID, 0L)
        if (kind.isBlank() || tierKey.isBlank()) return Result.failure()

        ensureChannel()
        val manager = ClipListRepository.get(applicationContext).modelManager
        val initialTitle = manager.describeDownload(kind, tierKey)
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { setForeground(createForegroundInfo(initialTitle, 0)) }

        var lastNotifAt = 0L
        return try {
            manager.executeWorkerDownload(
                kind = kind,
                tierKey = tierKey,
                runId = runId,
                onNotifyProgress = { title, pct ->
                    val now = System.currentTimeMillis()
                    if (now - lastNotifAt >= 750L) {
                        lastNotifAt = now
                        runCatching { nm.notify(NOTIF_ID, buildNotification(title, pct)) }
                    }
                },
            )
            Result.success()
        } catch (_: CancellationException) {
            manager.handleWorkerCancelled(kind, tierKey, runId)
            Result.success()
        } catch (_: Exception) {
            Result.failure()
        }
    }

    private fun ensureChannel() {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AI Model Downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shows progress while offline AI & voice models download in the background."
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun createForegroundInfo(text: String, percent: Int): ForegroundInfo {
        val notification = buildNotification(text, percent)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(text: String, percent: Int): Notification {
        val cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val openAppIntent = PendingIntent.getActivity(
            applicationContext,
            101,
            Intent(applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return Notification.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("ClipList Offline Model")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .setProgress(100, percent.coerceIn(0, 100), percent <= 0)
            .addAction(
                Notification.Action.Builder(null, "Cancel", cancelIntent).build(),
            )
            .build()
    }

    companion object {
        const val UNIQUE_WORK_NAME = "cliplist_model_download"
        const val KEY_KIND = "kind"
        const val KEY_TIER_KEY = "tier_key"
        const val KEY_RUN_ID = "run_id"
        private const val CHANNEL_ID = "cliplist_model_downloads"
        private const val NOTIF_ID = 4401
    }
}
