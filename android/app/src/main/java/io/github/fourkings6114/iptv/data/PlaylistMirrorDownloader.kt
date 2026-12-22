package io.github.fourkings6114.iptv.data

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Downloads a repository M3U and its sidecar manifest, falling back between mirrors on failure. */
internal class PlaylistMirrorDownloader(
    private val playlistClient: OkHttpClient,
    private val manifestClient: OkHttpClient,
    private val userAgent: String,
    private val playlistUrlsFor: (String, Boolean) -> List<String> = { path, allowRaw ->
        RepoCatalog.candidateUrls(path, allowRaw)
    },
    private val manifestUrlsFor: (String, Boolean) -> List<String> = { path, allowRaw ->
        RepoCatalog.publicationManifestUrls(path, allowRaw)
    },
) {
    fun fetch(relativePath: String, allowRawFallback: Boolean = true): List<RawM3uEntry> {
        var lastError: IOException? = null
        val playlistUrls = playlistUrlsFor(relativePath, allowRawFallback)
        val manifestUrls = manifestUrlsFor(relativePath, allowRawFallback)
        for ((index, url) in playlistUrls.withIndex()) {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "application/vnd.apple.mpegurl, audio/x-mpegurl, */*")
                .header("Cache-Control", "no-cache")
                .build()
            try {
                val downloaded = playlistClient.newCall(request).execute().use { response ->
                    if (response.code != 200) {
                        throw IOException("HTTP ${response.code} ($relativePath)")
                    }
                    val body = response.body ?: throw IOException("Empty playlist body ($relativePath)")
                    val reportedBytes = body.contentLength()
                    val parsed = body.byteStream().use { input -> VerifiedPlaylistParser.parse(input) }
                    if (reportedBytes >= 0L && parsed.bytes != reportedBytes) {
                        throw IOException("Playlist response length is incomplete ($relativePath)")
                    }
                    parsed
                }
                val manifestUrl = manifestUrls.getOrNull(index)
                    ?: throw IOException("Playlist manifest candidate is missing ($relativePath)")
                fetchManifestFile(manifestUrl, relativePath)?.verify(downloaded)
                return downloaded.entries
            } catch (error: IOException) {
                lastError = error
            }
        }
        throw lastError ?: IOException("Failed to fetch $relativePath")
    }

    /** A 404/410 manifest is optional for older deployments; other failures trigger mirror fallback. */
    private fun fetchManifestFile(
        manifestUrl: String,
        playlistPath: String,
    ): PlaylistManifestFile? {
        val request = Request.Builder()
            .url(manifestUrl)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .build()
        val response = manifestClient.newCall(request).execute()
        return response.use { manifestResponse ->
            if (manifestResponse.code == 404 || manifestResponse.code == 410) return@use null
            if (manifestResponse.code != 200) {
                throw IOException("Playlist manifest HTTP ${manifestResponse.code}")
            }
            val body = manifestResponse.body ?: throw IOException("Empty playlist manifest response")
            body.byteStream().use { input ->
                val manifest = PlaylistPublicationManifestParser.parse(input)
                manifest.fileFor(playlistPath)
                    ?: throw IOException("Playlist is missing from its publication manifest")
            }
        }
    }
}
