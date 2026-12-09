package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.*
import io.github.fourkings6114.iptv.ui.CatalogFilterEngine
import io.github.fourkings6114.iptv.ui.MainUiState
import org.junit.Assert.*
import org.junit.Test

class CatalogFilterEngineTest {
    private fun channel(key: String, name: String, number: Int) = Channel(
        key = key, packId = "test", number = number, name = name, cleanName = name,
        group = "Music", tvgId = key, originalTvgId = key, canonicalId = key,
        logoUrl = "", country = "us", language = "en", quality = "HD", sources = emptyList(),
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
}
