package io.github.fourkings6114.iptv.data

/** Pure rules shared by the persistent Catch-up watch queue and its availability worker. */
object CatchupQueuePolicy {
    const val FIRST_CHECK_DELAY_MS = 60_000L

    fun id(programme: EpgProgramme): String {
        val titleHash = Integer.toHexString(ProgrammeDuplicateEngine.normalizeTitle(programme.title).hashCode())
        return "catchup_${titleHash}@${programme.startMs}"
    }

    fun matches(entry: CatchupQueueEntry, programme: EpgProgramme): Boolean =
        ProgrammeDuplicateEngine.normalizeTitle(entry.title) == ProgrammeDuplicateEngine.normalizeTitle(programme.title) &&
            kotlin.math.abs(entry.startMs - programme.startMs) <= 20L * 60_000L

    fun firstCheckAtMs(stopMs: Long): Long = stopMs + FIRST_CHECK_DELAY_MS

    fun initialDelayMs(stopMs: Long, nowMs: Long): Long =
        (firstCheckAtMs(stopMs) - nowMs).coerceAtLeast(0L)

    fun isExpired(programme: EpgProgramme, catchupDays: Int, nowMs: Long): Boolean {
        if (catchupDays <= 0) return true
        val oldestAllowedMs = nowMs - catchupDays.coerceAtLeast(1) * 86_400_000L
        return programme.stopMs < oldestAllowedMs
    }
}
