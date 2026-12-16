package io.github.fourkings6114.iptv.data

/** Scheme policy for M3U ingestion, provider references, and Media3 internal playback. */
object PlaybackProtocolSupport {
    private val INTERNAL_SCHEMES = setOf("http", "https", "rtsp", "rtmp", "udp")
    private val PROVIDER_REFERENCE_SCHEMES = setOf("xtream-stream", "xtream-series", "stalker-channel")
    private val PLAYLIST_SCHEMES = INTERNAL_SCHEMES + PROVIDER_REFERENCE_SCHEMES

    fun schemeOf(url: String): String =
        url.substringBefore("://", "").trim().lowercase()

    /** Keep Media3-supported stream URLs and app-owned provider references in parsed playlists. */
    fun supportsPlaylistEntry(url: String): Boolean =
        schemeOf(url) in PLAYLIST_SCHEMES

    /** Only real stream URLs may be handed to an installed external player. */
    fun supportsExternalPlayerHandoff(url: String): Boolean =
        schemeOf(url) in INTERNAL_SCHEMES

    fun supportsInternalPlayback(url: String): Boolean =
        unsupportedInternalScheme(url) == null

    /** Returns the unsupported scheme (or `unknown`) instead of letting a datasource fail opaquely. */
    fun unsupportedInternalScheme(url: String): String? {
        val scheme = schemeOf(url)
        if (scheme in INTERNAL_SCHEMES) return null
        return scheme.ifBlank { "unknown" }
    }
}
