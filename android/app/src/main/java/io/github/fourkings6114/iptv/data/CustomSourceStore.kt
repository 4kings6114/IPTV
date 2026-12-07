package io.github.fourkings6114.iptv.data

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.UUID

/**
 * User-defined custom M3U playlist & optional XMLTV EPG source (remote URL or imported local file).
 * Stored locally under `app_meta["custom_sources_json"]` and `filesDir/custom_sources/`.
 */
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
) {
    val packId: String get() = "${CustomSourceStore.PACK_PREFIX}$id"
    val epgScope: String
        get() = if (xmltvUrl.isNotBlank()) "${CustomSourceStore.EPG_PREFIX}$id" else RepoCatalog.MAIN_EPG_PATH

    fun toPlaylistPack(): PlaylistPack = PlaylistPack(
        id = packId,
        path = if (isLocal) "local:$id" else m3uUrl,
        alternativesPath = null,
        backupPath = null,
        epgPath = epgScope,
        category = PackCategory.CUSTOM,
        titleFa = name,
        titleEn = name,
        subtitleFa = if (isLocal) "فایل محلی M3U ($channelCount شبکه)" else "منبع دلخواه URL ($channelCount شبکه)",
        subtitleEn = if (isLocal) "Local M3U file ($channelCount ch)" else "Custom URL source ($channelCount ch)",
        badge = if (isLocal) "FILE" else "USER",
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

    fun encodeList(sources: List<CustomSource>, includeLocal: Boolean = true): JSONArray {
        val arr = JSONArray()
        for (src in sources.take(MAX_SOURCES)) {
            if (!includeLocal && src.isLocal) continue
            arr.put(
                JSONObject().apply {
                    put("id", src.id)
                    put("name", src.name.take(48))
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
            val m3uUrl = o.optString("m3u_url", "").trim()
            if (!isLocal && !isSafeRemoteSourceUrl(m3uUrl)) continue
            val xmltvRaw = o.optString("xmltv_url", "").trim()
            val xmltvUrl = if (xmltvRaw.isNotEmpty() && isSafeRemoteSourceUrl(xmltvRaw)) xmltvRaw else ""
            out.add(
                CustomSource(
                    id = id,
                    name = name,
                    m3uUrl = if (isLocal) "" else m3uUrl,
                    xmltvUrl = xmltvUrl,
                    isLocal = isLocal,
                    enabled = o.optBoolean("enabled", true),
                    channelCount = o.optInt("channel_count", 0).coerceAtLeast(0),
                    lastSyncMs = o.optLong("last_sync_ms", 0L).coerceAtLeast(0L),
                    createdAt = o.optLong("created_at", 0L).coerceAtLeast(0L),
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
