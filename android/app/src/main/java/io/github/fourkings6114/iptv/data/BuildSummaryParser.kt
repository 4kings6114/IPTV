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

    fun parseReleaseUpdate(jsonText: String, currentVersion: String, preferredAbi: String = "arm64-v8a"): UpdateInfo? {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val tag = obj.optString("tag_name", "").trim()
        if (tag.isEmpty()) return null
        val version = tag.removePrefix("v").removePrefix("V")
        val assets = obj.optJSONArray("assets")
        var bestUrl: String? = null
        var bestName = ""
        var bestSize = 0L
        var universalUrl: String? = null
        var universalName = ""
        var universalSize = 0L
        var fallbackUrl: String? = null
        var fallbackName = ""
        var fallbackSize = 0L
        var shaSumsUrl: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val origName = a.optString("name", "")
                val name = origName.lowercase()
                val url = a.optString("browser_download_url", "")
                val size = a.optLong("size", 0L)
                if (!url.startsWith("https://")) continue
                if (name == "sha256sums.txt") {
                    shaSumsUrl = url
                    continue
                }
                if (!name.endsWith(".apk")) continue
                if (name.contains(preferredAbi.lowercase())) {
                    bestUrl = url
                    bestName = origName
                    bestSize = size
                } else if (name.contains("universal")) {
                    universalUrl = url
                    universalName = origName
                    universalSize = size
                } else if (fallbackUrl == null) {
                    fallbackUrl = url
                    fallbackName = origName
                    fallbackSize = size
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
        return UpdateInfo(
            tagName = tag,
            versionName = version,
            htmlUrl = obj.optString("html_url", RepoCatalog.repoWebUrl),
            apkDownloadUrl = chosenUrl,
            apkFileName = chosenName,
            apkSizeBytes = chosenSize,
            sha256SumsUrl = shaSumsUrl,
            releaseNotes = obj.optString("body", "").take(2_500),
            publishedAt = obj.optString("published_at", ""),
            isNewer = isNewerVersion(version, currentVersion),
        )
    }

    private val WS_SPLIT_RE = Regex("\\s+")
    private val SHA256_RE = Regex("^[0-9a-f]{64}$")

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
