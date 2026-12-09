package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.ui.player.MultiViewSelectionPolicy
import org.junit.Assert.*
import org.junit.Test

class MultiViewSelectionPolicyTest {
    @Test fun freshVisitNeverRestoresPreviousSelection() {
        assertTrue(MultiViewSelectionPolicy.initialKeys(null, null).isEmpty())
        assertTrue(MultiViewSelectionPolicy.initialKeys(null, " ").isEmpty())
        assertEquals(listOf("explicit"), MultiViewSelectionPolicy.initialKeys(null, "explicit"))
    }
    @Test fun recreationPreservesPositionsIncludingEmptySlots() {
        val saved = listOf("one", "", "three", "four")
        assertEquals(saved, MultiViewSelectionPolicy.initialKeys(saved, "explicit"))
        assertTrue(MultiViewSelectionPolicy.initialKeys(emptyList(), "explicit").isEmpty())
        assertTrue(MultiViewSelectionPolicy.initialKeys(null, null).isEmpty())
    }
}
