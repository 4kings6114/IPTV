package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.*
import io.github.fourkings6114.iptv.ui.CatalogFilterEngine
import io.github.fourkings6114.iptv.ui.MainUiState
import io.github.fourkings6114.iptv.ui.RecommendationEngine
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class CatalogFilterEngineTest {
    private fun channel(key: String, name: String, number: Int, catchupDays: Int = 0) = Channel(
        key = key, packId = "test", number = number, name = name, cleanName = name,
        group = "Music", tvgId = key, originalTvgId = key, canonicalId = key,
        logoUrl = "", country = "us", language = "en", quality = "HD", sources = emptyList(),
        catchupDays = catchupDays,
    )

    @Test fun cachedOrdersStillRespectEveryNewQueryAndCatalogReplacement() {
        val engine = CatalogFilterEngine()
        val channels = listOf(channel("b", "Z Music", 2), channel("a", "MTV", 1))
        val initial = MainUiState(allChannels = channels, settings = UserSettings(sort = ChannelSort.NUMBER))
        assertEquals(listOf("a", "b"), engine.compute(initial) {}.first.map { it.key })
        assertEquals(listOf("a"), engine.compute(initial.copy(searchQuery = "ام تی وی")) {}.first.map { it.key })
        assertEquals(listOf("b"), engine.compute(initial.copy(searchQuery = "Z Music")) {}.first.map { it.key })
        assertTrue(engine.compute(initial.copy(settings = initial.settings.copy(hiddenGroups = setOf("Music")))) {}.first.isEmpty())
        val replaced = initial.copy(allChannels = listOf(channel("c", "BBC", 3)))
        assertEquals(listOf("c"), engine.compute(replaced) {}.first.map { it.key })
        assertEquals(1, engine.compute(replaced) {}.second.single().count)
    }

    @Test fun catchupFilterOnlyKeepsChannelsWithReplayMetadata() {
        val engine = CatalogFilterEngine()
        val channels = listOf(
            channel("live", "Live only", 1),
            channel("replay", "Replay available", 2, catchupDays = 3),
        )
        val state = MainUiState(allChannels = channels, onlyWithCatchup = true)
        assertEquals(listOf("replay"), engine.compute(state) {}.first.map { it.key })
    }

    @Test fun recommendationsPreferFavoritesAndPreviouslyWatchedLiveChannels() {
        val now = 1_000_000L
        val favorite = channel("favorite", "Favorite", 1)
        val watched = channel("watched", "Watched", 2)
        val unrelated = channel("unrelated", "Unrelated", 3).copy(group = "General")
        val channels = listOf(favorite, watched, unrelated)
        val programme = EpgProgramme("test", now - 60_000L, now + 60_000L, "Live programme")
        val epg = channels.flatMap { channel ->
            channel.epgLookupKeys().map { it to NowNext(now = programme) }
        }.toMap()
        val state = MainUiState(
            allChannels = channels,
            favorites = setOf(favorite.key),
            history = listOf(HistoryEntry(watched.key, now - 3_600_000L, 4, 0)),
            nowNext = epg,
            nowMs = now,
        )

        assertEquals(
            listOf(favorite.key, watched.key),
            RecommendationEngine.recommend(state).map { it.channel.key },
        )
    }

    @Test fun recommendationsExplainTopicAndTimeOfDay() {
        val utc = TimeZone.getTimeZone("UTC")
        val now = Calendar.getInstance(utc).apply {
            set(2026, Calendar.JUNE, 11, 20, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val favorite = channel("favorite-sport", "Sports favorite", 1).copy(group = "Sports")
        val watched = channel("watched-sport", "Sports channel", 2).copy(group = "Sports")
        val discovered = channel("discovered-sport", "More sports", 3).copy(group = "Sports")
        val programme = EpgProgramme("sports", now - 10 * 60_000L, now + 50 * 60_000L, "Football final")
        val epg = listOf(favorite, watched, discovered).flatMap { ch ->
            ch.epgLookupKeys().map { it to NowNext(now = programme) }
        }.toMap()
        val state = MainUiState(
            allChannels = listOf(favorite, watched, discovered),
            favorites = setOf(favorite.key),
            history = listOf(HistoryEntry(watched.key, now - 30 * 60_000L, 3, 0)),
            nowNext = epg,
            nowMs = now,
        )

        val recommendations = RecommendationEngine.recommend(state, timeZone = utc)
        val recommendation = recommendations.first { it.channel.key == watched.key }
        val discoveredRecommendation = recommendations.first { it.channel.key == discovered.key }

        assertTrue(recommendation.reasonEn.contains("Matches topics"))
        assertTrue(recommendation.reasonEn.contains("evening"))
        assertTrue(discoveredRecommendation.reasonEn.contains("Matches topics"))
    }
}
