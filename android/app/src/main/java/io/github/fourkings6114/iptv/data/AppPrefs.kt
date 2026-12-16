package io.github.fourkings6114.iptv.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppPrefs(context: Context) {
    private val appContext = context.applicationContext
    private val legacyPrefs: SharedPreferences =
        appContext.getSharedPreferences(LEGACY_PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val settingsPrefs: SharedPreferences =
        appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private var activePrefs: SharedPreferences = legacyPrefs
    private val prefs: SharedPreferences get() = activePrefs
    private val secrets = SecureCredentialStore(appContext)

    init {
        // Keep the old mixed file out of future Auto Backup, even if Keystore migration fails.
        activePrefs = if (
            LegacySettingsMigrator.migrate(
                legacyPreferences = legacyPrefs,
                targetPreferences = settingsPrefs,
                secretKeys = LEGACY_SECRET_KEYS,
                completionMarker = KEY_SETTINGS_MIGRATED,
            )
        ) {
            settingsPrefs
        } else {
            legacyPrefs
        }
    }

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<UserSettings> = _settings.asStateFlow()

    val current: UserSettings get() = _settings.value

    private fun loadWebDavUrl(): String = loadSecretWithLegacyMigration(KEY_WEBDAV_URL)
    private fun loadWebDavUser(): String = loadSecretWithLegacyMigration(KEY_WEBDAV_USER)
    private fun loadWebDavPassword(): String = loadSecretWithLegacyMigration(KEY_WEBDAV_PASS)

    /** Provider credentials are kept in Android Keystore-backed storage, never in source metadata. */
    fun getProviderCredentials(sourceId: String): ProviderCredentials {
        val key = providerCredentialKey(sourceId) ?: return ProviderCredentials()
        val raw = secrets.getSecret(key)
        if (raw.isBlank()) return ProviderCredentials()
        return runCatching {
            val obj = org.json.JSONObject(raw)
            ProviderCredentials(
                username = obj.optString("username", "").take(512),
                password = obj.optString("password", "").take(512),
                macAddress = obj.optString("mac_address", "").take(32),
            )
        }.getOrDefault(ProviderCredentials())
    }

    fun putProviderCredentials(sourceId: String, credentials: ProviderCredentials): Boolean {
        val key = providerCredentialKey(sourceId) ?: return false
        val fields = listOf(credentials.username, credentials.password, credentials.macAddress)
        if (fields.any { it.length > 512 || it.any { ch -> ch.code < 32 || ch.code == 127 } }) return false
        if (fields.all(String::isBlank)) return secrets.putSecret(key, "")
        val json = org.json.JSONObject().apply {
            put("username", credentials.username)
            put("password", credentials.password)
            put("mac_address", credentials.macAddress)
        }.toString()
        return secrets.putSecret(key, json)
    }

    fun clearProviderCredentials(sourceId: String) {
        providerCredentialKey(sourceId)?.let { secrets.putSecret(it, "") }
    }

    private fun providerCredentialKey(sourceId: String): String? =
        sourceId.trim().takeIf { it.matches(Regex("^[a-z0-9_-]{3,32}$")) }
            ?.let { "${KEY_PROVIDER_CREDENTIAL_PREFIX}$it" }

    /** Legacy data stays in a non-backed-up file unless its Keystore write is confirmed. */
    private fun loadSecretWithLegacyMigration(key: String): String {
        val legacyPlain = legacyPrefs.getString(key, "").orEmpty()
        if (legacyPlain.isNotEmpty()) {
            if (secrets.putSecret(key, legacyPlain)) {
                removeLegacySecret(key)
            }
            return legacyPlain
        }
        return secrets.getSecret(key)
    }

    private fun removeLegacySecret(key: String): Boolean =
        runCatching { legacyPrefs.edit().remove(key).commit() }.getOrDefault(false)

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
        hiddenGroups = GroupNames.canonicalSet(prefs.getStringSet(KEY_HIDDEN_GROUPS, emptySet())?.toSet() ?: emptySet()),
        lastBrightness = prefs.getFloat(KEY_BRIGHTNESS, -1f),
        multiViewKeys = (prefs.getString(KEY_MV_KEYS, "") ?: "")
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(4),
        multiViewLayout = prefs.getInt(KEY_MV_LAYOUT, 2).let { if (it == 4) 4 else 2 },
        hideGeoBlocked = prefs.getBoolean(KEY_HIDE_GEO, false),
        dvrMaxMinutes = prefs.getInt(KEY_DVR_MAX_MIN, 120).coerceIn(15, MAX_DVR_MINUTES),
        dvrMaxSizeMb = prefs.getInt(KEY_DVR_MAX_MB, 2048).coerceIn(256, 8192),
        parentalEnabled = prefs.getBoolean(KEY_PARENTAL_ON, false),
        parentalPinHash = loadSecretWithLegacyMigration(KEY_PARENTAL_HASH),
        parentalPinSalt = loadSecretWithLegacyMigration(KEY_PARENTAL_SALT),
        lockedGroups = GroupNames.canonicalSet(prefs.getStringSet(KEY_LOCKED_GROUPS, emptySet())?.toSet() ?: emptySet()),
        kidsMode = prefs.getBoolean(KEY_KIDS_MODE, false),
        autoCheckUpdates = prefs.getBoolean(KEY_AUTO_UPD, false),
        lastUpdateCheckMs = prefs.getLong(KEY_LAST_UPD_MS, 0L),
        availableUpdateTag = prefs.getString(KEY_AVAIL_UPD_TAG, "") ?: "",
        lastNotifiedUpdateTag = prefs.getString(KEY_NOTIFIED_UPD_TAG, "") ?: "",
        activeProfileId = prefs.getString(KEY_ACTIVE_PROFILE, UserProfile.DEFAULT_ID)
            ?.ifBlank { UserProfile.DEFAULT_ID } ?: UserProfile.DEFAULT_ID,
        timeshiftMode = TimeshiftMode.fromId(prefs.getString(KEY_TIMESHIFT_MODE, TimeshiftMode.RAM.id)),
        timeshiftMaxMb = prefs.getInt(KEY_TIMESHIFT_MAX_MB, 512).coerceIn(128, 2048),
        dvrFolder = DvrStorageFolder.fromId(prefs.getString(KEY_DVR_FOLDER, DvrStorageFolder.MOVIES_4KINGS.id)),
        webdavUrl = loadWebDavUrl(),
        webdavUser = loadWebDavUser(),
        webdavPass = loadWebDavPassword(),
        webdavLastSyncMs = prefs.getLong(KEY_WEBDAV_LAST_SYNC, 0L),
        dscpVideoPriority = prefs.getBoolean(KEY_DSCP_VIDEO, true),
        wifiPerfLock = prefs.getBoolean(KEY_WIFI_PERF_LOCK, false),
        pauseBgDuringPlayback = prefs.getBoolean(KEY_PAUSE_BG_PLAYBACK, true),
        preferIpv4 = prefs.getBoolean(KEY_PREFER_IPV4, false),
        maxStreamQuality = MaxStreamQuality.fromId(prefs.getString(KEY_MAX_QUALITY, MaxStreamQuality.AUTO.id)),
        smartMirrorQos = prefs.getBoolean(KEY_SMART_MIRROR_QOS, true),
        subtitleSize = SubtitleSizePreset.fromId(prefs.getString(KEY_SUBTITLE_SIZE, SubtitleSizePreset.NORMAL.id)),
        subtitleStyle = SubtitleStylePreset.fromId(prefs.getString(KEY_SUBTITLE_STYLE, SubtitleStylePreset.DARK_BOX.id)),
        autoFrameRate = prefs.getBoolean(KEY_AUTO_FRAME_RATE, true),
        preferredAudioLang = (prefs.getString(KEY_PREF_AUDIO_LANG, "") ?: "").trim().lowercase().take(12),
        preferredSubtitleLang = (prefs.getString(KEY_PREF_SUB_LANG, "off") ?: "off").trim().lowercase().take(12),
        subtitleDelayMs = prefs.getInt(KEY_SUB_DELAY_MS, 0).coerceIn(0, 5_000),
        appFontScale = AppFontScale.fromId(prefs.getString(KEY_APP_FONT_SCALE, AppFontScale.NORMAL.id)),
        inlinePlayerEnabled = prefs.getBoolean(KEY_INLINE_PLAYER, true),
        batterySaver = prefs.getBoolean(KEY_BATTERY_SAVER, false),
        smartWeakNetworkMode = prefs.getBoolean(KEY_SMART_WEAK_NET, true),
        autoAudioOnlyOnUltraWeak = prefs.getBoolean(KEY_AUTO_AUDIO_ONLY_WEAK, false),
        mobileDataSaver = prefs.getBoolean(KEY_MOBILE_DATA_SAVER, false),
    )

    /** Updates regular settings while preserving the existing Unit-returning API. */
    @Synchronized
    fun update(transform: (UserSettings) -> UserSettings) {
        updateInternal(transform)
    }

    /** Updates settings that may change Keystore-backed values; false means no state was applied. */
    @Synchronized
    fun updateSecure(transform: (UserSettings) -> UserSettings): Boolean = updateInternal(transform)

    private fun updateInternal(transform: (UserSettings) -> UserSettings): Boolean {
        val prev = _settings.value
        val changed = transform(prev)
        val next = changed.copy(
            hiddenGroups = GroupNames.canonicalSet(changed.hiddenGroups),
            lockedGroups = GroupNames.canonicalSet(changed.lockedGroups),
        )
        if (next == prev) return true

        // Persist secrets first. If a Keystore write fails, keep the old settings active instead of
        // silently reporting that a new PIN/password was saved. Roll back earlier writes best-effort.
        val secretChanges = buildList {
            if (next.parentalPinHash != prev.parentalPinHash) {
                add(Triple(KEY_PARENTAL_HASH, prev.parentalPinHash, next.parentalPinHash))
            }
            if (next.parentalPinSalt != prev.parentalPinSalt) {
                add(Triple(KEY_PARENTAL_SALT, prev.parentalPinSalt, next.parentalPinSalt))
            }
            if (next.webdavUrl != prev.webdavUrl) {
                add(Triple(KEY_WEBDAV_URL, prev.webdavUrl, next.webdavUrl))
            }
            if (next.webdavUser != prev.webdavUser) {
                add(Triple(KEY_WEBDAV_USER, prev.webdavUser, next.webdavUser))
            }
            if (next.webdavPass != prev.webdavPass) {
                add(Triple(KEY_WEBDAV_PASS, prev.webdavPass, next.webdavPass))
            }
        }
        val appliedSecrets = mutableListOf<Pair<String, String>>()
        for ((key, previousValue, nextValue) in secretChanges) {
            if (!secrets.putSecret(key, nextValue)) {
                appliedSecrets.asReversed().forEach { (rollbackKey, rollbackValue) ->
                    secrets.putSecret(rollbackKey, rollbackValue)
                }
                return false
            }
            appliedSecrets += key to previousValue
        }
        if (secretChanges.isNotEmpty()) {
            val editor = legacyPrefs.edit()
            secretChanges.forEach { (key, _, _) -> editor.remove(key) }
            if (!runCatching { editor.commit() }.getOrDefault(false)) {
                appliedSecrets.asReversed().forEach { (rollbackKey, rollbackValue) ->
                    secrets.putSecret(rollbackKey, rollbackValue)
                }
                return false
            }
        }

        _settings.value = next
        prefs.edit {
            putString(KEY_LANG, next.language.code)
            putString(KEY_ACCENT, next.accent.id)
            putString(KEY_PACK, next.activePackId)
            putString(KEY_VIEW_MODE, next.viewMode.id)
            putString(KEY_SORT, next.sort.id)
            putBoolean(KEY_AUTO_FAILOVER, next.autoFailover)
            putString(KEY_FFMPEG_MODE, next.ffmpegMode.id)
            putString(KEY_BUFFER, next.bufferPreset.id)
            putString(KEY_ASPECT, next.defaultAspect.id)
            putBoolean(KEY_BG_AUDIO, next.backgroundAudio)
            putBoolean(KEY_SHOW_CHNO, next.showChannelNumbers)
            putBoolean(KEY_CODEC_HUD, next.showCodecHud)
            putBoolean(KEY_ONLY_EPG, next.onlyWithEpg)
            putInt(KEY_REFRESH_HOURS, next.autoRefreshHours)
            putInt(KEY_EPG_OFFSET, next.epgOffsetMinutes)
            putStringSet(KEY_HIDDEN_GROUPS, next.hiddenGroups)
            putFloat(KEY_BRIGHTNESS, next.lastBrightness)
            putString(KEY_MV_KEYS, next.multiViewKeys.take(4).joinToString("\n"))
            putInt(KEY_MV_LAYOUT, if (next.multiViewLayout == 4) 4 else 2)
            putBoolean(KEY_HIDE_GEO, next.hideGeoBlocked)
            putInt(KEY_DVR_MAX_MIN, next.dvrMaxMinutes.coerceIn(15, MAX_DVR_MINUTES))
            putInt(KEY_DVR_MAX_MB, next.dvrMaxSizeMb)
            putBoolean(KEY_PARENTAL_ON, next.parentalEnabled)
            // Remove any stale copies from the active preferences only after secure writes succeeded.
            if (next.parentalPinHash != prev.parentalPinHash) remove(KEY_PARENTAL_HASH)
            if (next.parentalPinSalt != prev.parentalPinSalt) remove(KEY_PARENTAL_SALT)
            putStringSet(KEY_LOCKED_GROUPS, next.lockedGroups)
            putBoolean(KEY_KIDS_MODE, next.kidsMode)
            putBoolean(KEY_AUTO_UPD, next.autoCheckUpdates)
            putLong(KEY_LAST_UPD_MS, next.lastUpdateCheckMs)
            putString(KEY_AVAIL_UPD_TAG, next.availableUpdateTag)
            putString(KEY_NOTIFIED_UPD_TAG, next.lastNotifiedUpdateTag)
            putString(KEY_ACTIVE_PROFILE, next.activeProfileId.ifBlank { UserProfile.DEFAULT_ID })
            putString(KEY_TIMESHIFT_MODE, next.timeshiftMode.id)
            putInt(KEY_TIMESHIFT_MAX_MB, next.timeshiftMaxMb.coerceIn(128, 2048))
            putString(KEY_DVR_FOLDER, next.dvrFolder.id)
            if (next.webdavUrl != prev.webdavUrl) remove(KEY_WEBDAV_URL)
            if (next.webdavUser != prev.webdavUser) remove(KEY_WEBDAV_USER)
            if (next.webdavPass != prev.webdavPass) remove(KEY_WEBDAV_PASS)
            putLong(KEY_WEBDAV_LAST_SYNC, next.webdavLastSyncMs)
            putBoolean(KEY_DSCP_VIDEO, next.dscpVideoPriority)
            putBoolean(KEY_WIFI_PERF_LOCK, next.wifiPerfLock)
            putBoolean(KEY_PAUSE_BG_PLAYBACK, next.pauseBgDuringPlayback)
            putBoolean(KEY_PREFER_IPV4, next.preferIpv4)
            putString(KEY_MAX_QUALITY, next.maxStreamQuality.id)
            putBoolean(KEY_SMART_MIRROR_QOS, next.smartMirrorQos)
            putString(KEY_SUBTITLE_SIZE, next.subtitleSize.id)
            putString(KEY_SUBTITLE_STYLE, next.subtitleStyle.id)
            putBoolean(KEY_AUTO_FRAME_RATE, next.autoFrameRate)
            putString(KEY_PREF_AUDIO_LANG, next.preferredAudioLang.trim().lowercase().take(12))
            putString(KEY_PREF_SUB_LANG, next.preferredSubtitleLang.trim().lowercase().take(12))
            putInt(KEY_SUB_DELAY_MS, next.subtitleDelayMs.coerceIn(0, 5_000))
            putString(KEY_APP_FONT_SCALE, next.appFontScale.id)
            putBoolean(KEY_INLINE_PLAYER, next.inlinePlayerEnabled)
            putBoolean(KEY_BATTERY_SAVER, next.batterySaver)
            putBoolean(KEY_SMART_WEAK_NET, next.smartWeakNetworkMode)
            putBoolean(KEY_AUTO_AUDIO_ONLY_WEAK, next.autoAudioOnlyOnUltraWeak)
            putBoolean(KEY_MOBILE_DATA_SAVER, next.mobileDataSaver)
            remove(KEY_NOTIF_PERM_ASKED)
        }
        return true
    }

    companion object {
        /** Stays comfortably below Android 15/16's 6-hour `dataSync` foreground service limit. */
        const val MAX_DVR_MINUTES = 330
        const val PREFERENCES_NAME = "fourkings_settings"
        private const val LEGACY_PREFERENCES_NAME = "fourkings_prefs"
        private const val KEY_SETTINGS_MIGRATED = "_legacy_settings_migrated_v1"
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
        private const val KEY_HIDE_GEO = "hide_geo_blocked"
        private const val KEY_DVR_MAX_MIN = "dvr_max_minutes"
        private const val KEY_DVR_MAX_MB = "dvr_max_size_mb"
        private const val KEY_PARENTAL_ON = "parental_enabled"
        private const val KEY_PARENTAL_HASH = "parental_pin_hash"
        private const val KEY_PARENTAL_SALT = "parental_pin_salt"
        private const val KEY_LOCKED_GROUPS = "locked_groups"
        private const val KEY_KIDS_MODE = "kids_mode"
        private const val KEY_AUTO_UPD = "auto_check_updates"
        private const val KEY_LAST_UPD_MS = "last_update_check_ms"
        private const val KEY_AVAIL_UPD_TAG = "available_update_tag"
        private const val KEY_NOTIFIED_UPD_TAG = "last_notified_update_tag"
        private const val KEY_ACTIVE_PROFILE = "active_profile_id"
        private const val KEY_TIMESHIFT_MODE = "timeshift_mode"
        private const val KEY_TIMESHIFT_MAX_MB = "timeshift_max_mb"
        private const val KEY_DVR_FOLDER = "dvr_storage_folder"
        private const val KEY_WEBDAV_URL = "webdav_url"
        private const val KEY_WEBDAV_USER = "webdav_user"
        private const val KEY_WEBDAV_PASS = "webdav_pass"
        private const val KEY_WEBDAV_LAST_SYNC = "webdav_last_sync_ms"
        private const val KEY_PROVIDER_CREDENTIAL_PREFIX = "provider_credentials_v1_"
        private const val KEY_DSCP_VIDEO = "dscp_video_priority"
        private const val KEY_WIFI_PERF_LOCK = "wifi_perf_lock"
        private const val KEY_PAUSE_BG_PLAYBACK = "pause_bg_during_playback"
        private const val KEY_PREFER_IPV4 = "prefer_ipv4"
        private const val KEY_MAX_QUALITY = "max_stream_quality"
        private const val KEY_SMART_MIRROR_QOS = "smart_mirror_qos"
        private const val KEY_SUBTITLE_SIZE = "subtitle_size"
        private const val KEY_SUBTITLE_STYLE = "subtitle_style"
        private const val KEY_AUTO_FRAME_RATE = "auto_frame_rate"
        private const val KEY_PREF_AUDIO_LANG = "preferred_audio_lang"
        private const val KEY_PREF_SUB_LANG = "preferred_subtitle_lang"
        private const val KEY_SUB_DELAY_MS = "subtitle_delay_ms"
        private const val KEY_APP_FONT_SCALE = "app_font_scale"
        private const val KEY_INLINE_PLAYER = "inline_player_enabled"
        private const val KEY_BATTERY_SAVER = "battery_saver"
        private const val KEY_SMART_WEAK_NET = "smart_weak_network_mode"
        private const val KEY_AUTO_AUDIO_ONLY_WEAK = "auto_audio_only_ultra_weak"
        private const val KEY_MOBILE_DATA_SAVER = "mobile_data_saver"
        private const val KEY_NOTIF_PERM_ASKED = "notif_permission_asked" // removed legacy launch-prompt gate
        private val LEGACY_SECRET_KEYS = setOf(
            KEY_PARENTAL_HASH,
            KEY_PARENTAL_SALT,
            KEY_WEBDAV_URL,
            KEY_WEBDAV_USER,
            KEY_WEBDAV_PASS,
        )
    }
}
