package io.github.fourkings6114.iptv.dvr

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.MainActivity
import io.github.fourkings6114.iptv.R
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.reminder.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Resolves a scheduled channel and starts the foreground DVR, reporting every terminal failure. */
class RecordingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? FourKingsApp ?: return
        val scheduleId = intent.getStringExtra(RecordingScheduler.EXTRA_SCHEDULE_ID).orEmpty()
        val channelKey = intent.getStringExtra(RecordingScheduler.EXTRA_CHANNEL_KEY).orEmpty()
        val packId = intent.getStringExtra(RecordingScheduler.EXTRA_PACK_ID).orEmpty()
            .ifBlank { app.prefs.current.activePackId }
        val title = intent.getStringExtra(RecordingScheduler.EXTRA_TITLE).orEmpty()
        val durationMin = intent.getIntExtra(RecordingScheduler.EXTRA_DURATION_MIN, 60)
        val pending = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (channelKey.isBlank()) {
                    postFailureNotification(
                        app = app,
                        scheduleId = scheduleId,
                        title = title,
                        channelKey = null,
                        packId = packId,
                        reasonFa = "شناسهٔ شبکهٔ ضبط زمان‌بندی‌شده معتبر نیست.",
                        reasonEn = "The scheduled recording has an invalid channel reference.",
                    )
                    return@launch
                }

                try {
                    val channels = app.repository.loadCachedChannels(packId)
                    // Pack-scoped lookup only: falling back to another pack's cache could
                    // silently record a same-keyed channel from the wrong source.
                    val channel = channels.firstOrNull { it.key == channelKey }

                    if (channel == null) {
                        postFailureNotification(
                            app = app,
                            scheduleId = scheduleId,
                            title = title,
                            channelKey = channelKey,
                            packId = packId,
                            reasonFa = "شبکه در فهرست ذخیره‌شده پیدا نشد؛ فهرست را همگام‌سازی و ضبط را دوباره زمان‌بندی کنید.",
                            reasonEn = "The channel is missing from the cached playlist. Sync the playlist and schedule again.",
                        )
                    } else {
                        val showTitle = title.ifBlank { channel.cleanName }
                        val qos = app.repository.getTopHostQos().associateBy { it.host }
                        val sourceIndex = io.github.fourkings6114.iptv.data.RecordingSourceSelector.bestIndex(
                            channel = channel,
                            qosByHost = qos,
                        )
                        val selectedSource = channel.sources.getOrElse(sourceIndex) { channel.primarySource }
                        val startResult = runCatching {
                            StreamRecorderService.start(
                                context = app,
                                channel = channel,
                                source = selectedSource,
                                title = showTitle,
                                maxMinutes = durationMin,
                            )
                        }
                        if (startResult.isFailure) {
                            postFailureNotification(
                                app = app,
                                scheduleId = scheduleId,
                                title = showTitle,
                                channelKey = channel.key,
                                packId = packId,
                                reasonFa = "شروع ضبط در پس‌زمینه ممکن نشد؛ برای بازکردن شبکه بزنید.",
                                reasonEn = "Android could not start background recording. Tap to open the channel.",
                            )
                        }
                    }
                } catch (_: Exception) {
                    postFailureNotification(
                        app = app,
                        scheduleId = scheduleId,
                        title = title,
                        channelKey = channelKey,
                        packId = packId,
                        reasonFa = "آغاز ضبط ناموفق بود؛ اتصال اینترنت و فهرست شبکه را بررسی کنید.",
                        reasonEn = "Recording could not start. Check the network and cached playlist.",
                    )
                }
            } finally {
                if (scheduleId.isNotBlank()) {
                    runCatching { app.repository.deleteScheduledRecording(scheduleId) }
                }
                pending.finish()
            }
        }
    }

    private fun postFailureNotification(
        app: FourKingsApp,
        scheduleId: String,
        title: String,
        channelKey: String?,
        packId: String,
        reasonFa: String,
        reasonEn: String,
    ) {
        runCatching {
            ReminderScheduler.ensureNotificationChannel(app)
            val isFa = app.prefs.current.language == AppLanguage.FA
            val openIntent = Intent(app, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (!channelKey.isNullOrBlank()) {
                    putExtra(ReminderScheduler.EXTRA_CHANNEL_KEY, channelKey)
                    putExtra(ReminderScheduler.EXTRA_PACK_ID, packId)
                }
            }
            val notificationKey = scheduleId.ifBlank { channelKey.orEmpty() }
            val pi = PendingIntent.getActivity(
                app,
                ("dvr_fb_" + notificationKey).hashCode(),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val message = if (isFa) reasonFa else reasonEn
            val notification = NotificationCompat.Builder(app, ReminderScheduler.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(
                    if (isFa) "ضبط انجام نشد: ${title.ifBlank { "برنامهٔ زمان‌بندی‌شده" }}"
                    else "Recording did not start: ${title.ifBlank { "scheduled programme" }}",
                )
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(("dvr_fb_" + notificationKey).hashCode(), notification)
        }
    }
}
