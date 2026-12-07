package io.github.fourkings6114.iptv.dvr

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.fourkings6114.iptv.data.ScheduledRecording

object RecordingScheduler {
    const val EXTRA_SCHEDULE_ID = "dvr_sched_id"
    const val EXTRA_CHANNEL_KEY = "dvr_ch_key"
    const val EXTRA_PACK_ID = "dvr_pack_id"
    const val EXTRA_TITLE = "dvr_title"
    const val EXTRA_DURATION_MIN = "dvr_duration_min"

    fun schedule(context: Context, sr: ScheduledRecording) {
        StreamRecorderService.ensureNotificationChannel(context)
        val triggerMs = (sr.startMs - 15_000L).coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val durationMin = (((sr.stopMs - sr.startMs) / 60_000L).toInt() + 2)
            .coerceIn(5, io.github.fourkings6114.iptv.data.AppPrefs.MAX_DVR_MINUTES)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, RecordingReceiver::class.java).apply {
            putExtra(EXTRA_SCHEDULE_ID, sr.id)
            putExtra(EXTRA_CHANNEL_KEY, sr.channelKey)
            putExtra(EXTRA_PACK_ID, sr.packId)
            putExtra(EXTRA_TITLE, sr.title)
            putExtra(EXTRA_DURATION_MIN, durationMin)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            ("dvr_" + sr.id).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        }
    }

    fun cancel(context: Context, scheduleId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, RecordingReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            context,
            ("dvr_" + scheduleId).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.cancel(pi)
    }
}
