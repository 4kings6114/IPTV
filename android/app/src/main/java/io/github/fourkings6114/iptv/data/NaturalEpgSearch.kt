package io.github.fourkings6114.iptv.data

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Parsed, offline-only search intent for EPG queries such as "live football tonight". */
object NaturalEpgSearch {
    data class Query(
        val raw: String,
        val freeTerms: List<String>,
        val topicFilters: List<TopicFilter>,
        val fromMs: Long?,
        val toMs: Long?,
        val liveOnly: Boolean,
        val timeLabelFa: String?,
        val timeLabelEn: String?,
    ) {
        val isStructured: Boolean
            get() = topicFilters.isNotEmpty() || fromMs != null || liveOnly
    }

    data class TopicFilter(
        val labelFa: String,
        val labelEn: String,
        val keywords: List<String>,
    )

    data class Match(
        val channel: Channel,
        val programme: EpgProgramme,
        val reasonFa: String,
        val reasonEn: String,
        val relevance: Int,
        val duplicateCount: Int = 1,
        val recommendedChannel: Channel = channel,
        val recommendedProgramme: EpgProgramme = programme,
    )

    private data class TopicRule(
        val labelFa: String,
        val labelEn: String,
        val terms: List<String>,
    )

    private val topicRules = listOf(
        TopicRule("فوتبال و ورزش", "Football & sports", listOf(
            "football", "soccer", "sports", "sport", "match", "live match", "فوتبال", "ورزش", "مسابقه", "بازی")),
        TopicRule("فیلم", "Movies", listOf("movie", "film", "cinema", "فیلم", "سینما")),
        TopicRule("کمدی", "Comedy", listOf("comedy", "sitcom", "funny", "کمدی", "طنز")),
        TopicRule("خبر", "News", listOf("news", "headline", "bulletin", "اخبار", "خبر", "گزارش خبری")),
        TopicRule("مستند", "Documentary", listOf("documentary", "docu", "مستند")),
        TopicRule("کودک", "Kids", listOf("kids", "children", "cartoon", "animation", "کودک", "کارتون", "انیمیشن")),
        TopicRule("موسیقی", "Music", listOf("music", "concert", "موسیقی", "موزیک", "کنسرت")),
        TopicRule("سریال", "Series", listOf("series", "episode", "drama", "سریال", "قسمت")),
    )

    private val stopWords = setOf(
        "live", "now", "tonight", "today", "tomorrow", "after", "at", "from", "on", "the", "a", "an",
        "show", "program", "programme", "please", "watch", "around", "امشب", "امروز", "فردا", "زنده",
        "درحال", "در", "حال", "پخش", "بعد", "از", "ساعت", "امروز", "برنامه", "برنامهٔ", "برنامهی",
        "فیلم", "سریال", "مستند", "شب", "صبح", "عصر", "الان", "تماشا", "پخشکن",
    )

    private val timePattern = Regex(
        "(?:\\bafter\\s+|بعد\\s+از\\s+(?:ساعت\\s*)?)([0-2]?\\d)(?::([0-5]\\d))?\\s*(am|pm|صبح|عصر|شب)?",
        RegexOption.IGNORE_CASE,
    )

    fun parse(
        raw: String,
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Query {
        val normalized = normalize(raw)
        val liveOnly = containsAny(normalized, listOf("live", "زنده", "درحال پخش", "الان"))
        val tonight = containsAny(normalized, listOf("tonight", "امشب"))
        val today = !tonight && containsAny(normalized, listOf("today", "امروز"))
        val tomorrow = containsAny(normalized, listOf("tomorrow", "فردا"))

        val topics = topicRules.filter { rule ->
            rule.terms.any { term -> containsPhrase(normalized, normalize(term)) }
        }.map { rule ->
            TopicFilter(rule.labelFa, rule.labelEn, rule.terms.map(::normalize))
        }

        val cal = Calendar.getInstance(timeZone, Locale.ROOT).apply { timeInMillis = nowMs }
        val dayStart = (cal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val explicitTime = timePattern.find(normalized)
        var from: Long? = null
        var to: Long? = null
        var timeLabelFa: String? = null
        var timeLabelEn: String? = null

        when {
            explicitTime != null -> {
                val hourRaw = explicitTime.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: 0
                val minute = explicitTime.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
                val meridiem = explicitTime.groupValues[3]
                val hour = when {
                    meridiem.equals("pm", true) || meridiem == "عصر" || meridiem == "شب" ->
                        if (hourRaw in 1..11) hourRaw + 12 else hourRaw
                    meridiem.equals("am", true) || meridiem == "صبح" -> if (hourRaw == 12) 0 else hourRaw
                    hourRaw in 1..11 -> hourRaw + 12 // conversational "after 9" means 9 p.m.
                    else -> hourRaw
                }
                val target = (dayStart.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, hour)
                    set(Calendar.MINUTE, minute)
                }
                if (!tonight && target.timeInMillis <= nowMs) target.add(Calendar.DAY_OF_YEAR, 1)
                from = target.timeInMillis
                to = (target.clone() as Calendar).apply { add(Calendar.HOUR_OF_DAY, 6) }.timeInMillis
                val displayHour = if (hour % 12 == 0) 12 else hour % 12
                timeLabelFa = "بعد از ساعت $displayHour"
                timeLabelEn = "After ${if (hour > 12) hour - 12 else displayHour}${if (hour >= 12) " p.m." else " a.m."}"
            }
            tonight -> {
                val evening = (dayStart.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, 18) }
                from = evening.timeInMillis
                to = (dayStart.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
                timeLabelFa = "امشب"
                timeLabelEn = "Tonight"
            }
            today -> {
                from = dayStart.timeInMillis
                to = (dayStart.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
                timeLabelFa = "امروز"
                timeLabelEn = "Today"
            }
            tomorrow -> {
                val tomorrowStart = (dayStart.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
                from = tomorrowStart.timeInMillis
                to = (tomorrowStart.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
                timeLabelFa = "فردا"
                timeLabelEn = "Tomorrow"
            }
        }

        val topicTerms = topics.flatMap { it.keywords }.toSet()
        val freeTerms = tokenize(normalized).filter { token ->
            token !in stopWords && token !in topicTerms && token.length > 1
        }.distinct()
        return Query(
            raw = raw.trim(),
            freeTerms = freeTerms,
            topicFilters = topics,
            fromMs = from,
            toMs = to,
            liveOnly = liveOnly,
            timeLabelFa = timeLabelFa,
            timeLabelEn = timeLabelEn,
        )
    }

    fun search(
        query: Query,
        channels: List<Channel>,
        programmesByChannelKey: Map<String, List<EpgProgramme>>,
        nowMs: Long,
        qosByHost: Map<String, HostQosStats> = emptyMap(),
        maxResults: Int = 120,
        checkpoint: () -> Unit = {},
    ): List<Match> {
        if (maxResults <= 0 || channels.isEmpty() || programmesByChannelKey.isEmpty()) return emptyList()
        val results = ArrayList<Match>(minOf(maxResults, 64))
        for (channel in channels) {
            checkpoint()
            val programmes = channel.epgLookupKeys().firstNotNullOfOrNull { programmesByChannelKey[it] }
                ?: programmesByChannelKey[channel.key]
                ?: continue
            for (programme in programmes) {
                checkpoint()
                if (query.liveOnly && !programme.isLive(nowMs)) continue
                if (query.fromMs != null && programme.stopMs <= query.fromMs) continue
                if (query.toMs != null && programme.startMs >= query.toMs) continue

                val programmeText = normalize("${programme.title} ${programme.category} ${programme.description}")
                val channelText = normalize("${channel.cleanName} ${channel.name} ${channel.group}")
                val haystack = "$programmeText $channelText"
                if (query.topicFilters.isNotEmpty() && query.topicFilters.none { topic ->
                        topic.keywords.any { containsPhrase(programmeText, it) }
                    }
                ) continue
                if (query.freeTerms.any { term -> !containsPhrase(haystack, term) }) continue
                if (query.freeTerms.isEmpty() && query.topicFilters.isEmpty() && !query.liveOnly && query.fromMs == null) {
                    // A blank / stop-word-only query must not turn into an unbounded EPG dump.
                    continue
                }

                val reasonsFa = ArrayList<String>(3)
                val reasonsEn = ArrayList<String>(3)
                query.topicFilters.firstOrNull()?.let {
                    reasonsFa += "موضوع ${it.labelFa}"
                    reasonsEn += "${it.labelEn} topic"
                }
                query.timeLabelFa?.let { reasonsFa += "مناسب $it" }
                query.timeLabelEn?.let { reasonsEn += it }
                if (query.liveOnly) {
                    reasonsFa += "در حال پخش"
                    reasonsEn += "On now"
                }
                if (query.freeTerms.isNotEmpty()) {
                    reasonsFa += "مطابق جستجوی شما"
                    reasonsEn += "Matches your search"
                }
                val relevance = (query.topicFilters.size * 20) + (query.freeTerms.size * 12) +
                    (if (programme.isLive(nowMs)) 8 else 0) +
                    (if (programme.title.isNotBlank()) 1 else 0)
                results += Match(
                    channel = channel,
                    programme = programme,
                    reasonFa = reasonsFa.joinToString(" · "),
                    reasonEn = reasonsEn.joinToString(" · "),
                    relevance = relevance,
                )
            }
        }

        val ordered = results.sortedWith(
            compareByDescending<Match> { it.programme.isLive(nowMs) }
                .thenBy { if (it.programme.startMs >= nowMs) 0 else 1 }
                .thenBy { if (it.programme.startMs >= nowMs) it.programme.startMs else -it.programme.startMs }
                .thenByDescending { it.relevance },
        ).take(maxResults)

        if (ordered.size < 2) return ordered
        val groups = ProgrammeDuplicateEngine.groupBroadcasts(
            broadcasts = ordered.map { ProgrammeDuplicateEngine.Broadcast(it.channel, it.programme) },
            qosByHost = qosByHost,
            nowMs = nowMs,
        ).flatMap { group ->
            group.broadcasts.map { broadcast ->
                (broadcast.channel.key to broadcast.programme.startMs) to group
            }
        }.toMap()
        return ordered.map { match ->
            val group = groups[match.channel.key to match.programme.startMs] ?: return@map match
            match.copy(
                duplicateCount = group.broadcasts.size,
                recommendedChannel = group.best.channel,
                recommendedProgramme = group.best.programme,
            )
        }
    }

    fun normalize(raw: String): String {
        val mapped = buildString(raw.length) {
            raw.forEach { ch ->
                when (ch) {
                    in '\u06F0'..'\u06F9' -> append(('0'.code + ch.code - '\u06F0'.code).toChar())
                    in '\u0660'..'\u0669' -> append(('0'.code + ch.code - '\u0660'.code).toChar())
                    else -> append(ch)
                }
            }
        }
        return KeywordAlertMatcher.normalizeForMatch(mapped)
            .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun tokenize(value: String): List<String> =
        Regex("[\\p{L}\\p{N}]+", RegexOption.IGNORE_CASE).findAll(value).map { it.value }.toList()

    private fun containsAny(text: String, candidates: List<String>): Boolean =
        candidates.any { containsPhrase(text, normalize(it)) }

    private fun containsPhrase(haystack: String, needle: String): Boolean {
        if (needle.isBlank()) return false
        return if (needle.any { it.isWhitespace() }) {
            haystack.contains(needle)
        } else {
            Regex("(?:^|[^\\p{L}\\p{N}])${Regex.escape(needle)}(?:$|[^\\p{L}\\p{N}])")
                .containsMatchIn(haystack)
        }
    }
}

/** Matches same-title broadcasts across channels and ranks a healthier/high-quality airing. */
object ProgrammeDuplicateEngine {
    data class Broadcast(val channel: Channel, val programme: EpgProgramme)
    data class Group(val broadcasts: List<Broadcast>, val best: Broadcast)

    private const val START_TOLERANCE_MS = 20L * 60_000L

    fun normalizeTitle(title: String): String = NaturalEpgSearch.normalize(title)
        .replace(Regex("\\b(?:uhd|4k|fhd|hd|sd|live|repeat|replay)\\b", RegexOption.IGNORE_CASE), " ")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun sameProgramme(first: EpgProgramme, second: EpgProgramme): Boolean {
        val firstTitle = normalizeTitle(first.title)
        if (firstTitle.isBlank() || firstTitle != normalizeTitle(second.title)) return false
        val overlap = minOf(first.stopMs, second.stopMs) - maxOf(first.startMs, second.startMs)
        val shorterDuration = minOf(first.stopMs - first.startMs, second.stopMs - second.startMs).coerceAtLeast(1L)
        val startDistance = kotlin.math.abs(first.startMs - second.startMs)
        return startDistance <= START_TOLERANCE_MS || overlap >= shorterDuration * 0.60
    }

    fun groupBroadcasts(
        broadcasts: List<Broadcast>,
        qosByHost: Map<String, HostQosStats> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        requireCatchup: Boolean = false,
    ): List<Group> {
        val candidates = broadcasts.filter { !requireCatchup || it.channel.hasCatchup }
            .distinctBy { it.channel.key to it.programme.startMs }
        val used = HashSet<Pair<String, Long>>()
        val groups = ArrayList<Group>()
        for (seed in candidates) {
            val seedId = seed.channel.key to seed.programme.startMs
            if (!used.add(seedId)) continue
            val peers = candidates.filter { candidate ->
                val id = candidate.channel.key to candidate.programme.startMs
                id !in used && candidate.channel.key != seed.channel.key &&
                    sameProgramme(seed.programme, candidate.programme)
            }
            if (peers.isEmpty()) continue
            peers.forEach { used.add(it.channel.key to it.programme.startMs) }
            val group = listOf(seed) + peers
            val best = group.maxWithOrNull(
                compareBy<Broadcast> { broadcastScore(it, qosByHost, nowMs) }
                    .thenBy { -it.channel.sortOrder }
            ) ?: seed
            groups += Group(group, best)
        }
        return groups
    }

    fun bestBroadcast(
        target: Broadcast,
        candidates: List<Broadcast>,
        qosByHost: Map<String, HostQosStats> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        requireCatchup: Boolean = false,
    ): Group {
        val eligible = (listOf(target) + candidates)
            .filter { !requireCatchup || it.channel.hasCatchup }
            .filter { sameProgramme(target.programme, it.programme) }
            .distinctBy { it.channel.key to it.programme.startMs }
        if (eligible.isEmpty()) return Group(listOf(target), target)
        val duplicates = groupBroadcasts(eligible, qosByHost, nowMs)
            .firstOrNull { group -> group.broadcasts.size > 1 }
        if (duplicates != null) return duplicates
        val best = eligible.maxWithOrNull(
            compareBy<Broadcast> { broadcastScore(it, qosByHost, nowMs) }
                .thenBy { -it.channel.sortOrder }
        ) ?: target
        return Group(eligible, best)
    }

    private fun broadcastScore(
        broadcast: Broadcast,
        qosByHost: Map<String, HostQosStats>,
        nowMs: Long,
    ): Double {
        val channel = broadcast.channel
        val sourceScores = channel.sources.mapIndexed { index, source ->
            val host = MirrorQosRanker.extractHost(source.url)
            MirrorQosRanker.scoreHost(qosByHost[host], index, nowMs) + qualityRank(source.quality) * 3.0
        }
        val bestSource = sourceScores.maxOrNull() ?: 0.0
        return bestSource + maxOf(channel.qualityRank, channel.sources.maxOfOrNull { qualityRank(it.quality) } ?: 0) * 4.0
    }

    private fun qualityRank(raw: String): Int = when {
        raw.contains("4k", true) || raw.contains("uhd", true) -> 4
        raw.contains("fhd", true) || raw.contains("1080", true) -> 3
        raw.contains("hd", true) || raw.contains("720", true) -> 2
        raw.contains("sd", true) || raw.contains("480", true) -> 1
        else -> 0
    }
}

/** Stable episode identity also recognizes legacy per-channel DVR IDs during cancellation. */
object ScheduledProgrammeIdentity {
    private const val START_TOLERANCE_MS = 20L * 60_000L

    fun id(programme: EpgProgramme): String {
        val title = ProgrammeDuplicateEngine.normalizeTitle(programme.title)
        val titleHash = Integer.toHexString(title.hashCode())
        return "rec_${titleHash}@${programme.startMs}"
    }

    fun matches(recording: ScheduledRecording, programme: EpgProgramme): Boolean {
        return ProgrammeDuplicateEngine.normalizeTitle(recording.title) == ProgrammeDuplicateEngine.normalizeTitle(programme.title) &&
            kotlin.math.abs(recording.startMs - programme.startMs) <= START_TOLERANCE_MS
    }
}

/** Health/quality-aware choice of a source mirror for scheduled recording. */
object RecordingSourceSelector {
    fun bestIndex(
        channel: Channel,
        qosByHost: Map<String, HostQosStats>,
        nowMs: Long = System.currentTimeMillis(),
    ): Int = channel.sources.indices.maxByOrNull { index ->
        val source = channel.sources[index]
        val host = MirrorQosRanker.extractHost(source.url)
        MirrorQosRanker.scoreHost(qosByHost[host], index, nowMs) +
            sourceQualityRank(source.quality) * 4.0
    } ?: 0

    private fun sourceQualityRank(raw: String): Int = when {
        raw.contains("4k", true) || raw.contains("uhd", true) -> 4
        raw.contains("fhd", true) || raw.contains("1080", true) -> 3
        raw.contains("hd", true) || raw.contains("720", true) -> 2
        raw.contains("sd", true) || raw.contains("480", true) -> 1
        else -> 0
    }
}
