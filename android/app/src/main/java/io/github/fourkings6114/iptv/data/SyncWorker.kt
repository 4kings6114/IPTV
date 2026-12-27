package io.github.fourkings6114.iptv.data

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes as SysAudioAttributes
import android.media.RingtoneManager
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
        val pack = withContext(Dispatchers.IO) { app.repository.resolvePackSync(settings.activePackId) }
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
                    if (notifyUpdateAvailable(app, info.tagName, settings.language == AppLanguage.FA, info.releaseNotes)) {
                        app.prefs.update { it.copy(lastNotifiedUpdateTag = info.tagName) }
                    }
                }
            }
        }
        return if (outcome.isSuccess) Result.success() else Result.retry()
    }

    companion object {
        private const val UNIQUE_NAME = "fourkings_periodic_sync"
        private const val LEGACY_UPDATE_CHANNEL_ID = "app_updates"
        const val UPDATE_CHANNEL_ID = "app_updates_headsup_v2"
        private const val UPDATE_NOTIF_ID = 4201
        const val UPDATE_CHECK_INTERVAL_MS = 6L * 3_600_000L
        const val EXTRA_OPEN_SETTINGS_UPDATE = "open_settings_update"

        /**
         * Creates the HIGH-importance heads-up channel for app updates (and removes the legacy
         * silent `app_updates` channel so Android O+ devices actually display a floating pop-down banner).
         */
        fun ensureUpdateNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            runCatching { nm.deleteNotificationChannel(LEGACY_UPDATE_CHANNEL_ID) }
            val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val attrs = SysAudioAttributes.Builder()
                .setUsage(SysAudioAttributes.USAGE_NOTIFICATION)
                .setContentType(SysAudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val ch = NotificationChannel(
                UPDATE_CHANNEL_ID,
                "آپدیت اپلیکیشن (اعلان فوری) · App Updates",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "اعلان فوری بالای صفحه هنگام انتشار نسخه جدید 4Kings TV"
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 180L, 90L, 180L)
                enableLights(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(soundUri, attrs)
            }
            nm.createNotificationChannel(ch)
        }

        /**
         * Posts a heads-up notification announcing a new release. Tapping the banner or its
         * action button routes straight into `MainActivity` → Settings → Updates & About.
         * Returns `true` if posted (or `false` if notification permission is not yet granted).
         */
        fun notifyUpdateAvailable(
            context: Context,
            tagName: String,
            isFa: Boolean,
            releaseNotes: String = "",
        ): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val ok = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!ok) return false
            }
            ensureUpdateNotificationChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                action = "io.github.fourkings6114.iptv.OPEN_UPDATE_$tagName"
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_SETTINGS_UPDATE, true)
            }
            val pi = PendingIntent.getActivity(
                context,
                UPDATE_NOTIF_ID,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val title = if (isFa) "نسخه جدید 4Kings TV ($tagName) منتشر شد" else "4Kings TV $tagName is available"
            val summary = if (isFa) {
                "برای دانلود و نصب از بخش به‌روزرسانی تنظیمات لمس کنید."
            } else {
                "Tap to jump to Settings → Updates and install."
            }
            val firstHighlights = releaseNotes
                .lineSequence()
                .map { it.trim().removePrefix("-").removePrefix("*").trim() }
                .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("|") }
                .take(3)
                .joinToString("\n• ")
            val expanded = if (firstHighlights.isNotBlank()) "$summary\n• $firstHighlights" else summary
            val actionLabel = if (isFa) "رفتن به به‌روزرسانی" else "Update Now"

            val notif = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title)
                .setContentText(summary)
                .setTicker(title)
                .setStyle(NotificationCompat.BigTextStyle().bigText(expanded))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setVibrate(longArrayOf(0L, 180L, 90L, 180L))
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setContentIntent(pi)
                .addAction(0, actionLabel, pi)
                .build()
            nm.notify(UPDATE_NOTIF_ID, notif)
            return true
        }

        fun schedule(context: Context, intervalHours: Int, unmeteredOnly: Boolean = false) {
            val wm = WorkManager.getInstance(context)
            if (intervalHours <= 0) {
                wm.cancelUniqueWork(UNIQUE_NAME)
                return
            }
            val safeHours = intervalHours.coerceAtLeast(1).toLong()
            val flexHours = (safeHours / 4L).coerceAtLeast(1L).coerceAtMost(safeHours)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(
                    if (MeteredDataPolicy.shouldRequireUnmeteredBackgroundSync(unmeteredOnly)) {
                        NetworkType.UNMETERED
                    } else {
                        NetworkType.CONNECTED
                    }
                )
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
