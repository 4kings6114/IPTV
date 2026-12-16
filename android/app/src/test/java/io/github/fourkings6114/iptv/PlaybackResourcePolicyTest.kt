package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.BufferPreset
import io.github.fourkings6114.iptv.data.MaxStreamQuality
import io.github.fourkings6114.iptv.ui.player.PlaybackResourcePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackResourcePolicyTest {
    private val mib = 1024 * 1024

    @Test
    fun allocatorTargetNeverExceedsRequestedBytesAndScalesWithHeap() {
        val requested = 112 * mib
        val ordinary = PlaybackResourcePolicy.capTargetBufferBytes(
            requestedBytes = requested,
            appHeapMiB = 256,
            lowRamDevice = false,
            batterySaver = false,
            lightweight = false,
            multiTile = false,
        )
        val lowRam = PlaybackResourcePolicy.capTargetBufferBytes(
            requestedBytes = requested,
            appHeapMiB = 128,
            lowRamDevice = true,
            batterySaver = false,
            lightweight = false,
            multiTile = false,
        )

        assertTrue(ordinary in (16 * mib)..requested)
        assertTrue(lowRam in (12 * mib)..(13 * mib))
        assertTrue(lowRam < ordinary)
        assertEquals(5 * mib, PlaybackResourcePolicy.capTargetBufferBytes(
            requestedBytes = 5 * mib,
            appHeapMiB = 512,
            lowRamDevice = false,
            batterySaver = false,
            lightweight = false,
            multiTile = false,
        ))
    }

    @Test
    fun multiviewAndBatterySaverUseSmallerTargetsAndRewindWindows() {
        val multiTileTarget = PlaybackResourcePolicy.capTargetBufferBytes(
            requestedBytes = 20 * mib,
            appHeapMiB = 256,
            lowRamDevice = false,
            batterySaver = false,
            lightweight = true,
            multiTile = true,
        )
        val saverTarget = PlaybackResourcePolicy.capTargetBufferBytes(
            requestedBytes = 112 * mib,
            appHeapMiB = 256,
            lowRamDevice = false,
            batterySaver = true,
            lightweight = false,
            multiTile = false,
        )

        assertTrue(multiTileTarget in (6 * mib)..(12 * mib))
        assertTrue(saverTarget in (16 * mib)..(31 * mib))
        assertEquals(30_000, PlaybackResourcePolicy.backBufferDurationMs(128, true, false))
        assertEquals(45_000, PlaybackResourcePolicy.backBufferDurationMs(512, false, true))
        assertEquals(60_000, PlaybackResourcePolicy.backBufferDurationMs(256, false, false))
        assertEquals(120_000, PlaybackResourcePolicy.backBufferDurationMs(768, false, false))
    }

    @Test
    fun multiviewCapacityAndResolutionRespectConstrainedPhones() {
        assertEquals(2, PlaybackResourcePolicy.maxMultiViewTiles(512, true))
        assertEquals(2, PlaybackResourcePolicy.maxMultiViewTiles(320, false))
        assertEquals(4, PlaybackResourcePolicy.maxMultiViewTiles(512, false))
        assertEquals(MaxStreamQuality.P480, PlaybackResourcePolicy.multiTileQualityCeiling(320, false))
        assertEquals(MaxStreamQuality.P480, PlaybackResourcePolicy.multiTileQualityCeiling(512, true))
        assertEquals(MaxStreamQuality.P720, PlaybackResourcePolicy.multiTileQualityCeiling(512, false))
    }

    @Test
    fun thermalCapsOnlyApplyAtSevereAndCriticalStatuses() {
        assertEquals(null, PlaybackResourcePolicy.thermalQualityCeiling(0))
        assertEquals(null, PlaybackResourcePolicy.thermalQualityCeiling(2))
        assertEquals(MaxStreamQuality.P720, PlaybackResourcePolicy.thermalQualityCeiling(3))
        assertEquals(MaxStreamQuality.P480, PlaybackResourcePolicy.thermalQualityCeiling(4))
        assertEquals(MaxStreamQuality.P480, PlaybackResourcePolicy.thermalQualityCeiling(6))
    }

    @Test
    fun adaptiveBitrateConservesDataAndBatteryWithoutChangingNormalDefaults() {
        val meteredSaver = PlaybackResourcePolicy.adaptiveBitrateProfile(
            linkWeak = false,
            bufferPreset = BufferPreset.BALANCED,
            smartWeakNetworkMode = false,
            batterySaver = false,
            meteredDataSaver = true,
        )
        assertEquals(28_000, meteredSaver.minDurationForQualityIncreaseMs)
        assertEquals(5_000, meteredSaver.maxDurationForQualityDecreaseMs)
        assertEquals(0.50f, meteredSaver.bandwidthFraction, 0f)
        assertEquals(1_200_000L, meteredSaver.initialBitrateEstimateBps)

        val batterySaver = PlaybackResourcePolicy.adaptiveBitrateProfile(
            linkWeak = false,
            bufferPreset = BufferPreset.HIGH_STABILITY,
            smartWeakNetworkMode = false,
            batterySaver = true,
            meteredDataSaver = false,
        )
        assertEquals(0.56f, batterySaver.bandwidthFraction, 0f)
        assertEquals(1_200_000L, batterySaver.initialBitrateEstimateBps)

        val smartDefault = PlaybackResourcePolicy.adaptiveBitrateProfile(
            linkWeak = false,
            bufferPreset = BufferPreset.BALANCED,
            smartWeakNetworkMode = true,
            batterySaver = false,
            meteredDataSaver = false,
        )
        assertEquals(12_000, smartDefault.minDurationForQualityIncreaseMs)
        assertEquals(5_000, smartDefault.maxDurationForQualityDecreaseMs)
        assertEquals(0.64f, smartDefault.bandwidthFraction, 0f)
        assertEquals(1_800_000L, smartDefault.initialBitrateEstimateBps)

        val normal = PlaybackResourcePolicy.adaptiveBitrateProfile(
            linkWeak = false,
            bufferPreset = BufferPreset.BALANCED,
            smartWeakNetworkMode = false,
            batterySaver = false,
            meteredDataSaver = false,
        )
        assertEquals(12_000, normal.minDurationForQualityIncreaseMs)
        assertEquals(18_000, normal.maxDurationForQualityDecreaseMs)
        assertEquals(0.72f, normal.bandwidthFraction, 0f)
        assertEquals(null, normal.initialBitrateEstimateBps)
    }
}
