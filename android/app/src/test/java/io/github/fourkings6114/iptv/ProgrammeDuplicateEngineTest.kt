package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.CatchupQueueEntry
import io.github.fourkings6114.iptv.data.CatchupQueuePolicy
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.HostQosStats
import io.github.fourkings6114.iptv.data.ProgrammeDuplicateEngine
import io.github.fourkings6114.iptv.data.RecordingSourceSelector
import io.github.fourkings6114.iptv.data.ScheduledProgrammeIdentity
import io.github.fourkings6114.iptv.data.ScheduledRecording
import io.github.fourkings6114.iptv.data.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgrammeDuplicateEngineTest {
    private fun channel(
        key: String,
        quality: String = "HD",
        url: String = "https://$key.example/live.m3u8",
        catchupDays: Int = 0,
    ) = Channel(
        key = key,
        packId = "full",
        number = null,
        name = key,
        cleanName = key,
        group = "Entertainment",
        tvgId = key,
        originalTvgId = key,
        canonicalId = key,
        logoUrl = "",
        country = "",
        language = "",
        quality = quality,
        sources = listOf(StreamSource(url, "primary", quality = quality)),
        catchupDays = catchupDays,
    )

    private fun programme(start: Long, title: String = "Champions League Final") =
        EpgProgramme("epg", start, start + 60 * 60_000L, title)

    @Test fun groupsSameShowOnDifferentChannelsButNotLaterRepeat() {
        val base = 1_800_000_000_000L
        val first = ProgrammeDuplicateEngine.Broadcast(channel("one"), programme(base))
        val duplicate = ProgrammeDuplicateEngine.Broadcast(channel("two"), programme(base + 8 * 60_000L, "CHAMPIONS LEAGUE FINAL (HD)"))
        val repeat = ProgrammeDuplicateEngine.Broadcast(channel("three"), programme(base + 3 * 60 * 60_000L))

        val groups = ProgrammeDuplicateEngine.groupBroadcasts(listOf(first, duplicate, repeat))

        assertEquals(1, groups.size)
        assertEquals(setOf("one", "two"), groups.single().broadcasts.map { it.channel.key }.toSet())
        assertFalse(ProgrammeDuplicateEngine.sameProgramme(first.programme, repeat.programme))
    }

    @Test fun recommendsTheHealthyBroadcastAndRanksItsStreamMirrors() {
        val now = 1_800_000_000_000L
        val first = channel("weak", quality = "UHD")
        val second = channel("healthy", quality = "HD")
        val show = programme(now)
        val qos = mapOf(
            "weak.example" to HostQosStats("weak.example", okCount = 1, errorCount = 9, avgTtffMs = 7_000L, updatedAt = now),
            "healthy.example" to HostQosStats("healthy.example", okCount = 65, errorCount = 2, avgTtffMs = 900L, updatedAt = now),
        )
        val group = ProgrammeDuplicateEngine.bestBroadcast(
            ProgrammeDuplicateEngine.Broadcast(first, show),
            listOf(ProgrammeDuplicateEngine.Broadcast(second, show)),
            qos,
            now,
        )

        assertEquals("healthy", group.best.channel.key)
        assertEquals(0, RecordingSourceSelector.bestIndex(second, qos, now))
    }

    @Test fun catchupSelectionPrefersAnArchiveCapableDuplicate() {
        val now = 1_800_000_000_000L
        val noArchive = channel("live-only")
        val archive = channel("archive", catchupDays = 4)
        val show = programme(now)
        val best = ProgrammeDuplicateEngine.bestBroadcast(
            target = ProgrammeDuplicateEngine.Broadcast(noArchive, show),
            candidates = listOf(ProgrammeDuplicateEngine.Broadcast(archive, show)),
            requireCatchup = true,
            nowMs = now,
        )

        assertEquals("archive", best.best.channel.key)
    }

    @Test fun scheduledRecordingIdentityCancelsLegacyCrossChannelDuplicate() {
        val start = 1_800_000_000_000L
        val programme = programme(start)
        val scheduled = ScheduledRecording(
            id = "rec_old-channel@$start",
            channelKey = "old-channel",
            channelName = "Old",
            channelLogo = "",
            packId = "full",
            title = "Champions League Final",
            startMs = start + 5 * 60_000L,
            stopMs = start + 65 * 60_000L,
        )

        assertTrue(ScheduledProgrammeIdentity.matches(scheduled, programme))
        assertEquals(CatchupQueuePolicy.id(programme), CatchupQueuePolicy.id(programme.copy(title = "Champions League Final")))
        val queueEntry = CatchupQueueEntry(
            id = "queued",
            channelKey = "one",
            channelName = "One",
            channelLogo = "",
            packId = "full",
            title = "Champions League Final",
            startMs = start,
            stopMs = start + 60 * 60_000L,
            catchupDays = 3,
        )
        assertTrue(CatchupQueuePolicy.matches(queueEntry, programme))
    }
}
