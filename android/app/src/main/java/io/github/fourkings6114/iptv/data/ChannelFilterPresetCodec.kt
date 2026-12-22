package io.github.fourkings6114.iptv.data

import org.json.JSONArray
import org.json.JSONObject

/** Bounded JSON codec shared by local preferences and settings backups. */
object ChannelFilterPresetCodec {
    const val MAX_PRESETS = 8

    fun encode(presets: List<ChannelFilterPreset>): String = toJsonArray(presets).toString()

    fun decode(raw: String?): List<ChannelFilterPreset> =
        if (raw.isNullOrBlank()) emptyList() else runCatching { decode(JSONArray(raw)) }.getOrDefault(emptyList())

    fun toJsonArray(presets: List<ChannelFilterPreset>): JSONArray = JSONArray().apply {
        presets.take(MAX_PRESETS).forEach { preset ->
            put(
                JSONObject().apply {
                    put("id", preset.id.take(64))
                    put("name", preset.name.trim().take(40))
                    put("search", preset.searchQuery.take(120))
                    putNullable("group", preset.selectedGroup)
                    putNullable("quality", preset.selectedQuality)
                    putNullable("country", preset.selectedCountry)
                    putNullable("live_topic", preset.selectedLiveTopic?.id)
                    put("only_backup", preset.onlyWithBackup)
                    put("only_epg", preset.onlyWithEpg)
                    put("only_catchup", preset.onlyWithCatchup)
                    put("hide_geo", preset.hideGeoBlocked)
                    put("sort", preset.sort.id)
                    put("view", preset.viewMode.id)
                },
            )
        }
    }

    fun decode(array: JSONArray?): List<ChannelFilterPreset> {
        if (array == null) return emptyList()
        val seenIds = HashSet<String>()
        return buildList {
            for (index in 0 until minOf(array.length(), MAX_PRESETS * 2)) {
                val json = array.optJSONObject(index) ?: continue
                val id = json.optString("id").trim().take(64)
                val name = json.optString("name").trim().take(40)
                if (id.isBlank() || name.isBlank() || !seenIds.add(id)) continue
                add(
                    ChannelFilterPreset(
                        id = id,
                        name = name,
                        searchQuery = json.optString("search").take(120),
                        selectedGroup = json.optNullableString("group")?.take(120),
                        selectedQuality = json.optNullableString("quality")?.take(24),
                        selectedCountry = json.optNullableString("country")?.take(32),
                        selectedLiveTopic = LiveTopic.entries.firstOrNull { it.id == json.optString("live_topic") },
                        onlyWithBackup = json.optBoolean("only_backup", false),
                        onlyWithEpg = json.optBoolean("only_epg", false),
                        onlyWithCatchup = json.optBoolean("only_catchup", false),
                        hideGeoBlocked = json.optBoolean("hide_geo", false),
                        sort = ChannelSort.entries.firstOrNull { it.id == json.optString("sort") } ?: ChannelSort.DEFAULT,
                        viewMode = ViewMode.entries.firstOrNull { it.id == json.optString("view") } ?: ViewMode.LIST,
                    ),
                )
                if (size >= MAX_PRESETS) break
            }
        }
    }

    private fun JSONObject.putNullable(name: String, value: String?) {
        put(name, value ?: JSONObject.NULL)
    }

    private fun JSONObject.optNullableString(name: String): String? =
        if (isNull(name)) null else optString(name).takeIf { it.isNotBlank() }
}
