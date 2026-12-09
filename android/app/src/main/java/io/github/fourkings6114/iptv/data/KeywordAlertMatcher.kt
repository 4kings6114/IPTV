package io.github.fourkings6114.iptv.data

import java.util.Locale

/**
 * Matches user-defined smart watchlist keywords (e.g. team names, movies, shows)
 * against live and upcoming XMLTV programmes, normalizing Persian/Arabic glyphs (`ي/ی`, `ك/ک`).
 */
object KeywordAlertMatcher {
    data class Match(
        val alert: KeywordAlert,
        val channel: Channel,
        val programme: EpgProgramme,
    )

    fun normalizeForMatch(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        for (ch in raw.lowercase(Locale.ROOT)) {
            when (ch) {
                '\u064A', '\u0649' -> sb.append('\u06CC') // Arabic Yeh -> Persian Yeh
                '\u0643' -> sb.append('\u06A9')           // Arabic Kaf -> Persian Kaf
                '\u200C' -> sb.append(' ')                // ZWNJ -> space for lenient token match
                '\u064B', '\u064C', '\u064D', '\u064E', '\u064F', '\u0650', '\u0651', '\u0652' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    fun findMatches(
        alerts: List<KeywordAlert>,
        channels: List<Channel>,
        programmesByChannelKey: Map<String, List<EpgProgramme>>,
        nowMs: Long,
        maxResults: Int = 80,
    ): List<Match> {
        val activeAlerts = alerts.filter { it.enabled && it.keyword.trim().length >= 2 }
        if (activeAlerts.isEmpty() || channels.isEmpty() || programmesByChannelKey.isEmpty()) {
            return emptyList()
        }
        val normAlerts = activeAlerts.map { it to normalizeForMatch(it.keyword) }
            .filter { it.second.length >= 2 }
        if (normAlerts.isEmpty()) return emptyList()

        val seen = HashSet<String>()
        val results = ArrayList<Match>(minOf(maxResults, 32))
        for (ch in channels) {
            var progs: List<EpgProgramme>? = null
            for (k in ch.epgLookupKeys()) {
                val hit = programmesByChannelKey[k]
                if (!hit.isNullOrEmpty()) {
                    progs = hit
                    break
                }
            }
            if (progs == null) continue
            for (p in progs) {
                if (p.stopMs <= nowMs) continue
                val hay = normalizeForMatch("${p.title} ${p.category} ${p.description}")
                for ((alert, needle) in normAlerts) {
                    if (hay.contains(needle)) {
                        val dedupKey = "${alert.id}|${ch.key}|${p.startMs}"
                        if (seen.add(dedupKey)) {
                            results.add(Match(alert = alert, channel = ch, programme = p))
                            if (results.size >= maxResults) {
                                return results.sortedBy { it.programme.startMs }
                            }
                        }
                    }
                }
            }
        }
        return results.sortedBy { it.programme.startMs }
    }
}
