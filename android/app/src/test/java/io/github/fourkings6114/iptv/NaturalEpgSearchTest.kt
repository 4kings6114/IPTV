package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.NaturalEpgSearch
import io.github.fourkings6114.iptv.data.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class NaturalEpgSearchTest {
    private val utc = TimeZone.getTimeZone("UTC")

    private fun channel(key: String, name: String = key) = Channel(
        key = key,
        packId = "full",
        number = null,
        name = name,
        cleanName = name,
        group = "Entertainment",
        tvgId = key,
        originalTvgId = key,
        canonicalId = key,
        logoUrl = "",
        country = "",
        language = "",
        quality = "HD",
        sources = listOf(StreamSource("https://$key.example/live.m3u8", "primary")),
    )

    private fun at(hour: Int, minute: Int = 0): Long = Calendar.getInstance(utc, Locale.ROOT).apply {
        set(2026, Calendar.JUNE, 11, hour, minute, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test fun parsesEnglishLiveTonightAndFindsAnOnAirSportsProgramme() {
        val now = at(20)
        val channel = channel("sport", "Sports One")
        val live = EpgProgramme("sport", now - 20 * 60_000L, now + 40 * 60_000L, "Football Final", category = "Sports")
        val later = EpgProgramme("sport", now + 60 * 60_000L, now + 120 * 60_000L, "Football Highlights", category = "Sports")
        val query = NaturalEpgSearch.parse("live football tonight", now, utc)
        val results = NaturalEpgSearch.search(query, listOf(channel), mapOf(channel.key to listOf(live, later)), now)

        assertTrue(query.liveOnly)
        assertEquals(1, results.size)
        assertEquals("Football Final", results.single().programme.title)
        assertTrue(results.single().reasonEn.contains("Tonight"))
    }

    @Test fun parsesPersianDigitsAndAfterNineTimeWindow() {
        val now = at(18)
        val channel = channel("movie", "Cinema")
        val afterNine = EpgProgramme("movie", at(21, 15), at(22, 45), "The Comedy", category = "Comedy")
        val beforeNine = EpgProgramme("movie", at(19), at(20), "The Comedy", category = "Comedy")
        val query = NaturalEpgSearch.parse("فیلم کمدی بعد از ساعت ۹", now, utc)
        val results = NaturalEpgSearch.search(
            query,
            listOf(channel),
            mapOf(channel.key to listOf(beforeNine, afterNine)),
            now,
        )

        assertEquals(1, results.size)
        assertEquals(afterNine.startMs, results.single().programme.startMs)
        assertEquals(at(21), query.fromMs)
        assertFalse(query.liveOnly)
    }

    @Test fun aPlainTextQueryCanMatchProgrammeTitleAndPersianCharactersNormalize() {
        val now = at(12)
        val channel = channel("sports", "شبکه ورزش")
        val match = EpgProgramme("sports", now + 30_000L, now + 1_800_000L, "لیگ قهرمانان اروپا")
        val query = NaturalEpgSearch.parse("لیگ قهرمانان", now, utc)
        val results = NaturalEpgSearch.search(query, listOf(channel), mapOf(channel.key to listOf(match)), now)

        assertEquals(1, results.size)
        assertTrue(results.single().reasonFa.contains("مطابق جستجوی شما"))
    }
}
