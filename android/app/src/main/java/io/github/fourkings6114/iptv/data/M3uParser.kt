package io.github.fourkings6114.iptv.data

import java.io.BufferedReader
import java.io.IOException
import java.io.Reader
import java.io.StringReader
import java.net.URLDecoder

data class RawM3uEntry(
    val name: String,
    val group: String,
    val tvgId: String,
    val originalTvgId: String,
    val tvgName: String,
    val logoUrl: String,
    val country: String,
    val language: String,
    val quality: String,
    val number: Int?,
    val url: String,
    val userAgent: String,
    val referer: String,
    val origin: String,
    val catchupMode: String = "",
    val catchupSource: String = "",
    val catchupDays: Int = 0,
) {
    val isAlternativeLabel: Boolean
        get() = name.contains("[جایگزین]") ||
            tvgName.contains("[جایگزین]") ||
            name.contains("[Backup]", ignoreCase = true) ||
            name.contains("[Alt]", ignoreCase = true)
}

object M3uParser {
    private val attrRegex = Regex("""([a-zA-Z0-9_-]+)="([^"]*)"""")
    private val resRegex = Regex("""\b(2160p|1080p|720p|576p|480p|360p|4K|UHD|FHD|HD|SD)\b""", RegexOption.IGNORE_CASE)
    private val durationRegex = Regex("-?\\d+(?:\\.\\d+)?")

    fun parseRaw(text: String): List<RawM3uEntry> = parseRaw(StringReader(text))

    fun parseRaw(reader: Reader): List<RawM3uEntry> = parseRawInternal(reader, strict = false)

    /** Strict mode is used for repository downloads before replacing the last-known-good cache. */
    fun parseValidated(reader: Reader): List<RawM3uEntry> = parseRawInternal(reader, strict = true)

    private fun parseRawInternal(reader: Reader, strict: Boolean): List<RawM3uEntry> {
        val buffered = if (reader is BufferedReader) reader else BufferedReader(reader, 16 * 1024)
        val entries = ArrayList<RawM3uEntry>(256)
        var sawHeader = false
        var pendingExtinf: String? = null
        var ua = ""
        var referer = ""
        var origin = ""

        buffered.forEachLine { rawLine ->
            val line = rawLine.removePrefix("\uFEFF").trim()
            if (line.isEmpty()) return@forEachLine
            if (strict && !sawHeader) {
                if (!(line.equals("#EXTM3U", ignoreCase = true) ||
                        line.startsWith("#EXTM3U ", ignoreCase = true) ||
                        line.startsWith("#EXTM3U\t", ignoreCase = true))
                ) {
                    throw IOException("Playlist has no #EXTM3U header")
                }
                sawHeader = true
                return@forEachLine
            }
            if (line.startsWith("#EXTM3U", ignoreCase = true)) {
                if (strict) throw IOException("Playlist contains an unexpected header")
                return@forEachLine
            }
            if (strict && line.startsWith("#EXTINF", ignoreCase = true) &&
                !line.startsWith("#EXTINF:", ignoreCase = true)
            ) {
                throw IOException("Playlist contains malformed EXTINF metadata")
            }
            when {
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    if (strict && pendingExtinf != null) {
                        throw IOException("Playlist entry is missing its stream URL")
                    }
                    val extinf = line.substring(8)
                    if (strict) {
                        val comma = findTitleCommaIndex(extinf)
                        val duration = if (comma >= 0) {
                            extinf.substring(0, comma).trim().takeWhile { !it.isWhitespace() }
                        } else {
                            ""
                        }
                        if (comma < 0 || !durationRegex.matches(duration)) {
                            throw IOException("Playlist contains malformed EXTINF metadata")
                        }
                    }
                    pendingExtinf = extinf
                    ua = ""
                    referer = ""
                    origin = ""
                }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val opt = line.substring(11).trim()
                    val eq = opt.indexOf('=')
                    if (eq > 0) {
                        val k = opt.substring(0, eq).trim().lowercase()
                        val v = opt.substring(eq + 1).trim()
                        when (k) {
                            "http-user-agent" -> ua = v
                            "http-referrer", "http-referer" -> referer = v
                            "http-origin" -> origin = v
                        }
                    }
                }
                line.startsWith("#KODIPROP:", ignoreCase = true) -> {
                    // Support optional Kodi stream header hints safely without executing anything.
                    val prop = line.substring(10).trim()
                    val eq = prop.indexOf('=')
                    if (eq > 0) {
                        val k = prop.substring(0, eq).trim().lowercase()
                        val v = prop.substring(eq + 1).trim()
                        if (k == "inputstream.adaptive.stream_headers" ||
                            k == "inputstream.adaptive.manifest_headers"
                        ) {
                            parseInlineHeaders(v).forEach { (hk, hv) ->
                                when (hk.lowercase()) {
                                    "user-agent" -> if (ua.isEmpty()) ua = hv
                                    "referer", "referrer" -> if (referer.isEmpty()) referer = hv
                                    "origin" -> if (origin.isEmpty()) origin = hv
                                }
                            }
                        }
                    }
                }
                line.startsWith("#") -> {
                    // Ignore other comments/metadata lines.
                }
                pendingExtinf != null -> {
                    val (cleanUrl, inlineUa, inlineRef, inlineOrigin) = splitPipeUrl(line)
                    if (!isAllowedStreamUrl(cleanUrl)) {
                        if (strict) throw IOException("Playlist contains an unsupported stream URL")
                    } else {
                        val ext = pendingExtinf!!
                        val splitIdx = findTitleCommaIndex(ext)
                        val attrPart = if (splitIdx >= 0) ext.substring(0, splitIdx) else ext
                        val rawTitle = if (splitIdx >= 0) ext.substring(splitIdx + 1).trim() else ""
                        val attrs = parseAttributes(attrPart)
                        val title = rawTitle.ifEmpty { attrs["tvg-name"].orEmpty() }.ifEmpty { "Channel" }
                        val quality = detectQuality(attrs["tvg-quality"].orEmpty(), title)
                        val group = stripBidi(attrs["group-title"].orEmpty()).ifBlank { "سایر" }
                        val catchupMode = attrs["catchup"].orEmpty().trim().lowercase()
                        val catchupSource = attrs["catchup-source"].orEmpty().trim()
                        val catchupDays = (attrs["catchup-days"] ?: attrs["tvg-rec"])
                            ?.trim()?.toIntOrNull()?.coerceIn(0, 30) ?: 0
                        entries.add(
                            RawM3uEntry(
                                name = stripBidi(title),
                                group = group,
                                tvgId = attrs["tvg-id"].orEmpty().trim(),
                                originalTvgId = attrs["x-original-tvg-id"].orEmpty().trim(),
                                tvgName = stripBidi(attrs["tvg-name"].orEmpty()),
                                logoUrl = sanitizeLogoUrl(attrs["tvg-logo"].orEmpty().trim()),
                                country = attrs["tvg-country"].orEmpty().trim().lowercase(),
                                language = attrs["tvg-language"].orEmpty().trim().lowercase(),
                                quality = quality,
                                number = attrs["tvg-chno"]?.trim()?.toIntOrNull(),
                                url = cleanUrl,
                                userAgent = ua.ifEmpty { inlineUa },
                                referer = referer.ifEmpty { inlineRef },
                                origin = origin.ifEmpty { inlineOrigin },
                                catchupMode = catchupMode,
                                catchupSource = catchupSource,
                                catchupDays = catchupDays,
                            )
                        )
                    }
                    pendingExtinf = null
                    ua = ""
                    referer = ""
                    origin = ""
                }
                !line.startsWith("#") && strict -> {
                    throw IOException("Playlist contains a stream URL without EXTINF metadata")
                }
            }
        }
        if (strict) {
            if (!sawHeader) throw IOException("Playlist has no #EXTM3U header")
            if (pendingExtinf != null) throw IOException("Playlist entry is missing its stream URL")
            if (entries.isEmpty()) throw IOException("Playlist contains no usable channels")
        }
        return entries
    }

    /**
     * Builds deduplicated Channel rows for a playlist pack and attaches all verified
     * mirror links from playlist-alternatives.m3u and playlist-backup.m3u.
     */
    fun buildChannelsWithMirrors(
        packId: String,
        primaryEntries: List<RawM3uEntry>,
        alternativeEntries: List<RawM3uEntry> = emptyList(),
        backupEntries: List<RawM3uEntry> = emptyList(),
    ): List<Channel> {
        val channels = ArrayList<Channel>(primaryEntries.size)
        val byKey = LinkedHashMap<String, MutableList<StreamSource>>(primaryEntries.size)
        val byId = HashMap<String, MutableList<String>>(primaryEntries.size)
        val byChno = HashMap<Int, MutableList<String>>(primaryEntries.size)
        val byName = HashMap<String, MutableList<String>>(primaryEntries.size)
        val seenKeys = HashSet<String>(primaryEntries.size)

        primaryEntries.forEachIndexed { idx, entry ->
            val baseKey = channelIdentityKey(entry, idx)
            val key = if (seenKeys.add(baseKey)) baseKey else "$baseKey#$idx"
            val primarySource = StreamSource(
                url = entry.url,
                label = "اصلی · Primary",
                quality = entry.quality,
                userAgent = entry.userAgent,
                referer = entry.referer,
                origin = entry.origin,
                isBackup = false,
            )
            val mirrorList = ArrayList<StreamSource>(2).apply { add(primarySource) }
            byKey[key] = mirrorList

            val stable = XmltvIdCanonicalizer.stableId(entry.tvgId)
            val origStable = XmltvIdCanonicalizer.stableId(entry.originalTvgId)
            if (stable.isNotEmpty()) byId.getOrPut(stable) { ArrayList(1) }.add(key)
            if (origStable.isNotEmpty() && origStable != stable) {
                byId.getOrPut(origStable) { ArrayList(1) }.add(key)
            }
            entry.number?.let { chno -> byChno.getOrPut(chno) { ArrayList(1) }.add(key) }
            val nameKey = XmltvIdCanonicalizer.normalizeNameKey(entry.name)
            if (nameKey.length >= 3) byName.getOrPut(nameKey) { ArrayList(1) }.add(key)

            channels.add(
                Channel(
                    key = key,
                    packId = packId,
                    number = entry.number,
                    name = entry.name,
                    cleanName = XmltvIdCanonicalizer.cleanChannelName(entry.name),
                    group = GroupNames.canonical(entry.group),
                    tvgId = entry.tvgId,
                    originalTvgId = entry.originalTvgId,
                    canonicalId = XmltvIdCanonicalizer.canonicalKey(entry.tvgId.ifEmpty { entry.originalTvgId }),
                    logoUrl = entry.logoUrl,
                    country = entry.country,
                    language = entry.language,
                    quality = entry.quality,
                    sources = mirrorList,
                    sortOrder = idx,
                    catchupMode = entry.catchupMode,
                    catchupSource = entry.catchupSource,
                    catchupDays = entry.catchupDays,
                )
            )
        }

        fun attachMirrors(entries: List<RawM3uEntry>, sourceTag: String, isBackup: Boolean) {
            for (entry in entries) {
                val targetKeys = resolveMirrorTargets(entry, byId, byChno, byName)
                if (targetKeys.isEmpty()) continue
                for (targetKey in targetKeys) {
                    val list = byKey[targetKey] ?: continue
                    if (list.size >= 8) continue
                    if (list.any { it.url == entry.url }) continue
                    val idx = list.size + 1
                    list.add(
                        StreamSource(
                            url = entry.url,
                            label = "$sourceTag #$idx",
                            quality = entry.quality,
                            userAgent = entry.userAgent,
                            referer = entry.referer,
                            origin = entry.origin,
                            isBackup = isBackup,
                        )
                    )
                }
            }
        }

        attachMirrors(alternativeEntries, "جایگزین · Alt", isBackup = false)
        attachMirrors(backupEntries, "پشتیبان · Backup", isBackup = true)

        return channels.map { it.copy(sources = it.sources.toList()) }
    }

    private fun resolveMirrorTargets(
        entry: RawM3uEntry,
        byId: Map<String, List<String>>,
        byChno: Map<Int, List<String>>,
        byName: Map<String, List<String>>,
    ): List<String> {
        val stable = XmltvIdCanonicalizer.stableId(entry.tvgId)
        val origStable = XmltvIdCanonicalizer.stableId(entry.originalTvgId)
        val idMatches = (byId[stable].orEmpty() + byId[origStable].orEmpty()).distinct()
        if (idMatches.isNotEmpty()) {
            // If channel number matches one of the same-ID entries, prefer that exact entry.
            val chno = entry.number
            if (chno != null && idMatches.size > 1) {
                val exact = idMatches.filter { it in byChno[chno].orEmpty() }
                if (exact.isNotEmpty()) return exact
            }
            return idMatches
        }
        val chno = entry.number
        val nameKey = XmltvIdCanonicalizer.normalizeNameKey(entry.name)
        if (chno != null && nameKey.length >= 3) {
            val chnoMatches = byChno[chno].orEmpty()
            val nameMatches = byName[nameKey].orEmpty()
            val both = chnoMatches.filter { it in nameMatches }
            if (both.isNotEmpty()) return both
        }
        return emptyList()
    }

    private fun channelIdentityKey(entry: RawM3uEntry, fallbackIdx: Int): String {
        val id = XmltvIdCanonicalizer.stableId(entry.originalTvgId.ifEmpty { entry.tvgId })
        if (id.isNotEmpty()) return "id:$id"
        val nameKey = XmltvIdCanonicalizer.normalizeNameKey(entry.name)
        val cc = entry.country.ifEmpty { "xx" }
        return if (nameKey.isNotEmpty()) "name:$cc:$nameKey" else "idx:$fallbackIdx"
    }

    private fun findTitleCommaIndex(extinf: String): Int {
        var inQuotes = false
        for (i in extinf.indices) {
            when (extinf[i]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) return i
            }
        }
        return -1
    }

    private fun parseAttributes(input: String): Map<String, String> {
        val map = HashMap<String, String>(10)
        attrRegex.findAll(input).forEach { match ->
            map[match.groupValues[1].lowercase()] = match.groupValues[2]
        }
        return map
    }

    fun detectQuality(explicit: String, title: String): String {
        val exp = explicit.trim().uppercase()
        if (exp in setOf("4K", "UHD", "FHD", "HD", "SD")) {
            return if (exp == "UHD") "4K" else exp
        }
        val match = resRegex.find(title)?.groupValues?.getOrNull(1)?.uppercase() ?: return ""
        return when (match) {
            "2160P", "4K", "UHD" -> "4K"
            "1080P", "FHD" -> "FHD"
            "720P", "HD" -> "HD"
            "576P", "480P", "360P", "SD" -> "SD"
            else -> ""
        }
    }

    private data class SplitUrl(
        val url: String,
        val ua: String,
        val referer: String,
        val origin: String,
    )

    private fun splitPipeUrl(line: String): SplitUrl {
        val pipeIdx = line.indexOf('|')
        if (pipeIdx <= 0) return SplitUrl(line.trim(), "", "", "")
        val base = line.substring(0, pipeIdx).trim()
        val headers = parseInlineHeaders(line.substring(pipeIdx + 1))
        var ua = ""
        var ref = ""
        var orig = ""
        headers.forEach { (k, v) ->
            when (k.lowercase()) {
                "user-agent" -> ua = v
                "referer", "referrer" -> ref = v
                "origin" -> orig = v
            }
        }
        return SplitUrl(base, ua, ref, orig)
    }

    private fun parseInlineHeaders(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        raw.split('&').forEach { part ->
            val eq = part.indexOf('=')
            if (eq > 0) {
                val k = part.substring(0, eq).trim()
                val v = runCatching {
                    URLDecoder.decode(part.substring(eq + 1).trim(), "UTF-8")
                }.getOrDefault(part.substring(eq + 1).trim())
                if (k.isNotEmpty() && v.isNotEmpty()) out[k] = v
            }
        }
        return out
    }

    private fun isAllowedStreamUrl(url: String): Boolean =
        url.length <= 2048 && PlaybackProtocolSupport.supportsPlaylistEntry(url)

    private fun sanitizeLogoUrl(url: String): String {
        val low = url.lowercase()
        return if ((low.startsWith("https://") || low.startsWith("http://")) && url.length <= 1024) {
            url
        } else {
            ""
        }
    }

    private fun stripBidi(text: String): String =
        text.replace("\u200E", "")
            .replace("\u200F", "")
            .replace("\u2066", "")
            .replace("\u2067", "")
            .replace("\u2068", "")
            .replace("\u2069", "")
            .trim()
}
