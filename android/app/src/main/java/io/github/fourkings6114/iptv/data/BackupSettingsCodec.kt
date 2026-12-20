package io.github.fourkings6114.iptv.data

import org.json.JSONObject

/** Deliberate allowlist: never restore credentials, parental locks, permissions or device paths. */
object BackupSettingsCodec {
    fun encode(s: UserSettings): JSONObject = JSONObject().apply {
        put("language", s.language.code)
        put("accent", s.accent.id)
        put("font_scale", s.appFontScale.id)
        put("buffer", s.bufferPreset.id)
        put("quality", s.maxStreamQuality.id)
        put("view", s.viewMode.id)
        put("sort", s.sort.id)
        put("channel_filter_presets", ChannelFilterPresetCodec.toJsonArray(s.savedChannelFilterPresets))
        put("smart_weak_network", s.smartWeakNetworkMode)
        put("battery_saver", s.batterySaver)
        put("mobile_data_saver", s.mobileDataSaver)
        put("auto_failover", s.autoFailover)
        put("auto_audio_only_weak", s.autoAudioOnlyOnUltraWeak)
    }

    fun decode(obj: JSONObject?, current: UserSettings): UserSettings {
        if (obj == null) return current
        return current.copy(
            language = AppLanguage.entries.firstOrNull { it.code == obj.optString("language") } ?: current.language,
            accent = AccentPreset.entries.firstOrNull { it.id == obj.optString("accent") } ?: current.accent,
            appFontScale = AppFontScale.entries.firstOrNull { it.id == obj.optString("font_scale") } ?: current.appFontScale,
            bufferPreset = BufferPreset.entries.firstOrNull { it.id == obj.optString("buffer") } ?: current.bufferPreset,
            maxStreamQuality = MaxStreamQuality.entries.firstOrNull { it.id == obj.optString("quality") } ?: current.maxStreamQuality,
            viewMode = ViewMode.entries.firstOrNull { it.id == obj.optString("view") } ?: current.viewMode,
            sort = ChannelSort.entries.firstOrNull { it.id == obj.optString("sort") } ?: current.sort,
            savedChannelFilterPresets = if (obj.has("channel_filter_presets")) {
                ChannelFilterPresetCodec.decode(obj.optJSONArray("channel_filter_presets"))
            } else {
                current.savedChannelFilterPresets
            },
            smartWeakNetworkMode = obj.opt("smart_weak_network") as? Boolean ?: current.smartWeakNetworkMode,
            batterySaver = obj.opt("battery_saver") as? Boolean ?: current.batterySaver,
            mobileDataSaver = obj.opt("mobile_data_saver") as? Boolean ?: current.mobileDataSaver,
            autoFailover = obj.opt("auto_failover") as? Boolean ?: current.autoFailover,
            autoAudioOnlyOnUltraWeak = obj.opt("auto_audio_only_weak") as? Boolean ?: current.autoAudioOnlyOnUltraWeak,
        )
    }
}
