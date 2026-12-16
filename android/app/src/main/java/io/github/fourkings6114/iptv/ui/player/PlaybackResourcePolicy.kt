package io.github.fourkings6114.iptv.ui.player

import io.github.fourkings6114.iptv.data.BufferPreset
import io.github.fourkings6114.iptv.data.MaxStreamQuality

/**
 * Conservative, testable resource ceilings for phone playback.
 *
 * These are guardrails rather than device benchmarks: actual decoder, network, and thermal behavior
 * still depends on the phone and stream. The caps avoid multiplying a large in-memory buffer across
 * MultiView players and leave room for Compose, native codecs, and the rest of the app.
 */
object PlaybackResourcePolicy {
    private const val MIB = 1024 * 1024

    data class AdaptiveBitrateProfile(
        val minDurationForQualityIncreaseMs: Int,
        val maxDurationForQualityDecreaseMs: Int,
        val bandwidthFraction: Float,
        val initialBitrateEstimateBps: Long?,
    )

    /**
     * Makes ABR more conservative only when the viewer opted into data/battery saving or the
     * connection is weak. It avoids repeatedly upgrading quality on constrained links and starts
     * closer to a rendition the connection can sustain.
     */
    fun adaptiveBitrateProfile(
        linkWeak: Boolean,
        bufferPreset: BufferPreset,
        smartWeakNetworkMode: Boolean,
        batterySaver: Boolean,
        meteredDataSaver: Boolean,
    ): AdaptiveBitrateProfile {
        val weakPreset = linkWeak || bufferPreset == BufferPreset.WEAK_NETWORK
        val conserving = batterySaver || meteredDataSaver
        return AdaptiveBitrateProfile(
            minDurationForQualityIncreaseMs = if (weakPreset || conserving) 28_000 else 12_000,
            maxDurationForQualityDecreaseMs = if (linkWeak || smartWeakNetworkMode || conserving) 5_000 else 18_000,
            bandwidthFraction = when {
                weakPreset -> 0.52f
                meteredDataSaver -> 0.50f
                batterySaver -> 0.56f
                bufferPreset == BufferPreset.ULTRA_STABLE || bufferPreset == BufferPreset.HIGH_STABILITY -> 0.62f
                smartWeakNetworkMode -> 0.64f
                else -> 0.72f
            },
            initialBitrateEstimateBps = when {
                linkWeak -> 900_000L
                meteredDataSaver || batterySaver -> 1_200_000L
                smartWeakNetworkMode -> 1_800_000L
                else -> null
            },
        )
    }

    /** Caps Media3's allocator target to a fraction of the process heap. */
    fun capTargetBufferBytes(
        requestedBytes: Int,
        appHeapMiB: Int,
        lowRamDevice: Boolean,
        batterySaver: Boolean,
        lightweight: Boolean,
        multiTile: Boolean,
    ): Int {
        if (requestedBytes <= 0) return 0
        val heapMiB = appHeapMiB.coerceAtLeast(64)
        val fraction = when {
            multiTile -> 0.045
            lowRamDevice -> 0.10
            batterySaver -> 0.12
            lightweight -> 0.10
            else -> 0.18
        }
        val minimumBytes = when {
            multiTile -> 6 * MIB
            lightweight -> 8 * MIB
            lowRamDevice -> 12 * MIB
            else -> 16 * MIB
        }
        val heapBudget = (heapMiB.toDouble() * MIB * fraction)
            .toLong()
            .coerceAtLeast(minimumBytes.toLong())
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        return minOf(requestedBytes, heapBudget)
    }

    /** Bounds in-memory rewind history; disk timeshift has its own separate rolling-file limit. */
    fun backBufferDurationMs(appHeapMiB: Int, lowRamDevice: Boolean, batterySaver: Boolean): Int {
        val heapMiB = appHeapMiB.coerceAtLeast(64)
        return when {
            batterySaver -> 45_000
            lowRamDevice || heapMiB < 192 -> 30_000
            heapMiB < 384 -> 60_000
            heapMiB < 512 -> 90_000
            else -> 120_000
        }
    }

    /** Four decoders are opt-in only on devices with enough process-heap headroom. */
    fun maxMultiViewTiles(appHeapMiB: Int, lowRamDevice: Boolean): Int =
        if (lowRamDevice || appHeapMiB < 384) 2 else 4

    /** Lower resolution for each tile on phones with a constrained heap or the low-RAM flag. */
    fun multiTileQualityCeiling(appHeapMiB: Int, lowRamDevice: Boolean): MaxStreamQuality =
        if (lowRamDevice || appHeapMiB < 384) MaxStreamQuality.P480 else MaxStreamQuality.P720

    /** Android PowerManager thermal status values: severe -> 720p, critical+ -> 480p. */
    fun thermalQualityCeiling(thermalStatus: Int): MaxStreamQuality? = when {
        thermalStatus >= 4 -> MaxStreamQuality.P480
        thermalStatus >= 3 -> MaxStreamQuality.P720
        else -> null
    }
}
