package io.github.fourkings6114.iptv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class EpgDailyPlanTest {
    private fun record(name: String) = PlaylistManifestFile("sha-$name", 100L, null)

    private fun artifactsFor(dir: String, vararg days: String): Map<String, PlaylistManifestFile> =
        days.associate { "$dir/guide-$it.xml.gz" to record(it) }

    private fun epochMs(utcText: String): Long {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.parse(utcText)!!.time
    }

    @Test
    fun selectsYesterdayThroughDayAfterTomorrow() {
        val nowMs = epochMs("2026-12-27 15:00")
        assertEquals("2026-12-27", EpgDailyPlan.formatDay(EpgDailyPlan.utcDayStartMs(nowMs)))

        val artifacts = artifactsFor(
            "epg",
            "2026-12-25", "2026-12-26", "2026-12-27", "2026-12-28", "2026-12-29", "2026-12-30",
        )
        val selected = EpgDailyPlan.select(
            "epg/guide.xml.gz", artifacts, EpgDailyPlan.utcDayStartMs(nowMs),
        )
        assertEquals(
            listOf(
                "epg/guide-2026-12-26.xml.gz",
                "epg/guide-2026-12-27.xml.gz",
                "epg/guide-2026-12-28.xml.gz",
                "epg/guide-2026-12-29.xml.gz",
            ),
            selected?.map { it.first },
        )
    }

    @Test
    fun missingWindowDayReturnsNullForFullGuideFallback() {
        val nowMs = epochMs("2026-12-27 15:00")
        val artifacts = artifactsFor("epg", "2026-12-26", "2026-12-27", "2026-12-29")
        assertNull(
            EpgDailyPlan.select("epg/guide.xml.gz", artifacts, EpgDailyPlan.utcDayStartMs(nowMs)),
        )
    }

    @Test
    fun regionalGuideUsesItsOwnDirectoryPrefix() {
        val nowMs = epochMs("2026-12-27 15:00")
        val artifacts = artifactsFor(
            "indian", "2026-12-26", "2026-12-27", "2026-12-28", "2026-12-29",
        )
        val selected = EpgDailyPlan.select(
            "indian/guide.xml.gz", artifacts, EpgDailyPlan.utcDayStartMs(nowMs),
        )
        assertEquals(4, selected?.size)
        assertEquals("indian/guide-2026-12-26.xml.gz", selected?.first()?.first)
        assertEquals("indian/guide-2026-12-29.xml.gz", selected?.last()?.first)
    }
}
