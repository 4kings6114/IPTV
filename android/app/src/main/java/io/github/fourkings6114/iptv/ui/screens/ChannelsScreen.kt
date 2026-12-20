package io.github.fourkings6114.iptv.ui.screens

import io.github.fourkings6114.iptv.ui.i18n.groupTitle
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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.sp
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.ChannelFilterPreset
import io.github.fourkings6114.iptv.data.ChannelFilterPresetCodec
import io.github.fourkings6114.iptv.data.ChannelSort
import io.github.fourkings6114.iptv.data.LiveTopic
import io.github.fourkings6114.iptv.data.PlaylistPack
import io.github.fourkings6114.iptv.data.RepoCatalog
import io.github.fourkings6114.iptv.data.ViewMode
import io.github.fourkings6114.iptv.ui.MainUiState
import io.github.fourkings6114.iptv.ui.ChannelRecommendation
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.ChannelCompactRow
import io.github.fourkings6114.iptv.ui.components.ChannelGridCard
import io.github.fourkings6114.iptv.ui.components.ChannelLogo
import io.github.fourkings6114.iptv.ui.components.InlineLivePlayerCard
import io.github.fourkings6114.iptv.ui.components.OledChannelListItem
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
    onSetOnlyCatchup: (Boolean) -> Unit,
    onSaveFilterPreset: (String) -> Unit,
    onApplyFilterPreset: (ChannelFilterPreset) -> Unit,
    onDeleteFilterPreset: (String) -> Unit,
    onSetLiveTopic: (LiveTopic?) -> Unit,
    onToggleHideGeo: (Boolean) -> Unit,
    onClearFilters: () -> Unit,
    onVoiceSearch: (() -> Unit)? = null,
    inlineChannel: Channel? = null,
    selectedChannelKey: String? = null,
    onSelectInlineChannel: (Channel?) -> Unit = {},
    onFullscreenInline: (Channel, List<Channel>, Int) -> Unit = { ch, q, _ -> onPlayChannel(ch, q) },
    onFloatingChannel: (Channel) -> Unit = {},
    onCastChannel: (Channel) -> Unit = {},
    onBackHome: () -> Unit = {},
    onOpenGuide: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    initialSearchOpen: Boolean = false,
    initialPackPickerOpen: Boolean = false,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    var showFilters by remember { mutableStateOf(false) }
    var showPackPicker by remember(initialPackPickerOpen) { mutableStateOf(initialPackPickerOpen) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }
    var searchExpanded by remember(initialSearchOpen) {
        mutableStateOf(initialSearchOpen || state.searchQuery.isNotBlank())
    }
    val useInline = state.settings.inlinePlayerEnabled
    val recommendations = state.recommendedChannels
    val showRecommendations = recommendations.isNotEmpty() &&
        state.searchQuery.isBlank() && state.selectedGroup == null && state.selectedQuality == null &&
        state.selectedCountry == null && state.selectedLiveTopic == null && !state.onlyWithBackup &&
        !state.onlyWithCatchup && !state.settings.onlyWithEpg && !state.settings.hideGeoBlocked

    val handleRowClick: (Channel) -> Unit = { ch ->
        if (useInline) {
            if (inlineChannel?.key == ch.key) {
                onFullscreenInline(ch, state.filteredChannels, 0)
            } else {
                onSelectInlineChannel(ch)
            }
        } else {
            onPlayChannel(ch, state.filteredChannels)
        }
    }

    val activeFilterCount = remember(
        state.selectedQuality,
        state.selectedCountry,
        state.selectedLiveTopic,
        state.onlyWithBackup,
        state.onlyWithCatchup,
        state.settings.onlyWithEpg,
        state.settings.hideGeoBlocked,
        state.settings.sort,
    ) {
        listOf(
            state.selectedQuality != null,
            state.selectedCountry != null,
            state.selectedLiveTopic != null,
            state.onlyWithBackup,
            state.onlyWithCatchup,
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
        // Sticky 16:9 True-OLED Inline Live Player (only active while a channel is selected)
        if (useInline && inlineChannel != null) {
            InlineLivePlayerCard(
                channel = inlineChannel,
                displayName = state.displayNameFor(inlineChannel),
                nowNext = state.nowNextFor(inlineChannel),
                onBack = onBackHome,
                onFullscreen = { mirrorIdx ->
                    onFullscreenInline(inlineChannel, state.filteredChannels, mirrorIdx)
                },
                onFloatingPiP = {
                    val ch = inlineChannel
                    onSelectInlineChannel(null)
                    onFloatingChannel(ch)
                },
                onOpenCast = { onCastChannel(inlineChannel) },
                onClose = { onSelectInlineChannel(null) },
            )
        }

        // Calm single-line header directly under player: Playlist Title ▾ | Search | Filter | Guide | Settings
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 8.dp, top = if (useInline && inlineChannel != null) 8.dp else 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showPackPicker = true }
                    .padding(horizontal = 4.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (lang == AppLanguage.FA) state.activePack.titleFa else state.activePack.titleEn,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 19.5.sp,
                        lineHeight = 26.sp,
                    ),
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(21.dp),
                )
            }

            IconButton(
                onClick = {
                    if (searchExpanded && state.searchQuery.isNotEmpty()) {
                        onSearchChange("")
                    }
                    searchExpanded = !searchExpanded
                },
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = tr("جستجو", "Search"),
                    tint = if (searchExpanded || state.searchQuery.isNotEmpty()) palette.accent else palette.textSecondary,
                    modifier = Modifier.size(21.dp),
                )
            }

            Box(contentAlignment = Alignment.Center) {
                IconButton(
                    onClick = { showFilters = true },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Filter,
                        contentDescription = tr("فیلتر و نما", "Filter & View"),
                        tint = if (activeFilterCount > 0) palette.accent else palette.textSecondary,
                        modifier = Modifier.size(19.dp),
                    )
                }
                if (activeFilterCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 6.dp, end = 6.dp)
                            .size(7.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(palette.accent),
                    )
                }
            }

            IconButton(onClick = onOpenGuide, modifier = Modifier.size(38.dp)) {
                Icon(
                    imageVector = AppIcons.Guide,
                    contentDescription = tr("راهنمای پخش", "TV Guide"),
                    tint = palette.textSecondary,
                    modifier = Modifier.size(19.dp),
                )
            }

            IconButton(onClick = onOpenSettings, modifier = Modifier.size(38.dp)) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = tr("تنظیمات", "Settings"),
                    tint = palette.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // Collapsible sleek search bar (hidden by default for maximum calm!)
        if (searchExpanded || state.searchQuery.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .height(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.card)
                    .border(0.75.dp, palette.stroke, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, null, tint = palette.textMuted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (state.searchQuery.isEmpty()) {
                        Text(
                            text = tr("جستجوی شبکه یا برنامه زنده...", "Search channel or live programme..."),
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
                    IconButton(onClick = { onSearchChange("") }, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Filled.Close, null, tint = palette.textMuted, modifier = Modifier.size(15.dp))
                    }
                }
                if (onVoiceSearch != null) {
                    IconButton(onClick = onVoiceSearch, modifier = Modifier.size(26.dp)) {
                        Icon(
                            AppIcons.Mic,
                            contentDescription = tr("جستجوی صوتی", "Voice Search"),
                            tint = palette.accent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        if (showRecommendations) {
            PersonalizedRecommendationsRow(
                state = state,
                channels = recommendations,
                onClick = handleRowClick,
            )
        }

        // Adaptive Body: 2-pane split on Tablet, single horizontal pill row + spacious list on Phone
        if (isTablet) {
            Row(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier
                        .width(235.dp)
                        .fillMaxHeight()
                        .padding(start = 12.dp, end = 6.dp),
                    contentPadding = PaddingValues(top = 6.dp, bottom = bottomPadding + 16.dp),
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
                            name = groupTitle(grp.name),
                            count = grp.count,
                            selected = state.selectedGroup == grp.name,
                            onClick = { onSelectGroup(grp.name) },
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .width(0.8.dp)
                        .fillMaxHeight()
                        .background(palette.stroke)
                )
                Column(Modifier.weight(1f)) {
                    if (activeFilterCount > 0 || state.searchQuery.isNotBlank()) {
                        ChannelCountBar(
                            state = state,
                            activeFilterCount = activeFilterCount,
                            onClearFilters = onClearFilters,
                            onToggleOnlyEpg = { onSetOnlyEpg(!state.settings.onlyWithEpg) },
                            onToggleHideGeo = { onToggleHideGeo(!state.settings.hideGeoBlocked) },
                        )
                    }
                    ChannelCollection(
                        state = state,
                        isTablet = true,
                        bottomPadding = bottomPadding,
                        watchingKey = selectedChannelKey ?: if (useInline) inlineChannel?.key else null,
                        onRowClick = handleRowClick,
                        onToggleFavorite = onToggleFavorite,
                        onChannelMenu = onChannelMenu,
                    )
                }
            }
        } else {
            // Single clean horizontal pill row matching reference screenshot
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                item {
                    GroupChip(
                        label = tr("همه", "All"),
                        selected = state.selectedGroup == null,
                        onClick = { onSelectGroup(null) },
                    )
                }
                items(state.groups, key = { it.name }) { grp ->
                    GroupChip(
                        label = groupTitle(grp.name),
                        selected = state.selectedGroup == grp.name,
                        onClick = { onSelectGroup(if (state.selectedGroup == grp.name) null else grp.name) },
                    )
                }
            }
            if (activeFilterCount > 0 || state.searchQuery.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${Formatters.formatCount(state.filteredChannels.size)} ${tr("شبکه", "channels")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                    )
                    Text(
                        text = tr("پاک کردن فیلترها", "Clear filters"),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accent,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onClearFilters() }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            ChannelCollection(
                state = state,
                isTablet = false,
                bottomPadding = bottomPadding,
                watchingKey = selectedChannelKey ?: if (useInline) inlineChannel?.key else null,
                onRowClick = handleRowClick,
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

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tr("فیلترهای ذخیره‌شده", "Saved filter presets"),
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textSecondary,
                        )
                        TextButton(
                            onClick = {
                                presetName = ""
                                showSavePresetDialog = true
                            },
                        ) {
                            Text(tr("ذخیره این ترکیب", "Save current"), color = palette.accent)
                        }
                    }
                    if (state.settings.savedChannelFilterPresets.isEmpty()) {
                        Text(
                            text = tr("ترکیب فیلتر دلخواهت را ذخیره کن تا بعداً با یک لمس باز شود.", "Save a filter combination to reapply it with one tap."),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                    } else {
                        state.settings.savedChannelFilterPresets.forEach { preset ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(palette.card)
                                    .border(0.7.dp, palette.stroke, RoundedCornerShape(12.dp)),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(
                                    onClick = {
                                        onApplyFilterPreset(preset)
                                        showFilters = false
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = preset.name,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(onClick = { onDeleteFilterPreset(preset.id) }) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = tr("حذف فیلتر ذخیره‌شده", "Delete saved filter"),
                                        tint = palette.textMuted,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }
                        if (state.settings.savedChannelFilterPresets.size >= ChannelFilterPresetCodec.MAX_PRESETS) {
                            Text(
                                text = tr("حداکثر ۸ فیلتر ذخیره می‌شود؛ برای افزودن، یکی را حذف کن.", "Up to 8 presets are saved; delete one to add another."),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        }
                    }
                }

                // View mode + Multi-View moved cleanly into Filter sheet
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(
                        ViewMode.LIST to tr("لیست تمیز", "Clean List"),
                        ViewMode.GRID to tr("شبکه‌ای", "Grid"),
                        ViewMode.COMPACT to tr("فشرده", "Compact"),
                    ).forEach { (vm, lbl) ->
                        FilterChip(
                            selected = state.settings.viewMode == vm,
                            onClick = { onSetViewMode(vm) },
                            label = { Text(lbl, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.2f),
                                selectedLabelColor = palette.accent,
                            ),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        showFilters = false
                        onOpenMultiView()
                    }) {
                        Icon(AppIcons.MultiView, null, tint = palette.accentSecondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr("چندتصویر", "Multi"), color = palette.accentSecondary)
                    }
                }

                // Quick live EPG topic filter
                LiveTopicRow(
                    selected = state.selectedLiveTopic,
                    lang = lang,
                    onSelect = onSetLiveTopic,
                )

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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = tr("فقط شبکه‌های دارای بازپخش", "Only channels with catch-up"),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.textPrimary,
                        )
                        Text(
                            text = tr("برای برنامه‌های گذشته‌ای که سرویس پشتیبانی می‌کند", "For past programmes supported by the provider"),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                    }
                    Switch(
                        checked = state.onlyWithCatchup,
                        onCheckedChange = onSetOnlyCatchup,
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

    if (showSavePresetDialog) {
        AlertDialog(
            onDismissRequest = { showSavePresetDialog = false },
            title = { Text(tr("ذخیره فیلتر", "Save filter preset")) },
            text = {
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it.take(40) },
                    singleLine = true,
                    label = { Text(tr("نام فیلتر", "Preset name")) },
                    placeholder = { Text(tr("مثلاً ورزش HD", "e.g. HD Sports")) },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = presetName.isNotBlank() && (
                        state.settings.savedChannelFilterPresets.size < ChannelFilterPresetCodec.MAX_PRESETS ||
                            state.settings.savedChannelFilterPresets.any { it.name.equals(presetName.trim(), ignoreCase = true) }
                        ),
                    onClick = {
                        onSaveFilterPreset(presetName.trim())
                        showSavePresetDialog = false
                    },
                ) {
                    Text(tr("ذخیره", "Save"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSavePresetDialog = false }) {
                    Text(tr("انصراف", "Cancel"))
                }
            },
        )
    }

    // Pack Switcher Sheet
    if (showPackPicker) {
        ModalBottomSheet(
            onDismissRequest = { showPackPicker = false },
            containerColor = palette.bgElevated,
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Text(
                        text = tr("انتخاب پلی‌لیست / پروفایل", "Switch Playlist / Profile"),
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontSize = 22.sp,
                            lineHeight = 30.sp,
                        ),
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                if (state.customSources.isNotEmpty()) {
                    item {
                        Text(
                            text = tr("پلی‌لیست‌های شخصی شما (M3U)", "Your Custom M3U Sources"),
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                            color = palette.emerald,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 2.dp, start = 2.dp),
                        )
                    }
                    items(state.customSources, key = { it.packId }) { src ->
                        val customPack = src.toPlaylistPack()
                        val active = customPack.id == state.activePack.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) palette.accent.copy(alpha = 0.16f) else palette.card)
                                .border(
                                    if (active) 1.3.dp else 0.75.dp,
                                    if (active) palette.accent else palette.stroke,
                                    RoundedCornerShape(16.dp),
                                )
                                .clickable {
                                    showPackPicker = false
                                    onSelectPack(customPack)
                                }
                                .padding(horizontal = 16.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.emerald.copy(alpha = 0.22f))
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = customPack.badge,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                                    color = palette.emerald,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = src.name,
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontSize = 18.sp,
                                        lineHeight = 25.sp,
                                    ),
                                    color = palette.textPrimary,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (lang == AppLanguage.FA) customPack.subtitleFa else customPack.subtitleEn,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (active) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "✓",
                                    color = palette.accent,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            text = tr("پکیج‌های رسمی 4Kings", "Official 4Kings Packs"),
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                            color = palette.textMuted,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 6.dp, start = 2.dp),
                        )
                    }
                }
                items(RepoCatalog.packs, key = { it.id }) { pack ->
                    val active = pack.id == state.activePack.id
                    val accent = Color(pack.startColor)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (active) accent.copy(alpha = 0.18f) else palette.card)
                            .border(
                                if (active) 1.3.dp else 0.75.dp,
                                if (active) accent else palette.stroke,
                                RoundedCornerShape(16.dp),
                            )
                            .clickable {
                                showPackPicker = false
                                onSelectPack(pack)
                            }
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(accent.copy(alpha = 0.25f))
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = pack.badge,
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = if (lang == AppLanguage.FA) pack.titleFa else pack.titleEn,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontSize = 18.sp,
                                    lineHeight = 25.sp,
                                ),
                                color = palette.textPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (lang == AppLanguage.FA) pack.subtitleFa else pack.subtitleEn,
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                                color = palette.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (active) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "✓",
                                color = accent,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(18.dp)) }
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
private fun PersonalizedRecommendationsRow(
    state: MainUiState,
    channels: List<ChannelRecommendation>,
    onClick: (Channel) -> Unit,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 3.dp, bottom = 4.dp),
    ) {
        Text(
            text = tr("پیشنهاد زنده برای شما", "Live picks for you"),
            style = MaterialTheme.typography.titleSmall,
            color = palette.textPrimary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(channels, key = { it.channel.key }) { recommendation ->
                val channel = recommendation.channel
                val programme = recommendation.programme
                Column(
                    modifier = Modifier
                        .width(178.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.card)
                        .border(0.75.dp, palette.stroke, RoundedCornerShape(14.dp))
                        .clickable { onClick(channel) }
                        .padding(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ChannelLogo(
                            name = state.displayNameFor(channel),
                            logoUrl = channel.logoUrl,
                            size = 38.dp,
                            cornerRadius = 10.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.displayNameFor(channel),
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (lang == AppLanguage.FA) recommendation.reasonFa else recommendation.reasonEn,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accent,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    programme?.title?.takeIf { it.isNotBlank() }?.let { title ->
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 7.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelCollection(
    state: MainUiState,
    isTablet: Boolean,
    bottomPadding: Dp,
    watchingKey: String?,
    onRowClick: (Channel) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onChannelMenu: (Channel) -> Unit,
) {
    val palette = LocalOledPalette.current
    val listState = rememberLazyListState()
    val compactListState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    if (state.filteredChannels.isEmpty()) {
        if (state.recommendedChannels.isNotEmpty()) {
            LazyColumn(
                contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding + 18.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item { PersonalizedRecommendationsRow(state, state.recommendedChannels, onRowClick) }
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tr("فهرست کانال‌ها خالی است", "No channels in this list"),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.textMuted,
                        )
                    }
                }
            }
        } else {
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
        }
        return
    }

    when (state.settings.viewMode) {
        ViewMode.GRID -> {
            val cols = if (isTablet) GridCells.Adaptive(180.dp) else GridCells.Fixed(2)
            LazyVerticalGrid(
                columns = cols,
                state = gridState,
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = bottomPadding + 18.dp),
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
                        isActive = watchingKey == ch.key,
                        onClick = { onRowClick(ch) },
                        onToggleFavorite = { onToggleFavorite(ch.key) },
                        onLongClick = { onChannelMenu(ch) },
                    )
                }
            }
        }
        ViewMode.COMPACT -> {
            LazyColumn(
                state = compactListState,
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = bottomPadding + 18.dp),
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
                        isActive = watchingKey == ch.key,
                        onClick = { onRowClick(ch) },
                        onToggleFavorite = { onToggleFavorite(ch.key) },
                        onLongClick = { onChannelMenu(ch) },
                    )
                }
            }
        }
        ViewMode.LIST -> {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(top = 2.dp, bottom = bottomPadding + 18.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                val list = state.filteredChannels
                itemsIndexed(list, key = { _, ch -> ch.key }) { index, ch ->
                    val isWatching = watchingKey != null && ch.key == watchingKey
                    val nextWatching = watchingKey != null && list.getOrNull(index + 1)?.key == watchingKey
                    OledChannelListItem(
                        channel = ch,
                        displayName = state.displayNameFor(ch),
                        nowNext = state.nowNextFor(ch),
                        isWatching = isWatching,
                        isFavorite = ch.key in state.favorites,
                        isLocked = state.isChannelLocked(ch),
                        showNumber = state.settings.showChannelNumbers,
                        accent = state.settings.accent,
                        showDivider = !isWatching && !nextWatching && index < list.lastIndex,
                        onClick = { onRowClick(ch) },
                        onToggleFavorite = { onToggleFavorite(ch.key) },
                        onMenuClick = { onChannelMenu(ch) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(99.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) palette.accent.copy(alpha = 0.14f) else palette.card)
            .border(
                if (selected) 1.dp else 0.75.dp,
                if (selected) palette.accent else palette.stroke,
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) palette.accent else palette.textSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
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
