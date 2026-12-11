package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.HistoryEntry
import io.github.fourkings6114.iptv.ui.QuickChannelShortcuts
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickChannelShortcutsTest {
    @Test
    fun recentSelectionIsUniqueAvailableAndLimited() {
        val history = listOf(
            HistoryEntry("gone", 500L, 1, 0),
            HistoryEntry("sports", 400L, 2, 0),
            HistoryEntry("news", 300L, 1, 0),
            HistoryEntry("sports", 200L, 3, 1),
            HistoryEntry("kids", 100L, 1, 0),
        )

        assertEquals(
            listOf("sports", "news", "kids"),
            QuickChannelShortcuts.selectRecentKeys(
                history = history,
                availableChannelKeys = setOf("sports", "news", "kids"),
                limit = 4,
            ),
        )
        assertEquals(
            listOf("sports"),
            QuickChannelShortcuts.selectRecentKeys(history, setOf("sports", "news"), limit = 1),
        )
        assertEquals(emptyList<String>(), QuickChannelShortcuts.selectRecentKeys(history, emptySet()))
    }
}
