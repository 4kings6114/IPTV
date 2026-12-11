package io.github.fourkings6114.iptv.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.data.SyncWorker
import io.github.fourkings6114.iptv.dvr.RecordingScheduler
import io.github.fourkings6114.iptv.reminder.ReminderScheduler
import io.github.fourkings6114.iptv.tv.TvHomeChannelPublisher
import io.github.fourkings6114.iptv.widget.PinnedChannelsWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Re-registers all upcoming DVR scheduled recordings, EPG programme reminders,
 * periodic sync job, home widget, and Android TV Home Channel after device reboot,
 * app update, or clock/timezone changes.
 */
class BootRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in HANDLED_ACTIONS) return
        val app = context.applicationContext as? FourKingsApp ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val now = System.currentTimeMillis()
                // Reschedule pending DVR recordings (prune expired ones)
                val scheduled = app.repository.getScheduledRecordings()
                for (sr in scheduled) {
                    if (sr.stopMs <= now) {
                        app.repository.deleteScheduledRecording(sr.id)
                    } else {
                        RecordingScheduler.schedule(app, sr)
                    }
                }
                // Reschedule pending EPG reminders
                val reminders = app.repository.getReminders()
                for (rem in reminders) {
                    if (rem.startMs > now - 60_000L) {
                        ReminderScheduler.schedule(app, rem)
                    }
                }
                // Restore periodic background sync + widget + Android TV Home row
                SyncWorker.schedule(
                    app,
                    app.prefs.current.autoRefreshHours,
                    unmeteredOnly = app.prefs.current.mobileDataSaver,
                )
                PinnedChannelsWidgetProvider.requestUpdate(app)
                runCatching { TvHomeChannelPublisher.publishAsync(app) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val HANDLED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
