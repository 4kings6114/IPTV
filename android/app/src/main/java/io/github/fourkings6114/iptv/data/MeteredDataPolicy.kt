package io.github.fourkings6114.iptv.data

/** Pure policy for protecting mobile-data plans without overriding a lower user-selected cap. */
object MeteredDataPolicy {
    val DATA_SAVER_CEILING: MaxStreamQuality = MaxStreamQuality.P480

    fun effectiveQualityCap(
        requested: MaxStreamQuality,
        enabled: Boolean,
        isMetered: Boolean,
    ): MaxStreamQuality {
        if (!enabled || !isMetered) return requested
        return if (requested.maxHeight <= DATA_SAVER_CEILING.maxHeight) requested else DATA_SAVER_CEILING
    }

    fun shouldRequireUnmeteredBackgroundSync(enabled: Boolean): Boolean = enabled
}
