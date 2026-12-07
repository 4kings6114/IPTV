package io.github.fourkings6114.iptv.data

import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-JVM helpers for normalizing IPTV channel logo URLs (`tvg-logo`), selecting
 * host-compliant `User-Agent` headers, and cooling down permanently failing URLs so
 * scrolling through ~4,900 channels stays fast without triggering HTTP 403/429 bans.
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
        "FourKingsTV/0.3.1 (https://github.com/4kings6114/IPTV; Android IPTV client)"

    const val ACCEPT_IMAGE =
        "image/avif,image/webp,image/png,image/svg+xml,image/jpeg,image/*;q=0.8,*/*;q=0.5"

    private const val FAIL_TTL_MS = 10L * 60_000L
    private const val MAX_FAIL_ENTRIES = 2_048
    private val failedUntilMs = ConcurrentHashMap<String, Long>()
    private val cacheEpochCounter = AtomicInteger(0)

    fun cacheEpoch(): Int = cacheEpochCounter.get()

    fun normalizeLogoUrl(raw: String, preferredWidthPx: Int = 250): String {
        var url = raw.trim()
        if (url.isEmpty()) return ""
        // Strip URL fragment (e.g. `logo-rtvi-us.png#676x536`)
        val hashIdx = url.indexOf('#')
        if (hashIdx > 0) url = url.substring(0, hashIdx).trim()
        if (url.isEmpty()) return ""

        // Rewrite bare imgur.com/<id> page link to direct i.imgur.com/<id>.png
        val pageMatch = IMGUR_PAGE_RE.matchEntire(url)
        if (pageMatch != null) {
            return "https://i.imgur.com/${pageMatch.groupValues[1]}.png"
        }

        val host = extractHost(url)
        if (url.startsWith("http://", ignoreCase = true) && host in UPGRADE_HTTPS_HOSTS) {
            url = "https://" + url.substring(7)
        }

        // Snap Wikimedia Commons /thumb/.../<W>px-... to an accepted step width (default 250px).
        // Fixes HTTP 400 on non-standard widths (e.g. 60px/512px) and cuts 960px-3840px payloads ~12x.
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
     * Returns an optional secondary candidate URL when the primary normalized logo URL fails.
     */
    fun fallbackUrl(primaryUrl: String, originalRawUrl: String): String? {
        val cleanOrig = originalRawUrl.trim().substringBefore('#').trim()
        if (cleanOrig.isNotEmpty() && cleanOrig != primaryUrl && primaryUrl.contains("wikimedia.org")) {
            return cleanOrig
        }
        // For Imgur, try the medium thumbnail (`<id>m.<ext>`) if the full asset timed out or returned 429.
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
}
