package io.github.fourkings6114.iptv.data

import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-JVM helpers for normalizing IPTV channel logo URLs (`tvg-logo`), resolving
 * self-hosted GitHub Pages logo mirror assets (`logos/manifest.json`), selecting
 * host-compliant `User-Agent` headers, and cooling down failing URLs.
 */
object LogoUrlHelper {
    private val WIKIMEDIA_THUMB_RE = Regex("""(/thumb/.+?/)(\d+)px-([^/]+)$""")
    private val IMGUR_PAGE_RE = Regex("""^https?://(?:www\.|m\.)?imgur\.com/([A-Za-z0-9]{5,10})(?:[?#].*)?$""", RegexOption.IGNORE_CASE)
    private val IMGUR_DIRECT_RE = Regex("""^https?://i\.imgur\.com/([A-Za-z0-9]{5,10})\.(png|jpg|jpeg|webp)(?:\?.*)?$""", RegexOption.IGNORE_CASE)
    private val UPGRADE_HTTPS_HOSTS = setOf(
        "i.imgur.com",
        "imgur.com",
        "upload.wikimedia.org",
        "thumb.wikimedia.org",
        "raw.githubusercontent.com",
        "4kings6114.github.io",
        "i.ibb.co",
        "i.postimg.cc",
    )

    // Wikimedia canonical thumbnail step widths (min 250px shares one cache entry across 32-56dp slots).
    private val WIKIMEDIA_ALLOWED_WIDTHS = intArrayOf(250, 330, 500, 960)

    const val UA_BROWSER =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    const val UA_WIKIMEDIA =
        "FourKingsTV/0.4.1 (https://github.com/4kings6114/IPTV; Android IPTV client)"

    const val ACCEPT_IMAGE =
        "image/avif,image/webp,image/png,image/svg+xml,image/jpeg,image/*;q=0.8,*/*;q=0.5"

    private const val FAIL_TTL_MS = 10L * 60_000L
    private const val MAX_FAIL_ENTRIES = 2_048
    private val failedUntilMs = ConcurrentHashMap<String, Long>()
    private val cacheEpochCounter = AtomicInteger(0)

    @Volatile
    private var mirrorBaseUrl: String = "https://4kings6114.github.io/IPTV/logos/"
    @Volatile
    private var mirrorEntries: Map<String, String> = emptyMap()

    fun cacheEpoch(): Int = cacheEpochCounter.get()

    fun mirrorCount(): Int = mirrorEntries.size

    /**
     * Load self-hosted logo mirror manifest (`logos/manifest.json` produced by `iptv_builder/logo_mirror.py`).
     * Returns the number of valid mapped entries loaded.
     */
    fun loadMirrorManifestJson(
        jsonText: String?,
        pagesBaseUrl: String = "https://4kings6114.github.io/IPTV/",
    ): Int {
        if (jsonText.isNullOrBlank()) return 0
        return runCatching {
            val root = JSONObject(jsonText)
            val baseRel = root.optString("base", "logos/").trim().trimStart('/')
            val safeBase = pagesBaseUrl.trimEnd('/') + "/" + baseRel.trimEnd('/') + "/"
            val entriesObj = root.optJSONObject("entries") ?: return@runCatching 0
            val map = HashMap<String, String>(entriesObj.length())
            val keys = entriesObj.keys()
            while (keys.hasNext()) {
                val k = keys.next().lowercase()
                val fname = entriesObj.optString(k, "").trim()
                if (k.length == 16 && fname.isNotEmpty() && '/' !in fname && '\\' !in fname && !fname.startsWith(".")) {
                    map[k] = fname
                }
            }
            if (map.isNotEmpty()) {
                mirrorBaseUrl = safeBase
                mirrorEntries = map
                cacheEpochCounter.incrementAndGet()
            }
            map.size
        }.getOrDefault(0)
    }

    fun clearMirrorManifest() {
        mirrorEntries = emptyMap()
    }

    /** Deterministic 16-hex-char SHA-256 prefix aligned with `iptv_builder/logo_mirror.py`. */
    fun mirrorKey(normalizedUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(normalizedUrl.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(16)
        for (i in 0 until 8) {
            val b = digest[i].toInt() and 0xFF
            hex.append(HEX_CHARS[b ushr 4])
            hex.append(HEX_CHARS[b and 0x0F])
        }
        return hex.toString()
    }

    fun mirroredUrlFor(normalizedUrl: String): String? {
        if (normalizedUrl.isEmpty() || mirrorEntries.isEmpty()) return null
        val fname = mirrorEntries[mirrorKey(normalizedUrl)] ?: return null
        return mirrorBaseUrl + fname
    }

    /**
     * Resolves the best primary logo URL: prefers the self-hosted GitHub Pages WebP mirror
     * (works reliably even when `i.imgur.com` is blocked/throttled without VPN), falling back
     * directly to [normalizeLogoUrl].
     */
    fun resolvePreferredLogoUrl(raw: String, preferredWidthPx: Int = 250): String {
        val norm = normalizeLogoUrl(raw, preferredWidthPx)
        if (norm.isEmpty()) return ""
        return mirroredUrlFor(norm) ?: norm
    }

    fun normalizeLogoUrl(raw: String, preferredWidthPx: Int = 250): String {
        var url = raw.trim()
        if (url.isEmpty()) return ""
        val hashIdx = url.indexOf('#')
        if (hashIdx > 0) url = url.substring(0, hashIdx).trim()
        if (url.isEmpty()) return ""

        val pageMatch = IMGUR_PAGE_RE.matchEntire(url)
        if (pageMatch != null) {
            return "https://i.imgur.com/${pageMatch.groupValues[1]}.png"
        }

        val host = extractHost(url)
        if (url.startsWith("http://", ignoreCase = true) && host in UPGRADE_HTTPS_HOSTS) {
            url = "https://" + url.substring(7)
        }

        if (host.endsWith("wikimedia.org") && "/thumb/" in url) {
            val snapped = snapWikimediaWidth(preferredWidthPx)
            val m = WIKIMEDIA_THUMB_RE.find(url)
            if (m != null) {
                val curW = m.groupValues[2].toIntOrNull() ?: 0
                if (curW !in WIKIMEDIA_ALLOWED_WIDTHS || curW > snapped) {
                    url = url.substring(0, m.range.first) +
                        "${m.groupValues[1]}${snapped}px-${m.groupValues[3]}"
                }
            }
        }
        return url
    }

    /**
     * Returns an optional secondary candidate URL when the primary logo URL fails.
     * If [primaryUrl] is our self-hosted Pages mirror, gracefully falls back to the direct normalized URL.
     */
    fun fallbackUrl(primaryUrl: String, originalRawUrl: String): String? {
        if (primaryUrl.startsWith(mirrorBaseUrl)) {
            val direct = normalizeLogoUrl(originalRawUrl)
            if (direct.isNotEmpty() && direct != primaryUrl) return direct
        }
        val cleanOrig = originalRawUrl.trim().substringBefore('#').trim()
        if (cleanOrig.isNotEmpty() && cleanOrig != primaryUrl && primaryUrl.contains("wikimedia.org")) {
            return cleanOrig
        }
        val m = IMGUR_DIRECT_RE.matchEntire(primaryUrl)
        if (m != null) {
            val id = m.groupValues[1]
            val ext = m.groupValues[2]
            if (id.length in 5..7) {
                return "https://i.imgur.com/${id}m.$ext"
            }
        }
        return null
    }

    fun userAgentForHost(host: String): String {
        val h = host.lowercase()
        return if (h.endsWith("wikimedia.org") || h.endsWith("wikipedia.org")) {
            UA_WIKIMEDIA
        } else {
            UA_BROWSER
        }
    }

    fun snapWikimediaWidth(requestedPx: Int): Int {
        for (w in WIKIMEDIA_ALLOWED_WIDTHS) {
            if (w >= requestedPx) return w
        }
        return 250
    }

    fun isInFailureCooldown(url: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val until = failedUntilMs[url] ?: return false
        if (nowMs >= until) {
            failedUntilMs.remove(url)
            return false
        }
        return true
    }

    fun markFailed(url: String, ttlMs: Long = FAIL_TTL_MS, nowMs: Long = System.currentTimeMillis()) {
        if (url.isBlank()) return
        if (failedUntilMs.size >= MAX_FAIL_ENTRIES) {
            failedUntilMs.clear()
        }
        failedUntilMs[url] = nowMs + ttlMs
    }

    fun clearFailureCooldowns() {
        failedUntilMs.clear()
        cacheEpochCounter.incrementAndGet()
    }

    private fun extractHost(url: String): String =
        runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")

    private val HEX_CHARS = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f'
    )
}
