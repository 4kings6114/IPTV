package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.PlaylistHttpPolicy
import io.github.fourkings6114.iptv.data.PlaylistPublicationManifestParser
import io.github.fourkings6114.iptv.data.RepoCatalog
import io.github.fourkings6114.iptv.data.VerifiedPlaylistParser
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class PlaylistPublicationManifestTest {
    private val playlist = """#EXTM3U
#EXTINF:-1 tvg-id="One.test" group-title="News",Example
https://streams.test/live.m3u8
""".toByteArray(Charsets.UTF_8)

    @Test
    fun validVersionedManifestAuthenticatesTheExactPlaylistAndNestedPath() {
        val manifest = PlaylistPublicationManifestParser.parse(
            ByteArrayInputStream(manifestText(playlist).toByteArray(Charsets.UTF_8))
        )
        val downloaded = VerifiedPlaylistParser.parse(ByteArrayInputStream(playlist))

        assertEquals(1, downloaded.entries.size)
        assertEquals(playlist.size.toLong(), downloaded.bytes)
        assertEquals(1, manifest.fileFor("playlist.m3u")?.channels)
        assertNotNull(manifest.fileFor("playlist.m3u")?.sha256)
        manifest.fileFor("playlist.m3u")!!.verify(downloaded)
    }

    @Test
    fun capturedTextReproducesTheExactDownloadedBody() {
        val downloaded = VerifiedPlaylistParser.parse(ByteArrayInputStream(playlist), captureText = true)

        assertEquals(playlist.decodeToString(), downloaded.text)
        assertEquals(playlist.size.toLong(), downloaded.bytes)
    }

    @Test
    fun textIsOnlyCapturedWhenRequested() {
        val downloaded = VerifiedPlaylistParser.parse(ByteArrayInputStream(playlist))

        assertNull(downloaded.text)
    }

    @Test
    fun manifestArtifactsAreParsedAndCoveredByTheRevision() {
        val digest = "a".repeat(64)
        val unsigned = "{\"artifacts\":{\"epg/guide.xml.gz\":{\"bytes\":123,\"sha256\":\"$digest\"}}," +
            "\"files\":{\"playlist.m3u\":{\"bytes\":${playlist.size},\"channels\":1,\"sha256\":\"${sha256(playlist)}\"}}," +
            "\"schema_version\":1}\n"
        val revision = sha256(unsigned.toByteArray(Charsets.UTF_8))
        val text = unsigned.removeSuffix("\n")
            .replace("\"schema_version\":1}", "\"revision\":\"$revision\",\"schema_version\":1}")
        val manifest = PlaylistPublicationManifestParser.parse(text)
        assertEquals(digest, manifest.artifactFor("epg/guide.xml.gz")?.sha256)
        assertEquals(123L, manifest.artifactFor("epg/guide.xml.gz")?.bytes)
        assertEquals(1, manifest.fileFor("playlist.m3u")?.channels)

        // Any tampering inside artifacts invalidates the publication revision.
        assertThrows(IOException::class.java) {
            PlaylistPublicationManifestParser.parse(text.replace("\"bytes\":123", "\"bytes\":124"))
        }
    }

    @Test
    fun checksumMismatchAndUnsupportedManifestVersionAreRejected() {
        val badDigestManifest = PlaylistPublicationManifestParser.parse(
            ByteArrayInputStream(
                manifestText(playlist, checksum = "0".repeat(64)).toByteArray(Charsets.UTF_8)
            )
        )
        val downloaded = VerifiedPlaylistParser.parse(ByteArrayInputStream(playlist))
        assertThrows(IOException::class.java) {
            badDigestManifest.fileFor("playlist.m3u")!!.verify(downloaded)
        }

        assertThrows(IOException::class.java) {
            PlaylistPublicationManifestParser.parse(
                ByteArrayInputStream(manifestText(playlist, schemaVersion = 2).toByteArray(Charsets.UTF_8))
            )
        }
        val tamperedManifest = manifestText(playlist).replace("\"channels\":1", "\"channels\":2")
        assertThrows(IOException::class.java) {
            PlaylistPublicationManifestParser.parse(
                ByteArrayInputStream(tamperedManifest.toByteArray(Charsets.UTF_8))
            )
        }
    }

    @Test
    fun checksumIsOptionalButManifestRevisionSizeAndChannelMetadataRemainValidated() {
        val noChecksum = PlaylistPublicationManifestParser.parse(
            ByteArrayInputStream(manifestText(playlist, checksum = null).toByteArray(Charsets.UTF_8))
        )
        val record = noChecksum.fileFor("playlist.m3u")!!
        assertNull(record.sha256)

        val sameLengthDifferentContent = playlist.copyOf().also {
            val old = "Example".toByteArray(Charsets.UTF_8)
            val replacement = "Changed".toByteArray(Charsets.UTF_8)
            val offset = it.indexOfSubArray(old)
            replacement.copyInto(it, offset)
        }
        val changed = VerifiedPlaylistParser.parse(ByteArrayInputStream(sameLengthDifferentContent))
        record.verify(changed)

        val wrongSize = PlaylistPublicationManifestParser.parse(
            ByteArrayInputStream(manifestText(playlist, bytes = playlist.size - 1).toByteArray(Charsets.UTF_8))
        )
        assertThrows(IOException::class.java) {
            wrongSize.fileFor("playlist.m3u")!!.verify(VerifiedPlaylistParser.parse(ByteArrayInputStream(playlist)))
        }

        val wrongChannelCount = PlaylistPublicationManifestParser.parse(
            ByteArrayInputStream(manifestText(playlist, channels = 2).toByteArray(Charsets.UTF_8))
        )
        assertThrows(IOException::class.java) {
            val downloaded = VerifiedPlaylistParser.parse(ByteArrayInputStream(playlist))
            wrongChannelCount.fileFor("playlist.m3u")!!.verify(downloaded)
        }
    }

    @Test
    fun playlistMustHaveAValidHeaderAndCompleteSupportedEntries() {
        assertThrows(IOException::class.java) {
            VerifiedPlaylistParser.parse("#EXTINF:-1,No header\nhttps://streams.test/a.m3u8\n".byteInputStream())
        }
        assertThrows(IOException::class.java) {
            VerifiedPlaylistParser.parse("#EXTM3U\n#EXTINF:-1,No URL\n".byteInputStream())
        }
        assertThrows(IOException::class.java) {
            VerifiedPlaylistParser.parse(
                "#EXTM3U\n#EXTINF:-1,Bad URL\nfile:///etc/passwd\n".byteInputStream()
            )
        }
        assertThrows(IOException::class.java) {
            VerifiedPlaylistParser.parse(
                "#EXTM3U\n#EXTINF:-1,Valid\nhttps://streams.test/a.m3u8\norphan\n".byteInputStream()
            )
        }
    }

    @Test
    fun repositoryManifestPathsFollowThePlaylistDirectory() {
        assertEquals("publication.json", RepoCatalog.publicationManifestPathFor("playlist.m3u"))
        assertEquals("indian/publication.json", RepoCatalog.publicationManifestPathFor("indian/playlist.m3u"))
        assertEquals(
            listOf(
                RepoCatalog.pagesBaseUrl + "indian/publication.json",
                RepoCatalog.rawBaseUrl + "indian/publication.json",
            ),
            RepoCatalog.publicationManifestUrls("indian/playlist.m3u"),
        )
    }

    @Test
    fun playlistTimeoutOverridesAreIsolatedFromTheBaseClient() {
        val base = OkHttpClient.Builder()
            .connectTimeout(16, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
        val playlistClient = PlaylistHttpPolicy.playlistClient(base)
        val manifestClient = PlaylistHttpPolicy.manifestClient(base)

        assertEquals(16_000, base.connectTimeoutMillis)
        assertEquals(45_000, base.readTimeoutMillis)
        assertEquals(0, base.callTimeoutMillis)
        assertEquals(PlaylistHttpPolicy.CONNECT_TIMEOUT_MS.toInt(), playlistClient.connectTimeoutMillis)
        assertEquals(PlaylistHttpPolicy.READ_TIMEOUT_MS.toInt(), playlistClient.readTimeoutMillis)
        assertEquals(PlaylistHttpPolicy.CALL_TIMEOUT_MS.toInt(), playlistClient.callTimeoutMillis)
        assertEquals(PlaylistHttpPolicy.MANIFEST_TIMEOUT_MS.toInt(), manifestClient.callTimeoutMillis)
        assertTrue(playlistClient !== base)
    }

    private fun manifestText(
        body: ByteArray,
        checksum: String? = sha256(body),
        bytes: Int = body.size,
        channels: Int = 1,
        schemaVersion: Int = 1,
    ): String {
        val fields = mutableListOf<Pair<String, String>>()
        fields += "bytes" to bytes.toString()
        fields += "channels" to channels.toString()
        if (checksum != null) fields += "sha256" to "\"$checksum\""
        val fileRecord = fields.sortedBy { it.first }
            .joinToString(prefix = "{", postfix = "}", separator = ",") { (key, value) ->
                "\"$key\":$value"
            }
        val filesJson = "{\"playlist.m3u\":$fileRecord}"
        val unsigned = "{\"files\":$filesJson,\"schema_version\":$schemaVersion}\n"
        val revision = sha256(unsigned.toByteArray(Charsets.UTF_8))
        return "{\"files\":$filesJson,\"revision\":\"$revision\",\"schema_version\":$schemaVersion}"
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }

    private fun ByteArray.indexOfSubArray(needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > size) return -1
        for (start in 0..(size - needle.size)) {
            if (needle.indices.all { this[start + it] == needle[it] }) return start
        }
        return -1
    }
}
