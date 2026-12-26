package io.github.fourkings6114.iptv.ui.screens

import io.github.fourkings6114.iptv.ui.i18n.groupTitle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.BuildConfig
import io.github.fourkings6114.iptv.data.AccentPreset
import io.github.fourkings6114.iptv.data.AppFontScale
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.AspectMode
import io.github.fourkings6114.iptv.data.BufferPreset
import io.github.fourkings6114.iptv.data.FfmpegMode
import io.github.fourkings6114.iptv.data.RepoCatalog
import io.github.fourkings6114.iptv.data.UpdateDownloadPhase
import io.github.fourkings6114.iptv.data.UpdateInfo
import io.github.fourkings6114.iptv.ui.MainUiState
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun HubSettingsScreen(
    state: MainUiState,
    bottomPadding: Dp,
    onSetLanguage: (AppLanguage) -> Unit,
    onSetAccent: (AccentPreset) -> Unit,
    onSetAutoFailover: (Boolean) -> Unit,
    onSetFfmpegMode: (FfmpegMode) -> Unit,
    onSetBufferPreset: (BufferPreset) -> Unit,
    onSetDefaultAspect: (AspectMode) -> Unit,
    onSetBackgroundAudio: (Boolean) -> Unit,
    onSetShowNumbers: (Boolean) -> Unit,
    onSetShowCodecHud: (Boolean) -> Unit,
    onSetRefreshHours: (Int) -> Unit,
    onSetEpgOffset: (Int) -> Unit,
    onToggleHiddenGroup: (String) -> Unit,
    onResetHiddenGroups: () -> Unit,
    onSyncAllNow: () -> Unit,
    onClearEpgCache: () -> Unit,
    onClearLogoCache: () -> Unit,
    onCheckUpdate: () -> Unit,
    onDownloadUpdate: (UpdateInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallUpdate: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onExportFavorites: () -> Unit,
    onImportFavorites: () -> Unit,
    onExportSharedFavorites: () -> Unit,
    onSetParentalPin: () -> Unit,
    onClearParentalPin: () -> Unit,
    onLockParentalNow: () -> Unit,
    onSetKidsMode: (Boolean) -> Unit,
    onToggleLockedGroup: (String) -> Unit,
    onUnhideAllChannels: () -> Unit,
    onSetRecordingMaxMinutes: (Int) -> Unit,
    onSetRecordingMaxMb: (Int) -> Unit,
    onSetBackgroundUpdateCheck: (Boolean) -> Unit,
    onSetTimeshiftMode: (io.github.fourkings6114.iptv.data.TimeshiftMode) -> Unit = {},
    onSetTimeshiftMaxMb: (Int) -> Unit = {},
    onSetDvrFolder: (io.github.fourkings6114.iptv.data.DvrStorageFolder) -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenProfiles: () -> Unit = {},
    onOpenWebDav: () -> Unit = {},
    onSyncAndroidTv: () -> Unit = {},
    onSetDscpVideoPriority: (Boolean) -> Unit = {},
    onSetWifiPerfLock: (Boolean) -> Unit = {},
    onSetPauseBgDuringPlayback: (Boolean) -> Unit = {},
    onSetPreferIpv4: (Boolean) -> Unit = {},
    onSetMaxStreamQuality: (io.github.fourkings6114.iptv.data.MaxStreamQuality) -> Unit = {},
    onSetSmartMirrorQos: (Boolean) -> Unit = {},
    onSetSubtitleSize: (io.github.fourkings6114.iptv.data.SubtitleSizePreset) -> Unit = {},
    onSetSubtitleStyle: (io.github.fourkings6114.iptv.data.SubtitleStylePreset) -> Unit = {},
    onSetAutoFrameRate: (Boolean) -> Unit = {},
    onSetLibVlcDeinterlace: (Boolean) -> Unit = {},
    onSetBlockScreenshotsOnPin: (Boolean) -> Unit = {},
    onSetAppLockEnabled: (Boolean) -> Unit = {},
    onSetAppLockBiometricEnabled: (Boolean) -> Unit = {},
    onSetPreferredAudioLang: (String) -> Unit = {},
    onSetPreferredSubtitleLang: (String) -> Unit = {},
    onSetSubtitleDelayMs: (Int) -> Unit = {},
    onAddCustomUrlSource: (name: String, m3uUrl: String, xmltvUrl: String) -> Unit = { _, _, _ -> },
    onAddXtreamSource: (name: String, server: String, username: String, password: String, xmltvUrl: String) -> Unit =
        { _, _, _, _, _ -> },
    onOpenVodSource: (io.github.fourkings6114.iptv.data.CustomSource) -> Unit = {},
    onImportCustomLocalFile: () -> Unit = {},
    onOpenCustomSource: (io.github.fourkings6114.iptv.data.CustomSource) -> Unit = {},
    onDeleteCustomSource: (String) -> Unit = {},
    onRenameCustomSource: (sourceId: String, newName: String, xmltvUrl: String) -> Unit = { _, _, _ -> },
    onSetAppFontScale: (AppFontScale) -> Unit = {},
    onSetInlinePlayerEnabled: (Boolean) -> Unit = {},
    onSetBatterySaver: (Boolean) -> Unit = {},
    onSetSmartWeakNetworkMode: (Boolean) -> Unit = {},
    onSetMobileDataSaver: (Boolean) -> Unit = {},
    onSetAutoAudioOnlyOnUltraWeak: (Boolean) -> Unit = {},
    openChangelogInitially: Boolean = false,
    openUpdateInitially: Boolean = false,
    openUpdateNonce: Int = 0,
    openSourcesInitially: Boolean = false,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    val s = state.settings
    val listState = rememberLazyListState()
    var selectedSection by remember(openUpdateInitially, openUpdateNonce, openSourcesInitially) {
        mutableStateOf(
            when {
                openUpdateInitially -> SettingsSection.ABOUT
                openSourcesInitially -> SettingsSection.SOURCES
                else -> null
            }
        )
    }
    LaunchedEffect(openUpdateInitially, openUpdateNonce) {
        if (openUpdateInitially) {
            selectedSection = SettingsSection.ABOUT
            listState.scrollToItem(0)
        }
    }
    var searchQuery by remember { mutableStateOf("") }
    var showChangelogSheet by remember(openChangelogInitially) { mutableStateOf(openChangelogInitially) }
    var showHiddenGroupsSheet by remember { mutableStateOf(false) }
    var showLockedGroupsSheet by remember { mutableStateOf(false) }

    BackHandler(enabled = selectedSection != null) {
        selectedSection = null
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = bottomPadding + 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (selectedSection == null) {
            item(key = "settings_overview") {
                SettingsHubOverview(
                    state = state,
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    onSelectSection = { sec -> selectedSection = sec },
                    onSyncAllNow = onSyncAllNow,
                    onOpenChangelog = { showChangelogSheet = true },
                )
            }
        } else {
            item(key = "settings_sub_header") {
                SettingsSubPageHeader(
                    section = selectedSection!!,
                    onBack = { selectedSection = null },
                )
            }
        }

        // Live Repository Status + Changelog (under Sources)
        if (selectedSection == SettingsSection.SOURCES) item {
            SettingsCard(title = tr("وضعیت زنده ریپازیتوری", "Live Repository Health")) {
                val sum = state.summary
                if (sum != null) {
                    val liveEpg = if (sum.pagesMainCovered > 0) sum.pagesMainCovered else sum.epgCovered
                    val liveId = if (sum.pagesMainWithId > 0) sum.pagesMainWithId else (sum.channels - sum.epgNoId).coerceAtLeast(1)
                    val pct = (liveEpg * 100.0 / liveId.coerceAtLeast(1))
                    Text(
                        text = "${tr("آخرین بیلد:", "Last build:")} ${Formatters.shortIsoUtc(sum.generatedAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniStat("${Formatters.formatCount(sum.channels)}", tr("کل شبکه‌ها", "Channels"), palette.accent, Modifier.weight(1f))
                        MiniStat("${Formatters.formatCount(liveEpg)} (${String.format(java.util.Locale.US, "%.1f%%", pct)})", tr("پوشش EPG", "EPG Covered"), palette.emerald, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniStat("${sum.persianCovered} / ${sum.persianTotal}", tr("EPG فارسی", "Persian EPG"), palette.gold, Modifier.weight(1f))
                        MiniStat("${sum.pagesIndianCovered} / ${sum.pagesIndianWithId}", tr("پک هند", "Indian EPG"), palette.accentSecondary, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { showChangelogSheet = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(AppIcons.Sparkles, null, tint = palette.gold, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "${tr("لیست کامل تغییرات", "Full Changelog")} (+${sum.addedChannels.size} / ↺${sum.recoveredChannels.size} / −${sum.removedChannels.size})",
                            color = palette.textPrimary,
                        )
                    }
                } else {
                    Text(
                        text = tr("برای مشاهده آمار کامل، همگام‌سازی را بزنید.", "Tap Sync Now to fetch live stats."),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                }
            }
        }

        // Sync & EPG Settings
        if (selectedSection == SettingsSection.SOURCES) item {
            SettingsCard(title = tr("همگام‌سازی و EPG", "Sync & TV Guide")) {
                Text(
                    text = "${tr("آخرین آپدیت لیست:", "Playlist synced:")} ${Formatters.formatRelativeAge(state.lastSyncMs, lang)}\n${tr("آخرین آپدیت EPG:", "EPG synced:")} ${Formatters.formatRelativeAge(state.lastEpgSyncMs, lang)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                state.summary?.generatedAt?.takeIf { it.isNotBlank() }?.let { builtAt ->
                    Text(
                        text = "${tr("زمان ساخت لیست در سرور:", "Server playlist built:")} $builtAt",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onSyncAllNow,
                        enabled = !state.sync.isSyncing,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color(0xFF04101B)),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = if (state.sync.isSyncing) tr("در حال آپدیت...", "Syncing...") else tr("آپدیت کامل الان", "Sync All Now"),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    OutlinedButton(
                        onClick = onClearEpgCache,
                        enabled = !state.sync.isSyncing,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(tr("بازسازی EPG", "Rebuild EPG"), color = palette.textPrimary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onClearLogoCache,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        tr("پاکسازی کش و بارگذاری مجدد لوگوها", "Clear Logo Cache & Reload Icons"),
                        color = palette.textSecondary,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(tr("به‌روزرسانی خودکار پس‌زمینه", "Auto Background Refresh"), style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to tr("دستی", "Manual"), 6 to "6h", 12 to "12h", 24 to "24h").forEach { (h, lbl) ->
                        FilterChip(
                            selected = s.autoRefreshHours == h,
                            onClick = { onSetRefreshHours(h) },
                            label = { Text(lbl) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(tr("تنظیم دستی ساعت EPG", "EPG Time Offset"), style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                    Text(
                        text = "${if (s.epgOffsetMinutes > 0) "+" else ""}${s.epgOffsetMinutes} ${tr("دقیقه", "min")}",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent,
                    )
                }
                Slider(
                    value = s.epgOffsetMinutes.toFloat(),
                    onValueChange = { v -> onSetEpgOffset((v / 30f).roundToInt() * 30) },
                    valueRange = -180f..180f,
                    steps = 11,
                )
                OutlinedButton(
                    onClick = { showHiddenGroupsSheet = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = "${tr("مدیریت دسته‌های مخفی", "Manage Hidden Groups")} (${s.hiddenGroups.size})",
                        color = palette.textPrimary,
                    )
                }
            }
        }

        // Playback Engine (Media3 + Jellyfin FFmpeg)
        if (selectedSection == SettingsSection.PLAYER) item {
            SettingsCard(title = tr("موتور پخش (Media3 + FFmpeg)", "Player Engine (Media3 + FFmpeg)")) {
                ToggleRow(
                    title = tr("تعویض خودکار لینک پشتیبان", "Automatic Backup Failover"),
                    subtitle = tr(
                        "در صورت قطع استریم، خودکار سراغ لینک جایگزین بعدی می‌رود",
                        "Automatically tries next alternative/backup URL on error",
                    ),
                    checked = s.autoFailover,
                    onCheckedChange = onSetAutoFailover,
                )
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    title = tr("حالت هوشمند اینترنت بسیار ضعیف (ضد لگ)", "Smart Weak-Internet Mode (Anti-Stall)"),
                    subtitle = tr(
                        "کاهش خودکار کیفیت هنگام لگ، بافر عمیق، ۸ تلاش مجدد و اتصال خودکار پس از قطع موقت اینترنت",
                        "Auto downshifts ABR on stalls, deepens buffer, retries transient drops & auto-reconnects",
                    ),
                    checked = s.smartWeakNetworkMode,
                    onCheckedChange = onSetSmartWeakNetworkMode,
                )
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    title = tr("صرفه‌جویی در دیتای موبایل", "Mobile Data Saver"),
                    subtitle = tr(
                        "در شبکهٔ metered کیفیت را حداکثر به 480p محدود می‌کند و همگام‌سازی زمان‌بندی‌شده را تا Wi‑Fi/شبکهٔ غیر metered عقب می‌اندازد؛ همگام‌سازی دستی همچنان فعال است.",
                        "On metered networks, caps video at 480p and defers periodic playlist/EPG sync until unmetered; manual sync remains available.",
                    ),
                    checked = s.mobileDataSaver,
                    onCheckedChange = onSetMobileDataSaver,
                )
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    title = tr("حالت رادیو خودکار در اینترنت بسیار ضعیف", "Auto Audio-Only on Extremely Weak Internet"),
                    subtitle = tr(
                        "با فعال‌بودن حالت هوشمند، در وضعیت اضطراری 240p ویدیو را موقتاً خاموش می‌کند و پس از بهبود اتصال برمی‌گرداند",
                        "With Smart Weak-Internet Mode enabled, disables video at the 240p emergency level and restores it after recovery",
                    ),
                    checked = s.autoAudioOnlyOnUltraWeak,
                    onCheckedChange = onSetAutoAudioOnlyOnUltraWeak,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = tr("دکودر صوتی FFmpeg (AC3 / EAC3 / DTS / TrueHD / MP2)", "FFmpeg Audio Decoder (AC3 / EAC3 / DTS / TrueHD / MP2)"),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        FfmpegMode.AUTO to tr("هوشمند (پیشنهادی)", "Auto (Fallback)"),
                        FfmpegMode.PREFER to tr("اولویت FFmpeg", "Prefer FFmpeg"),
                        FfmpegMode.OFF to tr("فقط سخت‌افزاری", "Hardware Only"),
                    ).forEach { (m, lbl) ->
                        FilterChip(
                            selected = s.ffmpegMode == m,
                            onClick = { onSetFfmpegMode(m) },
                            label = { Text(lbl) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(tr("اندازه بافر پخش", "Stream Buffer Size"), style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        BufferPreset.LOW_LATENCY to tr("سریع (Zap)", "Fast Zap"),
                        BufferPreset.BALANCED to tr("متعادل", "Balanced"),
                        BufferPreset.HIGH_STABILITY to tr("پایدار (۱۵–۵۰ث)", "High (15–50s)"),
                        BufferPreset.ULTRA_STABLE to tr("فوق‌پایدار (۳۰–۹۰ث)", "Ultra (30–90s)"),
                        BufferPreset.WEAK_NETWORK to tr("اینترنت ضعیف (۲۵–۱۲۰ث)", "Weak Net (25–120s)"),
                    ).forEach { (b, lbl) ->
                        FilterChip(
                            selected = s.bufferPreset == b,
                            onClick = { onSetBufferPreset(b) },
                            label = { Text(lbl) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    tr("حداکثر کیفیت / محدودیت بیت‌ریت (ABR)", "Max Stream Quality / ABR Cap"),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    io.github.fourkings6114.iptv.data.MaxStreamQuality.entries.forEach { q ->
                        FilterChip(
                            selected = s.maxStreamQuality == q,
                            onClick = { onSetMaxStreamQuality(q) },
                            label = { Text(if (lang == AppLanguage.FA) q.labelFa else q.labelEn) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(tr("نسبت تصویر پیش‌فرض", "Default Aspect Ratio"), style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AspectMode.entries.forEach { mode ->
                        FilterChip(
                            selected = s.defaultAspect == mode,
                            onClick = { onSetDefaultAspect(mode) },
                            label = { Text(if (lang == AppLanguage.FA) mode.labelFa else mode.labelEn) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    title = tr("پخش صدا در پس‌زمینه", "Background Audio Playback"),
                    subtitle = tr("ادامه پخش صدا هنگام خروج از صفحه (مناسب موزیک و خبر)", "Keep audio playing when minimizing the player"),
                    checked = s.backgroundAudio,
                    onCheckedChange = onSetBackgroundAudio,
                )
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = tr("نمایش اطلاعات فنی کدک (Stats HUD)", "Show Live Codec & Bitrate HUD"),
                    subtitle = tr("رزولوشن، FPS، کدک ویدیو/صدا و بیت‌ریت در پلیر", "Show resolution, FPS, video/audio codec & bitrate"),
                    checked = s.showCodecHud,
                    onCheckedChange = onSetShowCodecHud,
                )
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = tr("تطبیق خودکار نرخ فریم (AFR — اندروید ۱۱+ / TV)", "Auto Frame Rate Matching (AFR — Android 11+ / TV)"),
                    subtitle = tr(
                        "همگام‌سازی بدون وقفهٔ نرخ تازه‌سازی نمایشگر با ویدیوهای ۲۵/۵۰/۶۰ فریم برای پخش روان‌تر ورزش و فیلم",
                        "Seamlessly match display refresh rate to 25/50/60fps broadcasts to reduce judder on TVs",
                    ),
                    checked = s.autoFrameRate,
                    onCheckedChange = onSetAutoFrameRate,
                )
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = tr("دی‌اینترسلِس در LibVLC (YADIF)", "Deinterlace in LibVLC (YADIF)"),
                    subtitle = tr(
                        "فعال‌سازی حذف خطوط بین‌خطی برای پخش‌های interlaced در موتور LibVLC؛ تصویر روان‌تر اما کمی نرم‌تر می‌شود",
                        "Enable deinterlacing for interlaced broadcasts in the LibVLC engine; smoother motion with slightly softer picture",
                    ),
                    checked = s.libVlcDeinterlace,
                    onCheckedChange = onSetLibVlcDeinterlace,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    tr("اندازه فونت زیرنویس", "Subtitle Font Size"),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    io.github.fourkings6114.iptv.data.SubtitleSizePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = s.subtitleSize == preset,
                            onClick = { onSetSubtitleSize(preset) },
                            label = { Text(if (lang == AppLanguage.FA) preset.labelFa else preset.labelEn) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    tr("ظاهر و رنگ زیرنویس", "Subtitle Style & Contrast"),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    io.github.fourkings6114.iptv.data.SubtitleStylePreset.entries.forEach { st ->
                        FilterChip(
                            selected = s.subtitleStyle == st,
                            onClick = { onSetSubtitleStyle(st) },
                            label = { Text(if (lang == AppLanguage.FA) st.labelFa else st.labelEn) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    tr("اولویت جهانی زبان صدا (پیش‌فرض)", "Global Preferred Audio Language"),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    io.github.fourkings6114.iptv.ui.player.AUDIO_LANGUAGE_PRESETS.forEach { (code, fa, en) ->
                        FilterChip(
                            selected = s.preferredAudioLang == code,
                            onClick = { onSetPreferredAudioLang(code) },
                            label = { Text(if (lang == AppLanguage.FA) fa else en) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    tr("اولویت جهانی زبان زیرنویس", "Global Preferred Subtitle Language"),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    io.github.fourkings6114.iptv.ui.player.SUBTITLE_LANGUAGE_PRESETS.forEach { (code, fa, en) ->
                        FilterChip(
                            selected = s.preferredSubtitleLang == code,
                            onClick = { onSetPreferredSubtitleLang(code) },
                            label = { Text(if (lang == AppLanguage.FA) fa else en) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "${tr("تأخیر همگام‌سازی زیرنویس:", "Subtitle Sync Delay:")} ${if (s.subtitleDelayMs == 0) tr("۰ ثانیه (عادی)", "0 ms (Normal)") else "+${s.subtitleDelayMs} ms"}",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.textPrimary,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 250, 500, 1000, 1500, 2500, 4000).forEach { ms ->
                        FilterChip(
                            selected = s.subtitleDelayMs == ms,
                            onClick = { onSetSubtitleDelayMs(ms) },
                            label = { Text(if (ms == 0) "0 ms" else "+${ms}ms") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }
            }
        }

        // Custom user M3U / XMLTV sources (v0.4.5 + v0.5.1 custom local naming & rename)
        if (selectedSection == SettingsSection.SOURCES) item {
            CustomSourcesSection(
                sources = state.customSources,
                activePackId = s.activePackId,
                onAddUrlSource = onAddCustomUrlSource,
                onAddXtreamSource = onAddXtreamSource,
                onOpenVodSource = onOpenVodSource,
                onImportLocalFile = onImportCustomLocalFile,
                onOpenSource = onOpenCustomSource,
                onDeleteSource = onDeleteCustomSource,
                onRenameSource = onRenameCustomSource,
            )
        }

        // Appearance, Font Size, Inline Player & Battery Saver (v0.5.0)
        if (selectedSection == SettingsSection.APPEARANCE) item {
            SettingsCard(title = tr("اندازه فونت خود برنامه", "App Font Size")) {
                Text(
                    text = tr(
                        "اندازه نوشته‌های منوها، لیست شبکه‌ها، راهنمای پخش و تنظیمات را کوچک یا بزرگ کنید.",
                        "Scale all interface text across menus, channel lists, TV guide, and settings.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                )
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppFontScale.entries.forEach { preset ->
                        val pct = (preset.scale * 100f).roundToInt()
                        FilterChip(
                            selected = s.appFontScale == preset,
                            onClick = { onSetAppFontScale(preset) },
                            label = {
                                Text(
                                    "${if (lang == AppLanguage.FA) preset.labelFa else preset.labelEn} ($pct%)",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.bgElevated)
                        .border(0.6.dp, palette.stroke, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = tr("پیش‌نمایش: شبکه ورزش (4K) — در حال پخش", "Preview: IRIB Varzesh (4K) — Watching"),
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = tr("لیگ قهرمانان اروپا · پخش زنده با کیفیت بالا", "UEFA Champions League · Live HD broadcast"),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                }
            }
        }

        if (selectedSection == SettingsSection.APPEARANCE) item {
            SettingsCard(title = tr("ظاهر OLED، چیدمان و باتری", "OLED Theme, Layout & Battery")) {
                ToggleRow(
                    title = tr("حالت صرفه‌جویی باتری", "Battery Saver Mode"),
                    subtitle = tr(
                        "سقف ۷۲۰p خودکار، اولویت دکودر سخت‌افزاری، توقف انیمیشن نقطه زنده، خاموش کردن قفل Wi-Fi و کاهش دفعات آپدیت EPG",
                        "Auto 720p cap, hardware audio preference, static live dot, disables Wi-Fi perf lock & halves EPG polling",
                    ),
                    checked = s.batterySaver,
                    onCheckedChange = onSetBatterySaver,
                )
                Spacer(Modifier.height(12.dp))
                ToggleRow(
                    title = tr("پخش زنده در بالای لیست شبکه‌ها", "Inline Player Above Channel List"),
                    subtitle = tr(
                        "پخش فوری ۱۶:۹ در بالای تب شبکه‌ها با تعویض سریع (با خروج از صفحه خودکار آزاد می‌شود)",
                        "Sticky 16:9 live player on the Live TV tab (automatically released when leaving the tab)",
                    ),
                    checked = s.inlinePlayerEnabled,
                    onCheckedChange = onSetInlinePlayerEnabled,
                )
                Spacer(Modifier.height(14.dp))
                Text(tr("زبان برنامه", "App Language"), style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = s.language == AppLanguage.FA,
                        onClick = { onSetLanguage(AppLanguage.FA) },
                        label = { Text("فارسی (RTL)") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                            selectedLabelColor = palette.accent,
                        ),
                    )
                    FilterChip(
                        selected = s.language == AppLanguage.EN,
                        onClick = { onSetLanguage(AppLanguage.EN) },
                        label = { Text("English (LTR)") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                            selectedLabelColor = palette.accent,
                        ),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = tr("رنگ تاکیدی تم OLED (۱۶ رنگ)", "OLED Accent Color (16 Presets)"),
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textPrimary,
                    )
                    Text(
                        text = if (lang == AppLanguage.FA) s.accent.labelFa else s.accent.labelEn,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccentPreset.entries.chunked(4).forEach { rowPresets ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowPresets.forEach { preset ->
                                val active = preset == s.accent
                                val c1 = Color(preset.primaryHex)
                                val c2 = Color(preset.secondaryHex)
                                val checkColor = if (c1.luminance() > 0.35f) Color(0xFF040812) else Color.White
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(if (active) c1.copy(alpha = 0.14f) else palette.bgElevated)
                                        .border(
                                            width = if (active) 1.2.dp else 0.7.dp,
                                            color = if (active) c1 else palette.stroke,
                                            shape = RoundedCornerShape(13.dp),
                                        )
                                        .clickable { onSetAccent(preset) }
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(Brush.linearGradient(listOf(c1, c2)))
                                            .border(
                                                width = if (active) 2.2.dp else 1.dp,
                                                color = if (active) Color.White else palette.strokeStrong,
                                                shape = CircleShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (active) {
                                            Text("✓", color = checkColor, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Text(
                                        text = if (lang == AppLanguage.FA) preset.labelFa else preset.labelEn,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (active) palette.textPrimary else palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            repeat(4 - rowPresets.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                ToggleRow(
                    title = tr("نمایش شماره شبکه‌ها (tvg-chno)", "Show Channel Numbers"),
                    subtitle = null,
                    checked = s.showChannelNumbers,
                    onCheckedChange = onSetShowNumbers,
                )
            }
        }

        // Favorites Backup & Restore (schema v6; credential-like source URLs are omitted)
        if (selectedSection == SettingsSection.PRIVACY) item {
            SettingsCard(title = tr("پشتیبان‌گیری علاقه‌مندی‌ها و پوشه‌ها (v6)", "Backup & Restore Library (v6)")) {
                Text(
                    text = tr(
                        "شامل علاقه‌مندی‌ها، پوشه‌ها، شبکه‌های پین‌شده، منابع آنلاینِ بدون نشانهٔ رمز و تنظیمات ظاهر و پخش است. URLهایی که شبیه رمز یا token باشند حذف می‌شوند و شمارشان در JSON ثبت می‌شود؛ پس از بازیابی ممکن است لازم باشد آن منابع را دوباره وارد کنید. بکاپ‌های قدیمی ممکن است URL منابع نسخه‌های قبلی را بازیابی کنند؛ خروجی جدید دوباره آن‌ها را فیلتر می‌کند. فایل‌های M3U محلی، رمزها و مجوزهای دستگاه منتقل نمی‌شوند. سازگار با بکاپ‌های v1–v6.",
                        "Includes favorites, folders, pinned channels, public-looking remote sources and selected display/playback settings. Credential-looking or signed URLs are omitted and counted; re-add those sources after restore if needed. Older backups may restore source URLs accepted by previous versions, but new exports filter them again. Local M3U files, secrets and device permissions are excluded. Reads v1–v6 backups.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onExportFavorites,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(AppIcons.Upload, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("خروجی JSON", "Export JSON"), color = palette.textPrimary)
                    }
                    OutlinedButton(
                        onClick = onImportFavorites,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(AppIcons.Download, null, tint = palette.emerald, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("بازیابی JSON", "Import JSON"), color = palette.textPrimary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onExportSharedFavorites,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(AppIcons.Upload, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        tr("خروجی مشترک علاقه‌مندی‌ها (برای ویندوز)", "Export shared favorites (for Windows)"),
                        color = palette.textPrimary,
                    )
                }
                Text(
                    text = tr(
                        "فایل سبک فقط‌علاقه‌مندی برای انتقال بین اندروید و 4Kings TV Desktop؛ واردکردن آن (اینجا یا در ویندوز) علاقه‌مندی‌های فعلی را نگه می‌دارد و فقط موارد جدید را اضافه می‌کند.",
                        "A small favorites-only file to move favorites between Android and 4Kings TV Desktop. Importing it (here or on Windows) keeps existing favorites and only adds new ones.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                )
            }
        }

        // App Updates & About
        if (selectedSection == SettingsSection.ABOUT) item {
            SettingsCard(title = tr("به‌روزرسانی و درباره برنامه", "Updates & About")) {
                Text(
                    text = "4Kings TV v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${if (BuildConfig.IS_FOSS) "FOSS (GPL-3.0)" else "Standard"}",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                )
                Text(
                    text = "${tr("متصل به:", "Connected to:")} github.com/${BuildConfig.GITHUB_REPO}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onCheckUpdate,
                        enabled = !state.updateChecking,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.cardHighlight, contentColor = palette.textPrimary),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            if (state.updateChecking) tr("در حال بررسی...", "Checking...")
                            else tr("بررسی آپدیت APK", "Check APK Update")
                        )
                    }
                    OutlinedButton(
                        onClick = { onOpenUrl(RepoCatalog.repoWebUrl) },
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("GitHub", color = palette.accent)
                    }
                    OutlinedButton(
                        onClick = { onOpenUrl(RepoCatalog.pagesBaseUrl + RepoCatalog.userGuidePagePath) },
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(tr("راهنمای فارسی", "Persian Guide"), color = palette.accent)
                    }
                }
                state.updateInfo?.let { upd ->
                    Spacer(Modifier.height(10.dp))
                    if (upd.isNewer) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.emerald.copy(alpha = 0.14f))
                                .border(0.8.dp, palette.emerald.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                .padding(12.dp),
                        ) {
                            Text(
                                text = "${tr("نسخه جدید آماده است:", "New version available:")} ${upd.tagName}",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.emerald,
                                fontWeight = FontWeight.Bold,
                            )
                            val sizeStr = Formatters.formatBytes(upd.apkSizeBytes)
                            val isCiBuild = io.github.fourkings6114.iptv.data.BuildSummaryParser.isEphemeralCiApk(upd.apkFileName)
                            if (sizeStr.isNotEmpty() || upd.apkFileName.isNotBlank()) {
                                Text(
                                    text = listOfNotNull(
                                        upd.apkFileName.ifBlank { "APK" },
                                        sizeStr.takeIf { it.isNotEmpty() },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                )
                            }
                            if (upd.apkDownloadUrl != null) {
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isCiBuild) AppIcons.ShieldLock else AppIcons.ShieldCheck,
                                        contentDescription = null,
                                        tint = if (isCiBuild) palette.gold else palette.emerald,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = if (isCiBuild) {
                                            tr("کلید موقت CI (-ci)", "Ephemeral CI key (-ci)")
                                        } else {
                                            tr("امضای رسمی دائمی (آپدیت مستقیم بدون حذف اپ) ✓", "Official release key (in-place upgrade) ✓")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isCiBuild) palette.gold else palette.emerald,
                                    )
                                }
                            }
                            val highlights = remember(upd.releaseNotes) {
                                io.github.fourkings6114.iptv.data.BuildSummaryParser.summarizeReleaseNotes(upd.releaseNotes, maxLines = 4)
                            }
                            if (highlights.isNotEmpty()) {
                                var showNotes by remember(upd.tagName) { mutableStateOf(true) }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = if (showNotes) {
                                        tr("▾ خلاصه تغییرات نسخه جدید", "▾ What's new in this release")
                                    } else {
                                        tr("▸ نمایش خلاصه تغییرات", "▸ Show release highlights")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.accent,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { showNotes = !showNotes },
                                )
                                if (showNotes) {
                                    Spacer(Modifier.height(4.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        highlights.forEach { bullet ->
                                            Text(
                                                text = "• $bullet",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.textSecondary,
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            val dl = state.updateDownload
                            when (dl.phase) {
                                UpdateDownloadPhase.DOWNLOADING -> {
                                    LinearProgressIndicator(
                                        progress = { dl.progress.coerceIn(0.02f, 1f) },
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                                        color = palette.emerald,
                                        trackColor = Color.White.copy(alpha = 0.1f),
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "${(dl.progress * 100).toInt()}% · ${Formatters.formatBytes(dl.downloadedBytes)} / ${Formatters.formatBytes(dl.totalBytes)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textPrimary,
                                        )
                                        TextButton(onClick = onCancelDownload) {
                                            Text(tr("لغو", "Cancel"), color = palette.rose)
                                        }
                                    }
                                }
                                UpdateDownloadPhase.VERIFYING -> {
                                    Text(
                                        text = tr("در حال بررسی SHA-256 و امضای دیجیتال APK...", "Verifying SHA-256 checksum & APK signature..."),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.accent,
                                    )
                                }
                                UpdateDownloadPhase.READY, UpdateDownloadPhase.NEEDS_PERMISSION -> {
                                    if (dl.sha256Verified) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(AppIcons.ShieldCheck, null, tint = palette.emerald, modifier = Modifier.size(16.dp))
                                            Text(
                                                text = if (dl.signatureVerified) {
                                                    tr("اصالت SHA-256 و امضای دیجیتال تأیید شد ✓", "SHA-256 & signing certificate verified ✓")
                                                } else {
                                                    tr("اصالت SHA-256 تأیید شد ✓", "SHA-256 verified ✓")
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.emerald,
                                            )
                                        }
                                        Spacer(Modifier.height(6.dp))
                                    }
                                    if (dl.phase == UpdateDownloadPhase.NEEDS_PERMISSION) {
                                        Text(
                                            text = tr(
                                                "برای نصب خودکار، مجوز «نصب از منابع ناشناس» را برای 4Kings TV فعال کنید.",
                                                "Enable 'Install unknown apps' for 4Kings TV to install directly.",
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.gold,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                    }
                                    Button(
                                        onClick = onInstallUpdate,
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.emerald, contentColor = Color(0xFF02140D)),
                                        shape = RoundedCornerShape(10.dp),
                                    ) {
                                        Text(
                                            text = if (dl.phase == UpdateDownloadPhase.NEEDS_PERMISSION) {
                                                tr("فعال‌سازی مجوز و نصب", "Allow & Install APK")
                                            } else {
                                                tr("نصب APK دانلودشده", "Install Downloaded APK")
                                            },
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                else -> {
                                    if (dl.phase == UpdateDownloadPhase.ERROR) {
                                        val errMsg = if (s.language == AppLanguage.FA) dl.errorFa else dl.errorEn
                                        if (!errMsg.isNullOrBlank()) {
                                            Text(errMsg, style = MaterialTheme.typography.labelSmall, color = palette.rose)
                                            Spacer(Modifier.height(6.dp))
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (upd.apkDownloadUrl != null) {
                                            Button(
                                                onClick = { onDownloadUpdate(upd) },
                                                colors = ButtonDefaults.buttonColors(containerColor = palette.emerald, contentColor = Color(0xFF02140D)),
                                                shape = RoundedCornerShape(10.dp),
                                            ) {
                                                Icon(AppIcons.Download, null, Modifier.size(16.dp))
                                                Spacer(Modifier.width(5.dp))
                                                Text(tr("دانلود و نصب خودکار", "Download & Install"), fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { onOpenUrl(upd.apkDownloadUrl ?: upd.htmlUrl) },
                                            shape = RoundedCornerShape(10.dp),
                                        ) {
                                            Text(tr("مرورگر", "Browser"), color = palette.textPrimary)
                                        }
                                    }
                                    if (upd.apkFileName.contains("-ci.apk", ignoreCase = true)) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = tr(
                                                "نکته: بیلدهای -ci با کلید موقت امضا شده‌اند؛ اگر نصب نشد ابتدا نسخه قبلی را حذف کنید (یا کلید دائمی ANDROID_KEYSTORE_* تنظیم کنید).",
                                                "Note: -ci builds use an ephemeral key; uninstall the previous version first if Android rejects the upgrade (or configure ANDROID_KEYSTORE_*).",
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textMuted,
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            text = tr("شما آخرین نسخه (${upd.tagName}) را نصب دارید ✓", "You are up to date (${upd.tagName}) ✓"),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.emerald,
                        )
                    }
                }
                state.updateError?.let { err ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "${tr("خطا در بررسی نسخه:", "Update check failed:")} $err",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                    )
                }
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    title = tr("بررسی خودکار آپدیت در پس‌زمینه", "Background update notifications"),
                    subtitle = tr("به‌صورت پیش‌فرض خاموش است؛ با روشن‌کردن، هر ۲۴ ساعت بررسی می‌شود و در Android 13+ اجازهٔ اعلان درخواست می‌شود", "Off by default. When enabled, checks GitHub Releases every 24h; Android 13+ asks for notification access at that point."),
                    checked = s.autoCheckUpdates,
                    onCheckedChange = onSetBackgroundUpdateCheck,
                )
            }
        }

        // Phase 3: Parental Control (4-digit PIN, Kids Mode, Locked Groups, Hidden Channels)
        if (selectedSection == SettingsSection.PRIVACY) item {
            val hiddenChannelCount = remember(state.channelOverrides) {
                state.channelOverrides.values.count { it.hidden }
            }
            SettingsCard(title = tr("کنترل والدین و قفل PIN", "Parental Control & PIN Lock")) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onSetParentalPin,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color(0xFF04101B)),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(AppIcons.ShieldLock, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (s.hasParentalPin) tr("تغییر رمز ۴ رقمی", "Change PIN") else tr("تنظیم رمز ۴ رقمی", "Set 4-Digit PIN"),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (s.hasParentalPin) {
                        if (state.parentalUnlocked) {
                            OutlinedButton(onClick = onLockParentalNow, shape = RoundedCornerShape(10.dp)) {
                                Text(tr("قفل فوری", "Lock Now"), color = palette.gold)
                            }
                        }
                        OutlinedButton(onClick = onClearParentalPin, shape = RoundedCornerShape(10.dp)) {
                            Text(tr("حذف رمز", "Remove"), color = palette.rose)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    title = tr("مسدودکردن اسکرین‌شات در صفحهٔ رمز", "Block Screenshots on PIN Screen"),
                    subtitle = tr(
                        "هنگام نمایش صفحهٔ ورود رمز والدین، از گرفتن اسکرین‌شات و ضبط صفحه جلوگیری می‌کند",
                        "Prevents screenshots and screen recording while the parental PIN pad is shown",
                    ),
                    checked = s.blockScreenshotsOnPin,
                    onCheckedChange = onSetBlockScreenshotsOnPin,
                )
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = tr("قفل کل اپ با PIN هنگام بازشدن", "Lock App with PIN on Launch"),
                    subtitle = tr(
                        "با همان رمز والدین؛ هنگام اجرای برنامه ابتدا رمز خواسته می‌شود",
                        "Uses your parental PIN; the app asks for it on every launch",
                    ),
                    checked = s.appLockEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && !s.hasParentalPin) onSetParentalPin() else onSetAppLockEnabled(enabled)
                    },
                )
                if (s.appLockEnabled) {
                    Spacer(Modifier.height(8.dp))
                    ToggleRow(
                        title = tr("بازگشایی با اثر انگشت/چهره", "Unlock with Biometrics"),
                        subtitle = tr(
                            "در صورت پشتیبانی دستگاه (اندروید ۱۱ به بالا) در صفحه قفل نمایش داده می‌شود",
                            "Shown on the lock screen when the device supports it (Android 11+)",
                        ),
                        checked = s.appLockBiometricEnabled,
                        onCheckedChange = onSetAppLockBiometricEnabled,
                    )
                }
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = tr("حالت کودک (Kids Mode)", "Kids Mode"),
                    subtitle = tr("فقط شبکه‌های کودک و خانواده را نمایش می‌دهد", "Show only kid-friendly & family channels"),
                    checked = s.kidsMode,
                    onCheckedChange = onSetKidsMode,
                )
                if (s.hasParentalPin) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { showLockedGroupsSheet = true },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "${tr("مدیریت دسته‌های قفل‌شده", "Locked Groups")} (${s.lockedGroups.size})",
                            color = palette.textPrimary,
                        )
                    }
                }
                if (hiddenChannelCount > 0) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onUnhideAllChannels,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "${tr("بازگردانی شبکه‌های مخفی", "Restore Hidden Channels")} ($hiddenChannelCount)",
                            color = palette.accent,
                        )
                    }
                }
            }
        }

        // Phase 3: Live DVR Recording Limits
        if (selectedSection == SettingsSection.ADVANCED) item {
            SettingsCard(title = tr("ضبط زنده (DVR) · Movies/4KingsTV", "Live Recording (DVR) Limits")) {
                Text(
                    text = "${tr("حداکثر مدت هر ضبط:", "Max duration:")} ${s.dvrMaxMinutes} ${tr("دقیقه", "min")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(30, 60, 120, 240).forEach { m ->
                        val active = s.dvrMaxMinutes == m
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) palette.accent else palette.bgElevated)
                                .border(0.75.dp, if (active) palette.accent else palette.stroke, RoundedCornerShape(10.dp))
                                .clickable { onSetRecordingMaxMinutes(m) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "$m ${tr("دقیقه", "m")}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) Color(0xFF04101B) else palette.textPrimary,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "${tr("سقف حجم هر فایل ضبط:", "Max file size:")} ${s.dvrMaxSizeMb} MB",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(512, 1024, 2048, 4096).forEach { mb ->
                        val active = s.dvrMaxSizeMb == mb
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) palette.accent else palette.bgElevated)
                                .border(0.75.dp, if (active) palette.accent else palette.stroke, RoundedCornerShape(10.dp))
                                .clickable { onSetRecordingMaxMb(mb) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = if (mb >= 1024) "${mb / 1024} GB" else "$mb MB",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) Color(0xFF04101B) else palette.textPrimary,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = tr("پوشه ذخیره ضبط‌ها (MediaStore):", "DVR export folder (MediaStore):"),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    io.github.fourkings6114.iptv.data.DvrStorageFolder.entries.forEach { folder ->
                        val active = s.dvrFolder == folder
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) palette.accent else palette.bgElevated)
                                .border(0.75.dp, if (active) palette.accent else palette.stroke, RoundedCornerShape(10.dp))
                                .clickable { onSetDvrFolder(folder) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = if (lang == AppLanguage.FA) folder.labelFa else folder.labelEn,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) Color(0xFF04101B) else palette.textPrimary,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        // v0.4.1: Rootless Streaming & Network Optimizations
        if (selectedSection == SettingsSection.ADVANCED) item {
            SettingsCard(title = tr("بهینه‌سازی شبکه و روان‌تر شدن استریم", "Streaming & Network Optimization")) {
                Text(
                    text = tr(
                        "تنظیمات استاندارد اندروید (بدون نیاز به روت) برای کاهش لگ، بافر سریع‌تر و اولویت ویدیو در Wi-Fi (همراه با بافر سوکت ۵۱۲KB و Keep-Alive).",
                        "Standard rootless Android optimizations for smoother playback (includes 512 KB TCP receive buffer, persistent HLS keep-alive & smart retry).",
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = tr("اولویت ویدیو در Wi-Fi (DSCP / WMM)", "Wi-Fi Video Priority (DSCP / WMM)"),
                    subtitle = tr("برچسب‌گذاری بسته‌های استریم با AF41 (AC_VI) برای روترهای دارای WMM/QoS", "Tag stream sockets with DSCP AF41 (0x88) for WMM/QoS routers"),
                    checked = s.dscpVideoPriority,
                    onCheckedChange = onSetDscpVideoPriority,
                )
                ToggleRow(
                    title = tr("قفل کارایی Wi-Fi حین پخش", "Wi-Fi Performance Lock"),
                    subtitle = tr("جلوگیری از صرفه‌جویی انرژی Wi-Fi هنگام تماشا (کاهش جهش پینگ)", "Hold Low-Latency / High-Perf WifiLock while actively playing"),
                    checked = s.wifiPerfLock,
                    onCheckedChange = onSetWifiPerfLock,
                )
                ToggleRow(
                    title = tr("محدودسازی دانلودهای داخلی حین پخش", "Pause background traffic during playback"),
                    subtitle = tr("کاهش هم‌زمانی لوگوها و تعویق سینک پس‌زمینه تا وقتی پلیر باز است", "Throttle icon downloads & defer SyncWorker while watching live"),
                    checked = s.pauseBgDuringPlayback,
                    onCheckedChange = onSetPauseBgDuringPlayback,
                )
                ToggleRow(
                    title = tr("انتخاب خودکار سریع‌ترین میرور (QoS)", "Auto-select fastest mirror (QoS)"),
                    subtitle = tr("مرتب‌سازی لینک‌های جایگزین بر اساس درصد موفقیت و زمان بازشدن (TTFF)", "Rank channel mirrors using per-host reliability & open time"),
                    checked = s.smartMirrorQos,
                    onCheckedChange = onSetSmartMirrorQos,
                )
                ToggleRow(
                    title = tr("ترجیح IPv4 در DNS", "Prefer IPv4 DNS (with IPv6 fallback)"),
                    subtitle = tr("مناسب خطوطی که IPv6 ناپایدار دارند؛ روی شبکه‌های فقط-IPv6 بدون مشکل کار می‌کند", "Helpful on flaky dual-stack lines; keeps IPv6 as automatic fallback"),
                    checked = s.preferIpv4,
                    onCheckedChange = onSetPreferIpv4,
                )
            }
        }

        // Phase 4: Disk-backed Timeshift Buffer (v0.4.1 single-stream tee)
        if (selectedSection == SettingsSection.ADVANCED) item {
            SettingsCard(title = tr("تایم‌شیفت دیسکی تک‌استریم (Timeshift)", "Single-Stream Disk Timeshift")) {
                Text(
                    text = tr(
                        "ذخیرهٔ مستقیم همان استریم در حال پخش روی بافر چرخشی ۲فایله (بدون اتصال دوم و بدون مصرف دوبرابر اینترنت) برای عقب‌بردن MPEG-TS زنده.",
                        "Tees ExoPlayer's active stream into a 2-part rolling disk ring (zero second connection / zero double bandwidth) for rewinding live MPEG-TS.",
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    io.github.fourkings6114.iptv.data.TimeshiftMode.entries.forEach { mode ->
                        val active = s.timeshiftMode == mode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) palette.accent else palette.bgElevated)
                                .border(0.75.dp, if (active) palette.accent else palette.stroke, RoundedCornerShape(10.dp))
                                .clickable { onSetTimeshiftMode(mode) }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = if (lang == AppLanguage.FA) mode.labelFa else mode.labelEn,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) Color(0xFF04101B) else palette.textPrimary,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
                if (s.timeshiftMode.isDisk) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "${tr("سقف حجم فایل تایم‌شیفت:", "Timeshift file size cap:")} ${s.timeshiftMaxMb} MB",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(256, 512, 1024, 2048).forEach { mb ->
                            val active = s.timeshiftMaxMb == mb
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) palette.accent else palette.bgElevated)
                                    .border(0.75.dp, if (active) palette.accent else palette.stroke, RoundedCornerShape(10.dp))
                                    .clickable { onSetTimeshiftMaxMb(mb) }
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = if (mb >= 1024) "${mb / 1024} GB" else "$mb MB",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) Color(0xFF04101B) else palette.textPrimary,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Phase 4: Multi-User Profiles & Optional WebDAV Sync
        if (selectedSection == SettingsSection.PRIVACY) item {
            val activeProfile = state.profiles.firstOrNull { it.id == s.activeProfileId }
            SettingsCard(title = tr("پروفایل‌های کاربری و همگام‌سازی WebDAV", "Profiles & Optional WebDAV Sync")) {
                Text(
                    text = tr(
                        "پروفایل فعال: ${activeProfile?.name ?: "اصلی"} · هر پروفایل علاقه‌مندی‌ها، پین‌ها و حالت کودک مجزا دارد.",
                        "Active profile: ${activeProfile?.name ?: "Primary"} · Isolated favorites, pins & Kids mode per user.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onOpenProfiles,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color(0xFF04101B)),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(AppIcons.User, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(tr("مدیریت پروفایل‌ها (${state.profiles.size})", "Switch / Manage Profiles"), fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onOpenWebDav,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(AppIcons.CloudSync, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (s.hasWebDav) tr("همگام‌سازی WebDAV ✓", "WebDAV Sync ✓") else tr("تنظیم WebDAV", "Setup WebDAV"),
                            color = palette.textPrimary,
                        )
                    }
                }
            }
        }

        // Phase 4: Network / QoS Diagnostics, Logo Mirror & Android TV / TIF
        if (selectedSection == SettingsSection.ADVANCED) item {
            SettingsCard(title = tr("عیب‌یابی شبکه / QoS و Android TV", "Network / QoS Diagnostics & Android TV")) {
                Text(
                    text = tr(
                        "میرور اختصاصی لوگو: ${state.logoMirrorCount} آیکون کش‌شده · آمار QoS: ${state.hostQos.size} هاست",
                        "Self-hosted logo mirror: ${state.logoMirrorCount} icons indexed · QoS hosts: ${state.hostQos.size}",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onOpenDiagnostics,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color(0xFF04101B)),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(AppIcons.Activity, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(tr("تست شبکه و آمار QoS", "Diagnostics & QoS"), fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onSyncAndroidTv,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(AppIcons.Tv, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(tr("همگام‌سازی خانه TV / TIF", "Sync TV Home / TIF"), color = palette.textPrimary)
                    }
                }
            }
        }
    }

    // Locked Groups Manager Sheet
    if (showLockedGroupsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showLockedGroupsSheet = false },
            containerColor = palette.bgElevated,
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text(
                    text = tr("قفل دسته‌های شبکه با رمز PIN", "Lock Channel Groups with PIN"),
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(state.allGroupNames, key = { "lock_grp_$it" }) { group ->
                        val locked = group in s.lockedGroups
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleLockedGroup(group) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = locked, onCheckedChange = { onToggleLockedGroup(group) })
                            Spacer(Modifier.width(8.dp))
                            Text(groupTitle(group), style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                        }
                    }
                }
            }
        }
    }

    // Full Uncapped Changelog Bottom Sheet
    if (showChangelogSheet && state.summary != null) {
        val sum = state.summary
        ModalBottomSheet(
            onDismissRequest = { showChangelogSheet = false },
            containerColor = palette.bgElevated,
        ) {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item {
                    Text(
                        text = tr("تغییرات کامل آخرین بیلد", "Full Latest Build Changes"),
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary,
                    )
                    Text(
                        text = Formatters.shortIsoUtc(sum.generatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                if (sum.addedChannels.isNotEmpty()) {
                    item {
                        Text(
                            text = "${tr("اضافه‌شده", "Added")} (${sum.addedChannels.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.emerald,
                        )
                    }
                    items(sum.addedChannels) { name ->
                        Text("  + $name", style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
                    }
                }
                if (sum.recoveredChannels.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${tr("بازیابی‌شده", "Recovered")} (${sum.recoveredChannels.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.accent,
                        )
                    }
                    items(sum.recoveredChannels) { name ->
                        Text("  ↺ $name", style = MaterialTheme.typography.bodySmall, color = palette.textPrimary)
                    }
                }
                if (sum.removedChannels.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${tr("حذف‌شده", "Removed")} (${sum.removedChannels.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.rose,
                        )
                    }
                    items(sum.removedChannels) { name ->
                        Text("  − $name", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    }
                }
                if (sum.addedChannels.isEmpty() && sum.recoveredChannels.isEmpty() && sum.removedChannels.isEmpty()) {
                    item {
                        Text(
                            text = tr("در آخرین بیلد تغییری در فهرست شبکه‌ها ثبت نشده است.", "No channel list changes in the latest build."),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textMuted,
                        )
                    }
                }
                item { Spacer(Modifier.height(22.dp)) }
            }
        }
    }

    // Hidden Groups Manager Sheet
    if (showHiddenGroupsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showHiddenGroupsSheet = false },
            containerColor = palette.bgElevated,
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("نمایش / مخفی کردن دسته‌ها", "Show / Hide Groups"),
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary,
                    )
                    TextButton(onClick = onResetHiddenGroups) {
                        Text(tr("نمایش همه", "Show all"), color = palette.accent)
                    }
                }
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(state.allGroupNames) { group ->
                        val visible = group !in s.hiddenGroups
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleHiddenGroup(group) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = visible, onCheckedChange = { onToggleHiddenGroup(group) })
                            Spacer(Modifier.width(8.dp))
                            Text(groupTitle(group), style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.card)
            .border(0.75.dp, palette.stroke, shape)
            .padding(16.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = palette.textPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(12.dp))
        content()
    }
}

@Composable
private fun MiniStat(value: String, label: String, color: Color, modifier: Modifier = Modifier) {
    val palette = LocalOledPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(palette.bgElevated)
            .border(0.6.dp, palette.stroke, RoundedCornerShape(12.dp))
            .padding(10.dp),
    ) {
        Text(value, style = MaterialTheme.typography.titleSmall, color = color, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = LocalOledPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = palette.textPrimary)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
            }
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}
