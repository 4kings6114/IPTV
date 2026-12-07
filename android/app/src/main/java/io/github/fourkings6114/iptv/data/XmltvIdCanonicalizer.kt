package io.github.fourkings6114.iptv.data

import java.text.Normalizer

/**
 * Mirrors iptv_builder/m3u.py's conservative, identity-preserving XMLTV ID rules:
 * never fuzzy-matches display names and never collapses regional feeds like @East/@West.
 */
object XmltvIdCanonicalizer {
    private val qualityVariantRegex = Regex("^(?:sd|hd|fhd|uhd|4k|\\d{3,4}p)$", RegexOption.IGNORE_CASE)
    private val diacriticsRegex = Regex("\\p{Mn}+")
    private val nonWordRegex = Regex("[^\\p{L}\\p{Nd}]+")
    private val cleanNameTagRegex = Regex(
        "\\s*(?:\\[(?:جایگزین|backup|alt|geo-blocked|not 24/7)[^]]*]|\\((?:2160p|1080p|720p|576p|480p|360p|4k|uhd|fhd|hd|sd)[^)]*\\))",
        RegexOption.IGNORE_CASE,
    )

    fun stableId(tvgId: String): String {
        val raw = tvgId.trim()
        if (raw.isEmpty()) return ""
        val atIdx = raw.indexOf('@')
        val base = if (atIdx >= 0) raw.substring(0, atIdx) else raw
        val variant = if (atIdx >= 0) raw.substring(atIdx + 1) else ""
        val normalizedBase = normalizeCountryAlias(base.lowercase())
        return if (variant.isNotEmpty() && !qualityVariantRegex.matches(variant)) {
            "$normalizedBase@${variant.lowercase()}"
        } else {
            normalizedBase
        }
    }

    fun canonicalKey(tvgId: String): String {
        val stable = stableId(tvgId)
        if (stable.isEmpty()) return ""
        val atIdx = stable.indexOf('@')
        val basePart = if (atIdx >= 0) stable.substring(0, atIdx) else stable
        val variantPart = if (atIdx >= 0) stable.substring(atIdx + 1) else ""
        val dotIdx = basePart.lastIndexOf('.')
        if (dotIdx <= 0 || dotIdx == basePart.lastIndex) {
            return foldPart(stable)
        }
        val name = foldPart(basePart.substring(0, dotIdx))
        val cc = basePart.substring(dotIdx + 1)
        if (name.isEmpty()) return stable
        return if (variantPart.isNotEmpty()) {
            "$name@${foldPart(variantPart)}.$cc"
        } else {
            "$name.$cc"
        }
    }

    fun cleanChannelName(rawName: String): String {
        var cleaned = rawName.trim()
        // Strip leading bidi isolation characters used in M3U LTR display wrapping.
        cleaned = cleaned.replace("\u200E", "").replace("\u200F", "")
            .replace("\u202A", "").replace("\u202B", "").replace("\u202C", "")
            .replace("\u2066", "").replace("\u2067", "").replace("\u2068", "").replace("\u2069", "")
        var prev: String
        do {
            prev = cleaned
            cleaned = cleanNameTagRegex.replace(cleaned, "").trim()
        } while (cleaned != prev)
        return cleaned.ifEmpty { rawName.trim() }
    }

    fun normalizeNameKey(name: String): String = foldPart(cleanChannelName(name))

    private fun normalizeCountryAlias(value: String): String =
        when {
            value.endsWith(".gb") -> value.dropLast(3) + ".uk"
            else -> value
        }

    private fun foldPart(value: String): String {
        val decomposed = Normalizer.normalize(value.replace("+", "plus"), Normalizer.Form.NFKD)
        val noMarks = diacriticsRegex.replace(decomposed, "")
        return nonWordRegex.replace(noMarks.lowercase(), "")
    }
}
