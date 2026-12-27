package io.github.fourkings6114.iptv.data

/**
 * Safe, dependency-free launch data for the optional embedded LibVLC player.
 * Playlist credentials, referrers and origins are intentionally not handed to LibVLC;
 * its redirect and HLS subrequest header scoping cannot be enforced by this adapter.
 */
data class LibVlcPlaybackSpec private constructor(
    val streamUrl: String,
    val title: String,
    val userAgent: String,
    val networkCachingMs: Int,
    /** v0.6.6: enable YADIF deinterlacing at LibVLC init (per-media options are ignored by libvlc 3.x). */
    val deinterlace: Boolean = false,
) {
    /** VLC media options. Never contains Cookie, Authorization, Referer or Origin values. */
    fun mediaOptions(): List<String> = listOf(
        ":network-caching=$networkCachingMs",
        ":live-caching=$networkCachingMs",
        ":http-user-agent=$userAgent",
    )

    /**
     * Options for the LibVLC constructor itself. Deinterlacing must be set here:
     * libvlc 3.x silently ignores `:deinterlace` per-media options.
     */
    fun libVlcOptions(): List<String> =
        if (deinterlace) listOf("--deinterlace=1", "--deinterlace-mode=yadif") else emptyList()

    /** Keep stream URLs and header values out of accidental diagnostics/logs. */
    override fun toString(): String =
        "LibVlcPlaybackSpec(title=$title, networkCachingMs=$networkCachingMs, hasCustomUserAgent=${userAgent != StreamUrlHelper.UA_DESKTOP_CHROME})"

    companion object {
        const val DEFAULT_NETWORK_CACHING_MS = 1_500
        const val MIN_NETWORK_CACHING_MS = 300
        const val MAX_NETWORK_CACHING_MS = 15_000

        fun from(
            source: StreamSource,
            title: String,
            networkCachingMs: Int = DEFAULT_NETWORK_CACHING_MS,
            deinterlace: Boolean = false,
        ): LibVlcPlaybackSpec? {
            val normalizedUrl = StreamUrlHelper.normalizeUrl(source.url)
            if (!StreamUrlHelper.isSafeExternalStreamUrl(normalizedUrl)) return null
            val hasInlineCredentials = runCatching { java.net.URI(normalizedUrl).userInfo?.isNotBlank() == true }
                .getOrDefault(true)
            if (hasInlineCredentials) return null

            val safeTitle = title
                .filterNot { it == '\r' || it == '\n' || it == '\u0000' }
                .trim()
                .take(120)
                .ifBlank { "4Kings TV" }
            val safeUserAgent = source.headers()["User-Agent"]
                ?.takeIf { value -> value.isNotBlank() && value.length <= 512 && value.none { Character.isISOControl(it) } }
                ?: StreamUrlHelper.UA_DESKTOP_CHROME

            return LibVlcPlaybackSpec(
                streamUrl = normalizedUrl,
                title = safeTitle,
                userAgent = safeUserAgent,
                networkCachingMs = networkCachingMs.coerceIn(MIN_NETWORK_CACHING_MS, MAX_NETWORK_CACHING_MS),
                deinterlace = deinterlace,
            )
        }

        /** Map the app's buffer choice to LibVLC's independent network cache range. */
        fun cachingFor(preset: BufferPreset): Int = when (preset) {
            BufferPreset.LOW_LATENCY -> 600
            BufferPreset.BALANCED -> DEFAULT_NETWORK_CACHING_MS
            BufferPreset.HIGH_STABILITY -> 3_000
            BufferPreset.ULTRA_STABLE -> 6_000
            BufferPreset.WEAK_NETWORK -> 4_500
        }
    }
}

/** Pure gate for automatic engine handoff; all conditions must hold to avoid surprise loops. */
object LibVlcAutoFallbackPolicy {
    fun shouldAttempt(
        libVlcAvailable: Boolean,
        alreadyAttempted: Boolean,
        spec: LibVlcPlaybackSpec?,
    ): Boolean = libVlcAvailable && !alreadyAttempted && spec != null
}
