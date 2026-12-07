package io.github.fourkings6114.iptv.data

/**
 * Pure-JVM cross-playlist live EPG topic matcher (finds e.g. all live football/sports,
 * movies, news, music, kids, or documentaries currently airing across all ~4,800 channels).
 */
enum class LiveTopic(
    val id: String,
    val labelFa: String,
    val labelEn: String,
    private val keywords: List<String>,
) {
    SPORTS(
        id = "sports",
        labelFa = "ورزش و فوتبال زنده",
        labelEn = "Live Sports",
        keywords = listOf(
            "sport", "football", "soccer", "premier league", "champions league", "la liga",
            "serie a", "bundesliga", "nba", "nfl", "ufc", "mma", "boxing", "tennis", "f1",
            "formula 1", "motogp", "cricket", "golf", "hockey", "nhl", "mlb", "wrestling",
            "match", "varzesh", "ورزش", "فوتبال", "کشتی", "والیبال", "بسکتبال", "لیگ", "مسابقه",
        ),
    ),
    MOVIES(
        id = "movies",
        labelFa = "فیلم و سریال",
        labelEn = "Movies & Series",
        keywords = listOf(
            "movie", "film", "cinema", "drama", "thriller", "action", "comedy", "horror",
            "sci-fi", "series", "episode", "sitcom", "فیلم", "سینما", "سریال", "نمایش", "درام",
        ),
    ),
    NEWS(
        id = "news",
        labelFa = "اخبار زنده",
        labelEn = "Live News",
        keywords = listOf(
            "news", "breaking", "report", "headline", "bulletin", "journal", "world tonight",
            "politics", "economy", "business", "weather", "خبر", "اخبار", "گزارش", "تحلیل",
        ),
    ),
    MUSIC(
        id = "music",
        labelFa = "موزیک",
        labelEn = "Music",
        keywords = listOf(
            "music", "concert", "mtv", "vh1", "rock", "pop", "jazz", "hip hop", "hits",
            "radio", "classic", "clip", "موزیک", "موسیقی", "آهنگ", "کنسرت", "ترانه",
        ),
    ),
    KIDS(
        id = "kids",
        labelFa = "کودک و انیمیشن",
        labelEn = "Kids & Cartoons",
        keywords = listOf(
            "kids", "cartoon", "animation", "anime", "children", "disney", "junior",
            "کودک", "کارتون", "انیمیشن", "پویا", "نهال", "نوجوان",
        ),
    ),
    DOC(
        id = "doc",
        labelFa = "مستند و علم",
        labelEn = "Documentary",
        keywords = listOf(
            "documentary", "nature", "wildlife", "science", "history", "discovery",
            "national geographic", "space", "planet", "مستند", "طبیعت", "تاریخ", "علمی",
        ),
    );

    fun matches(channel: Channel, liveProgramme: EpgProgramme?): Boolean {
        val pText = if (liveProgramme != null) {
            "${liveProgramme.title} ${liveProgramme.category} ${liveProgramme.description}".lowercase()
        } else {
            ""
        }
        if (pText.isNotBlank() && keywords.any { it in pText }) return true
        val cText = "${channel.group} ${channel.cleanName}".lowercase()
        return keywords.any { it in cText }
    }
}

object LiveNowFilter {
    fun filterChannels(
        channels: List<Channel>,
        nowNext: Map<String, NowNext>,
        topic: LiveTopic,
        preferWithLiveEpg: Boolean = true,
        limit: Int = 80,
    ): List<Pair<Channel, EpgProgramme?>> {
        val withEpg = ArrayList<Pair<Channel, EpgProgramme?>>()
        val fallback = ArrayList<Pair<Channel, EpgProgramme?>>()
        for (ch in channels) {
            val live = ch.epgLookupKeys().firstNotNullOfOrNull { nowNext[it]?.now }
            if (live != null && topic.matches(ch, live)) {
                withEpg.add(ch to live)
            } else if (!preferWithLiveEpg || withEpg.size < limit) {
                if (live == null && topic.matches(ch, null)) {
                    fallback.add(ch to null)
                }
            }
        }
        return if (preferWithLiveEpg) {
            (withEpg + fallback).take(limit)
        } else {
            (withEpg + fallback).take(limit)
        }
    }
}
