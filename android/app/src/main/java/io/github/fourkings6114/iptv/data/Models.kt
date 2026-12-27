package io.github.fourkings6114.iptv.data

import androidx.compose.runtime.Immutable

enum class AppLanguage(val code: String, val isRtl: Boolean) {
    FA("fa", true),
    EN("en", false);

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: FA
    }
}

enum class AccentPreset(
    val id: String,
    val labelFa: String,
    val labelEn: String,
    val primaryHex: Long,
    val secondaryHex: Long,
    val watchStartHex: Long,
    val watchEndHex: Long,
) {
    SAPPHIRE("sapphire", "یاقوتی آبی", "Sapphire", 0xFF38BDF8, 0xFF818CF8, 0xFF0284C7, 0xFF6366F1),
    EMERALD("emerald", "زمردی", "Emerald", 0xFF10B981, 0xFF34D399, 0xFF047857, 0xFF10B981),
    AMETHYST("amethyst", "بنفش کهکشانی", "Amethyst", 0xFFA78BFA, 0xFFE879F9, 0xFF6D28D9, 0xFFA855F7),
    CRIMSON("crimson", "یاقوت سرخ", "Crimson", 0xFFFB7185, 0xFFF43F5E, 0xFFBE123C, 0xFFF43F5E),
    GOLD("gold", "طلایی سلطنتی", "Royal Gold", 0xFFFBBF24, 0xFFF59E0B, 0xFF92400E, 0xFFD97706),
    TEAL("teal", "فیروزه‌ای", "Jade Teal", 0xFF2DD4BF, 0xFF06B6D4, 0xFF0F766E, 0xFF0891B2),
    COBALT("cobalt", "آبی لاجوردی", "Cobalt", 0xFF60A5FA, 0xFF3B82F6, 0xFF1D4ED8, 0xFF3B82F6),
    INDIGO("indigo", "نیلی عمیق", "Indigo", 0xFF818CF8, 0xFF6366F1, 0xFF3730A3, 0xFF6366F1),
    ORCHID("orchid", "ارغوانی نئون", "Neon Orchid", 0xFFE879F9, 0xFFC084FC, 0xFF86198F, 0xFFC026D3),
    MAGENTA("magenta", "سرخابی", "Hot Rose", 0xFFF472B6, 0xFFEC4899, 0xFF9D174D, 0xFFEC4899),
    CORAL("coral", "مرجانی غروب", "Coral Sunset", 0xFFFB923C, 0xFFF97316, 0xFFC2410C, 0xFFEA580C),
    SCARLET("scarlet", "قرمز سینمایی", "Cinema Red", 0xFFEF4444, 0xFFDC2626, 0xFF991B1B, 0xFFDC2626),
    LIME("lime", "سبز لیمویی", "Volt Lime", 0xFFA3E635, 0xFF84CC16, 0xFF3F6212, 0xFF65A30D),
    MINT("mint", "نعنایی یخی", "Arctic Mint", 0xFF5EEAD4, 0xFF38BDF8, 0xFF0E7490, 0xFF0284C7),
    COPPER("copper", "مسی برنزی", "Warm Copper", 0xFFE5A97C, 0xFFD97757, 0xFF9A3412, 0xFFB45309),
    SILVER("silver", "نقره‌ای مینیمال", "Pure Silver", 0xFFE2E8F0, 0xFF94A3B8, 0xFF334155, 0xFF64748B);

    companion object {
        fun fromId(id: String?): AccentPreset =
            entries.firstOrNull { it.id == id } ?: SAPPHIRE
    }
}

enum class ViewMode(val id: String) {
    LIST("list"),
    GRID("grid"),
    COMPACT("compact");

    companion object {
        fun fromId(id: String?): ViewMode =
            entries.firstOrNull { it.id == id } ?: LIST
    }
}

enum class ChannelSort(val id: String) {
    DEFAULT("default"),
    NUMBER("number"),
    NAME_ASC("name_asc"),
    MOST_WATCHED("most_watched"),
    QUALITY("quality");

    companion object {
        fun fromId(id: String?): ChannelSort =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class BufferPreset(
    val id: String,
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val playbackStartMs: Int,
    val rebufferMs: Int,
) {
    LOW_LATENCY("low", 3_000, 12_000, 1_000, 2_000),
    BALANCED("balanced", 8_000, 28_000, 1_500, 4_000), // v0.6.6: start 2000→1500ms for faster first frame
    HIGH_STABILITY("high", 15_000, 50_000, 4_500, 8_000),
    ULTRA_STABLE("ultra", 30_000, 90_000, 6_000, 12_000),
    WEAK_NETWORK("weak_net", 25_000, 120_000, 1_800, 5_500);

    companion object {
        fun fromId(id: String?): BufferPreset =
            entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

enum class MaxStreamQuality(
    val id: String,
    val maxHeight: Int,
    val maxBitrateBps: Int,
    val labelFa: String,
    val labelEn: String,
) {
    AUTO("auto", Int.MAX_VALUE, Int.MAX_VALUE, "خودکار (ABR هوشمند)", "Auto (Smart ABR)"),
    P1080("1080", 1080, 10_000_000, "حداکثر 1080p", "Max 1080p"),
    P720("720", 720, 4_500_000, "حداکثر 720p", "Max 720p"),
    P480("480", 480, 2_200_000, "حداکثر 480p", "Max 480p"),
    P360("360", 360, 1_100_000, "حداکثر 360p", "Max 360p");

    companion object {
        fun fromId(id: String?): MaxStreamQuality =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class FfmpegMode(val id: String) {
    AUTO("auto"),
    PREFER("prefer"),
    OFF("off");

    companion object {
        fun fromId(id: String?): FfmpegMode =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class AspectMode(val id: String, val labelFa: String, val labelEn: String) {
    FIT("fit", "تناسب کامل", "Fit"),
    FILL("fill", "پر کردن صفحه", "Stretch"),
    ZOOM("zoom", "بزرگ‌نمایی (برش)", "Zoom"),
    RATIO_16_9("16_9", "16:9 سینمایی", "16:9"),
    RATIO_4_3("4_3", "4:3 کلاسیک", "4:3");

    fun next(): AspectMode {
        val list = entries
        return list[(ordinal + 1) % list.size]
    }

    companion object {
        fun fromId(id: String?): AspectMode =
            entries.firstOrNull { it.id == id } ?: FIT
    }
}

enum class PackCategory {
    MAIN,
    PROFILE,
    CATEGORY,
    REGIONAL,
    CUSTOM
}

data class PlaylistPack(
    val id: String,
    val path: String,
    val alternativesPath: String?,
    val backupPath: String?,
    val epgPath: String,
    val category: PackCategory,
    val titleFa: String,
    val titleEn: String,
    val subtitleFa: String,
    val subtitleEn: String,
    val badge: String,
    val startColor: Long,
    val endColor: Long,
)

data class StreamSource(
    val url: String,
    val label: String,
    val quality: String = "",
    val userAgent: String = "",
    val referer: String = "",
    val origin: String = "",
    val isBackup: Boolean = false,
    /** Playlist-supplied secrets; only the internal HTTP player may use these, same-origin only. */
    val sensitiveHeaders: Map<String, String> = emptyMap(),
) {
    /** Headers safe to hand off to another app; Cookie and Authorization intentionally excluded. */
    fun headers(): Map<String, String> {
        val map = LinkedHashMap<String, String>(3)
        StreamHeaderPolicy.parseHeader("User-Agent", userAgent)?.let { map[it.first] = it.second }
        StreamHeaderPolicy.parseHeader("Referer", referer)?.let { map[it.first] = it.second }
        StreamHeaderPolicy.parseHeader("Origin", origin)?.let { map[it.first] = it.second }
        return map
    }

    /** Request headers for the built-in player, with playlist credentials separately validated. */
    fun internalHeaders(): Map<String, String> = LinkedHashMap(headers()).apply {
        putAll(StreamHeaderPolicy.sanitizeSensitiveHeaders(sensitiveHeaders))
    }

    override fun toString(): String =
        "StreamSource(label=$label, quality=$quality, isBackup=$isBackup, " +
            "headerNames=${(headers().keys + StreamHeaderPolicy.sanitizeSensitiveHeaders(sensitiveHeaders).keys).sorted()})"
}

@Immutable
data class Channel(
    val key: String,
    val packId: String,
    val number: Int?,
    val name: String,
    val cleanName: String,
    val group: String,
    val tvgId: String,
    val originalTvgId: String,
    val canonicalId: String,
    val logoUrl: String,
    val country: String,
    val language: String,
    val quality: String,
    val sources: List<StreamSource>,
    val sortOrder: Int = 0,
    val catchupMode: String = "",
    val catchupSource: String = "",
    val catchupDays: Int = 0,
) {
    val primarySource: StreamSource get() = sources.first()
    val mirrorCount: Int get() = sources.size
    val hasBackup: Boolean get() = sources.size > 1
    val hasCatchup: Boolean get() = catchupDays > 0 || catchupMode.isNotBlank() || catchupSource.isNotBlank()
    val qualityRank: Int = when {
        quality.equals("4K", ignoreCase = true) || quality.equals("UHD", ignoreCase = true) -> 4
        quality.equals("FHD", ignoreCase = true) -> 3
        quality.equals("HD", ignoreCase = true) -> 2
        quality.equals("SD", ignoreCase = true) -> 1
        else -> 0
    }

    private val cachedEpgKeys: List<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val keys = ArrayList<String>(4)
        fun add(v: String) {
            if (v.isNotBlank() && v !in keys) keys.add(v)
        }
        add(tvgId.lowercase())
        if (originalTvgId.isNotBlank()) add(originalTvgId.lowercase())
        if (canonicalId.isNotBlank()) add(canonicalId)
        val stable = XmltvIdCanonicalizer.stableId(tvgId)
        if (stable.isNotBlank()) add(stable)
        if (originalTvgId.isNotBlank()) {
            val origStable = XmltvIdCanonicalizer.stableId(originalTvgId)
            if (origStable.isNotBlank()) add(origStable)
        }
        keys
    }

    fun epgLookupKeys(): List<String> = cachedEpgKeys
}

data class EpgProgramme(
    val channelIdKey: String,
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val description: String = "",
    val category: String = "",
) {
    fun progress(nowMs: Long): Float {
        val span = (stopMs - startMs).coerceAtLeast(1L)
        return ((nowMs - startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    fun isLive(nowMs: Long): Boolean = nowMs in startMs until stopMs
    fun durationMinutes(): Int = ((stopMs - startMs) / 60_000L).toInt().coerceAtLeast(1)
}

data class NowNext(
    val now: EpgProgramme? = null,
    val next: EpgProgramme? = null,
)

data class HistoryEntry(
    val channelKey: String,
    val lastWatchedMs: Long,
    val watchCount: Int,
    val lastMirrorIndex: Int,
)

data class ProgrammeReminder(
    val id: String,
    val channelKey: String,
    val channelName: String,
    val channelLogo: String,
    val packId: String,
    val title: String,
    val startMs: Long,
    val stopMs: Long,
)

data class BuildSummary(
    val generatedAt: String,
    val channels: Int,
    val epgCovered: Int,
    val epgMissing: Int,
    val epgNoId: Int,
    val persianCovered: Int,
    val persianTotal: Int,
    val pagesMainCovered: Int = 0,
    val pagesMainWithId: Int = 0,
    val pagesIndianCovered: Int = 0,
    val pagesIndianWithId: Int = 0,
    val pagesGeneratedAt: String = "",
    val addedChannels: List<String> = emptyList(),
    val recoveredChannels: List<String> = emptyList(),
    val removedChannels: List<String> = emptyList(),
    val groupCounts: Map<String, Int> = emptyMap(),
)

data class SyncProgress(
    val isSyncing: Boolean = false,
    val fraction: Float = 0f,
    val stageFa: String = "",
    val stageEn: String = "",
    val errorFa: String? = null,
    val errorEn: String? = null,
)

data class UpdateInfo(
    val tagName: String,
    val versionName: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkFileName: String = "",
    val apkSizeBytes: Long,
    val sha256SumsUrl: String? = null,
    val releaseNotes: String,
    val publishedAt: String,
    val isNewer: Boolean,
)

data class FavoriteFolder(
    val id: String,
    val name: String,
    val colorHex: Long = 0xFF38BDF8,
    val sortOrder: Int = 0,
    val createdAt: Long = 0L,
    val isLocked: Boolean = false,
)

data class ChannelHealthRecord(
    val channelKey: String,
    val status: ProbeStatus,
    val httpCode: Int? = null,
    val latencyMs: Long = 0L,
    val checkedAtMs: Long = 0L,
)

data class ChannelOverride(
    val channelKey: String,
    val customName: String = "",
    val hidden: Boolean = false,
    val locked: Boolean = false,
    val aspectId: String = "",
    val audioLang: String = "",
    val subtitleLang: String = "",
    val audioBoostPct: Int = 100, // 100..200
    val preferLibVlc: Boolean = false,
    /** v0.6.6: per-channel BufferPreset override; "" follows the global setting. */
    val bufferPresetId: String = "",
)

data class RecordingEntry(
    val id: String,
    val channelKey: String,
    val channelName: String,
    val title: String,
    val filePath: String,
    val contentUri: String = "",
    val startedAtMs: Long,
    val durationSec: Long = 0L,
    val sizeBytes: Long = 0L,
    val status: String = "COMPLETED", // RECORDING, COMPLETED, STOPPED, FAILED
)

data class ScheduledRecording(
    val id: String,
    val channelKey: String,
    val channelName: String,
    val channelLogo: String,
    val packId: String,
    val title: String,
    val startMs: Long,
    val stopMs: Long,
)

enum class CatchupQueueStatus { WAITING, READY, EXPIRED }

@Immutable
data class CatchupQueueEntry(
    val id: String,
    val channelKey: String,
    val channelName: String,
    val channelLogo: String,
    val packId: String,
    val title: String,
    val startMs: Long,
    val stopMs: Long,
    val catchupDays: Int = 0,
    val status: CatchupQueueStatus = CatchupQueueStatus.WAITING,
    val notifyWhenReady: Boolean = true,
)

data class RecordingUiState(
    val isRecording: Boolean = false,
    val recordingId: String? = null,
    val channelKey: String? = null,
    val channelName: String = "",
    val title: String = "",
    val elapsedSec: Long = 0L,
    val bytesWritten: Long = 0L,
    val segmentCount: Int = 0,
    val maxMinutes: Int = 120,
    val errorFa: String? = null,
    val errorEn: String? = null,
)

enum class ProbeStatus {
    CHECKING,
    OK,
    GEO_BLOCKED,
    OFFLINE,
    SERVER_ERROR,
    TIMEOUT,
    ERROR,
}

data class MirrorProbeResult(
    val index: Int,
    val status: ProbeStatus,
    val httpCode: Int? = null,
    val latencyMs: Long = 0L,
    val streamHint: String = "",
)

enum class UpdateDownloadPhase {
    IDLE,
    DOWNLOADING,
    VERIFYING,
    READY,
    NEEDS_PERMISSION,
    ERROR,
}

data class UpdateDownloadState(
    val phase: UpdateDownloadPhase = UpdateDownloadPhase.IDLE,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progress: Float = 0f,
    val sha256Verified: Boolean = false,
    val signatureVerified: Boolean = false,
    val apkFilePath: String? = null,
    val errorFa: String? = null,
    val errorEn: String? = null,
)

enum class SubtitleSizePreset(val id: String, val scale: Float, val labelFa: String, val labelEn: String) {
    SMALL("small", 0.85f, "کوچک", "Small"),
    NORMAL("normal", 1.0f, "عادی", "Normal"),
    LARGE("large", 1.25f, "بزرگ", "Large"),
    XLARGE("xlarge", 1.5f, "خیلی بزرگ", "Extra Large");

    companion object {
        fun fromId(id: String?): SubtitleSizePreset =
            entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

enum class AppFontScale(val id: String, val scale: Float, val labelFa: String, val labelEn: String) {
    SMALL("small", 0.88f, "کوچک", "Small"),
    NORMAL("normal", 1.0f, "عادی", "Normal"),
    LARGE("large", 1.12f, "بزرگ", "Large"),
    XLARGE("xlarge", 1.24f, "خیلی بزرگ", "Extra Large"),
    HUGE("huge", 1.38f, "درشت", "Huge"),
    MAXIMUM("max", 1.52f, "فوق‌درشت", "Maximum");

    companion object {
        fun fromId(id: String?): AppFontScale =
            entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

enum class SubtitleStylePreset(
    val id: String,
    val fgArgb: Int,
    val bgArgb: Int,
    val edgeArgb: Int,
    val labelFa: String,
    val labelEn: String,
) {
    DARK_BOX("dark_box", 0xFFFFFFFF.toInt(), 0xB8000000.toInt(), 0xFF000000.toInt(), "کلاسیک تیره", "Classic Dark"),
    SHADOW("shadow", 0xFFFFFFFF.toInt(), 0x00000000, 0xE6000000.toInt(), "شفاف با سایه", "Clean Shadow"),
    CINEMA_YELLOW("yellow", 0xFFFFEB3B.toInt(), 0x80000000.toInt(), 0xFF000000.toInt(), "زرد سینمایی", "Cinema Yellow"),
    HIGH_CONTRAST("contrast", 0xFFFFFFFF.toInt(), 0xE6000000.toInt(), 0xFF000000.toInt(), "کنتراست بالا", "High Contrast");

    companion object {
        fun fromId(id: String?): SubtitleStylePreset =
            entries.firstOrNull { it.id == id } ?: DARK_BOX
    }
}

enum class TimeshiftMode(val id: String, val minutes: Int, val labelFa: String, val labelEn: String) {
    RAM("ram", 2, "RAM (۱–۲ دقیقه)", "RAM (1–2 min)"),
    DISK_15("disk15", 15, "دیسک (۱۵ دقیقه)", "Disk (15 min)"),
    DISK_30("disk30", 30, "دیسک (۳۰ دقیقه)", "Disk (30 min)");

    val isDisk: Boolean get() = this != RAM

    companion object {
        fun fromId(id: String?): TimeshiftMode =
            entries.firstOrNull { it.id == id } ?: RAM
    }
}

enum class DvrStorageFolder(val id: String, val relativePath: String, val labelFa: String, val labelEn: String) {
    MOVIES_4KINGS("movies_4kings", "Movies/4KingsTV", "Movies/4KingsTV", "Movies/4KingsTV"),
    MOVIES_DVR("movies_dvr", "Movies/4KingsTV-DVR", "Movies/4KingsTV-DVR", "Movies/4KingsTV-DVR"),
    DOWNLOAD_4KINGS("download_4kings", "Download/4KingsTV", "Download/4KingsTV", "Download/4KingsTV");

    companion object {
        fun fromId(id: String?): DvrStorageFolder =
            entries.firstOrNull { it.id == id } ?: MOVIES_4KINGS
    }
}

@Immutable
data class KeywordAlert(
    val id: String,
    val keyword: String,
    val autoRemind: Boolean = true,
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
)

@Immutable
data class HostQosStats(
    val host: String,
    val okCount: Int = 0,
    val errorCount: Int = 0,
    val avgTtffMs: Long = 0L,
    val lastHttpCode: Int? = null,
    val updatedAt: Long = 0L,
) {
    val total: Int get() = okCount + errorCount
    val successRatePct: Int get() = if (total == 0) 0 else ((okCount * 100.0) / total).toInt().coerceIn(0, 100)
}

@Immutable
data class UserProfile(
    val id: String,
    val name: String,
    val colorHex: Long = 0xFF38BDF8,
    val isKids: Boolean = false,
    val defaultPackId: String = "full",
    val createdAt: Long = 0L,
) {
    companion object {
        const val DEFAULT_ID = "default"
        fun defaultProfile(isFa: Boolean = true) = UserProfile(
            id = DEFAULT_ID,
            name = if (isFa) "اصلی" else "Default",
            colorHex = 0xFF38BDF8,
            isKids = false,
            defaultPackId = "full",
            createdAt = 0L,
        )
    }
}

@Immutable
data class ChannelFilterPreset(
    val id: String,
    val name: String,
    val searchQuery: String = "",
    val selectedGroup: String? = null,
    val selectedQuality: String? = null,
    val selectedCountry: String? = null,
    val selectedLiveTopic: LiveTopic? = null,
    val onlyWithBackup: Boolean = false,
    val onlyWithEpg: Boolean = false,
    val onlyWithCatchup: Boolean = false,
    val hideGeoBlocked: Boolean = false,
    val sort: ChannelSort = ChannelSort.DEFAULT,
    val viewMode: ViewMode = ViewMode.LIST,
)

data class UserSettings(
    val language: AppLanguage = AppLanguage.FA,
    val accent: AccentPreset = AccentPreset.SAPPHIRE,
    val activePackId: String = "full",
    val viewMode: ViewMode = ViewMode.LIST,
    val sort: ChannelSort = ChannelSort.DEFAULT,
    val savedChannelFilterPresets: List<ChannelFilterPreset> = emptyList(),
    val autoFailover: Boolean = true,
    val ffmpegMode: FfmpegMode = FfmpegMode.AUTO,
    val bufferPreset: BufferPreset = BufferPreset.BALANCED,
    val defaultAspect: AspectMode = AspectMode.FIT,
    val backgroundAudio: Boolean = false,
    val showChannelNumbers: Boolean = true,
    val showCodecHud: Boolean = false,
    val onlyWithEpg: Boolean = false,
    val autoRefreshHours: Int = 12,
    val epgOffsetMinutes: Int = 0,
    val hiddenGroups: Set<String> = emptySet(),
    val lastBrightness: Float = -1f,
    val multiViewKeys: List<String> = emptyList(),
    val multiViewLayout: Int = 2,
    // Phase 3 preferences
    val hideGeoBlocked: Boolean = false,
    val dvrMaxMinutes: Int = 120,
    val dvrMaxSizeMb: Int = 2048,
    val parentalEnabled: Boolean = false,
    val parentalPinHash: String = "",
    val parentalPinSalt: String = "",
    val lockedGroups: Set<String> = emptySet(),
    val kidsMode: Boolean = false,
    val autoCheckUpdates: Boolean = false,
    val lastUpdateCheckMs: Long = 0L,
    val availableUpdateTag: String = "",
    val lastNotifiedUpdateTag: String = "",
    // Phase 4 preferences
    val activeProfileId: String = UserProfile.DEFAULT_ID,
    val timeshiftMode: TimeshiftMode = TimeshiftMode.RAM,
    val timeshiftMaxMb: Int = 512,
    val dvrFolder: DvrStorageFolder = DvrStorageFolder.MOVIES_4KINGS,
    val webdavUrl: String = "",
    val webdavUser: String = "",
    val webdavPass: String = "",
    val webdavLastSyncMs: Long = 0L,
    // v0.4.1 streaming & network optimization preferences
    val dscpVideoPriority: Boolean = true,
    val wifiPerfLock: Boolean = false,
    val pauseBgDuringPlayback: Boolean = true,
    val preferIpv4: Boolean = false,
    val maxStreamQuality: MaxStreamQuality = MaxStreamQuality.AUTO,
    val smartMirrorQos: Boolean = true,
    // v0.4.4 playback polish: subtitle styling & seamless auto frame rate (Android 11+ / TV)
    val subtitleSize: SubtitleSizePreset = SubtitleSizePreset.NORMAL,
    val subtitleStyle: SubtitleStylePreset = SubtitleStylePreset.DARK_BOX,
    val autoFrameRate: Boolean = true,
    // v0.6.6: force deinterlacing for interlaced broadcasts inside LibVLC (init options)
    val libVlcDeinterlace: Boolean = false,
    // v0.6.6 hardening: block screenshots/screen-capture while the parental PIN pad is shown
    val blockScreenshotsOnPin: Boolean = false,
    // v0.6.6+: lock the whole app with the parental PIN on launch (optional biometric)
    val appLockEnabled: Boolean = false,
    val appLockBiometricEnabled: Boolean = false,
    // v0.4.5 global track language priorities & subtitle delay sync (ms, 0..+5000 step 250)
    val preferredAudioLang: String = "",
    val preferredSubtitleLang: String = "off",
    val subtitleDelayMs: Int = 0,
    // v0.5.0 True OLED redesign, app-wide font scaling & battery optimization
    val appFontScale: AppFontScale = AppFontScale.NORMAL,
    val inlinePlayerEnabled: Boolean = true,
    val batterySaver: Boolean = false,
    // v0.5.2 smart anti-stall engine for very weak / unstable internet
    val smartWeakNetworkMode: Boolean = true,
    // Optional emergency mode: disable video decoding when the anti-stall ladder reaches 240p.
    val autoAudioOnlyOnUltraWeak: Boolean = false,
    // On metered networks, cap video at 480p and defer periodic sync until unmetered.
    val mobileDataSaver: Boolean = false,
) {
    val hasParentalPin: Boolean
        get() = parentalEnabled && parentalPinHash.isNotBlank() && parentalPinSalt.isNotBlank()

    val hasWebDav: Boolean
        get() = webdavUrl.startsWith("https://", ignoreCase = true)
}
