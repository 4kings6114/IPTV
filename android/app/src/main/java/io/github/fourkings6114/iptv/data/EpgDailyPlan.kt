package io.github.fourkings6114.iptv.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Selects the per-day guide files (guide-YYYY-MM-DD.xml.gz) covering the
 * EPG import window for a pack's guide path from the publication manifest
 * artifacts. The window mirrors the importer's programme window (yesterday
 * through the day after tomorrow, UTC), so every programme the full guide
 * would import is present in exactly one selected file.
 */
internal object EpgDailyPlan {
    private const val DAY_MS = 86_400_000L

    fun utcDayStartMs(nowMs: Long): Long {
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        calendar.timeInMillis = nowMs
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        return calendar.timeInMillis
    }

    fun formatDay(dayStartMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(dayStartMs)

    /**
     * Ordered (path, record) pairs for every day in the window, or null when
     * the manifest does not list all of them (caller falls back to the full
     * guide).
     */
    fun select(
        epgPath: String,
        artifacts: Map<String, PlaylistManifestFile>,
        dayStartMs: Long,
        daysBack: Int = 1,
        daysForward: Int = 2,
    ): List<Pair<String, PlaylistManifestFile>>? {
        val directory = epgPath.substringBeforeLast('/', "")
        val prefix = if (directory.isEmpty()) "guide-" else "$directory/guide-"
        val selected = mutableListOf<Pair<String, PlaylistManifestFile>>()
        for (offset in -daysBack..daysForward) {
            val path = prefix + formatDay(dayStartMs + offset * DAY_MS) + ".xml.gz"
            val record = artifacts[path] ?: return null
            selected += path to record
        }
        return selected
    }
}
