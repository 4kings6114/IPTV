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

/**
 * Triggered by [RecordingScheduler] when a scheduled EPG show begins.
 * Resolves the cached channel from SQLite and starts [StreamRecorderService], gracefully falling
 * back to a tap-to-open notification if Android 12–16 blocks background FGS starts.
 */
class RecordingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? FourKingsApp ?: return
        val schedId = intent.getStringExtra(RecordingScheduler.EXTRA_SCHEDULE_ID).orEmpty()
        val chKey = intent.getStringExtra(RecordingScheduler.EXTRA_CHANNEL_KEY).orEmpty()
        val packId = intent.getStringExtra(RecordingScheduler.EXTRA_PACK_ID).orEmpty()
            .ifBlank { app.prefs.current.activePackId }
        val title = intent.getStringExtra(RecordingScheduler.EXTRA_TITLE).orEmpty()
        val durationMin = intent.getIntExtra(RecordingScheduler.EXTRA_DURATION_MIN, 60)
        if (chKey.isBlank()) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val channels = app.repository.loadCachedChannels(packId)
                val channel = channels.firstOrNull { it.key == chKey }
                    ?: app.repository.loadCachedChannels("full").firstOrNull { it.key == chKey }
                if (channel != null) {
                    val showTitle = title.ifBlank { channel.cleanName }
                    val started = runCatching {
                        StreamRecorderService.start(
                            context = app,
                            channel = channel,
                            source = channel.primarySource,
                            title = showTitle,
                            maxMinutes = durationMin,
                        )
                    }.isSuccess
                    if (!started) {
                        postFallbackNotification(app, channel.key, packId, channel.cleanName, showTitle)
                    }
                }
                if (schedId.isNotBlank()) {
                    app.repository.deleteScheduledRecording(schedId)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun postFallbackNotification(
        app: FourKingsApp,
        channelKey: String,
        packId: String,
        channelName: String,
        showTitle: String,
    ) {
        runCatching {
            ReminderScheduler.ensureNotificationChannel(app)
            val isFa = app.prefs.current.language == AppLanguage.FA
            val openIntent = Intent(app, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(ReminderScheduler.EXTRA_CHANNEL_KEY, channelKey)
                putExtra(ReminderScheduler.EXTRA_PACK_ID, packId)
            }
            val pi = PendingIntent.getActivity(
                app,
                ("dvr_fb_" + channelKey).hashCode(),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = NotificationCompat.Builder(app, ReminderScheduler.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(if (isFa) "زمان ضبط: $showTitle" else "Scheduled DVR: $showTitle")
                .setContentText(
                    if (isFa) "اندروید شروع ضبط در پس‌زمینه را محدود کرد — برای بازکردن $channelName بزنید."
                    else "Android blocked background FGS start — tap to open $channelName.",
                )
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(("dvr_fb_" + channelKey).hashCode(), notif)
        }
    }
}
