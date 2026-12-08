package io.github.fourkings6114.iptv.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.MainActivity
import io.github.fourkings6114.iptv.R
import io.github.fourkings6114.iptv.reminder.ReminderScheduler
import io.github.fourkings6114.iptv.tv.TvHomeChannelPublisher
import io.github.fourkings6114.iptv.widget.PinnedChannelsWidgetProvider
import java.util.concurrent.TimeUnit

class SyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? FourKingsApp ?: return Result.failure()
        val settings = app.prefs.current
        // Yield background playlist/EPG/update downloads while a live video stream is playing.
        if (settings.pauseBgDuringPlayback && app.trafficGuard.isStreamingActive()) {
            return Result.retry()
        }
        val pack = RepoCatalog.byId(settings.activePackId)
        val outcome = app.repository.syncPack(pack, forceEpg = false, forcePlaylist = true)

        // Refresh Home Screen Widget & Android TV Home Preview Row with latest live EPG
        PinnedChannelsWidgetProvider.requestUpdate(app)
        runCatching { TvHomeChannelPublisher.publishHomePreviewRow(app) }

        // Auto-schedule reminders for upcoming programmes matching user smart keyword alerts
        runCatching {
            val channels = app.repository.loadCachedChannels(pack.id)
            val matches = app.repository.findUpcomingKeywordMatches(
                epgPath = pack.epgPath,
                channels = channels,
                offsetMinutes = settings.epgOffsetMinutes,
                horizonHours = 24,
            )
            val existingIds = app.repository.getReminders().map { it.id }.toSet()
            val nowMs = System.currentTimeMillis()
            for (m in matches) {
                if (!m.alert.autoRemind) continue
                if (m.programme.startMs <= nowMs + 2 * 60_000L) continue
                val remId = "kw_${m.channel.key}_${m.programme.startMs}"
                if (remId in existingIds) continue
                val rem = ProgrammeReminder(
                    id = remId,
                    channelKey = m.channel.key,
                    channelName = m.channel.cleanName,
                    channelLogo = m.channel.logoUrl,
                    packId = pack.id,
                    title = "★ ${m.programme.title}",
                    startMs = m.programme.startMs,
                    stopMs = m.programme.stopMs,
                )
                app.repository.saveReminder(rem)
                ReminderScheduler.schedule(app, rem)
            }
        }

        // Lightweight background APK update check (at most once every 24h)
        val now = System.currentTimeMillis()
        if (settings.autoCheckUpdates && (now - settings.lastUpdateCheckMs) >= UPDATE_CHECK_INTERVAL_MS) {
            app.repository.checkForUpdate().onSuccess { info ->
                app.prefs.update { cur ->
                    cur.copy(
                        lastUpdateCheckMs = now,
                        availableUpdateTag = if (info.isNewer) info.tagName else "",
                    )
                }
                if (info.isNewer && info.tagName != settings.lastNotifiedUpdateTag) {
                    notifyUpdateAvailable(app, info.tagName, settings.language == AppLanguage.FA)
                    app.prefs.update { it.copy(lastNotifiedUpdateTag = info.tagName) }
                }
            }
        }
        return if (outcome.isSuccess) Result.success() else Result.retry()
    }

    private fun notifyUpdateAvailable(context: Context, tagName: String, isFa: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val ok = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!ok) return
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(
                    UPDATE_CHANNEL_ID,
                    "آپدیت اپلیکیشن · App Updates",
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
            )
        }
        val pi = PendingIntent.getActivity(
            context,
            4201,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_SETTINGS_UPDATE, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(if (isFa) "نسخه جدید 4Kings TV ($tagName)" else "4Kings TV $tagName available")
            .setContentText(
                if (isFa) "برای دانلود و نصب خودکار APK از تنظیمات بزنید."
                else "Tap to open Settings and download & install the update."
            )
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(4201, notif)
    }

    companion object {
        private const val UNIQUE_NAME = "fourkings_periodic_sync"
        private const val UPDATE_CHANNEL_ID = "app_updates"
        private const val UPDATE_CHECK_INTERVAL_MS = 24L * 3_600_000L
        const val EXTRA_OPEN_SETTINGS_UPDATE = "open_settings_update"

        fun schedule(context: Context, intervalHours: Int) {
            val wm = WorkManager.getInstance(context)
            if (intervalHours <= 0) {
                wm.cancelUniqueWork(UNIQUE_NAME)
                return
            }
            val safeHours = intervalHours.coerceAtLeast(1).toLong()
            val flexHours = (safeHours / 4L).coerceAtLeast(1L).coerceAtMost(safeHours)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val req = PeriodicWorkRequestBuilder<SyncWorker>(
                safeHours, TimeUnit.HOURS,
                flexHours, TimeUnit.HOURS,
            )
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req,
            )
        }
    }
}
