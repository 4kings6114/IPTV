package io.github.fourkings6114.iptv.ui.screens

import io.github.fourkings6114.iptv.ui.i18n.groupTitle
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.PlaylistPack
import io.github.fourkings6114.iptv.data.RepoCatalog
import io.github.fourkings6114.iptv.ui.MainUiState
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.ChannelLogo
import io.github.fourkings6114.iptv.ui.components.EpgProgressBar
import io.github.fourkings6114.iptv.ui.components.LivePulseDot
import io.github.fourkings6114.iptv.ui.components.QualityBadge
import io.github.fourkings6114.iptv.ui.components.tvFocusRing
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

/**
 * Ultra-Calm True OLED Home screen (Option 1 — Minimal Cinema, v0.5.1):
 * 1. Quiet brand header (search, TV guide, sync)
 * 2. Single spacious Continue Watching / Featured Hero card
 * 3. Clean favorite/pinned logo strip (no cluttered metadata borders)
 * 4. Four calm 2x2 flagship playlist tiles (+ personal M3U pills if added)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    state: MainUiState,
    isTablet: Boolean,
    bottomPadding: Dp,
    onPlayChannel: (Channel, List<Channel>) -> Unit,
    onChannelMenu: (Channel) -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenMultiView: (Int) -> Unit,
    onSelectPack: (PlaylistPack) -> Unit,
    onSyncNow: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onToggleLanguage: () -> Unit,
    onOpenChannelsTab: () -> Unit,
    onOpenGuideTab: () -> Unit,
    onOpenChangelog: () -> Unit,
    onOpenSearch: () -> Unit = onOpenChannelsTab,
    onOpenSavedTab: () -> Unit = onOpenChannelsTab,
    onOpenCustomSources: () -> Unit = onOpenChangelog,
    onOpenPackPicker: () -> Unit = onOpenChannelsTab,
    onOpenUpdate: () -> Unit = onOpenChangelog,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val channelByKey = remember(state.allChannels) { state.allChannels.associateBy { it.key } }

    val quickChannels = remember(state.pinnedKeys, state.favorites, state.history, state.allChannels, channelByKey) {
        val ordered = LinkedHashMap<String, Channel>()
        for (k in state.pinnedKeys) channelByKey[k]?.let { ordered[k] = it }
        for (k in state.favorites) channelByKey[k]?.let { ordered.putIfAbsent(k, it) }
        if (ordered.isEmpty()) {
            for (h in state.history) channelByKey[h.channelKey]?.let { ordered.putIfAbsent(h.channelKey, it) }
        }
        if (ordered.isEmpty()) {
            for (ch in state.allChannels.take(12)) ordered.putIfAbsent(ch.key, ch)
        }
        ordered.values.take(12).toList()
    }
    val hasFavoritesOrPins = state.favorites.isNotEmpty() || state.pinnedKeys.isNotEmpty()
    val hasRecent = state.history.any { it.channelKey in channelByKey }

    val heroChannel = remember(state.history, state.favorites, state.allChannels, state.nowNext, channelByKey) {
        state.history.firstNotNullOfOrNull { channelByKey[it.channelKey] }
            ?: state.favorites.firstNotNullOfOrNull { channelByKey[it] }
            ?: state.allChannels.firstOrNull { state.nowNextFor(it)?.now != null && it.logoUrl.isNotBlank() }
            ?: state.allChannels.firstOrNull()
    }

    val corePacks = remember {
        listOf("persian-hd", "sports-hd", "cinema-hd", "full").map { RepoCatalog.byId(it) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg),
        contentPadding = PaddingValues(top = 12.dp, bottom = bottomPadding + 24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        // 1. Quiet Minimal Top Bar
        item(key = "home_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.accent.copy(alpha = 0.16f))
                            .border(0.9.dp, palette.accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.Crown, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                    }
                    Text(
                        text = "4Kings TV",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    if (state.settings.kidsMode) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(palette.emerald.copy(alpha = 0.18f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = tr("کودک", "Kids"),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.emerald,
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(onClick = onOpenSearch, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = tr("جستجو", "Search"),
                            tint = palette.textSecondary,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    IconButton(onClick = onOpenGuideTab, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = AppIcons.Guide,
                            contentDescription = tr("راهنمای پخش", "TV Guide"),
                            tint = palette.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = onSyncNow,
                        enabled = !state.sync.isSyncing,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = tr("همگام‌سازی", "Sync"),
                            tint = if (state.sync.isSyncing) palette.accent else palette.textMuted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // Slim Sync Progress Indicator (only visible while actively syncing)
        if (state.sync.isSyncing) {
            item(key = "home_sync") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (lang == AppLanguage.FA) state.sync.stageFa else state.sync.stageEn,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(99.dp)),
                        color = palette.accent,
                        trackColor = palette.card,
                    )
                }
            }
        }

        // Subtle Update Banner (only shown when a new release is actually available)
        if (state.hasUpdateBadge) {
            item(key = "home_update") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.accent.copy(alpha = 0.12f))
                        .border(0.8.dp, palette.accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenUpdate)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(AppIcons.Download, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                        val tagLabel = state.updateInfo?.tagName?.ifBlank { null }
                            ?: state.settings.availableUpdateTag.ifBlank { "" }
                        Text(
                            text = tr(
                                "نسخه جدید $tagLabel آماده نصب است".replace("  ", " "),
                                "Update $tagLabel available".replace("  ", " "),
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = tr("مشاهده", "View"),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        // 2. Single Spacious Continue Watching / Featured Hero Card
        if (heroChannel != null) {
            item(key = "home_hero") {
                val nowNext = state.nowNextFor(heroChannel)
                val nowProg = nowNext?.now
                val isResume = state.history.firstOrNull()?.channelKey == heroChannel.key
                val remainingMin = nowProg?.let { ((it.stopMs - state.nowMs).coerceAtLeast(0L) / 60_000L).toInt() }
                val shape = RoundedCornerShape(24.dp)
                val accent = state.settings.accent
                val heroBg = remember(accent) {
                    Brush.linearGradient(
                        colors = listOf(
                            Color(accent.watchStartHex).copy(alpha = 0.34f),
                            Color(0xFF0A0E18),
                            Color(0xFF05070C),
                        ),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .heightIn(min = if (isTablet) 225.dp else 208.dp)
                        .tvFocusRing(shape)
                        .clip(shape)
                        .background(heroBg)
                        .border(0.9.dp, palette.strokeStrong, shape)
                        .combinedClickable(
                            onClick = { onPlayChannel(heroChannel, state.allChannels) },
                            onLongClick = { onChannelMenu(heroChannel) },
                        )
                        .padding(18.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // Top pill row: Resume/Live badge + quality tag
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(Color(0x99000000))
                                    .border(0.6.dp, palette.strokeStrong, RoundedCornerShape(99.dp))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LivePulseDot(size = 7.dp)
                                Text(
                                    text = if (isResume) tr("ادامه پخش", "Resume") else tr("پخش زنده", "Live Now"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                )
                            }
                            QualityBadge(quality = heroChannel.quality)
                        }

                        // Channel identity + EPG programme
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            ChannelLogo(
                                name = state.displayNameFor(heroChannel),
                                logoUrl = heroChannel.logoUrl,
                                size = 56.dp,
                                cornerRadius = 15.dp,
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = state.displayNameFor(heroChannel),
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = when {
                                        nowProg != null && remainingMin != null && remainingMin > 0 ->
                                            "${nowProg.title} · $remainingMin ${tr("دقیقه مانده", "m left")}"
                                        nowProg != null -> nowProg.title
                                        else -> groupTitle(heroChannel.group).ifBlank {
                                            if (lang == AppLanguage.FA) state.activePack.titleFa else state.activePack.titleEn
                                        }
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.78f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        if (nowProg != null) {
                            EpgProgressBar(
                                progress = nowProg.progress(state.nowMs),
                                height = 3.dp,
                            )
                        }

                        // Two calm action buttons: Watch Live + Guide
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = { onPlayChannel(heroChannel, state.allChannels) },
                                shape = RoundedCornerShape(99.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accent,
                                    contentColor = onAccent,
                                ),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp),
                            ) {
                                Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = tr("تماشای زنده", "Watch Live"),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(Color(0x1EFFFFFF))
                                    .border(0.75.dp, Color(0x30FFFFFF), RoundedCornerShape(99.dp))
                                    .clickable(onClick = onOpenGuideTab)
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(AppIcons.Guide, null, tint = Color.White, modifier = Modifier.size(15.dp))
                                Text(
                                    text = tr("راهنما", "Guide"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Clean Favorite / Top Channel Logos Strip (zero border/text clutter)
        if (quickChannels.isNotEmpty()) {
            item(key = "home_favorites_strip") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = when {
                                hasFavoritesOrPins -> tr("علاقه‌مندی‌ها", "Favorites")
                                hasRecent -> tr("اخیر دیده‌شده", "Recently Watched")
                                else -> tr("شبکه‌های منتخب", "Featured Channels")
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = tr("همه", "See all"),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accent,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = if (hasFavoritesOrPins || hasRecent) onOpenSavedTab else onOpenChannelsTab)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(quickChannels, key = { it.key }) { ch ->
                            val label = state.displayNameFor(ch)
                            Column(
                                modifier = Modifier
                                    .width(68.dp)
                                    .tvFocusRing(RoundedCornerShape(16.dp))
                                    .clip(RoundedCornerShape(16.dp))
                                    .combinedClickable(
                                        onClick = { onPlayChannel(ch, quickChannels) },
                                        onLongClick = { onChannelMenu(ch) },
                                    )
                                    .padding(vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                ChannelLogo(
                                    name = label,
                                    logoUrl = ch.logoUrl,
                                    size = 62.dp,
                                    cornerRadius = 17.dp,
                                )
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Four Calm Playlist Tiles (2x2 on Phone, 4x1 on Tablet) + optional Personal M3U pills
        item(key = "home_playlists") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = tr("پلی‌لیست‌ها", "Playlists"),
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = tr("+ فایل M3U", "+ M3U"),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.emerald,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onOpenCustomSources)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                        Text(
                            text = tr("همه", "All"),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accent,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onOpenPackPicker)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }

                // Personal M3U sources (shown quietly only if the user added custom playlists)
                if (state.customSources.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.customSources, key = { it.packId }) { src ->
                            val pack = src.toPlaylistPack()
                            val active = state.activePack.id == pack.id
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(if (active) palette.accent.copy(alpha = 0.16f) else palette.card)
                                    .border(
                                        0.8.dp,
                                        if (active) palette.accent else palette.stroke,
                                        RoundedCornerShape(99.dp),
                                    )
                                    .clickable { onSelectPack(pack) }
                                    .padding(horizontal = 13.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(palette.emerald),
                                )
                                Text(
                                    text = src.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                if (isTablet) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        corePacks.forEach { pack ->
                            CalmPlaylistTile(
                                pack = pack,
                                active = state.activePack.id == pack.id,
                                lang = lang,
                                onClick = { onSelectPack(pack) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        corePacks.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                pair.forEach { pack ->
                                    CalmPlaylistTile(
                                        pack = pack,
                                        active = state.activePack.id == pack.id,
                                        lang = lang,
                                        onClick = { onSelectPack(pack) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalmPlaylistTile(
    pack: PlaylistPack,
    active: Boolean,
    lang: AppLanguage,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(18.dp)
    val dotColor = Color(pack.startColor)
    Column(
        modifier = modifier
            .tvFocusRing(shape)
            .clip(shape)
            .background(if (active) palette.accent.copy(alpha = 0.14f) else palette.card)
            .border(
                if (active) 1.dp else 0.75.dp,
                if (active) palette.accent else palette.stroke,
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = if (lang == AppLanguage.FA) pack.titleFa else pack.titleEn,
            style = MaterialTheme.typography.titleMedium,
            color = palette.textPrimary,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = if (lang == AppLanguage.FA) pack.subtitleFa else pack.subtitleEn,
            style = MaterialTheme.typography.bodySmall,
            color = palette.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
