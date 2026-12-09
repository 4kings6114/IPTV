package io.github.fourkings6114.iptv.data

import java.text.Normalizer
import java.util.Locale

/** Shared typed/voice matching. Aliases supplement recognition, not a speech engine. */
object ChannelSearch {
    private val aliases = listOf(
        "ام تی وی" to "mtv", "ام تی‌وی" to "mtv", "ام تیوی" to "mtv",
        "اینترنشنال" to "international",
        "ایران" to "iran", "بی بی سی" to "bbc", "سی ان ان" to "cnn",
        "من و تو" to "manoto", "منوتو" to "manoto", "پی ام سی" to "pmc",
    )

    private val marks = Regex("\\p{M}+")
    private val punctuation = Regex("[^\\p{L}\\p{N}]+")
    private val whitespace = Regex("\\s+")
    private val commandPrefix = Regex("^(?:لطفا )?(?:شبکه|کانال|پخش|جستجوی|جستجو)(?: ی)?\\s+")
    private const val CACHE_LIMIT = 16_384
    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > CACHE_LIMIT
    }

    fun normalize(text: String): String {
        synchronized(cache) { cache[text]?.let { return it } }
        var result = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
            .replace('ي', 'ی').replace('ك', 'ک').replace('\u200c', ' ')
            .replace(marks, "")
        result = buildString(result.length) {
            for (c in result) append(when (c) {
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                else -> c
            })
        }
        for ((alias, canonical) in aliases) result = result.replace(alias.replace('\u200c', ' '), canonical)
        result = result.replace(punctuation, " ").trim().replace(whitespace, " ")
        // Avoid retaining unexpectedly large programme descriptions in the search cache.
        if (text.length <= 512) synchronized(cache) { cache[text] = result }
        return result
    }

    fun query(text: String): String = normalize(text).replace(commandPrefix, "").trim()

    class PreparedQuery internal constructor(private val text: String) {
        private val tokens = text.split(' ').filter { it.isNotEmpty() }
        private val compact = text.replace(" ", "")
        fun matches(vararg fields: String): Boolean {
            if (text.isEmpty()) return true
            val normalized = fields.map { normalize(it) }
            return tokens.all { token -> normalized.any { token in it } } ||
                normalized.any { it.replace(" ", "").contains(compact) }
        }
        fun matches(channel: Channel): Boolean = matches(channel.name, channel.cleanName,
            channel.group, GroupNames.display(channel.group, AppLanguage.FA),
            GroupNames.display(channel.group, AppLanguage.EN), channel.country, channel.number?.toString().orEmpty())
    }

    fun prepare(text: String): PreparedQuery = PreparedQuery(query(text))
    fun matches(text: String, vararg fields: String): Boolean = prepare(text).matches(*fields)
    fun matches(channel: Channel, query: String): Boolean = prepare(query).matches(channel)

    /** Call on a worker dispatcher: recognizer alternatives can require a catalog scan. */
    fun bestSpeechResult(results: List<String>, channels: List<Channel>): String {
        for (spoken in results.take(5)) {
            if (query(spoken).isBlank()) continue
            val prepared = prepare(spoken)
            if (channels.any { prepared.matches(it) }) return query(spoken)
        }
        return results.firstOrNull()?.let { query(it) }.orEmpty()
    }
}
