package io.github.fourkings6114.iptv.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("fourkings_prefs", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<UserSettings> = _settings.asStateFlow()

    val current: UserSettings get() = _settings.value

    private fun read(): UserSettings = UserSettings(
        language = AppLanguage.fromCode(prefs.getString(KEY_LANG, "fa")),
        accent = AccentPreset.fromId(prefs.getString(KEY_ACCENT, AccentPreset.SAPPHIRE.id)),
        activePackId = prefs.getString(KEY_PACK, "full") ?: "full",
        viewMode = ViewMode.fromId(prefs.getString(KEY_VIEW_MODE, ViewMode.LIST.id)),
        sort = ChannelSort.fromId(prefs.getString(KEY_SORT, ChannelSort.DEFAULT.id)),
        autoFailover = prefs.getBoolean(KEY_AUTO_FAILOVER, true),
        ffmpegMode = FfmpegMode.fromId(prefs.getString(KEY_FFMPEG_MODE, FfmpegMode.AUTO.id)),
        bufferPreset = BufferPreset.fromId(prefs.getString(KEY_BUFFER, BufferPreset.BALANCED.id)),
        defaultAspect = AspectMode.fromId(prefs.getString(KEY_ASPECT, AspectMode.FIT.id)),
        backgroundAudio = prefs.getBoolean(KEY_BG_AUDIO, false),
        showChannelNumbers = prefs.getBoolean(KEY_SHOW_CHNO, true),
        showCodecHud = prefs.getBoolean(KEY_CODEC_HUD, false),
        onlyWithEpg = prefs.getBoolean(KEY_ONLY_EPG, false),
        autoRefreshHours = prefs.getInt(KEY_REFRESH_HOURS, 12),
        epgOffsetMinutes = prefs.getInt(KEY_EPG_OFFSET, 0),
        hiddenGroups = prefs.getStringSet(KEY_HIDDEN_GROUPS, emptySet())?.toSet() ?: emptySet(),
        lastBrightness = prefs.getFloat(KEY_BRIGHTNESS, -1f),
        multiViewKeys = (prefs.getString(KEY_MV_KEYS, "") ?: "")
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(4),
        multiViewLayout = prefs.getInt(KEY_MV_LAYOUT, 2).let { if (it == 4) 4 else 2 },
    )

    fun update(transform: (UserSettings) -> UserSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putString(KEY_LANG, next.language.code)
            .putString(KEY_ACCENT, next.accent.id)
            .putString(KEY_PACK, next.activePackId)
            .putString(KEY_VIEW_MODE, next.viewMode.id)
            .putString(KEY_SORT, next.sort.id)
            .putBoolean(KEY_AUTO_FAILOVER, next.autoFailover)
            .putString(KEY_FFMPEG_MODE, next.ffmpegMode.id)
            .putString(KEY_BUFFER, next.bufferPreset.id)
            .putString(KEY_ASPECT, next.defaultAspect.id)
            .putBoolean(KEY_BG_AUDIO, next.backgroundAudio)
            .putBoolean(KEY_SHOW_CHNO, next.showChannelNumbers)
            .putBoolean(KEY_CODEC_HUD, next.showCodecHud)
            .putBoolean(KEY_ONLY_EPG, next.onlyWithEpg)
            .putInt(KEY_REFRESH_HOURS, next.autoRefreshHours)
            .putInt(KEY_EPG_OFFSET, next.epgOffsetMinutes)
            .putStringSet(KEY_HIDDEN_GROUPS, next.hiddenGroups)
            .putFloat(KEY_BRIGHTNESS, next.lastBrightness)
            .putString(KEY_MV_KEYS, next.multiViewKeys.take(4).joinToString("\n"))
            .putInt(KEY_MV_LAYOUT, if (next.multiViewLayout == 4) 4 else 2)
            .apply()
    }

    companion object {
        private const val KEY_LANG = "language"
        private const val KEY_ACCENT = "accent"
        private const val KEY_PACK = "active_pack"
        private const val KEY_VIEW_MODE = "view_mode"
        private const val KEY_SORT = "channel_sort"
        private const val KEY_AUTO_FAILOVER = "auto_failover"
        private const val KEY_FFMPEG_MODE = "ffmpeg_mode"
        private const val KEY_BUFFER = "buffer_preset"
        private const val KEY_ASPECT = "default_aspect"
        private const val KEY_BG_AUDIO = "bg_audio"
        private const val KEY_SHOW_CHNO = "show_chno"
        private const val KEY_CODEC_HUD = "codec_hud"
        private const val KEY_ONLY_EPG = "only_with_epg"
        private const val KEY_REFRESH_HOURS = "refresh_hours"
        private const val KEY_EPG_OFFSET = "epg_offset_min"
        private const val KEY_HIDDEN_GROUPS = "hidden_groups"
        private const val KEY_BRIGHTNESS = "last_brightness"
        private const val KEY_MV_KEYS = "multiview_keys"
        private const val KEY_MV_LAYOUT = "multiview_layout"
    }
}
