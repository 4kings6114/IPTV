package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.dvr.RecordingAlarmPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingAlarmPolicyTest {
    @Test
    fun exactAlarmStatusHonorsApiLevelAndPermission() {
        assertEquals(RecordingAlarmPolicy.Precision.EXACT, RecordingAlarmPolicy.precision(30, false))
        assertEquals(RecordingAlarmPolicy.Precision.BEST_EFFORT, RecordingAlarmPolicy.precision(31, false))
        assertEquals(RecordingAlarmPolicy.Precision.EXACT, RecordingAlarmPolicy.precision(36, true))
    }

    @Test
    fun triggerUsesPreRollButNeverSchedulesInThePast() {
        assertEquals(170_000L, RecordingAlarmPolicy.triggerAt(200_000L, 100_000L))
        assertEquals(105_000L, RecordingAlarmPolicy.triggerAt(110_000L, 100_000L))
    }

    @Test
    fun recordingDurationAddsTailAndHonorsTheConfiguredCap() {
        assertEquals(63, RecordingAlarmPolicy.recordingDurationMinutes(0, 60 * 60_000L, 330))
        assertEquals(330, RecordingAlarmPolicy.recordingDurationMinutes(0, 500 * 60_000L, 330))
        assertEquals(5, RecordingAlarmPolicy.recordingDurationMinutes(100_000L, 0, 330))
    }
}
