package io.github.fourkings6114.iptv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.PackCategory
import io.github.fourkings6114.iptv.data.PlaylistPack
import io.github.fourkings6114.iptv.data.RepoCatalog
import io.github.fourkings6114.iptv.ui.MainUiState
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.ChannelLogo
import io.github.fourkings6114.iptv.ui.components.EpgProgressBar
import io.github.fourkings6114.iptv.ui.components.LivePulseDot
import io.github.fourkings6114.iptv.ui.components.MirrorBadge
import io.github.fourkings6114.iptv.ui.components.QualityBadge
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

@Composable
fun HomeScreen(
    state: MainUiState,
    isTablet: Boolean,
    bottomPadding: androidx.compose.ui.unit.Dp,
    onPlayChannel: (Channel, List<Channel>) -> Unit,
    onChannelMenu: (Channel) -> Unit,
    onOpenMultiView: (Int) -> Unit,
    onSelectPack: (PlaylistPack) -> Unit,
    onSyncNow: () -> Unit,
    onToggleLanguage: () -> Unit,
    onOpenChannelsTab: () -> Unit,
    onOpenGuideTab: () -> Unit,
    onOpenChangelog: () -> Unit,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    val channelByKey = remember(state.allChannels) { state.allChannels.associateBy { it.key } }

    val pinnedChannels = remember(state.pinnedKeys, channelByKey) {
        state.pinnedKeys.mapNotNull { channelByKey[it] }
    }
    val recentChannels = remember(state.history, channelByKey) {
        state.history.mapNotNull { channelByKey[it.channelKey] }.take(14)
    }
    val favChannels = remember(state.favorites, channelByKey) {
        state.favorites.mapNotNull { channelByKey[it] }.take(14)
    }
    val heroChannel = remember(recentChannels, favChannels, state.allChannels, state.nowNext) {
        recentChannels.firstOrNull()
            ?: favChannels.firstOrNull()
            ?: state.allChannels.firstOrNull { state.nowNextFor(it)?.now != null && it.logoUrl.isNotBlank() }
            ?: state.allChannels.firstOrNull()
    }
    val profilePacks = remember {
        RepoCatalog.packs.filter { it.category == PackCategory.PROFILE || it.category == PackCategory.REGIONAL || it.category == PackCategory.MAIN }
    }
    val categoryPacks = remember {
        RepoCatalog.packs.filter { it.category == PackCategory.CATEGORY }
    }
    val epgActiveCount = remember(state.allChannels, state.nowNext) {
        state.allChannels.count { state.nowNextFor(it)?.now != null }
    }
    val backupCount = remember(state.allChannels) {
        state.allChannels.count { it.hasBackup }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.accent.copy(alpha = 0.09f),
                        palette.bg,
                        palette.bg,
                    )
                )
            ),
        contentPadding = PaddingValues(top = 12.dp, bottom = bottomPadding + 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Brand Top Bar
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.linearGradient(listOf(palette.accent, palette.accentSecondary))
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.Crown,
                        contentDescription = null,
                        tint = Color(0xFF040812),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "4Kings TV",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LivePulseDot(color = palette.emerald, size = 6.dp)
                        Text(
                            text = if (lang == AppLanguage.FA) state.activePack.titleFa else state.activePack.titleEn,
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                // Live FA/EN Switch Pill
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.card)
                        .border(0.8.dp, palette.stroke, RoundedCornerShape(10.dp))
                        .clickable(onClick = onToggleLanguage)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = if (lang == AppLanguage.FA) "EN" else "فا",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(6.dp))
                IconButton(
                    onClick = onSyncNow,
                    enabled = !state.sync.isSyncing,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.card)
                        .border(0.8.dp, palette.stroke, RoundedCornerShape(10.dp)),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }

        // Sync Progress Banner
        if (state.sync.isSyncing) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.card)
                        .border(0.8.dp, palette.accent.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                ) {
                    Text(
                        text = if (lang == AppLanguage.FA) state.sync.stageFa else state.sync.stageEn,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textPrimary,
                    )
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { state.sync.fraction.coerceIn(0.05f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = palette.accent,
                        trackColor = Color.White.copy(alpha = 0.08f),
                    )
                }
            }
        }

        // Hero Featured / Continue Watching Card
        item {
            if (heroChannel != null) {
                val isContinue = recentChannels.isNotEmpty()
                val nn = state.nowNextFor(heroChannel)
                val shape = RoundedCornerShape(24.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(shape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color(0xFF121C33),
                                    Color(0xFF0E1322),
                                    palette.accentSecondary.copy(alpha = 0.22f),
                                )
                            )
                        )
                        .border(1.dp, palette.accent.copy(alpha = 0.35f), shape)
                        .clickable { onPlayChannel(heroChannel, state.allChannels) }
                        .padding(18.dp),
                ) {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(
                                        if (isContinue) palette.accent.copy(alpha = 0.18f)
                                        else palette.liveRed.copy(alpha = 0.20f)
                                    )
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                LivePulseDot(
                                    color = if (isContinue) palette.accent else palette.liveRed,
                                    size = 6.dp,
                                )
                                Text(
                                    text = if (isContinue) tr("ادامه تماشا", "CONTINUE WATCHING")
                                    else tr("پخش زنده پیشنهادی", "FEATURED LIVE"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isContinue) palette.accent else Color(0xFFFCA5A5),
                                )
                            }
                            QualityBadge(heroChannel.quality)
                            MirrorBadge(heroChannel.mirrorCount)
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ChannelLogo(
                                name = heroChannel.cleanName,
                                logoUrl = heroChannel.logoUrl,
                                size = if (isTablet) 76.dp else 64.dp,
                                cornerRadius = 18.dp,
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = heroChannel.cleanName,
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = nn?.now?.title ?: heroChannel.group,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                nn?.next?.let { nextProg ->
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "${tr("بعدی:", "Next:")} ${Formatters.formatClock(nextProg.startMs)} · ${nextProg.title}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        nn?.now?.let { live ->
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = Formatters.formatClock(live.startMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted,
                                )
                                Text(
                                    text = Formatters.formatClock(live.stopMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            EpgProgressBar(
                                progress = live.progress(state.nowMs),
                                modifier = Modifier.fillMaxWidth(),
                                height = 4.dp,
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { onPlayChannel(heroChannel, state.allChannels) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accent,
                                    contentColor = Color(0xFF04101B),
                                ),
                                shape = RoundedCornerShape(13.dp),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            ) {
                                Icon(Icons.Filled.PlayArrow, null, Modifier.size(19.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = tr("تماشای زنده", "Watch Live"),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(Color.White.copy(alpha = 0.08f))
                                    .border(0.8.dp, palette.strokeStrong, RoundedCornerShape(13.dp))
                                    .clickable(onClick = onOpenGuideTab)
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(AppIcons.Guide, null, tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                                    Text(
                                        text = tr("راهنمای پخش", "TV Guide"),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.textPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (!state.sync.isSyncing) {
                // First boot offline/empty card
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(palette.card)
                        .border(0.8.dp, palette.stroke, RoundedCornerShape(22.dp))
                        .padding(22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = tr("آماده دریافت شبکه‌های زنده", "Ready to load live channels"),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary,
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = onSyncNow) {
                            Text(tr("همگام‌سازی الان", "Sync Now"))
                        }
                    }
                }
            }
        }

        // Compact Live Telemetry Strip
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatTile(
                    value = Formatters.formatCount(state.allChannels.size),
                    label = tr("شبکه فعال", "Channels"),
                    accent = palette.accent,
                    modifier = Modifier.weight(1f).clickable(onClick = onOpenChannelsTab),
                )
                StatTile(
                    value = Formatters.formatCount(epgActiveCount),
                    label = tr("EPG زنده", "Live EPG"),
                    accent = palette.emerald,
                    modifier = Modifier.weight(1f).clickable(onClick = onOpenGuideTab),
                )
                StatTile(
                    value = Formatters.formatCount(backupCount),
                    label = tr("لینک پشتیبان", "Mirrors"),
                    accent = palette.accentSecondary,
                    modifier = Modifier.weight(1f).clickable(onClick = onOpenChannelsTab),
                )
            }
        }

        // Phase 2 Quick Actions: Multi-View 2× / 4×
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(15.dp))
                        .background(palette.accent.copy(alpha = 0.12f))
                        .border(0.8.dp, palette.accent.copy(alpha = 0.35f), RoundedCornerShape(15.dp))
                        .clickable { onOpenMultiView(2) }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(AppIcons.SplitView, null, tint = palette.accent, modifier = Modifier.size(19.dp))
                    Column {
                        Text(tr("دو تصویر هم‌زمان", "2× Split View"), style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                        Text(tr("پخش دوشبکه‌ای", "Watch 2 live"), style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                    }
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(15.dp))
                        .background(palette.accentSecondary.copy(alpha = 0.12f))
                        .border(0.8.dp, palette.accentSecondary.copy(alpha = 0.35f), RoundedCornerShape(15.dp))
                        .clickable { onOpenMultiView(4) }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(AppIcons.MultiView, null, tint = palette.accentSecondary, modifier = Modifier.size(19.dp))
                    Column {
                        Text(tr("چهار تصویر (Quad)", "4× Multi-View"), style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                        Text(tr("عالی برای ورزش و تبلت", "Sports & tablet"), style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                    }
                }
            }
        }

        // Pinned Home Channels Rail (user-pinned shortcuts)
        if (pinnedChannels.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(AppIcons.Pin, null, tint = palette.gold, modifier = Modifier.size(17.dp))
                        Text(
                            text = "${tr("شبکه‌های پین‌شده", "Pinned Channels")} (${pinnedChannels.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(pinnedChannels, key = { "pin_${it.key}" }) { ch ->
                            val nn = state.nowNextFor(ch)
                            val shape = RoundedCornerShape(16.dp)
                            Column(
                                modifier = Modifier
                                    .width(152.dp)
                                    .clip(shape)
                                    .background(palette.card)
                                    .border(0.9.dp, palette.gold.copy(alpha = 0.42f), shape)
                                    .clickable { onPlayChannel(ch, pinnedChannels) }
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    ChannelLogo(ch.cleanName, ch.logoUrl, size = 40.dp, cornerRadius = 10.dp)
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(palette.gold.copy(alpha = 0.16f))
                                            .clickable { onChannelMenu(ch) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(AppIcons.Pin, null, tint = palette.gold, modifier = Modifier.size(13.dp))
                                    }
                                }
                                Text(
                                    text = ch.cleanName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = nn?.now?.title ?: ch.group,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                nn?.now?.let { live ->
                                    EpgProgressBar(live.progress(state.nowMs), modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }
        }

        // What's New Changelog Pill (from build_summary.json)
        state.summary?.let { sum ->
            val changesTotal = sum.addedChannels.size + sum.recoveredChannels.size + sum.removedChannels.size
            if (changesTotal > 0 || sum.pagesMainCovered > 0) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.card)
                            .border(0.8.dp, palette.stroke, RoundedCornerShape(16.dp))
                            .clickable(onClick = onOpenChangelog)
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(AppIcons.Sparkles, null, tint = palette.gold, modifier = Modifier.size(18.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = tr("تازه‌های آخرین بیلد", "Latest Repo Update"),
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                            )
                            Text(
                                text = "+${sum.addedChannels.size} ${tr("جدید", "added")} · ↺${sum.recoveredChannels.size} ${tr("بازیابی", "recovered")} · −${sum.removedChannels.size} ${tr("حذف", "removed")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                            )
                        }
                        Text(
                            text = tr("مشاهده", "View"),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accent,
                        )
                    }
                }
            }
        }

        // Recently Watched Rail
        if (recentChannels.isNotEmpty()) {
            item {
                SectionHeader(
                    title = tr("اخیر تماشا شده", "Recently Watched"),
                    action = tr("همه", "All"),
                    onAction = onOpenChannelsTab,
                )
                Spacer(Modifier.height(10.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    items(recentChannels, key = { "rec_${it.key}" }) { ch ->
                        QuickChannelCard(
                            channel = ch,
                            nowTitle = state.nowNextFor(ch)?.now?.title,
                            progress = state.nowNextFor(ch)?.now?.progress(state.nowMs),
                            onClick = { onPlayChannel(ch, recentChannels) },
                        )
                    }
                }
            }
        }

        // Favorites Rail
        if (favChannels.isNotEmpty()) {
            item {
                SectionHeader(
                    title = tr("علاقه‌مندی‌های شما", "Your Favorites"),
                    action = "${favChannels.size}",
                    onAction = {},
                )
                Spacer(Modifier.height(10.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    items(favChannels, key = { "fav_${it.key}" }) { ch ->
                        QuickChannelCard(
                            channel = ch,
                            nowTitle = state.nowNextFor(ch)?.now?.title,
                            progress = state.nowNextFor(ch)?.now?.progress(state.nowMs),
                            onClick = { onPlayChannel(ch, favChannels) },
                        )
                    }
                }
            }
        }

        // Curated Profiles Rail (All 11 repo profiles + Complete + Indian Pack)
        item {
            SectionHeader(
                title = tr("پروفایل‌های هوشمند و پکیج‌ها", "Curated Profiles & Packs"),
                action = "${profilePacks.size}",
                onAction = {},
            )
            Spacer(Modifier.height(10.dp))
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                items(profilePacks, key = { it.id }) { pack ->
                    PackGradientCard(
                        pack = pack,
                        selected = pack.id == state.activePack.id,
                        lang = lang,
                        onClick = { onSelectPack(pack) },
                    )
                }
            }
        }

        // Quick Category Playlists
        item {
            SectionHeader(
                title = tr("دسته‌بندی‌های سریع", "Quick Category Packs"),
                action = null,
                onAction = {},
            )
            Spacer(Modifier.height(10.dp))
            val cols = if (isTablet) 4 else 2
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                categoryPacks.chunked(cols).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        row.forEach { pack ->
                            CategoryPackTile(
                                pack = pack,
                                selected = pack.id == state.activePack.id,
                                lang = lang,
                                onClick = { onSelectPack(pack) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(cols - row.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatTile(
    value: String,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(15.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.card)
            .border(0.75.dp, palette.stroke, shape)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            color = accent,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun SectionHeader(title: String, action: String?, onAction: () -> Unit) {
    val palette = LocalOledPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = palette.textPrimary,
            fontWeight = FontWeight.Bold,
        )
        if (!action.isNullOrBlank()) {
            Text(
                text = action,
                style = MaterialTheme.typography.labelMedium,
                color = palette.accent,
                modifier = Modifier.clickable(onClick = onAction),
            )
        }
    }
}

@Composable
private fun QuickChannelCard(
    channel: Channel,
    nowTitle: String?,
    progress: Float?,
    onClick: () -> Unit,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(17.dp)
    Column(
        modifier = Modifier
            .width(138.dp)
            .clip(shape)
            .background(palette.card)
            .border(0.75.dp, palette.stroke, shape)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(74.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF1A2338), Color(0xFF0D121F)))),
            contentAlignment = Alignment.Center,
        ) {
            ChannelLogo(name = channel.cleanName, logoUrl = channel.logoUrl, size = 48.dp, cornerRadius = 11.dp)
            if (channel.quality.isNotBlank()) {
                QualityBadge(
                    quality = channel.quality,
                    modifier = Modifier.align(Alignment.TopStart).padding(5.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = channel.cleanName,
            style = MaterialTheme.typography.titleSmall,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = nowTitle ?: channel.group,
            style = MaterialTheme.typography.labelSmall,
            color = palette.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(5.dp))
        if (progress != null) {
            EpgProgressBar(progress = progress, modifier = Modifier.fillMaxWidth(), height = 2.5.dp)
        } else {
            Spacer(Modifier.height(2.5.dp))
        }
    }
}

@Composable
private fun PackGradientCard(
    pack: PlaylistPack,
    selected: Boolean,
    lang: AppLanguage,
    onClick: () -> Unit,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(18.dp)
    val c1 = Color(pack.startColor)
    val c2 = Color(pack.endColor)
    Box(
        modifier = Modifier
            .width(168.dp)
            .height(106.dp)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(c1.copy(alpha = 0.28f), c2.copy(alpha = 0.16f), Color(0xFF0E1320))
                )
            )
            .border(
                width = if (selected) 1.5.dp else 0.8.dp,
                color = if (selected) c1 else palette.stroke,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(13.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(c1.copy(alpha = 0.25f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = pack.badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(c1)
                    )
                }
            }
            Column {
                Text(
                    text = if (lang == AppLanguage.FA) pack.titleFa else pack.titleEn,
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (lang == AppLanguage.FA) pack.subtitleFa else pack.subtitleEn,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CategoryPackTile(
    pack: PlaylistPack,
    selected: Boolean,
    lang: AppLanguage,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOledPalette.current
    val c1 = Color(pack.startColor)
    val shape = RoundedCornerShape(15.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (selected) c1.copy(alpha = 0.22f) else palette.card)
            .border(
                width = if (selected) 1.2.dp else 0.75.dp,
                color = if (selected) c1 else palette.stroke,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(listOf(c1, Color(pack.endColor)))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = pack.badge.take(2),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            text = if (lang == AppLanguage.FA) pack.titleFa else pack.titleEn,
            style = MaterialTheme.typography.titleSmall,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
