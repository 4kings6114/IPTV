package io.github.fourkings6114.iptv.data

import okhttp3.OkHttpClient
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal data class PlaylistManifestFile(
    val sha256: String?,
    val bytes: Long?,
    val channels: Int?,
) {
    fun verify(download: DownloadedPlaylist) {
        if (bytes != null && download.bytes != bytes) {
            throw IOException("Playlist byte count does not match its manifest")
        }
        if (sha256 != null && download.sha256 != sha256) {
            throw IOException("Playlist checksum does not match its manifest")
        }
        if (channels != null && download.entries.size != channels) {
            throw IOException("Playlist channel count does not match its manifest")
        }
    }
}

internal data class PlaylistPublicationManifest(
    /** Content-addressed publication version written by iptv_builder.publication. */
    val revision: String,
    val files: Map<String, PlaylistManifestFile>,
    /** Digests of non-playlist artifacts (guides, summaries, logos) by repository path. */
    val artifacts: Map<String, PlaylistManifestFile> = emptyMap(),
) {
    fun fileFor(relativePath: String): PlaylistManifestFile? =
        files[relativePath.substringAfterLast('/')]
    fun artifactFor(relativePath: String): PlaylistManifestFile? = artifacts[relativePath]
}

/** Reads the versioned publication.json contract and validates its content-addressed revision. */
internal object PlaylistPublicationManifestParser {
    const val SCHEMA_VERSION = 1
    const val MAX_MANIFEST_BYTES = 512 * 1024
    const val MAX_PLAYLIST_BYTES = 16L * 1024 * 1024
    private const val MAX_FILES = 256
    private const val MAX_CHANNELS = 100_000
    private val safeFilename = Regex("[a-z0-9][a-z0-9-]{0,63}\\.m3u")
    private val safeArtifactPath = Regex("[A-Za-z0-9][A-Za-z0-9._/-]*")
    private val sha256Pattern = Regex("[0-9a-f]{64}")
    private const val MAX_ARTIFACT_BYTES = 512L * 1024 * 1024

    @Throws(IOException::class)
    fun parse(input: InputStream): PlaylistPublicationManifest {
        val bytes = CustomSourceStore.limitedInputStream(input, MAX_MANIFEST_BYTES.toLong()).readBytes()
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (error: Exception) {
            throw IOException("Playlist publication manifest is not valid UTF-8", error)
        }
        return parse(text)
    }

    @Throws(IOException::class)
    fun parse(text: String): PlaylistPublicationManifest {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_MANIFEST_BYTES) {
            throw IOException("Playlist publication manifest exceeds its size limit")
        }
        val root = try {
            JSONObject(text)
        } catch (error: JSONException) {
            throw IOException("Playlist publication manifest is not valid JSON", error)
        }
        val schema = exactLong(root.opt("schema_version"))
        if (schema != SCHEMA_VERSION.toLong()) {
            throw IOException("Unsupported playlist manifest schema")
        }
        val revision = root.opt("revision") as? String
        if (revision == null || !sha256Pattern.matches(revision)) {
            throw IOException("Playlist manifest has no valid publication revision")
        }
        val fileObject = root.optJSONObject("files")
            ?: throw IOException("Playlist manifest has no file index")
        val fileNames = fileObject.keys().asSequence().toList()
        if (fileNames.isEmpty() || fileNames.size > MAX_FILES) {
            throw IOException("Playlist manifest file count is invalid")
        }

        val files = LinkedHashMap<String, PlaylistManifestFile>(fileNames.size)
        for (name in fileNames) {
            if (!safeFilename.matches(name)) throw IOException("Unsafe playlist filename in manifest")
            val record = fileObject.optJSONObject(name)
                ?: throw IOException("Missing metadata for playlist $name")
            val sha256 = optionalString(record, "sha256")
            if (sha256 != null && !sha256Pattern.matches(sha256)) {
                throw IOException("Invalid playlist checksum in manifest")
            }
            val bytes = optionalLong(record, "bytes")
            if (bytes != null && bytes !in 1L..MAX_PLAYLIST_BYTES) {
                throw IOException("Invalid playlist size in manifest")
            }
            val channelsLong = optionalLong(record, "channels")
            if (channelsLong != null && channelsLong !in 0L..MAX_CHANNELS.toLong()) {
                throw IOException("Invalid playlist channel count in manifest")
            }
            files[name] = PlaylistManifestFile(sha256, bytes, channelsLong?.toInt())
        }

        // Optional digest map for non-playlist files (guides, summaries, logos).
        // Older publishers omit it; malformed entries are skipped individually
        // because the revision hash below already authenticates the whole map.
        val artifacts = LinkedHashMap<String, PlaylistManifestFile>()
        val artifactObject = root.optJSONObject("artifacts")
        if (artifactObject != null) {
            for (name in artifactObject.keys().asSequence().toList()) {
                if (!safeArtifactPath.matches(name) || name.split('/').any { it.isEmpty() || it == ".." }) continue
                val record = artifactObject.optJSONObject(name) ?: continue
                val sha256 = runCatching { optionalString(record, "sha256") }.getOrNull()
                if (sha256 != null && !sha256Pattern.matches(sha256)) continue
                val bytes = exactLong(record.opt("bytes"))
                if (bytes != null && bytes !in 0L..MAX_ARTIFACT_BYTES) continue
                artifacts[name] = PlaylistManifestFile(sha256, bytes, null)
            }
        }

        // Match the publisher's compact, sorted-key JSON (including its trailing newline).
        // The schema version and revision are checked even when a file has no optional digest.
        val unsigned = JSONObject()
        val rootKeys = root.keys().asSequence().filter { it != "revision" }.toList()
        for (key in rootKeys) unsigned.put(key, root.get(key))
        val calculatedRevision = sha256Hex(
            (canonicalJson(unsigned) + "\n").toByteArray(Charsets.UTF_8)
        )
        if (calculatedRevision != revision) throw IOException("Playlist manifest revision mismatch")

        return PlaylistPublicationManifest(revision, files, artifacts)
    }

    private fun optionalString(record: JSONObject, key: String): String? {
        if (!record.has(key) || record.isNull(key)) return null
        val value = record.opt(key)
        if (value !is String) throw IOException("Invalid $key value in playlist manifest")
        return value
    }

    private fun optionalLong(record: JSONObject, key: String): Long? {
        if (!record.has(key) || record.isNull(key)) return null
        val value = exactLong(record.opt(key))
            ?: throw IOException("Invalid $key value in playlist manifest")
        return value
    }

    private fun exactLong(value: Any?): Long? = when (value) {
        is Byte, is Short, is Int, is Long -> (value as Number).toLong()
        else -> null
    }

    private fun canonicalJson(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> {
            val keys = value.keys().asSequence().toList().sorted()
            keys.joinToString(prefix = "{", postfix = "}", separator = ",") { key ->
                "${quote(key)}:${canonicalJson(value.get(key))}"
            }
        }
        is org.json.JSONArray -> (0 until value.length()).joinToString(
            prefix = "[", postfix = "]", separator = ",",
        ) { index -> canonicalJson(value.get(index)) }
        is String -> quote(value)
        is Number, is Boolean -> value.toString()
        else -> throw IOException("Unsupported JSON value in playlist manifest")
    }

    private fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (char in value) {
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                in '\u0000'..'\u001F' -> append("\\u%04x".format(char.code))
                else -> append(char)
            }
        }
        append('"')
    }

    private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
}

/** A fully read and structurally validated M3U, with a digest over its exact UTF-8 bytes. */
internal data class DownloadedPlaylist(
    val entries: List<RawM3uEntry>,
    val bytes: Long,
    val sha256: String,
    /** Exact decoded body when the caller asked the parser to capture it; null otherwise. */
    val text: String? = null,
)

/** Streams the M3U through a strict parser, enforcing a hard limit before it can replace cache. */
internal object VerifiedPlaylistParser {
    @Throws(IOException::class)
    fun parse(input: InputStream, captureText: Boolean = false): DownloadedPlaylist {
        val digest = MessageDigest.getInstance("SHA-256")
        val bounded = CustomSourceStore.limitedInputStream(
            input,
            PlaylistPublicationManifestParser.MAX_PLAYLIST_BYTES,
        )
        val counted = CountingInputStream(DigestInputStream(bounded, digest), captureText)
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val entries = try {
            BufferedReader(InputStreamReader(counted, decoder), 32 * 1024).use { reader ->
                M3uParser.parseValidated(reader)
            }
        } catch (error: IOException) {
            throw error
        } catch (error: Exception) {
            throw IOException("Playlist response could not be parsed", error)
        }

        if (counted.bytesRead !in 1L..PlaylistPublicationManifestParser.MAX_PLAYLIST_BYTES) {
            throw IOException("Playlist response has an invalid size")
        }
        val actualDigest = digest.digest().joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xff)
        }
        return DownloadedPlaylist(entries, counted.bytesRead, actualDigest, counted.capturedText())
    }

    private class CountingInputStream(input: InputStream, captureText: Boolean) : FilterInputStream(input) {
        var bytesRead: Long = 0L
            private set

        private val captured = if (captureText) ByteArrayOutputStream() else null

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) {
                bytesRead++
                captured?.write(value)
            }
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0) {
                bytesRead += count
                captured?.write(buffer, offset, count)
            }
            return count
        }

        /** The exact bytes read so far when capturing was requested, decoded as UTF-8. */
        fun capturedText(): String? = captured?.toByteArray()?.decodeToString()
    }
}

/** Tight timeouts for catalogue manifests and playlists, isolated from EPG and metadata calls. */
internal object PlaylistHttpPolicy {
    const val CONNECT_TIMEOUT_MS = 6_000L
    const val READ_TIMEOUT_MS = 18_000L
    const val CALL_TIMEOUT_MS = 75_000L
    const val MANIFEST_TIMEOUT_MS = 4_000L

    fun playlistClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    fun manifestClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .connectTimeout(MANIFEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(MANIFEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(MANIFEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()
}
