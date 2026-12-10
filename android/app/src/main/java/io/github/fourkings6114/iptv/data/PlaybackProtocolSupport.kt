package io.github.fourkings6114.iptv.data

/** Scheme policy for M3U ingestion, external-player handoff and Media3 internal playback. */
object PlaybackProtocolSupport {
    private val INTERNAL_SCHEMES = setOf("http", "https", "rtsp")
    private val EXTERNAL_PLAYER_ONLY_SCHEMES = setOf("rtmp", "udp")
    private val PLAYLIST_SCHEMES = INTERNAL_SCHEMES + EXTERNAL_PLAYER_ONLY_SCHEMES

    fun schemeOf(url: String): String =
        url.substringBefore("://", "").trim().lowercase()

    /** Keep supported stream schemes in M3U data even when the internal player cannot play them. */
    fun supportsPlaylistEntry(url: String): Boolean =
        schemeOf(url) in PLAYLIST_SCHEMES

    /** Schemes that may be passed to a compatible installed external player. */
    fun supportsExternalPlayerHandoff(url: String): Boolean =
        supportsPlaylistEntry(url)

    fun supportsInternalPlayback(url: String): Boolean =
        unsupportedInternalScheme(url) == null

    /** Returns the unsupported scheme (or `unknown`) instead of letting a datasource fail opaquely. */
    fun unsupportedInternalScheme(url: String): String? {
        val scheme = schemeOf(url)
        if (scheme in INTERNAL_SCHEMES) return null
        return scheme.ifBlank { "unknown" }
    }
}
