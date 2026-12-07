package io.github.fourkings6114.iptv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.ChannelSort
import io.github.fourkings6114.iptv.data.LiveTopic
import io.github.fourkings6114.iptv.data.PlaylistPack
import io.github.fourkings6114.iptv.data.RepoCatalog
import io.github.fourkings6114.iptv.data.ViewMode
import io.github.fourkings6114.iptv.ui.MainUiState
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.ChannelCompactRow
import io.github.fourkings6114.iptv.ui.components.ChannelGridCard
import io.github.fourkings6114.iptv.ui.components.ChannelListRow
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChannelsScreen(
    state: MainUiState,
    isTablet: Boolean,
    bottomPadding: Dp,
    onPlayChannel: (Channel, List<Channel>) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onChannelMenu: (Channel) -> Unit,
    onOpenMultiView: () -> Unit,
    onSearchChange: (String) -> Unit,
    onSelectGroup: (String?) -> Unit,
    onSelectPack: (PlaylistPack) -> Unit,
    onSetViewMode: (ViewMode) -> Unit,
    onSetSort: (ChannelSort) -> Unit,
    onSetQuality: (String?) -> Unit,
    onSetCountry: (String?) -> Unit,
    onSetOnlyEpg: (Boolean) -> Unit,
    onSetOnlyBackup: (Boolean) -> Unit,
    onSetLiveTopic: (LiveTopic?) -> Unit,
    onToggleHideGeo: (Boolean) -> Unit,
    onClearFilters: () -> Unit,
    onVoiceSearch: (() -> Unit)? = null,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    var showFilters by remember { mutableStateOf(false) }
    var showPackPicker by remember { mutableStateOf(false) }

    val activeFilterCount = remember(
        state.selectedQuality,
        state.selectedCountry,
        state.selectedLiveTopic,
        state.onlyWithBackup,
        state.settings.onlyWithEpg,
        state.settings.hideGeoBlocked,
        state.settings.sort,
    ) {
        listOf(
            state.selectedQuality != null,
            state.selectedCountry != null,
            state.selectedLiveTopic != null,
            state.onlyWithBackup,
            state.settings.onlyWithEpg,
            state.settings.hideGeoBlocked,
            state.settings.sort != ChannelSort.DEFAULT,
        ).count { it }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
    ) {
        // Header: Pack Switcher + View Mode + Filters
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(13.dp))
                    .background(palette.card)
                    .border(0.8.dp, palette.stroke, RoundedCornerShape(13.dp))
                    .clickable { showPackPicker = true }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(state.activePack.startColor).copy(alpha = 0.25f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = state.activePack.badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(state.activePack.startColor),
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (lang == AppLanguage.FA) state.activePack.titleFa else state.activePack.titleEn,
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "▾",
                    color = palette.textMuted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            // Multi-View quick launch
            IconButton(
                onClick = onOpenMultiView,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.card)
                    .border(0.8.dp, palette.stroke, RoundedCornerShape(12.dp)),
            ) {
                Icon(AppIcons.MultiView, null, tint = palette.accentSecondary, modifier = Modifier.size(18.dp))
            }

            // Cycle view mode
            IconButton(
                onClick = {
                    val next = when (state.settings.viewMode) {
                        ViewMode.LIST -> ViewMode.GRID
                        ViewMode.GRID -> ViewMode.COMPACT
                        ViewMode.COMPACT -> ViewMode.LIST
                    }
                    onSetViewMode(next)
                },
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.card)
                    .border(0.8.dp, palette.stroke, RoundedCornerShape(12.dp)),
            ) {
                val icon = when (state.settings.viewMode) {
                    ViewMode.LIST -> AppIcons.Grid
                    ViewMode.GRID -> AppIcons.Compact
                    ViewMode.COMPACT -> AppIcons.ViewList
                }
                Icon(icon, null, tint = palette.textPrimary, modifier = Modifier.size(19.dp))
            }

            // Filter button with active badge
            Box(
                modifier = Modifier
                    .height(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (activeFilterCount > 0) palette.accent.copy(alpha = 0.18f) else palette.card)
                    .border(
                        0.8.dp,
                        if (activeFilterCount > 0) palette.accent else palette.stroke,
                        RoundedCornerShape(12.dp),
                    )
                    .clickable { showFilters = true }
                    .padding(horizontal = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Filter,
                        contentDescription = null,
                        tint = if (activeFilterCount > 0) palette.accent else palette.textPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    if (activeFilterCount > 0) {
                        Text(
                            text = activeFilterCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        // Instant Search Box (searches channel name, number, country, group & live EPG title!)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.bgElevated)
                .border(0.8.dp, palette.stroke, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, null, tint = palette.textMuted, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (state.searchQuery.isEmpty()) {
                    Text(
                        text = tr(
                            "جستجوی شبکه، شماره یا برنامه در حال پخش...",
                            "Search channel, number, or live EPG programme...",
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (state.searchQuery.isNotEmpty()) {
                IconButton(onClick = { onSearchChange("") }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Close, null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
                }
            }
            if (onVoiceSearch != null) {
                IconButton(onClick = onVoiceSearch, modifier = Modifier.size(28.dp)) {
                    Icon(
                        AppIcons.Mic,
                        contentDescription = tr("جستجوی صوتی", "Voice Search"),
                        tint = palette.accent,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Adaptive Body: 2-pane split on Tablet, horizontal chips + list on Phone
        if (isTablet) {
            Row(modifier = Modifier.fillMaxSize()) {
                // Permanent Category Sidebar
                LazyColumn(
                    modifier = Modifier
                        .width(235.dp)
                        .fillMaxHeight()
                        .padding(start = 12.dp, end = 6.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding + 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item {
                        SidebarGroupItem(
                            name = tr("همه دسته‌ها", "All Groups"),
                            count = state.allChannels.size,
                            selected = state.selectedGroup == null,
                            onClick = { onSelectGroup(null) },
                        )
                    }
                    items(state.groups, key = { it.name }) { grp ->
                        SidebarGroupItem(
                            name = grp.name,
                            count = grp.count,
                            selected = state.selectedGroup == grp.name,
                            onClick = { onSelectGroup(grp.name) },
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(palette.stroke)
                )
                Column(Modifier.weight(1f)) {
                    ChannelCountBar(
                        state = state,
                        activeFilterCount = activeFilterCount,
                        onClearFilters = onClearFilters,
                        onToggleOnlyEpg = { onSetOnlyEpg(!state.settings.onlyWithEpg) },
                        onToggleHideGeo = { onToggleHideGeo(!state.settings.hideGeoBlocked) },
                    )
                    LiveTopicRow(
                        selected = state.selectedLiveTopic,
                        lang = lang,
                        onSelect = onSetLiveTopic,
                    )
                    ChannelCollection(
                        state = state,
                        isTablet = true,
                        bottomPadding = bottomPadding,
                        onPlayChannel = onPlayChannel,
                        onToggleFavorite = onToggleFavorite,
                        onChannelMenu = onChannelMenu,
                    )
                }
            }
        } else {
            // Horizontal Group Chips
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                item {
                    GroupChip(
                        label = "${tr("همه", "All")} (${Formatters.formatCount(state.allChannels.size)})",
                        selected = state.selectedGroup == null,
                        onClick = { onSelectGroup(null) },
                    )
                }
                items(state.groups, key = { it.name }) { grp ->
                    GroupChip(
                        label = "${grp.name} (${grp.count})",
                        selected = state.selectedGroup == grp.name,
                        onClick = { onSelectGroup(if (state.selectedGroup == grp.name) null else grp.name) },
                    )
                }
            }
            ChannelCountBar(
                state = state,
                activeFilterCount = activeFilterCount,
                onClearFilters = onClearFilters,
                onToggleOnlyEpg = { onSetOnlyEpg(!state.settings.onlyWithEpg) },
                onToggleHideGeo = { onToggleHideGeo(!state.settings.hideGeoBlocked) },
            )
            LiveTopicRow(
                selected = state.selectedLiveTopic,
                lang = lang,
                onSelect = onSetLiveTopic,
            )
            ChannelCollection(
                state = state,
                isTablet = false,
                bottomPadding = bottomPadding,
                onPlayChannel = onPlayChannel,
                onToggleFavorite = onToggleFavorite,
                onChannelMenu = onChannelMenu,
            )
        }
    }

    // Filter Bottom Sheet
    if (showFilters) {
        ModalBottomSheet(
            onDismissRequest = { showFilters = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = palette.bgElevated,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("فیلتر و مرتب‌سازی", "Filter & Sort"),
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary,
                    )
                    TextButton(onClick = { onClearFilters() }) {
                        Text(tr("پاک کردن همه", "Reset all"), color = palette.accent)
                    }
                }

                // Toggles
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("فقط شبکه‌های دارای EPG زنده", "Only channels with live EPG"),
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textPrimary,
                    )
                    Switch(
                        checked = state.settings.onlyWithEpg,
                        onCheckedChange = onSetOnlyEpg,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("فقط دارای لینک جایگزین / پشتیبان", "Only channels with backup mirrors"),
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textPrimary,
                    )
                    Switch(
                        checked = state.onlyWithBackup,
                        onCheckedChange = onSetOnlyBackup,
                    )
                }

                // Quality chips
                Text(
                    text = tr("کیفیت تصویر", "Video Quality"),
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textSecondary,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null to tr("همه", "All"), "4K" to "4K / UHD", "FHD" to "1080p FHD", "HD" to "720p HD", "SD" to "SD").forEach { (q, lbl) ->
                        FilterChip(
                            selected = state.selectedQuality == q,
                            onClick = { onSetQuality(q) },
                            label = { Text(lbl) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }

                // Sort chips
                Text(
                    text = tr("مرتب‌سازی", "Sort By"),
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textSecondary,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ChannelSort.DEFAULT to tr("پیش‌فرض", "Default"),
                        ChannelSort.NUMBER to tr("شماره شبکه", "Channel #"),
                        ChannelSort.NAME_ASC to tr("حروف الفبا", "Name A–Z"),
                        ChannelSort.QUALITY to tr("بالاترین کیفیت", "Best Quality"),
                        ChannelSort.MOST_WATCHED to tr("پربازدیدترین", "Most Watched"),
                    ).forEach { (s, lbl) ->
                        FilterChip(
                            selected = state.settings.sort == s,
                            onClick = { onSetSort(s) },
                            label = { Text(lbl) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                }

                // Country chips
                if (state.availableCountries.isNotEmpty()) {
                    Text(
                        text = tr("کشور", "Country"),
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textSecondary,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        item {
                            FilterChip(
                                selected = state.selectedCountry == null,
                                onClick = { onSetCountry(null) },
                                label = { Text(tr("همه", "All")) },
                            )
                        }
                        items(state.availableCountries) { cc ->
                            FilterChip(
                                selected = state.selectedCountry == cc,
                                onClick = { onSetCountry(if (state.selectedCountry == cc) null else cc) },
                                label = { Text(cc.uppercase()) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
            }
        }
    }

    // Pack Switcher Sheet
    if (showPackPicker) {
        ModalBottomSheet(
            onDismissRequest = { showPackPicker = false },
            containerColor = palette.bgElevated,
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text(
                        text = tr("انتخاب پلی‌لیست / پروفایل", "Switch Playlist / Profile"),
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                items(RepoCatalog.packs, key = { it.id }) { pack ->
                    val active = pack.id == state.activePack.id
                    val accent = Color(pack.startColor)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (active) accent.copy(alpha = 0.18f) else palette.card)
                            .border(
                                if (active) 1.2.dp else 0.7.dp,
                                if (active) accent else palette.stroke,
                                RoundedCornerShape(14.dp),
                            )
                            .clickable {
                                showPackPicker = false
                                onSelectPack(pack)
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(accent.copy(alpha = 0.25f))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = pack.badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (lang == AppLanguage.FA) pack.titleFa else pack.titleEn,
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                            )
                            Text(
                                text = if (lang == AppLanguage.FA) pack.subtitleFa else pack.subtitleEn,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (active) {
                            Text("✓", color = accent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun LiveTopicRow(
    selected: LiveTopic?,
    lang: AppLanguage,
    onSelect: (LiveTopic?) -> Unit,
) {
    val palette = LocalOledPalette.current
    LazyRow(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(LiveTopic.entries, key = { it.id }) { topic ->
            val active = selected == topic
            val shape = RoundedCornerShape(10.dp)
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(if (active) palette.accent.copy(alpha = 0.22f) else palette.bgElevated)
                    .border(
                        0.75.dp,
                        if (active) palette.accent else palette.stroke,
                        shape,
                    )
                    .clickable { onSelect(topic) }
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (lang == AppLanguage.FA) "🔴 ${topic.labelFa}" else "🔴 ${topic.labelEn}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) palette.accent else palette.textSecondary,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ChannelCountBar(
    state: MainUiState,
    activeFilterCount: Int,
    onClearFilters: () -> Unit,
    onToggleOnlyEpg: () -> Unit,
    onToggleHideGeo: () -> Unit,
) {
    val palette = LocalOledPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "${Formatters.formatCount(state.filteredChannels.size)} ${tr("شبکه", "channels")}",
            style = MaterialTheme.typography.labelMedium,
            color = palette.textSecondary,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (state.settings.hideGeoBlocked) palette.gold.copy(alpha = 0.2f) else palette.card)
                    .border(
                        0.7.dp,
                        if (state.settings.hideGeoBlocked) palette.gold else palette.stroke,
                        RoundedCornerShape(8.dp),
                    )
                    .clickable(onClick = onToggleHideGeo)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            ) {
                Text(
                    text = tr("حذف Geo", "Hide Geo"),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.settings.hideGeoBlocked) palette.gold else palette.textSecondary,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (state.settings.onlyWithEpg) palette.emerald.copy(alpha = 0.2f) else palette.card)
                    .border(
                        0.7.dp,
                        if (state.settings.onlyWithEpg) palette.emerald else palette.stroke,
                        RoundedCornerShape(8.dp),
                    )
                    .clickable(onClick = onToggleOnlyEpg)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            ) {
                Text(
                    text = tr("فقط EPGدار", "EPG only"),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.settings.onlyWithEpg) palette.emerald else palette.textSecondary,
                )
            }
            if (activeFilterCount > 0 || state.searchQuery.isNotEmpty() || state.selectedGroup != null) {
                Text(
                    text = tr("حذف فیلتر", "Clear"),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.accent,
                    modifier = Modifier.clickable(onClick = onClearFilters),
                )
            }
        }
    }
}

@Composable
private fun ChannelCollection(
    state: MainUiState,
    isTablet: Boolean,
    bottomPadding: Dp,
    onPlayChannel: (Channel, List<Channel>) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onChannelMenu: (Channel) -> Unit,
) {
    val palette = LocalOledPalette.current
    if (state.filteredChannels.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (state.sync.isSyncing) {
                    tr("در حال دریافت شبکه‌ها...", "Loading live channels...")
                } else {
                    tr("هیچ شبکه‌ای با این فیلتر پیدا نشد", "No channels match your filters")
                },
                style = MaterialTheme.typography.bodyLarge,
                color = palette.textMuted,
            )
        }
        return
    }

    when (state.settings.viewMode) {
        ViewMode.GRID -> {
            val cols = if (isTablet) GridCells.Adaptive(180.dp) else GridCells.Fixed(2)
            LazyVerticalGrid(
                columns = cols,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottomPadding + 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(state.filteredChannels, key = { it.key }) { ch ->
                    ChannelGridCard(
                        channel = ch,
                        nowNext = state.nowNextFor(ch),
                        nowMs = state.nowMs,
                        isFavorite = ch.key in state.favorites,
                        showNumber = state.settings.showChannelNumbers,
                        isPinned = ch.key in state.pinnedKeys,
                        isLocked = state.isChannelLocked(ch),
                        displayName = state.displayNameFor(ch),
                        health = state.healthFor(ch),
                        onClick = { onPlayChannel(ch, state.filteredChannels) },
                        onToggleFavorite = { onToggleFavorite(ch.key) },
                        onLongClick = { onChannelMenu(ch) },
                    )
                }
            }
        }
        ViewMode.COMPACT -> {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottomPadding + 18.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(state.filteredChannels, key = { it.key }) { ch ->
                    ChannelCompactRow(
                        channel = ch,
                        nowNext = state.nowNextFor(ch),
                        isFavorite = ch.key in state.favorites,
                        showNumber = state.settings.showChannelNumbers,
                        isPinned = ch.key in state.pinnedKeys,
                        isLocked = state.isChannelLocked(ch),
                        displayName = state.displayNameFor(ch),
                        health = state.healthFor(ch),
                        onClick = { onPlayChannel(ch, state.filteredChannels) },
                        onToggleFavorite = { onToggleFavorite(ch.key) },
                        onLongClick = { onChannelMenu(ch) },
                    )
                }
            }
        }
        ViewMode.LIST -> {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottomPadding + 18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(state.filteredChannels, key = { it.key }) { ch ->
                    ChannelListRow(
                        channel = ch,
                        nowNext = state.nowNextFor(ch),
                        nowMs = state.nowMs,
                        isFavorite = ch.key in state.favorites,
                        showNumber = state.settings.showChannelNumbers,
                        isPinned = ch.key in state.pinnedKeys,
                        isLocked = state.isChannelLocked(ch),
                        displayName = state.displayNameFor(ch),
                        health = state.healthFor(ch),
                        onClick = { onPlayChannel(ch, state.filteredChannels) },
                        onToggleFavorite = { onToggleFavorite(ch.key) },
                        onLongClick = { onChannelMenu(ch) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) palette.accent else palette.card)
            .border(0.75.dp, if (selected) palette.accent else palette.stroke, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) Color(0xFF04101B) else palette.textPrimary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun SidebarGroupItem(
    name: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) palette.accent.copy(alpha = 0.18f) else Color.Transparent)
            .border(
                if (selected) 0.9.dp else 0.dp,
                if (selected) palette.accent.copy(alpha = 0.5f) else Color.Transparent,
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) palette.accent else palette.textPrimary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) palette.accent else palette.textMuted,
        )
    }
}
