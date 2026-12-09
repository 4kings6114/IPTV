package io.github.fourkings6114.iptv.data

import org.json.JSONArray
import org.json.JSONObject

object BuildSummaryParser {
    fun parse(summaryJson: String?, coverageJson: String? = null): BuildSummary? {
        if (summaryJson.isNullOrBlank() && coverageJson.isNullOrBlank()) return null
        val root = summaryJson?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        val epg = root.optJSONObject("epg") ?: JSONObject()
        val changes = root.optJSONObject("changes") ?: JSONObject()
        val groupsObj = root.optJSONObject("groups")

        val groups = LinkedHashMap<String, Int>()
        if (groupsObj != null) {
            val keys = groupsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                groups[k] = groupsObj.optInt(k, 0)
            }
        }

        val covRoot = coverageJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        val covPlaylists = covRoot?.optJSONObject("playlists")
        val covMain = covPlaylists?.optJSONObject("main")
        val covIndian = covPlaylists?.optJSONObject("indian")

        return BuildSummary(
            generatedAt = root.optString("generated_at", ""),
            channels = root.optInt("channels", covMain?.optInt("entries", 0) ?: 0),
            epgCovered = epg.optInt("covered", covMain?.optInt("covered", 0) ?: 0),
            epgMissing = epg.optInt("missing", 0),
            epgNoId = epg.optInt("no_id", covMain?.optInt("without_id", 0) ?: 0),
            persianCovered = epg.optInt("persian_covered", 0),
            persianTotal = epg.optInt("persian_total", 0),
            pagesMainCovered = covMain?.optInt("covered", 0) ?: 0,
            pagesMainWithId = covMain?.optInt("channels_with_id", 0) ?: 0,
            pagesIndianCovered = covIndian?.optInt("covered", 0) ?: 0,
            pagesIndianWithId = covIndian?.optInt("channels_with_id", 0) ?: 0,
            pagesGeneratedAt = covRoot?.optString("generated_at", "") ?: "",
            addedChannels = readChangeNames(changes.optJSONArray("added_channels")),
            recoveredChannels = readChangeNames(changes.optJSONArray("recovered_channels")),
            removedChannels = readChangeNames(changes.optJSONArray("removed_channels")),
            groupCounts = groups,
        )
    }

    private fun readChangeNames(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val out = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            val item = array.opt(i)
            val name = when (item) {
                is JSONObject -> item.optString("name", "").trim()
                is String -> item.trim()
                else -> ""
            }
            if (name.isNotEmpty()) out.add(name)
        }
        return out
    }

    fun isEphemeralCiApk(fileName: String): Boolean =
        fileName.trim().lowercase().endsWith("-ci.apk")

    fun isFossApk(fileName: String): Boolean =
        "-foss-" in fileName.trim().lowercase()

    fun parseReleaseUpdate(
        jsonText: String,
        currentVersion: String,
        preferredAbi: String = "arm64-v8a",
        preferFoss: Boolean = false,
    ): UpdateInfo? {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val tag = obj.optString("tag_name", "").trim()
        if (tag.isEmpty()) return null
        val version = tag.removePrefix("v").removePrefix("V")
        val assets = obj.optJSONArray("assets")
        var bestUrl: String? = null
        var bestName = ""
        var bestSize = 0L
        var bestIsCi = true
        var universalUrl: String? = null
        var universalName = ""
        var universalSize = 0L
        var universalIsCi = true
        var fallbackUrl: String? = null
        var fallbackName = ""
        var fallbackSize = 0L
        var fallbackIsCi = true
        var shaSumsUrl: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val origName = a.optString("name", "")
                val name = origName.lowercase()
                val url = a.optString("browser_download_url", "")
                val size = a.optLong("size", 0L)
                if (!isTrustedReleaseAssetUrl(url)) continue
                if (name == "sha256sums.txt") {
                    shaSumsUrl = url
                    continue
                }
                if (!name.endsWith(".apk")) continue
                // Keep flavor separation strict so FOSS builds stay GMS-free and standard builds retain Chromecast.
                if (isFossApk(name) != preferFoss) continue
                val isCi = isEphemeralCiApk(name)
                if (name.contains(preferredAbi.lowercase())) {
                    if (bestUrl == null || (bestIsCi && !isCi)) {
                        bestUrl = url
                        bestName = origName
                        bestSize = size
                        bestIsCi = isCi
                    }
                } else if (name.contains("universal")) {
                    if (universalUrl == null || (universalIsCi && !isCi)) {
                        universalUrl = url
                        universalName = origName
                        universalSize = size
                        universalIsCi = isCi
                    }
                } else if (fallbackUrl == null || (fallbackIsCi && !isCi)) {
                    fallbackUrl = url
                    fallbackName = origName
                    fallbackSize = size
                    fallbackIsCi = isCi
                }
            }
        }
        val chosenUrl = bestUrl ?: universalUrl ?: fallbackUrl
        val chosenName = when (chosenUrl) {
            bestUrl -> bestName
            universalUrl -> universalName
            else -> fallbackName
        }
        val chosenSize = when (chosenUrl) {
            bestUrl -> bestSize
            universalUrl -> universalSize
            else -> fallbackSize
        }
        val rawHtmlUrl = obj.optString("html_url", RepoCatalog.repoWebUrl)
        val safeHtmlUrl = if (isTrustedReleasePageUrl(rawHtmlUrl)) rawHtmlUrl else RepoCatalog.repoWebUrl
        return UpdateInfo(
            tagName = tag,
            versionName = version,
            htmlUrl = safeHtmlUrl,
            apkDownloadUrl = chosenUrl,
            apkFileName = chosenName,
            apkSizeBytes = chosenSize,
            sha256SumsUrl = shaSumsUrl,
            releaseNotes = obj.optString("body", "").take(2_500),
            publishedAt = obj.optString("published_at", ""),
            isNewer = isNewerVersion(version, currentVersion),
        )
    }

    /**
     * Extracts compact, readable bullet highlights from a Markdown GitHub Release body
     * (preferring the first "تازه‌ها" / "What's new" section when present).
     */
    fun summarizeReleaseNotes(rawBody: String, maxLines: Int = 5): List<String> {
        if (rawBody.isBlank() || maxLines <= 0) return emptyList()
        val lines = rawBody.lineSequence().map { it.trim() }.toList()
        val startIdx = lines.indexOfFirst { l ->
            l.startsWith("#") && (
                l.contains("تازه") ||
                    l.contains("what's new", ignoreCase = true) ||
                    l.contains("changelog", ignoreCase = true) ||
                    l.contains("highlights", ignoreCase = true)
                )
        }
        val section = if (startIdx >= 0) {
            val rest = lines.drop(startIdx + 1)
            val end = rest.indexOfFirst { it.startsWith("#") }
            if (end >= 0) rest.take(end) else rest
        } else {
            lines
        }
        val out = ArrayList<String>(maxLines)
        for (raw in section) {
            if (!(raw.startsWith("- ") || raw.startsWith("* "))) continue
            val clean = raw.drop(2)
                .replace("**", "")
                .replace("`", "")
                .trim()
            if (clean.isEmpty()) continue
            if (clean.startsWith("Signing mode:", ignoreCase = true)) continue
            out.add(if (clean.length > 180) clean.take(177).trimEnd() + "…" else clean)
            if (out.size >= maxLines) break
        }
        return out
    }

    private val WS_SPLIT_RE = Regex("\\s+")
    private val SHA256_RE = Regex("^[0-9a-f]{64}$")
    private const val TRUSTED_REPO_PREFIX = "/4kings6114/iptv/releases/"

    /**
     * Strict HTTPS allowlist for GitHub Release asset URLs of this repository.
     * Prevents compromised/unexpected redirects or API responses from pointing at arbitrary hosts.
     */
    fun isTrustedReleaseAssetUrl(rawUrl: String?): Boolean {
        val uri = parseHttpsUri(rawUrl) ?: return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.rawPath?.lowercase().orEmpty()
        if (host == "github.com") {
            return path.startsWith("${TRUSTED_REPO_PREFIX}download/")
        }
        return isTrustedGitHubDownloadHost(host)
    }

    /** Allowlist for redirect target hosts reached while downloading GitHub release assets. */
    fun isTrustedGitHubDownloadHost(host: String?): Boolean {
        val h = host?.trim()?.lowercase().orEmpty()
        if (h.isEmpty()) return false
        return h == "github.com" ||
            h == "objects.githubusercontent.com" ||
            h == "release-assets.githubusercontent.com" ||
            h == "github-releases.githubusercontent.com" ||
            h.endsWith(".githubusercontent.com")
    }

    fun isTrustedReleasePageUrl(rawUrl: String?): Boolean {
        val uri = parseHttpsUri(rawUrl) ?: return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.rawPath?.lowercase().orEmpty()
        return host == "github.com" && path.startsWith(TRUSTED_REPO_PREFIX)
    }

    private fun parseHttpsUri(rawUrl: String?): java.net.URI? {
        val clean = rawUrl?.trim().orEmpty()
        if (clean.isEmpty() || clean.length > 2048 || clean.any { it == '\r' || it == '\n' || it == '\u0000' }) {
            return null
        }
        val uri = runCatching { java.net.URI(clean) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (!uri.userInfo.isNullOrEmpty()) return null
        if (uri.port != -1 && uri.port != 443) return null
        return uri
    }

    /**
     * Parse standard `sha256sum` output lines (`<64-hex>  <filename>`) for [fileName].
     */
    fun parseSha256ForFile(sumsText: String, fileName: String): String? {
        if (fileName.isBlank()) return null
        val target = fileName.trim().substringAfterLast('/')
        for (rawLine in sumsText.lineSequence()) {
            val line = rawLine.trim()
            if (line.length < 66) continue
            val parts = line.split(WS_SPLIT_RE, limit = 2)
            if (parts.size != 2) continue
            val hash = parts[0].lowercase()
            val name = parts[1].trimStart('*').substringAfterLast('/')
            if (name.equals(target, ignoreCase = true) && SHA256_RE.matches(hash)) {
                return hash
            }
        }
        return null
    }

    fun isNewerVersion(candidate: String, current: String): Boolean {
        val a = parseVersionParts(candidate)
        val b = parseVersionParts(current)
        val max = maxOf(a.size, b.size)
        for (i in 0 until max) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av > bv
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> =
        raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .split('.')
            .map { it.toIntOrNull() ?: 0 }
}
