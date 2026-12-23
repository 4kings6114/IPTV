package io.github.fourkings6114.iptv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.BuildConfig
import io.github.fourkings6114.iptv.data.AppFontScale
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.ui.MainUiState
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.tvFocusRing
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

internal enum class SettingsSection(
    val titleFa: String,
    val titleEn: String,
) {
    PLAYER("پخش‌کننده و زیرنویس", "Player & Subtitles"),
    SOURCES("منابع و راهنمای پخش", "Sources & TV Guide"),
    APPEARANCE("ظاهر، فونت و باتری", "Appearance, Font & Battery"),
    PRIVACY("حریم خصوصی و بکاپ", "Privacy & Backup"),
    ADVANCED("ابزارهای پیشرفته", "Advanced Tools"),
    ABOUT("به‌روزرسانی و درباره برنامه", "Updates & About"),
}

private data class SettingsMenuEntry(
    val section: SettingsSection,
    val icon: ImageVector,
    val gradStart: Color,
    val gradEnd: Color,
    val subtitleFa: String,
    val subtitleEn: String,
    val keywords: String,
    val badgeText: String? = null,
    val badgeColor: Color? = null,
)

@Composable
internal fun SettingsSubPageHeader(
    section: SettingsSection,
    onBack: () -> Unit,
) {
    val palette = LocalOledPalette.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onBack)
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = tr("بازگشت", "Back"),
                tint = palette.accent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = tr("تنظیمات", "Settings"),
                style = MaterialTheme.typography.labelLarge,
                color = palette.accent,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = tr(section.titleFa, section.titleEn),
            style = MaterialTheme.typography.headlineSmall,
            color = palette.textPrimary,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
internal fun SettingsHubOverview(
    state: MainUiState,
    query: String,
    onQueryChange: (String) -> Unit,
    onSelectSection: (SettingsSection) -> Unit,
    onSyncAllNow: () -> Unit,
    onOpenChangelog: () -> Unit,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    val s = state.settings
    val flavorLabel = if (BuildConfig.IS_FOSS) "FOSS" else "Standard"

    val entries = remember(state.customSources.size, s.batterySaver, s.appFontScale, s.hasParentalPin, lang) {
        val appearanceBadge = when {
            s.batterySaver -> if (lang == AppLanguage.FA) "ذخیره باتری" else "Eco"
            s.appFontScale != AppFontScale.NORMAL -> if (lang == AppLanguage.FA) s.appFontScale.labelFa else s.appFontScale.labelEn
            else -> null
        }
        listOf(
            SettingsMenuEntry(
                section = SettingsSection.PLAYER,
                icon = AppIcons.Equalizer,
                gradStart = Color(0xFF0284C7),
                gradEnd = Color(0xFF4F46E5),
                subtitleFa = "کیفیت، FFmpeg، بافر، زبان صدا/زیرنویس، تأخیر، AFR",
                subtitleEn = "ABR quality, FFmpeg, buffer, audio/sub, delay, AFR",
                keywords = "player engine ffmpeg audio subtitle delay abr quality buffer aspect background hud afr پخش زیرنویس صدا بافر کیفیت تاخیر فریم",
            ),
            SettingsMenuEntry(
                section = SettingsSection.SOURCES,
                icon = AppIcons.Guide,
                gradStart = Color(0xFF0D9488),
                gradEnd = Color(0xFF0284C7),
                subtitleFa = if (state.customSources.isNotEmpty()) {
                    "همگام‌سازی EPG، کش لوگو، منابع دلخواه M3U (${state.customSources.size})"
                } else {
                    "همگام‌سازی EPG، کش لوگو، آفست ساعت، M3U دلخواه"
                },
                subtitleEn = if (state.customSources.isNotEmpty()) {
                    "EPG sync, logo cache, custom M3U/XMLTV (${state.customSources.size})"
                } else {
                    "EPG sync, logo cache, offset, custom M3U/XMLTV"
                },
                keywords = "sync epg guide logo cache offset hidden groups custom source m3u xmltv playlist همگام راهنما لوگو کش ساعت مخفی منبع دلخواه پلی لیست",
            ),
            SettingsMenuEntry(
                section = SettingsSection.APPEARANCE,
                icon = AppIcons.Sparkles,
                gradStart = Color(0xFF7C3AED),
                gradEnd = Color(0xFFDB2777),
                subtitleFa = "فونت (${(s.appFontScale.scale * 100).toInt()}٪)، ۱۶ رنگ OLED، ذخیره باتری، زبان",
                subtitleEn = "Font (${(s.appFontScale.scale * 100).toInt()}%), 16 OLED colors, battery, language",
                keywords = "theme oled accent language persian english font size scale text small large battery saver eco inline player number ظاهر تم رنگ زبان فارسی فونت کوچک بزرگ باتری صرفه جویی پخش بالا شماره",
                badgeText = appearanceBadge,
                badgeColor = if (s.batterySaver) Color(0xFF10B981) else Color(0xFF38BDF8),
            ),
            SettingsMenuEntry(
                section = SettingsSection.PRIVACY,
                icon = AppIcons.ShieldLock,
                gradStart = Color(0xFFEA580C),
                gradEnd = Color(0xFFDC2626),
                subtitleFa = "قفل والدین (PIN)، حالت کودک، بکاپ JSON v5، WebDAV",
                subtitleEn = "Parental PIN, kids mode, JSON v5 backup, WebDAV",
                keywords = "parental pin lock kids backup export import json restore profile webdav والدین رمز قفل کودک بکاپ پشتیبان بازیابی پروفایل",
                badgeText = if (s.hasParentalPin) "PIN" else null,
                badgeColor = Color(0xFFFBBF24),
            ),
            SettingsMenuEntry(
                section = SettingsSection.ADVANCED,
                icon = AppIcons.Activity,
                gradStart = Color(0xFF475569),
                gradEnd = Color(0xFF1E293B),
                subtitleFa = "ضبط DVR، تایم‌شیفت، قفل Wi-Fi، عیب‌یابی QoS و TV",
                subtitleEn = "DVR limits, timeshift, Wi-Fi lock, QoS & Android TV",
                keywords = "dvr record timeshift network wifi lock dscp ipv4 qos mirror diagnostic android tv battery ضبط تایم شیفت شبکه وای فای عیب یابی تلویزیون باتری",
            ),
        )
    }

    val normalized = query.trim().lowercase()
    val filtered = remember(entries, normalized) {
        if (normalized.isEmpty()) entries
        else entries.filter {
            it.section.titleFa.lowercase().contains(normalized) ||
                it.section.titleEn.lowercase().contains(normalized) ||
                it.subtitleFa.lowercase().contains(normalized) ||
                it.subtitleEn.lowercase().contains(normalized) ||
                it.keywords.contains(normalized)
        }
    }
    val showAbout = normalized.isEmpty() ||
        "update about version apk foss standard sha256 github اپدیت آپدیت بروزرسانی نسخه درباره".contains(normalized) ||
        SettingsSection.ABOUT.titleFa.lowercase().contains(normalized) ||
        SettingsSection.ABOUT.titleEn.lowercase().contains(normalized)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Calm header: title + compact version pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = tr("تنظیمات", "Settings"),
                style = MaterialTheme.typography.headlineMedium,
                color = palette.textPrimary,
                fontWeight = FontWeight.Bold,
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(palette.card)
                    .border(0.75.dp, palette.stroke, RoundedCornerShape(99.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "v${BuildConfig.VERSION_NAME} · $flavorLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
            }
        }

        // Instant settings search bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(palette.card)
                .border(0.75.dp, palette.stroke, RoundedCornerShape(13.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, null, tint = palette.textMuted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        text = tr("جستجو (فونت، باتری، زیرنویس، PIN، M3U)...", "Search (font, battery, subtitle, PIN, M3U)..."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Filled.Close, null, tint = palette.textMuted, modifier = Modifier.size(15.dp))
                }
            }
        }

        // Single calm Repository Health Strip (replaces bulky 4-stat grid + 3 button wall)
        if (normalized.isEmpty()) {
            val sum = state.summary
            val liveEpg = sum?.let { if (it.pagesMainCovered > 0) it.pagesMainCovered else it.epgCovered } ?: 0
            val headline = if (sum != null) {
                "${Formatters.formatCount(sum.channels)} ${tr("شبکه", "ch")} · ${Formatters.formatCount(liveEpg)} EPG"
            } else {
                "${Formatters.formatCount(state.allChannels.size)} ${tr("شبکه آماده", "channels ready")}"
            }
            val syncedText = if (state.sync.isSyncing) {
                tr("در حال همگام‌سازی...", "Syncing...")
            } else {
                "${tr("به‌روزرسانی:", "Synced:")} ${Formatters.formatRelativeAge(state.lastSyncMs, lang)}"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.card)
                    .border(0.75.dp, palette.stroke, RoundedCornerShape(18.dp))
                    .clickable(enabled = sum != null, onClick = onOpenChangelog)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (state.sync.isSyncing) palette.accent else palette.emerald),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = syncedText,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(palette.accent.copy(alpha = 0.14f))
                        .border(0.7.dp, palette.accent.copy(alpha = 0.4f), RoundedCornerShape(99.dp))
                        .clickable(enabled = !state.sync.isSyncing, onClick = onSyncAllNow)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = if (state.sync.isSyncing) "..." else tr("همگام‌سازی", "Sync"),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // Main grouped settings card (5 clean rows replacing 12 open cards)
        if (filtered.isNotEmpty()) {
            val shape = RoundedCornerShape(20.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(palette.card)
                    .border(0.75.dp, palette.stroke, shape),
            ) {
                filtered.forEachIndexed { idx, entry ->
                    SettingsGroupRow(
                        icon = entry.icon,
                        gradStart = entry.gradStart,
                        gradEnd = entry.gradEnd,
                        title = tr(entry.section.titleFa, entry.section.titleEn),
                        subtitle = tr(entry.subtitleFa, entry.subtitleEn),
                        badgeText = entry.badgeText,
                        badgeColor = entry.badgeColor ?: palette.emerald,
                        onClick = { onSelectSection(entry.section) },
                    )
                    if (idx < filtered.lastIndex) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 66.dp, end = 14.dp)
                                .height(0.6.dp)
                                .background(palette.stroke),
                        )
                    }
                }
            }
        }

        // Compact Updates & About card
        if (showAbout) {
            val shape = RoundedCornerShape(20.dp)
            val hasUpdate = state.hasUpdateBadge
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(palette.card)
                    .border(0.75.dp, palette.stroke, shape),
            ) {
                SettingsGroupRow(
                    icon = AppIcons.Download,
                    gradStart = Color(0xFF059669),
                    gradEnd = Color(0xFF10B981),
                    title = tr(SettingsSection.ABOUT.titleFa, SettingsSection.ABOUT.titleEn),
                    subtitle = "4Kings TV v${BuildConfig.VERSION_NAME} · $flavorLabel · GPL-3.0",
                    badgeText = if (hasUpdate) tr("آپدیت جدید", "Update") else tr("به‌روز", "Latest"),
                    badgeColor = if (hasUpdate) palette.liveRed else palette.emerald,
                    onClick = { onSelectSection(SettingsSection.ABOUT) },
                )
                state.dataVersion?.let { raw ->
                    val label = runCatching { org.json.JSONObject(raw) }.fold(
                        onSuccess = { j ->
                            val archive = j.optString("archive", "")
                            val commit = (j.optString("commit", "")).take(7)
                            buildString {
                                if (archive.isNotBlank()) append(archive)
                                if (commit.isNotBlank()) append(" · rev $commit")
                            }
                        },
                        onFailure = { raw },
                    )
                    if (label.isNotBlank()) {
                        Text(
                            text = tr("نسخه دادهٔ منتشرشده: ", "Published data version: ") + label,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                            modifier = Modifier.padding(start = 66.dp, end = 14.dp, bottom = 10.dp),
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty() && !showAbout) {
            Text(
                text = tr("گزینه‌ای با این عبارت پیدا نشد.", "No matching settings found."),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textMuted,
                modifier = Modifier.padding(vertical = 24.dp, horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun SettingsGroupRow(
    icon: ImageVector,
    gradStart: Color,
    gradEnd: Color,
    title: String,
    subtitle: String,
    badgeText: String?,
    badgeColor: Color,
    onClick: () -> Unit,
) {
    val palette = LocalOledPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRing(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(Brush.linearGradient(listOf(gradStart, gradEnd))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = palette.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!badgeText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(badgeColor.copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = palette.textMuted,
            modifier = Modifier.size(20.dp),
        )
    }
}
