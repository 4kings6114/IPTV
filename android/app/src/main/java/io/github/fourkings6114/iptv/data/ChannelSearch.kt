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

    fun normalize(text: String): String {
        var result = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
            .replace('ي', 'ی').replace('ك', 'ک').replace('\u200c', ' ')
            .replace(Regex("\\p{M}+"), "")
        result = result.map { c ->
            when (c) {
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                else -> c
            }
        }.joinToString("")
        for ((alias, canonical) in aliases) result = result.replace(alias.replace('\u200c', ' '), canonical)
        return result.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().replace(Regex("\\s+"), " ")
    }

    fun query(text: String): String = normalize(text)
        .replace(Regex("^(?:لطفا )?(?:شبکه|کانال|پخش|جستجوی|جستجو)(?: ی)?\\s+"), "").trim()

    fun matches(query: String, vararg fields: String): Boolean {
        val q = query(query)
        if (q.isEmpty()) return true
        val haystack = fields.joinToString(" ") { normalize(it) }
        return q.split(' ').all { it in haystack } ||
            q.replace(" ", "").let { compact -> fields.any { normalize(it).replace(" ", "").contains(compact) } }
    }

    fun matches(channel: Channel, query: String): Boolean = matches(query,
        channel.name, channel.cleanName, channel.group, channel.country, channel.number?.toString().orEmpty())

    fun bestSpeechResult(results: List<String>, channels: List<Channel>): String =
        results.firstOrNull { spoken -> query(spoken).isNotBlank() && channels.any { matches(it, spoken) } }
            ?: results.firstOrNull().orEmpty()
}
