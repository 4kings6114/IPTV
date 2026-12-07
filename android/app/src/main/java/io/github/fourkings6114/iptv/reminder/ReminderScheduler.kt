package io.github.fourkings6114.iptv.reminder

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.fourkings6114.iptv.data.ProgrammeReminder

object ReminderScheduler {
    const val CHANNEL_ID = "epg_reminders"
    const val EXTRA_TITLE = "title"
    const val EXTRA_CHANNEL_NAME = "channel_name"
    const val EXTRA_CHANNEL_KEY = "channel_key"
    const val EXTRA_PACK_ID = "pack_id"
    const val EXTRA_REMINDER_ID = "reminder_id"

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "یادآور برنامه‌ها · Programme Reminders",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Live TV EPG start reminders"
            }
            nm.createNotificationChannel(ch)
        }
    }

    fun schedule(context: Context, reminder: ProgrammeReminder) {
        ensureNotificationChannel(context)
        val triggerMs = (reminder.startMs - 2 * 60_000L).coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pendingIntent(context, reminder)
        runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        }
    }

    fun cancel(context: Context, reminderId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ReminderReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            context,
            reminderId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.cancel(pi)
    }

    private fun pendingIntent(context: Context, reminder: ProgrammeReminder): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(EXTRA_TITLE, reminder.title)
            putExtra(EXTRA_CHANNEL_NAME, reminder.channelName)
            putExtra(EXTRA_CHANNEL_KEY, reminder.channelKey)
            putExtra(EXTRA_PACK_ID, reminder.packId)
            putExtra(EXTRA_REMINDER_ID, reminder.id)
        }
        return PendingIntent.getBroadcast(
            context,
            reminder.id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
