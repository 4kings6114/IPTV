package io.github.fourkings6114.iptv.ui

import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.LiveTopic
import io.github.fourkings6114.iptv.data.ParentalLock
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class ChannelRecommendation(
    val channel: Channel,
    val programme: EpgProgramme,
    val reasonFa: String,
    val reasonEn: String,
    val score: Int,
)

/** Scores locally from watch history, favorites, time of day, and current programme topics. */
internal object RecommendationEngine {
    private val morningTopics = setOf(LiveTopic.NEWS, LiveTopic.KIDS, LiveTopic.MUSIC)
    private val middayTopics = setOf(LiveTopic.NEWS, LiveTopic.DOC, LiveTopic.KIDS)
    private val afternoonTopics = setOf(LiveTopic.SPORTS, LiveTopic.KIDS, LiveTopic.MUSIC)
    private val eveningTopics = setOf(LiveTopic.MOVIES, LiveTopic.SPORTS, LiveTopic.NEWS)
    private val lateNightTopics = setOf(LiveTopic.MOVIES, LiveTopic.DOC, LiveTopic.MUSIC)

    fun recommend(
        state: MainUiState,
        limit: Int = 8,
        checkpoint: () -> Unit = {},
        timeZone: TimeZone = TimeZone.getDefault(),
    ): List<ChannelRecommendation> {
        if (limit <= 0 || (state.favorites.isEmpty() && state.history.isEmpty())) return emptyList()
        val watchedByKey = state.history.groupBy { it.channelKey }
            .mapValues { (_, entries) -> entries.maxByOrNull { it.lastWatchedMs } }
        val preferredTopics = HashMap<LiveTopic, Int>()

        for (channel in state.allChannels) {
            checkpoint()
            val watched = watchedByKey[channel.key]
            val isFavorite = channel.key in state.favorites
            if (!isFavorite && watched == null) continue
            val seedProgramme = state.nowNextFor(channel)?.let { it.now ?: it.next }
            val seedTopics = LiveTopic.entries.filter { it.matches(channel, seedProgramme) }
            val weight = (if (isFavorite) 2 else 1) + (watched?.watchCount?.coerceIn(0, 8) ?: 0) / 3
            seedTopics.forEach { topic -> preferredTopics[topic] = (preferredTopics[topic] ?: 0) + weight }
        }

        val hour = Calendar.getInstance(timeZone, Locale.ROOT).apply { timeInMillis = state.nowMs }
            .get(Calendar.HOUR_OF_DAY)
        val daypartTopics = when (hour) {
            in 5..9 -> morningTopics
            in 10..14 -> middayTopics
            in 15..18 -> afternoonTopics
            in 19..22 -> eveningTopics
            else -> lateNightTopics
        }
        val daypartFa = when (hour) {
            in 5..9 -> "مناسب تماشای صبح"
            in 10..14 -> "مناسب تماشای روز"
            in 15..18 -> "مناسب بعدازظهر"
            in 19..22 -> "مناسب تماشای شب"
            else -> "مناسب آخر شب"
        }
        val daypartEn = when (hour) {
            in 5..9 -> "Good for a morning watch"
            in 10..14 -> "Fits daytime viewing"
            in 15..18 -> "Good for the afternoon"
            in 19..22 -> "A good evening pick"
            else -> "A good late-night pick"
        }

        return state.allChannels.mapNotNull { channel ->
            checkpoint()
            if (channel.group in state.settings.hiddenGroups || state.channelOverrides[channel.key]?.hidden == true) {
                return@mapNotNull null
            }
            if (state.settings.kidsMode && !state.parentalUnlocked && !ParentalLock.isChannelKidsFriendly(channel)) {
                return@mapNotNull null
            }
            if (state.isChannelLocked(channel)) return@mapNotNull null
            val programme = state.nowNextFor(channel)?.now ?: return@mapNotNull null
            if (!programme.isLive(state.nowMs)) return@mapNotNull null
            val watched = watchedByKey[channel.key]
            val isFavorite = channel.key in state.favorites

            val candidateTopics = LiveTopic.entries.filter { it.matches(channel, programme) }.toSet()
            val topicInterest = candidateTopics.maxOfOrNull { preferredTopics[it] ?: 0 } ?: 0
            if (!isFavorite && watched == null && topicInterest == 0) return@mapNotNull null
            val timeMatch = candidateTopics.any { it in daypartTopics }
            val recencyBonus = watched?.let {
                when ((state.nowMs - it.lastWatchedMs).coerceAtLeast(0L)) {
                    in 0L..86_400_000L -> 20
                    in 86_400_001L..604_800_000L -> 10
                    else -> 0
                }
            } ?: 0
            val score = (if (isFavorite) 1_000 else 0) +
                (watched?.watchCount?.coerceIn(0, 20) ?: 0) * 5 + recencyBonus +
                topicInterest * 14 + (if (timeMatch) 10 else 0) +
                (if (programme.title.isNotBlank()) 1 else 0)

            val reasonsFa = ArrayList<String>(4)
            val reasonsEn = ArrayList<String>(4)
            if (isFavorite) {
                reasonsFa += "شبکهٔ محبوب شما"
                reasonsEn += "Your favorite channel"
            }
            if (watched != null) {
                reasonsFa += "بر اساس تماشای اخیر شما"
                reasonsEn += "Based on your recent viewing"
            }
            if (topicInterest > 0) {
                reasonsFa += "هم‌موضوع با برنامه‌های موردعلاقه"
                reasonsEn += "Matches topics you watch"
            }
            if (timeMatch) {
                reasonsFa += daypartFa
                reasonsEn += daypartEn
            }
            if (reasonsFa.isEmpty()) {
                reasonsFa += "برنامهٔ زندهٔ پیشنهادی"
                reasonsEn += "Live programme pick"
            }
            ChannelRecommendation(
                channel = channel,
                programme = programme,
                reasonFa = reasonsFa.distinct().joinToString(" · "),
                reasonEn = reasonsEn.distinct().joinToString(" · "),
                score = score,
            )
        }
            .sortedWith(compareByDescending<ChannelRecommendation> { it.score }
                .thenBy { it.programme.startMs }
                .thenBy { it.channel.number ?: Int.MAX_VALUE })
            .take(limit)
    }
}
