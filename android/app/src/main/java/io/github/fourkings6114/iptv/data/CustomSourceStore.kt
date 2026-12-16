package io.github.fourkings6114.iptv.data

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URLDecoder
import java.util.UUID

/**
 * User-defined custom M3U playlist & optional XMLTV EPG source (remote URL or imported local file).
 * Stored locally under `app_meta["custom_sources_json"]` and `filesDir/custom_sources/`.
 */
enum class CustomSourceType(val id: String) {
    M3U("m3u"),
    XTREAM("xtream"),
    STALKER("stalker");

    companion object {
        fun fromId(id: String?): CustomSourceType = entries.firstOrNull { it.id == id } ?: M3U
    }
}

/** Never persist this object in the normal source catalog or log its credential fields. */
data class ProviderCredentials(
    val username: String = "",
    val password: String = "",
    val macAddress: String = "",
) {
    override fun toString(): String = "ProviderCredentials(username=<redacted>, password=<redacted>, macAddress=<redacted>)"
}

@Immutable
data class CustomSource(
    val id: String,
    val name: String,
    val m3uUrl: String = "",
    val xmltvUrl: String = "",
    val isLocal: Boolean = false,
    val enabled: Boolean = true,
    val channelCount: Int = 0,
    val lastSyncMs: Long = 0L,
    val createdAt: Long = 0L,
    val type: CustomSourceType = CustomSourceType.M3U,
    val serverUrl: String = "",
) {
    val packId: String get() = "${CustomSourceStore.PACK_PREFIX}$id"
    val epgScope: String
        get() = if (xmltvUrl.isNotBlank() || type == CustomSourceType.XTREAM) {
            "${CustomSourceStore.EPG_PREFIX}$id"
        } else RepoCatalog.MAIN_EPG_PATH

    fun toPlaylistPack(): PlaylistPack = PlaylistPack(
        id = packId,
        path = when {
            isLocal -> "local:$id"
            type == CustomSourceType.M3U -> m3uUrl
            else -> serverUrl
        },
        alternativesPath = null,
        backupPath = null,
        epgPath = epgScope,
        category = PackCategory.CUSTOM,
        titleFa = name,
        titleEn = name,
        subtitleFa = when {
            isLocal -> "فایل محلی M3U ($channelCount شبکه)"
            type == CustomSourceType.XTREAM -> "حساب Xtream Codes ($channelCount مورد)"
            type == CustomSourceType.STALKER -> "پورتال Stalker / MAG ($channelCount شبکه)"
            else -> "منبع دلخواه URL ($channelCount شبکه)"
        },
        subtitleEn = when {
            isLocal -> "Local M3U file ($channelCount ch)"
            type == CustomSourceType.XTREAM -> "Xtream Codes account ($channelCount items)"
            type == CustomSourceType.STALKER -> "Stalker / MAG portal ($channelCount ch)"
            else -> "Custom URL source ($channelCount ch)"
        },
        badge = when {
            isLocal -> "FILE"
            type == CustomSourceType.XTREAM -> "XTREAM"
            type == CustomSourceType.STALKER -> "MAG"
            else -> "USER"
        },
        startColor = 0xFF0EA5E9L,
        endColor = 0xFF6366F1L,
    )
}

object CustomSourceStore {
    const val META_KEY = "custom_sources_json"
    const val PACK_PREFIX = "custom:"
    const val EPG_PREFIX = "custom_epg:"
    const val MAX_SOURCES = 12
    const val MAX_M3U_BYTES = 16 * 1024 * 1024 // 16 MiB safety cap
    const val MAX_XMLTV_BYTES = 32 * 1024 * 1024 // 32 MiB safety cap

    data class BackupEncoding(
        val sources: JSONArray,
        val omittedCredentialedSources: Int,
    )

    private val SENSITIVE_QUERY_KEYS = setOf(
        "user", "username", "userid", "user_id", "pass", "password", "passwd",
        "token", "access_token", "refresh_token", "auth", "authorization", "credential",
        "credentials", "api_key", "apikey", "auth_key", "authkey", "access_key", "access_key_id", "key",
        "client_secret", "secret", "signature", "sig", "jwt", "session", "session_id", "hdnea",
        "hdnts", "policy", "expires", "aws_access_key_id", "awsaccesskeyid", "googleaccessid",
        "sv", "ss", "srt", "sp", "se", "st", "spr", "sip", "sr",
        "x_amz_credential", "x_amz_signature", "x_amz_security_token", "x_goog_credential",
        "x_goog_signature", "key_pair_id",
    )
    private val SENSITIVE_PATH_SEGMENTS = setOf(
        "user", "username", "pass", "password", "passwd", "token", "access_token", "auth",
        "credential", "credentials", "api_key", "apikey", "auth_key", "key", "secret",
        "signature", "sig", "jwt", "session", "hdnea", "hdnts", "policy", "expires",
    )
    private val MEDIA_PATH_SUFFIX = Regex("(?i).+\\.(?:ts|m3u8?|mp4|mkv|avi|mpg|mpeg|m4v)$")
    private val SAFE_ID_REGEX = Regex("^[a-z0-9_-]{3,32}$")
    private val BLOCKED_METADATA_HOSTS = setOf(
        "169.254.169.254",
        "metadata.google.internal",
        "metadata",
        "100.100.100.200",
    )

    fun isCustomPackId(packId: String?): Boolean =
        !packId.isNullOrBlank() && packId.startsWith(PACK_PREFIX)

    fun extractSourceId(packId: String): String =
        packId.removePrefix(PACK_PREFIX).trim()

    fun newId(): String = "src_${UUID.randomUUID().toString().replace("-", "").take(10)}"

    fun sanitizeId(raw: String): String {
        val clean = raw.trim().lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }.take(32)
        return if (SAFE_ID_REGEX.matches(clean)) clean else newId()
    }

    /**
     * Validates a remote user-supplied M3U or XMLTV URL:
     * - Only `https://` or `http://` (blocks `file://`, `content://`, `javascript:`, etc.)
     * - No control characters or embedded `userinfo@` credentials leak vectors
     * - Blocks cloud metadata endpoints and loopback hosts
     */
    fun isSafeRemoteSourceUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 2_048) return false
        if (trimmed.any { it.code < 32 || it.code == 127 }) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") return false
        if (!uri.rawUserInfo.isNullOrEmpty()) return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        if (host.isBlank() || host in BLOCKED_METADATA_HOSTS) return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]" || host == "0.0.0.0") {
            return false
        }
        return true
    }

    /**
     * Best-effort backup filter for URLs that commonly carry playlist credentials or signed tokens.
     * Kept separate from [isSafeRemoteSourceUrl]: such a URL may still be valid for playback, but
     * should not be copied into a portable plaintext JSON backup by default.
     */
    fun isSafeProviderEndpoint(rawUrl: String): Boolean {
        if (!isSafeRemoteSourceUrl(rawUrl)) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        // Credentials belong in Android Keystore-backed storage, never in URL authority/query/path.
        if (!uri.rawUserInfo.isNullOrEmpty() || !uri.rawQuery.isNullOrEmpty() || !uri.rawFragment.isNullOrEmpty()) return false
        val pathSegments = uri.rawPath.orEmpty().split('/').filter { it.isNotBlank() }
            .map { segment -> runCatching { URLDecoder.decode(segment, Charsets.UTF_8.name()) }.getOrDefault(segment) }
        if (pathSegments.any { it.lowercase().replace('-', '_') in SENSITIVE_PATH_SEGMENTS } ||
            pathSegments.any(::looksLikeOpaqueCredential) || looksLikeXtreamCredentialPath(pathSegments)
        ) return false
        return true
    }

    fun isBackupSafeRemoteSourceUrl(rawUrl: String): Boolean {
        if (!isSafeRemoteSourceUrl(rawUrl)) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val queryKeys = uri.rawQuery.orEmpty()
            .split('&', ';')
            .filter { it.isNotBlank() }
            .map { pair ->
                val rawKey = pair.substringBefore('=')
                runCatching { URLDecoder.decode(rawKey, Charsets.UTF_8.name()) }
                    .getOrDefault(rawKey)
                    .trim()
                    .lowercase()
                    .replace('-', '_')
            }
        if (queryKeys.any { it in SENSITIVE_QUERY_KEYS || it.startsWith("x_amz_") || it.startsWith("x_goog_") }) {
            return false
        }
        if (queryKeys.contains("u") && (queryKeys.contains("p") || queryKeys.contains("pass"))) {
            return false
        }

        val rawPath = uri.rawPath.orEmpty()
        val decodedPath = runCatching { URLDecoder.decode(rawPath, Charsets.UTF_8.name()) }.getOrDefault(rawPath)
        val pathSegments = decodedPath.split('/').filter { it.isNotBlank() }
        if (pathSegments.any { it.lowercase().replace('-', '_') in SENSITIVE_PATH_SEGMENTS }) return false
        if (pathSegments.any(::looksLikeOpaqueCredential)) return false
        if (looksLikeXtreamCredentialPath(pathSegments)) return false
        return true
    }

    fun encodeBackupList(
        sources: List<CustomSource>,
        includeProviders: Boolean = false,
        providerCredentialSourceIds: Set<String> = emptySet(),
    ): BackupEncoding {
        val remote = sources.filterNot { it.isLocal }.take(MAX_SOURCES)
        val safe = remote.filter { source ->
            when (source.type) {
                CustomSourceType.M3U -> isBackupSafeRemoteSourceUrl(source.m3uUrl) &&
                    (source.xmltvUrl.isBlank() || isBackupSafeRemoteSourceUrl(source.xmltvUrl))
                CustomSourceType.XTREAM, CustomSourceType.STALKER ->
                    includeProviders && source.id in providerCredentialSourceIds && isSafeProviderEndpoint(source.serverUrl)
            }
        }
        return BackupEncoding(
            sources = encodeList(safe, includeLocal = false),
            omittedCredentialedSources = remote.size - safe.size,
        )
    }

    private fun looksLikeOpaqueCredential(segment: String): Boolean {
        val value = segment.substringBeforeLast('.', segment)
        if (value.length < 32 || !value.any { it.isDigit() }) return false
        if (!value.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '~' }) return false
        return value.toSet().size >= 10
    }

    private fun looksLikeXtreamCredentialPath(segments: List<String>): Boolean {
        for (index in segments.indices) {
            if (segments[index].lowercase() !in setOf("live", "movie", "series")) continue
            // Common Xtream-style paths place username/password before a media-file segment.
            if (index + 3 < segments.size && MEDIA_PATH_SUFFIX.matches(segments[index + 3])) return true
            if (index >= 2 && index + 1 < segments.size && MEDIA_PATH_SUFFIX.matches(segments[index + 1])) return true
        }
        return false
    }

    fun encodeList(sources: List<CustomSource>, includeLocal: Boolean = true): JSONArray {
        val arr = JSONArray()
        for (src in sources.take(MAX_SOURCES)) {
            if (!includeLocal && src.isLocal) continue
            arr.put(
                JSONObject().apply {
                    put("id", src.id)
                    put("name", src.name.take(48))
                    put("type", src.type.id)
                    put("server_url", src.serverUrl.take(2_048))
                    put("m3u_url", src.m3uUrl.take(2_048))
                    put("xmltv_url", src.xmltvUrl.take(2_048))
                    put("is_local", src.isLocal)
                    put("enabled", src.enabled)
                    put("channel_count", src.channelCount.coerceAtLeast(0))
                    put("last_sync_ms", src.lastSyncMs.coerceAtLeast(0L))
                    put("created_at", src.createdAt.coerceAtLeast(0L))
                }
            )
        }
        return arr
    }

    fun decodeList(raw: String?): List<CustomSource> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return decodeArray(arr)
    }

    fun decodeArray(arr: JSONArray, allowLocal: Boolean = true): List<CustomSource> {
        val out = ArrayList<CustomSource>(arr.length().coerceAtMost(MAX_SOURCES))
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_SOURCES) break
            val o = arr.optJSONObject(i) ?: continue
            val isLocal = o.optBoolean("is_local", false)
            if (isLocal && !allowLocal) continue
            val id = sanitizeId(o.optString("id", ""))
            if (!seen.add(id)) continue
            val name = o.optString("name", "").trim().filter { it.code >= 32 }.take(48)
            if (name.isEmpty()) continue
            val type = CustomSourceType.fromId(o.optString("type", CustomSourceType.M3U.id))
            if (isLocal && type != CustomSourceType.M3U) continue
            val m3uUrl = o.optString("m3u_url", "").trim()
            val serverUrl = o.optString("server_url", "").trim()
            if (!isLocal && type == CustomSourceType.M3U && !isSafeRemoteSourceUrl(m3uUrl)) continue
            if (!isLocal && type != CustomSourceType.M3U && !isSafeProviderEndpoint(serverUrl)) continue
            val xmltvRaw = o.optString("xmltv_url", "").trim()
            val xmltvUrl = if (type == CustomSourceType.M3U && xmltvRaw.isNotEmpty() && isSafeRemoteSourceUrl(xmltvRaw)) {
                xmltvRaw
            } else ""
            out.add(
                CustomSource(
                    id = id,
                    name = name,
                    m3uUrl = if (isLocal || type != CustomSourceType.M3U) "" else m3uUrl,
                    xmltvUrl = xmltvUrl,
                    isLocal = isLocal,
                    enabled = o.optBoolean("enabled", true),
                    channelCount = o.optInt("channel_count", 0).coerceAtLeast(0),
                    lastSyncMs = o.optLong("last_sync_ms", 0L).coerceAtLeast(0L),
                    createdAt = o.optLong("created_at", 0L).coerceAtLeast(0L),
                    type = type,
                    serverUrl = if (type == CustomSourceType.M3U) "" else serverUrl,
                )
            )
        }
        return out
    }

    fun localM3uFile(filesDir: File, sourceId: String): File {
        val safeId = sanitizeId(sourceId)
        val dir = File(filesDir, "custom_sources").apply { mkdirs() }
        val target = File(dir, "$safeId.m3u").canonicalFile
        if (target.parentFile != dir.canonicalFile) {
            throw SecurityException("Invalid custom source path")
        }
        return target
    }

    /** Limits bytes consumed while preserving streaming semantics; detects oversize bodies without buffering them. */
    fun limitedInputStream(input: InputStream, maxBytes: Long): InputStream {
        require(maxBytes > 0L)
        return object : java.io.FilterInputStream(input) {
            private var consumed = 0L

            override fun read(): Int {
                if (consumed >= maxBytes) {
                    val extra = super.read()
                    if (extra < 0) return -1
                    throw IOException("Input exceeds $maxBytes byte safety limit")
                }
                val value = super.read()
                if (value >= 0) consumed++
                return value
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (length == 0) return 0
                val remaining = maxBytes - consumed
                if (remaining <= 0L) {
                    val extra = super.read()
                    if (extra < 0) return -1
                    throw IOException("Input exceeds $maxBytes byte safety limit")
                }
                val allowed = minOf(length.toLong(), remaining).toInt()
                val count = super.read(buffer, offset, allowed)
                if (count > 0) consumed += count
                return count
            }
        }
    }

    @Throws(IOException::class)
    fun readBoundedUtf8(input: InputStream, maxBytes: Int = MAX_M3U_BYTES): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IOException("Input exceeds ${maxBytes / (1024 * 1024)} MiB safety limit")
            }
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
