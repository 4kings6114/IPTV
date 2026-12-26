package io.github.fourkings6114.iptv.ui.player

import io.github.fourkings6114.iptv.data.BufferPreset
import kotlin.math.abs
import kotlin.math.round

/**
 * Pure decision helpers for the player-enhancement pass (refresh-rate matching and
 * per-channel buffer presets). Kept free of Android types so unit tests can cover every
 * branch without an emulator.
 */
object PlayerEnhancementsPolicy {
    /** One candidate panel refresh mode, already filtered by the caller to the active resolution. */
    data class RefreshMode(val modeId: Int, val refreshHz: Float)

    /**
     * Picks the panel mode that removes broadcast judder: an exact content-rate match
     * (25fps → 50Hz) wins over an integer multiple (24fps → 48Hz), and the lowest fitting
     * rate is preferred to save power. Returns null when the content rate is unusable, no
     * supported mode fits, or the panel already runs at the chosen rate — the caller then
     * keeps the current mode untouched.
     */
    fun chooseRefreshMode(candidates: List<RefreshMode>, contentFps: Float, currentHz: Float): RefreshMode? {
        if (contentFps < 10f || contentFps > 120f) return null
        if (currentHz <= 0f) return null
        val exact = candidates.filter { abs(it.refreshHz - contentFps) <= 0.51f }
        val exactIds = exact.map { it.modeId }.toSet()
        val multiples = candidates.filter { candidate ->
            candidate.modeId !in exactIds && run {
                val ratio = candidate.refreshHz / contentFps
                val nearest = round(ratio)
                nearest >= 1f && nearest <= 4f && abs(ratio - nearest) <= 0.02f
            }
        }
        val best = (exact.sortedBy { it.refreshHz } + multiples.sortedBy { it.refreshHz }).firstOrNull()
            ?: return null
        if (abs(best.refreshHz - currentHz) <= 0.51f) return null
        return best
    }

    /** Effective preset for one channel: the saved override wins over the global setting. */
    fun effectiveBufferPreset(overrideId: String, global: BufferPreset): BufferPreset =
        BufferPreset.entries.firstOrNull { it.id == overrideId } ?: global

    private val channelPresetCycle = listOf(
        "",
        BufferPreset.LOW_LATENCY.id,
        BufferPreset.HIGH_STABILITY.id,
        BufferPreset.WEAK_NETWORK.id,
    )

    /**
     * Normalizes a telemetry series to 0..1 fractions for the HUD sparkline.
     * A flat or empty series maps to 0f so the graph draws a resting baseline.
     */
    fun normalizeSparkline(values: List<Float>, minValue: Float = 0f, maxValue: Float? = null): List<Float> {
        if (values.isEmpty()) return emptyList()
        val hi = maxValue ?: (values.maxOrNull() ?: minValue)
        val range = hi - minValue
        if (range <= 0f) return List(values.size) { 0f }
        return values.map { ((it - minValue) / range).coerceIn(0f, 1f) }
    }

    /** "" (global default) → fast → stable → weak-network → back to the global default. */
    fun nextChannelBufferPreset(currentId: String): String {
        val idx = channelPresetCycle.indexOf(currentId).let { if (it < 0) 0 else it }
        return channelPresetCycle[(idx + 1) % channelPresetCycle.size]
    }
}
