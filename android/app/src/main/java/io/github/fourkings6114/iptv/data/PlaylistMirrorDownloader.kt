package io.github.fourkings6114.iptv.data

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.StringReader
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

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
    /** SHA-256 verified for a repository file during an earlier sync, or null when unknown. */
    private val knownSha256: ((String) -> String?)? = null,
    /** Locally stored raw body of a repository file from an earlier verified download. */
    private val readCachedText: ((String) -> String?)? = null,
    /** Persists the verified body + digest so later syncs can skip unchanged files. */
    private val storeVerified: ((String, String, String) -> Unit)? = null,
    private val manifestTtlMs: Long = DEFAULT_MANIFEST_TTL_MS,
) {
    fun fetch(relativePath: String, allowRawFallback: Boolean = true): List<RawM3uEntry> =
        fetchVerified(relativePath, allowRawFallback).entries

    fun fetchVerified(
        relativePath: String,
        allowRawFallback: Boolean = true,
        captureText: Boolean = false,
    ): DownloadedPlaylist {
        var lastError: IOException? = null
        val playlistUrls = playlistUrlsFor(relativePath, allowRawFallback)
        val manifestUrls = manifestUrlsFor(relativePath, allowRawFallback)
        val capture = captureText || storeVerified != null
        for ((index, url) in playlistUrls.withIndex()) {
            val manifestUrl = manifestUrls.getOrNull(index)
                ?: throw IOException("Playlist manifest candidate is missing ($relativePath)")
            try {
                val manifest = fetchManifest(manifestUrl)
                val record = manifest?.fileFor(relativePath)
                    ?: if (manifest != null) {
                        throw IOException("Playlist is missing from its publication manifest")
                    } else {
                        null
                    }

                // Manifest first: when the locally stored body already matches the
                // published digest byte for byte, the playlist file itself is not
                // downloaded again; the cached body is re-parsed and re-verified.
                val expectedSha256 = record?.sha256
                if (expectedSha256 != null && record != null) {
                    val fromCache = runCatching {
                        if (knownSha256?.invoke(relativePath) == expectedSha256) {
                            readCachedText?.invoke(relativePath)?.let { parseCachedText(it) }
                        } else {
                            null
                        }
                    }.getOrNull()
                    if (fromCache != null && runCatching { record.verify(fromCache) }.isSuccess) {
                        return fromCache
                    }
                }

                val downloaded = downloadPlaylist(url, relativePath, capture)
                record?.verify(downloaded)
                val text = downloaded.text
                if (text != null) {
                    runCatching { storeVerified?.invoke(relativePath, downloaded.sha256, text) }
                }
                return downloaded
            } catch (error: IOException) {
                lastError = error
            }
        }
        throw lastError ?: IOException("Failed to fetch $relativePath")
    }

    /** First reachable publication manifest for [relativePlaylistPath]'s directory, or null. */
    fun manifestFor(
        relativePlaylistPath: String,
        allowRawFallback: Boolean = true,
    ): PlaylistPublicationManifest? {
        for (manifestUrl in manifestUrlsFor(relativePlaylistPath, allowRawFallback)) {
            try {
                fetchManifest(manifestUrl)?.let { return it }
            } catch (error: IOException) {
                // Try the next mirror.
            }
        }
        return null
    }

    private fun downloadPlaylist(
        url: String,
        relativePath: String,
        captureText: Boolean,
    ): DownloadedPlaylist {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/vnd.apple.mpegurl, audio/x-mpegurl, */*")
            .header("Cache-Control", "no-cache")
            .build()
        return playlistClient.newCall(request).execute().use { response ->
            if (response.code != 200) {
                throw IOException("HTTP ${response.code} ($relativePath)")
            }
            val body = response.body ?: throw IOException("Empty playlist body ($relativePath)")
            val reportedBytes = body.contentLength()
            val parsed = body.byteStream().use { input ->
                VerifiedPlaylistParser.parse(input, captureText)
            }
            if (reportedBytes >= 0L && parsed.bytes != reportedBytes) {
                throw IOException("Playlist response length is incomplete ($relativePath)")
            }
            parsed
        }
    }

    /** Strictly parses a locally stored body and recomputes its digest/size for re-verification. */
    private fun parseCachedText(text: String): DownloadedPlaylist? {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty() || bytes.size > PlaylistPublicationManifestParser.MAX_PLAYLIST_BYTES) return null
        val entries = try {
            M3uParser.parseValidated(StringReader(text))
        } catch (error: Exception) {
            return null
        }
        val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
        return DownloadedPlaylist(entries, bytes.size.toLong(), sha256, text)
    }

    private val manifestLock = Any()
    private var cachedManifestUrl: String? = null
    private var cachedManifest: PlaylistPublicationManifest? = null
    private var cachedManifestAtNanos: Long = 0L

    /**
     * Fetches and parses the sidecar manifest for one mirror. A 404/410 manifest is
     * optional for older deployments (returns null); other failures trigger mirror
     * fallback. Successful manifests are briefly cached per mirror URL so parallel
     * file downloads in one sync share a single manifest request.
     */
    private fun fetchManifest(manifestUrl: String): PlaylistPublicationManifest? {
        synchronized(manifestLock) {
            val cached = cachedManifest
            if (cached != null && cachedManifestUrl == manifestUrl &&
                System.nanoTime() - cachedManifestAtNanos < TimeUnit.MILLISECONDS.toNanos(manifestTtlMs)
            ) {
                return cached
            }
        }
        val request = Request.Builder()
            .url(manifestUrl)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .build()
        val manifest = manifestClient.newCall(request).execute().use { manifestResponse ->
            if (manifestResponse.code == 404 || manifestResponse.code == 410) return@use null
            if (manifestResponse.code != 200) {
                throw IOException("Playlist manifest HTTP ${manifestResponse.code}")
            }
            val body = manifestResponse.body ?: throw IOException("Empty playlist manifest response")
            body.byteStream().use { input -> PlaylistPublicationManifestParser.parse(input) }
        }
        if (manifest != null) {
            synchronized(manifestLock) {
                cachedManifestUrl = manifestUrl
                cachedManifest = manifest
                cachedManifestAtNanos = System.nanoTime()
            }
        }
        return manifest
    }

    private companion object {
        const val DEFAULT_MANIFEST_TTL_MS = 60_000L
    }
}
