package io.github.fourkings6114.iptv.dvr

/** Pure policy for protecting phone storage while making a DVR recording. */
object RecordingStoragePolicy {
    private const val MIB = 1024L * 1024L

    /** Leave working room for Android and other apps; never auto-delete the viewer's recordings. */
    const val RESERVED_FREE_BYTES: Long = 128L * MIB
    const val MIN_START_BUDGET_BYTES: Long = 16L * MIB
    const val SPACE_CHECK_INTERVAL_BYTES: Long = 4L * MIB

    /** Returns a safe per-recording cap, or null when there is not enough room to start safely. */
    fun safeRecordingLimitBytes(
        availableBytes: Long,
        configuredLimitBytes: Long,
        reserveBytes: Long = RESERVED_FREE_BYTES,
    ): Long? {
        if (availableBytes < 0L || configuredLimitBytes <= 0L || reserveBytes < 0L) return null
        val safeBudget = (availableBytes - reserveBytes).coerceAtLeast(0L)
        val limit = minOf(configuredLimitBytes, safeBudget)
        return limit.takeIf { it >= MIN_START_BUDGET_BYTES }
    }

    /** Whether a write can proceed without consuming the reserved free-space headroom. */
    fun canWrite(
        availableBytes: Long,
        writeBytes: Long,
        reserveBytes: Long = RESERVED_FREE_BYTES,
    ): Boolean {
        if (availableBytes < 0L || writeBytes < 0L || reserveBytes < 0L) return false
        return availableBytes >= reserveBytes && writeBytes <= availableBytes - reserveBytes
    }
}
