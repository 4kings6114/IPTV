package io.github.fourkings6114.iptv.dvr

/** Testable decisions shared by the DVR scheduler and its user-facing status. */
object RecordingAlarmPolicy {
    const val EXACT_ALARM_PERMISSION_API = 31
    const val PRE_ROLL_MS = 30_000L
    const val MIN_FUTURE_TRIGGER_MS = 5_000L

    enum class Precision {
        EXACT,
        BEST_EFFORT,
        FAILED,
    }

    fun precision(sdkInt: Int, canScheduleExactAlarms: Boolean): Precision =
        if (sdkInt < EXACT_ALARM_PERMISSION_API || canScheduleExactAlarms) Precision.EXACT
        else Precision.BEST_EFFORT

    fun triggerAt(startMs: Long, nowMs: Long): Long =
        (startMs - PRE_ROLL_MS).coerceAtLeast(nowMs + MIN_FUTURE_TRIGGER_MS)

    fun recordingDurationMinutes(startMs: Long, stopMs: Long, maximumMinutes: Int): Int =
        (((stopMs - startMs).coerceAtLeast(0L) / 60_000L).toInt() + 3)
            .coerceIn(5, maximumMinutes)
}
