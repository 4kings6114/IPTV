package io.github.fourkings6114.iptv.ui.player

import io.github.fourkings6114.iptv.data.BufferPreset
import io.github.fourkings6114.iptv.ui.player.PlayerEnhancementsPolicy.RefreshMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerEnhancementsPolicyTest {
    private val modes60Panel = listOf(
        RefreshMode(modeId = 1, refreshHz = 60f),
        RefreshMode(modeId = 2, refreshHz = 50f),
        RefreshMode(modeId = 3, refreshHz = 30f),
    )

    @Test
    fun exactContentRateMatchWinsOverMultiples() {
        val candidates = listOf(
            RefreshMode(modeId = 10, refreshHz = 100f),
            RefreshMode(modeId = 11, refreshHz = 50f),
        )
        val chosen = PlayerEnhancementsPolicy.chooseRefreshMode(candidates, contentFps = 25f, currentHz = 60f)
        assertEquals(11, chosen?.modeId)
    }

    @Test
    fun integerMultipleIsUsedWhenNoExactMatchExists() {
        // 24fps film on a 48/96Hz-capable panel: 48Hz is the lowest integer multiple.
        val candidates = listOf(
            RefreshMode(modeId = 1, refreshHz = 96f),
            RefreshMode(modeId = 2, refreshHz = 48f),
        )
        val chosen = PlayerEnhancementsPolicy.chooseRefreshMode(candidates, contentFps = 24f, currentHz = 60f)
        assertEquals(2, chosen?.modeId)
    }

    @Test
    fun noFitReturnsNullAndKeepsCurrentMode() {
        // 24fps on a 60Hz-only panel: 60/24 = 2.5 is not an integer multiple → do nothing.
        val chosen = PlayerEnhancementsPolicy.chooseRefreshMode(
            listOf(RefreshMode(modeId = 1, refreshHz = 60f)),
            contentFps = 24f,
            currentHz = 60f,
        )
        assertNull(chosen)
    }

    @Test
    fun alreadyMatchingPanelReturnsNull() {
        assertNull(
            PlayerEnhancementsPolicy.chooseRefreshMode(modes60Panel, contentFps = 50f, currentHz = 50f),
        )
    }

    @Test
    fun unusableContentRatesAreIgnored() {
        assertNull(PlayerEnhancementsPolicy.chooseRefreshMode(modes60Panel, contentFps = 0f, currentHz = 60f))
        assertNull(PlayerEnhancementsPolicy.chooseRefreshMode(modes60Panel, contentFps = 5f, currentHz = 60f))
        assertNull(PlayerEnhancementsPolicy.chooseRefreshMode(modes60Panel, contentFps = 240f, currentHz = 60f))
    }

    @Test
    fun invalidCurrentRateIsIgnored() {
        assertNull(PlayerEnhancementsPolicy.chooseRefreshMode(modes60Panel, contentFps = 50f, currentHz = 0f))
    }

    @Test
    fun effectiveBufferPresetPrefersOverrideThenGlobal() {
        assertEquals(
            BufferPreset.LOW_LATENCY,
            PlayerEnhancementsPolicy.effectiveBufferPreset(BufferPreset.LOW_LATENCY.id, BufferPreset.BALANCED),
        )
        assertEquals(
            BufferPreset.HIGH_STABILITY,
            PlayerEnhancementsPolicy.effectiveBufferPreset("", BufferPreset.HIGH_STABILITY),
        )
        // Unknown ids fall back to the global preset instead of crashing playback.
        assertEquals(
            BufferPreset.BALANCED,
            PlayerEnhancementsPolicy.effectiveBufferPreset("garbage-id", BufferPreset.BALANCED),
        )
    }

    @Test
    fun channelBufferPresetCycleWrapsAndRepairsUnknownValues() {
        var id = ""
        id = PlayerEnhancementsPolicy.nextChannelBufferPreset(id)
        assertEquals(BufferPreset.LOW_LATENCY.id, id)
        id = PlayerEnhancementsPolicy.nextChannelBufferPreset(id)
        assertEquals(BufferPreset.HIGH_STABILITY.id, id)
        id = PlayerEnhancementsPolicy.nextChannelBufferPreset(id)
        assertEquals(BufferPreset.WEAK_NETWORK.id, id)
        id = PlayerEnhancementsPolicy.nextChannelBufferPreset(id)
        assertEquals("", id)
        // A value outside the cycle restarts from the global default.
        assertEquals(BufferPreset.LOW_LATENCY.id, PlayerEnhancementsPolicy.nextChannelBufferPreset("ultra"))
    }

    @Test
    fun sparklineNormalizationScalesAndClamps() {
        assertEquals(
            listOf(0f, 0.5f, 1f),
            PlayerEnhancementsPolicy.normalizeSparkline(listOf(0f, 50f, 100f), maxValue = 100f),
        )
        // Auto max: series scales to its own peak.
        assertEquals(
            listOf(0.5f, 1f),
            PlayerEnhancementsPolicy.normalizeSparkline(listOf(10f, 20f)),
        )
        // Values outside the range are clamped.
        assertEquals(
            listOf(0f, 1f),
            PlayerEnhancementsPolicy.normalizeSparkline(listOf(-5f, 500f), maxValue = 100f),
        )
    }

    @Test
    fun sparklineNormalizationHandlesFlatAndEmptySeries() {
        assertEquals(emptyList<Float>(), PlayerEnhancementsPolicy.normalizeSparkline(emptyList()))
        assertEquals(
            listOf(0f, 0f),
            PlayerEnhancementsPolicy.normalizeSparkline(listOf(0f, 0f)),
        )
    }
}
