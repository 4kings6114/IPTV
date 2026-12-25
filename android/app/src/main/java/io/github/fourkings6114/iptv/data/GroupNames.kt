package io.github.fourkings6114.iptv.data

import java.util.Locale

/** Stable catalog keys are independent of the interface language. Unknown custom groups survive. */
object GroupNames {
    const val MOVIES = "فیلم وسریال انگلیسی-سایر"
    const val ESPORT = "esport -poker"
    private data class Label(val key: String, val fa: String, val en: String, val aliases: List<String> = emptyList())
    private val labels = listOf(
        Label("فارسی - تلویزیون", "فارسی - تلویزیون", "Persian - TV"),
        Label("فارسی - استانی و محلی", "فارسی - استانی و محلی", "Persian - Provincial & Local"),
        Label("فارسی - فیلم و سریال", "فارسی - فیلم و سریال", "Persian - Movies & Series"),
        Label("فارسی - موزیک", "فارسی - موسیقی", "Persian - Music"),
        Label("اخبار - فارسی", "اخبار - فارسی", "News - Persian", listOf("Persian - News")),
        Label("اخبار انگلیسی و سایر زبان‌ها", "اخبار انگلیسی و سایر زبان‌ها", "News - English & Other Languages", listOf("اخبار - انگلیسی", "اخبار - سایر زبان‌ها")),
        Label("ورزشی", "ورزشی", "Sports"),
        Label(ESPORT, "ورزش‌های الکترونیک-پوکر", ESPORT, listOf("گیمینگ، ورزش‌های الکترونیک و پوکر", "گیمینگ و پوکر", "Gaming & Poker", "Gaming, Esports & Poker")),
        Label("موزیک انگلیسی و سایر", "موسیقی انگلیسی و سایر", "Music - English & Other", listOf("موزیک - انگلیسی‌زبان", "موزیک - اروپا", "موزیک - آمریکای لاتین", "موزیک - خاورمیانه", "موزیک - سایر")),
        Label("موزیک راک و کلاسیک", "موسیقی راک و کلاسیک", "Music - Rock & Classic", listOf("Music - Rock & Classical", "موزیک - راک", "موزیک - دهه ۷۰ تا ۲۰۰۰ و کلاسیک", "موزیک - کنسرت و زنده", "موزیک - MTV", "موزیک - هیپ‌هاپ و رپ")),
        Label(MOVIES, MOVIES, "Movies & Series - English & Other", listOf("فیلم انگلیسی و سایر", "کلاسیک (فیلم و سریال قدیمی)", "سریال و کمدی", "Movies - Classic", "Series & Comedy", "Movies - English & Other", "فیلم - انگلیسی‌زبان", "فیلم - اروپا", "فیلم - آمریکای لاتین", "فیلم - خاورمیانه")),
        Label("فیلم اکشن", "فیلم اکشن", "Movies - Action", listOf("Action Movies")),
        Label("فیلم ترسناک", "فیلم ترسناک", "Movies - Horror", listOf("Horror Movies")),
        Label("سرگرمی انگلیسی و سایر", "سرگرمی انگلیسی و سایر", "Entertainment - English & Other", listOf("سرگرمی - انگلیسی‌زبان", "سرگرمی - اروپا", "سرگرمی - آمریکای لاتین", "سرگرمی - خاورمیانه")),
        Label("کارتون انگلیسی و سایر", "کارتون انگلیسی و سایر", "Cartoons - English & Other", listOf("کودک و کارتون - انگلیسی‌زبان", "کودک و کارتون - اروپا", "کودک و کارتون - آمریکای لاتین", "کودک و کارتون - خاورمیانه")),
        Label("مستند وعلمی انگلیسی-سایر زبان ها", "مستند و علمی انگلیسی-سایر زبان‌ها", "Documentary & Science - English & Other Languages", listOf("Documentary & Science - English & Other", "مستند و علمی - انگلیسی", "مستند و علمی - سایر زبان‌ها")),
        Label("سبک زندگی، آشپزی و سفر", "سبک زندگی، آشپزی و سفر", "Lifestyle, Cooking & Travel"),
        Label("حیوانات و طبیعت", "حیوانات و طبیعت", "Animals & Nature"),
        Label("سایر", "سایر", "Other"),
        Label("فیلم هندی و بالیوود", "فیلم هندی و بالیوود", "Indian Movies & Bollywood"),
        Label("فیلم هندی", "فیلم هندی", "Indian Movies"),
        Label("موزیک هندی", "موسیقی هندی", "Indian Music"),
    )
    private val lookup = buildMap {
        for (label in labels) for (name in listOf(label.key, label.fa, label.en) + label.aliases) {
            put(name.trim().lowercase(Locale.ROOT), label)
        }
    }
    fun canonical(group: String): String = lookup[group.trim().lowercase(Locale.ROOT)]?.key ?: group
    fun display(group: String, language: AppLanguage): String {
        val label = lookup[group.trim().lowercase(Locale.ROOT)] ?: return group
        return if (language == AppLanguage.FA) label.fa else label.en
    }
    fun canonicalSet(groups: Set<String>): Set<String> = groups.mapTo(linkedSetOf()) { canonical(it) }
}
