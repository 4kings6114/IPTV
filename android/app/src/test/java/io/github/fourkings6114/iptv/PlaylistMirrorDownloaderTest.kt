package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.PlaylistMirrorDownloader
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.MessageDigest

class PlaylistMirrorDownloaderTest {
    private val playlist = """#EXTM3U
#EXTINF:-1 tvg-id="One.test",Example
https://streams.test/live.m3u8
""".toByteArray(Charsets.UTF_8)
    private val otherPlaylist = playlist.decodeToString().replace("Example", "Changed")
        .toByteArray(Charsets.UTF_8)

    private val pagesPlaylistUrl = "https://pages.test/playlist.m3u"
    private val pagesManifestUrl = "https://pages.test/publication.json"
    private val rawPlaylistUrl = "https://raw.test/playlist.m3u"
    private val rawManifestUrl = "https://raw.test/publication.json"
    private val playlistMimeType = "application/vnd.apple.mpegurl"

    @Test
    fun failedPagesPlaylistFallsBackToRawAndVerifiesItsManifest() {
        val requestedUrls = mutableListOf<String>()
        val client = fakeClient(requestedUrls) { request ->
            when (request.url.toString()) {
                pagesManifestUrl -> response(request, 200, manifestFor(playlist), "application/json")
                pagesPlaylistUrl -> response(request, 503, "Pages unavailable", "text/plain")
                rawPlaylistUrl -> response(request, 200, String(playlist, Charsets.UTF_8), playlistMimeType)
                rawManifestUrl -> response(request, 200, manifestFor(playlist), "application/json")
                else -> error("Unexpected request: ${request.url}")
            }
        }

        val entries = downloader(client).fetch("playlist.m3u")

        assertEquals(1, entries.size)
        assertEquals(
            listOf(pagesManifestUrl, pagesPlaylistUrl, rawManifestUrl, rawPlaylistUrl),
            requestedUrls,
        )
    }

    @Test
    fun missingLegacyManifestDoesNotBlockAWellFormedPlaylist() {
        val requestedUrls = mutableListOf<String>()
        val client = fakeClient(requestedUrls) { request ->
            when (request.url.toString()) {
                pagesPlaylistUrl -> response(request, 200, String(playlist, Charsets.UTF_8), playlistMimeType)
                pagesManifestUrl -> response(request, 404, "not found", "text/plain")
                else -> error("Unexpected request: ${request.url}")
            }
        }

        val entries = downloader(client).fetch("playlist.m3u")

        assertEquals(1, entries.size)
        assertEquals(listOf(pagesManifestUrl, pagesPlaylistUrl), requestedUrls)
    }

    @Test
    fun checksumMismatchOnPagesTriggersVerifiedRawFallback() {
        val requestedUrls = mutableListOf<String>()
        val client = fakeClient(requestedUrls) { request ->
            when (request.url.toString()) {
                pagesPlaylistUrl -> response(request, 200, String(playlist, Charsets.UTF_8), playlistMimeType)
                pagesManifestUrl -> response(request, 200, manifestFor(otherPlaylist), "application/json")
                rawPlaylistUrl -> response(request, 200, String(playlist, Charsets.UTF_8), playlistMimeType)
                rawManifestUrl -> response(request, 200, manifestFor(playlist), "application/json")
                else -> error("Unexpected request: ${request.url}")
            }
        }

        val entries = downloader(client).fetch("playlist.m3u")

        assertEquals(1, entries.size)
        assertEquals(
            listOf(pagesManifestUrl, pagesPlaylistUrl, rawManifestUrl, rawPlaylistUrl),
            requestedUrls,
        )
    }

    @Test
    fun unchangedPlaylistIsServedFromLocalCacheWithoutDownloading() {
        val requestedUrls = mutableListOf<String>()
        val client = fakeClient(requestedUrls) { request ->
            when (request.url.toString()) {
                pagesManifestUrl -> response(request, 200, manifestFor(playlist), "application/json")
                else -> error("Unexpected request: ${request.url}")
            }
        }
        val cachingDownloader = PlaylistMirrorDownloader(
            playlistClient = client,
            manifestClient = client,
            userAgent = "test-agent",
            playlistUrlsFor = { _, _ -> listOf(pagesPlaylistUrl, rawPlaylistUrl) },
            manifestUrlsFor = { _, _ -> listOf(pagesManifestUrl, rawManifestUrl) },
            knownSha256 = { sha256(playlist) },
            readCachedText = { String(playlist, Charsets.UTF_8) },
        )

        val entries = cachingDownloader.fetch("playlist.m3u")

        assertEquals(1, entries.size)
        assertEquals(listOf(pagesManifestUrl), requestedUrls)
    }

    @Test
    fun changedPlaylistIsDownloadedDespiteLocalCache() {
        val requestedUrls = mutableListOf<String>()
        val client = fakeClient(requestedUrls) { request ->
            when (request.url.toString()) {
                pagesManifestUrl -> response(request, 200, manifestFor(playlist), "application/json")
                pagesPlaylistUrl -> response(request, 200, String(playlist, Charsets.UTF_8), playlistMimeType)
                else -> error("Unexpected request: ${request.url}")
            }
        }
        val cachingDownloader = PlaylistMirrorDownloader(
            playlistClient = client,
            manifestClient = client,
            userAgent = "test-agent",
            playlistUrlsFor = { _, _ -> listOf(pagesPlaylistUrl, rawPlaylistUrl) },
            manifestUrlsFor = { _, _ -> listOf(pagesManifestUrl, rawManifestUrl) },
            // Cached digest belongs to otherPlaylist, so the cache must not be trusted.
            knownSha256 = { sha256(otherPlaylist) },
            readCachedText = { String(otherPlaylist, Charsets.UTF_8) },
        )

        val entries = cachingDownloader.fetch("playlist.m3u")

        assertEquals(1, entries.size)
        assertEquals(listOf(pagesManifestUrl, pagesPlaylistUrl), requestedUrls)
    }

    @Test
    fun manifestIsReusedAcrossFilesWithinTtl() {
        val requestedUrls = mutableListOf<String>()
        val client = fakeClient(requestedUrls) { request ->
            when (request.url.toString()) {
                pagesManifestUrl -> response(request, 200, manifestFor(playlist), "application/json")
                pagesPlaylistUrl -> response(request, 200, String(playlist, Charsets.UTF_8), playlistMimeType)
                else -> error("Unexpected request: ${request.url}")
            }
        }
        val downloader = downloader(client)

        downloader.fetch("playlist.m3u")
        downloader.fetch("playlist.m3u")

        assertEquals(
            listOf(pagesManifestUrl, pagesPlaylistUrl, pagesPlaylistUrl),
            requestedUrls,
        )
    }

    private fun downloader(client: OkHttpClient) = PlaylistMirrorDownloader(
        playlistClient = client,
        manifestClient = client,
        userAgent = "test-agent",
        playlistUrlsFor = { _, _ -> listOf(pagesPlaylistUrl, rawPlaylistUrl) },
        manifestUrlsFor = { _, _ -> listOf(pagesManifestUrl, rawManifestUrl) },
    )

    private fun fakeClient(
        requestedUrls: MutableList<String>,
        respond: (Request) -> Response,
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            requestedUrls += request.url.toString()
            respond(request)
        }
        .build()

    private fun response(request: Request, code: Int, body: String, mediaType: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Unavailable")
            .body(body.toResponseBody(mediaType.toMediaType()))
            .build()

    private fun manifestFor(body: ByteArray): String {
        val digest = sha256(body)
        val fileJson = "{\"playlist.m3u\":{\"bytes\":${body.size},\"channels\":1,\"sha256\":\"$digest\"}}"
        val unsigned = "{\"files\":$fileJson,\"schema_version\":1}\n"
        val revision = sha256(unsigned.toByteArray(Charsets.UTF_8))
        return "{\"files\":$fileJson,\"revision\":\"$revision\",\"schema_version\":1}"
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
}
