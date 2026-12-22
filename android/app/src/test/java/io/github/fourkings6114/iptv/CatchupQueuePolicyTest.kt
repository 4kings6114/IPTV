package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.CatchupQueuePolicy
import io.github.fourkings6114.iptv.data.EpgProgramme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatchupQueuePolicyTest {
    @Test fun availabilityProbeWaitsUntilAfterProgrammeEnds() {
        val stop = 1_000_000L
        assertEquals(60_000L, CatchupQueuePolicy.initialDelayMs(stop, stop))
        assertEquals(0L, CatchupQueuePolicy.initialDelayMs(stop, stop + 120_000L))
        assertEquals(stop + 60_000L, CatchupQueuePolicy.firstCheckAtMs(stop))
    }

    @Test fun queuedReplayExpiresAtTheChannelRetentionBoundary() {
        val now = 20L * 86_400_000L
        val programme = EpgProgramme("ch", now - 2L * 86_400_000L - 1L, now - 86_400_000L - 1L, "Replay")
        assertFalse(CatchupQueuePolicy.isExpired(programme, catchupDays = 3, nowMs = now))
        assertTrue(CatchupQueuePolicy.isExpired(programme, catchupDays = 1, nowMs = now))
    }
}
