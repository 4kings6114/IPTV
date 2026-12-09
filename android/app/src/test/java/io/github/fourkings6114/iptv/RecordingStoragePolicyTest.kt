package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.dvr.RecordingStoragePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingStoragePolicyTest {
    @Test
    fun recordingLimitUsesSmallerOfConfiguredLimitAndSpaceAfterReserve() {
        val reserve = RecordingStoragePolicy.RESERVED_FREE_BYTES
        assertEquals(
            256L * 1024L * 1024L,
            RecordingStoragePolicy.safeRecordingLimitBytes(
                availableBytes = reserve + 512L * 1024L * 1024L,
                configuredLimitBytes = 256L * 1024L * 1024L,
            ),
        )
        assertEquals(
            96L * 1024L * 1024L,
            RecordingStoragePolicy.safeRecordingLimitBytes(
                availableBytes = reserve + 96L * 1024L * 1024L,
                configuredLimitBytes = 512L * 1024L * 1024L,
            ),
        )
    }

    @Test
    fun refusesTinyOrInvalidBudgetsAndPreservesTheFreeSpaceReserve() {
        assertNull(RecordingStoragePolicy.safeRecordingLimitBytes(
            availableBytes = RecordingStoragePolicy.RESERVED_FREE_BYTES + 8L * 1024L * 1024L,
            configuredLimitBytes = 128L * 1024L * 1024L,
        ))
        assertNull(RecordingStoragePolicy.safeRecordingLimitBytes(availableBytes = -1, configuredLimitBytes = 1))
        assertNull(RecordingStoragePolicy.safeRecordingLimitBytes(availableBytes = 1, configuredLimitBytes = 0))

        assertTrue(RecordingStoragePolicy.canWrite(
            availableBytes = RecordingStoragePolicy.RESERVED_FREE_BYTES + 4096L,
            writeBytes = 4096L,
        ))
        assertFalse(RecordingStoragePolicy.canWrite(
            availableBytes = RecordingStoragePolicy.RESERVED_FREE_BYTES + 4095L,
            writeBytes = 4096L,
        ))
        assertFalse(RecordingStoragePolicy.canWrite(availableBytes = 100, writeBytes = -1))
    }
}
