package io.github.fourkings6114.iptv.dvr

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.data.AppPrefs
import io.github.fourkings6114.iptv.data.ScheduledRecording

object RecordingScheduler {
    const val EXTRA_SCHEDULE_ID = "dvr_sched_id"
    const val EXTRA_CHANNEL_KEY = "dvr_ch_key"
    const val EXTRA_PACK_ID = "dvr_pack_id"
    const val EXTRA_TITLE = "dvr_title"
    const val EXTRA_DURATION_MIN = "dvr_duration_min"

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < RecordingAlarmPolicy.EXACT_ALARM_PERMISSION_API) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
    }

    /** Registers an exact alarm when the user has granted special access, otherwise reports fallback. */
    fun schedule(context: Context, sr: ScheduledRecording): RecordingAlarmPolicy.Precision {
        StreamRecorderService.ensureNotificationChannel(context)
        val nowMs = System.currentTimeMillis()
        val triggerMs = RecordingAlarmPolicy.triggerAt(sr.startMs, nowMs)
        val configuredMaxMinutes = (context.applicationContext as? FourKingsApp)
            ?.prefs?.current?.dvrMaxMinutes
            ?.coerceIn(5, AppPrefs.MAX_DVR_MINUTES)
            ?: AppPrefs.MAX_DVR_MINUTES
        val durationMin = RecordingAlarmPolicy.recordingDurationMinutes(
            startMs = sr.startMs,
            stopMs = sr.stopMs,
            maximumMinutes = configuredMaxMinutes,
        )
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return RecordingAlarmPolicy.Precision.FAILED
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

        val exactAllowed = canScheduleExactAlarms(context)
        if (RecordingAlarmPolicy.precision(Build.VERSION.SDK_INT, exactAllowed) == RecordingAlarmPolicy.Precision.EXACT) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
                return RecordingAlarmPolicy.Precision.EXACT
            } catch (_: SecurityException) {
                // Permission may have been revoked between the check and registration.
            } catch (_: RuntimeException) {
                // Fall back to an inexact alarm if the device/OEM rejects exact scheduling.
            }
        }
        return try {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
            RecordingAlarmPolicy.Precision.BEST_EFFORT
        } catch (_: RuntimeException) {
            RecordingAlarmPolicy.Precision.FAILED
        }
    }

    fun cancel(context: Context, scheduleId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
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
