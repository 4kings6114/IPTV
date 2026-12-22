package io.github.fourkings6114.iptv.ui

import io.github.fourkings6114.iptv.data.*

/** Worker-only catalog derivations. A single catalog snapshot bounds retained memory. */
internal class CatalogFilterEngine {
    private class Catalog(val source: List<Channel>) {
        val groupCounts = linkedMapOf<String, Int>()
        val countries: List<String>
        init {
            val seen = linkedSetOf<String>()
            for (channel in source) {
                groupCounts[channel.group] = (groupCounts[channel.group] ?: 0) + 1
                if (channel.country.isNotBlank()) seen.add(channel.country)
            }
            countries = seen.sorted()
        }
        private val numbers by lazy { source.sortedWith(compareBy<Channel> { it.number ?: Int.MAX_VALUE }.thenBy { it.sortOrder }) }
        private val names by lazy { source.sortedBy { it.cleanName.lowercase(java.util.Locale.ROOT) } }
        private val quality by lazy { source.sortedWith(compareByDescending<Channel> { it.qualityRank }.thenBy { it.sortOrder }) }
        fun ordered(sort: ChannelSort): List<Channel> = when (sort) {
            ChannelSort.NUMBER -> numbers
            ChannelSort.NAME_ASC -> names
            ChannelSort.QUALITY -> quality
            else -> source
        }
    }
    private var cached: Catalog? = null
    @Synchronized private fun catalog(channels: List<Channel>, checkpoint: () -> Unit): Catalog {
        checkpoint()
        return cached?.takeIf { it.source === channels } ?: Catalog(channels).also { cached = it }
    }

    fun compute(st: MainUiState, checkpoint: () -> Unit): Triple<List<Channel>, List<GroupCount>, Pair<List<String>, List<String>>> {
        val catalog = catalog(st.allChannels, checkpoint)
        val all = catalog.ordered(st.settings.sort)
        val hidden = st.settings.hiddenGroups
        val groupCountsAll = catalog.groupCounts
        val countries = catalog.countries
        val visibleGroups = groupCountsAll.entries.filter { it.key !in hidden }
            .map { GroupCount(it.key, it.value) }

        val q = st.searchQuery.trim()
        val search = ChannelSearch.prepare(q)
        val watchCounts = if (st.settings.sort == ChannelSort.MOST_WATCHED) {
            st.history.associate { it.channelKey to it.watchCount }
        } else {
            emptyMap()
        }

        val topicBase = if (st.selectedLiveTopic != null) {
            LiveNowFilter.filterChannels(st.allChannels, st.nowNext, st.selectedLiveTopic, limit = 500)
                .mapTo(HashSet()) { it.first.key }
        } else {
            null
        }
        val filtered = all.filter { ch ->
            checkpoint()
            if (ch.group in hidden) return@filter false
            val ov = st.channelOverrides[ch.key]
            if (ov?.hidden == true) return@filter false
            if (st.settings.kidsMode && !st.parentalUnlocked && !ParentalLock.isChannelKidsFriendly(ch)) {
                return@filter false
            }
            if (st.settings.hideGeoBlocked && st.channelHealth[ch.key]?.status == ProbeStatus.GEO_BLOCKED) {
                return@filter false
            }
            if (topicBase != null && ch.key !in topicBase) return@filter false
            if (st.selectedGroup != null && ch.group != st.selectedGroup) return@filter false
            if (st.selectedQuality != null && !ch.quality.equals(st.selectedQuality, ignoreCase = true)) {
                return@filter false
            }
            if (st.selectedCountry != null && !ch.country.equals(st.selectedCountry, ignoreCase = true)) {
                return@filter false
            }
            if (st.onlyWithBackup && !ch.hasBackup) return@filter false
            if (st.onlyWithCatchup && !ch.hasCatchup) return@filter false
            if (st.settings.onlyWithEpg && st.nowNextFor(ch)?.now == null) return@filter false
            if (q.isNotEmpty()) {
                val nn = st.nowNextFor(ch)
                val custom = ov?.customName?.lowercase().orEmpty()
                search.matches(
                    ch.cleanName, custom, ch.name, ch.group, GroupNames.display(ch.group, st.settings.language), ch.country,
                    ch.number?.toString().orEmpty(), nn?.now?.title.orEmpty(),
                )
            } else {
                true
            }
        }

        val sorted = when (st.settings.sort) {
            ChannelSort.DEFAULT -> filtered
            ChannelSort.NUMBER -> filtered
            ChannelSort.NAME_ASC -> filtered
            ChannelSort.MOST_WATCHED -> filtered.sortedWith(
                compareByDescending<Channel> { watchCounts[it.key] ?: 0 }.thenBy { it.sortOrder }
            )
            ChannelSort.QUALITY -> filtered
        }

        return Triple(sorted, visibleGroups, Pair(groupCountsAll.keys.toList(), countries))
    }
}
