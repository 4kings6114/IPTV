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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.FavoriteFolder
import io.github.fourkings6114.iptv.ui.MainUiState
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.ChannelListRow
import io.github.fourkings6114.iptv.ui.components.ChannelLogo
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

val FOLDER_COLORS = listOf(
    0xFF38BDF8L,
    0xFF10B981L,
    0xFFA78BFAL,
    0xFFFB7185L,
    0xFFFBBF24L,
    0xFFFB923CL,
    0xFF2DD4BFL,
)

private const val FILTER_ALL = "__all__"
private const val FILTER_PINNED = "__pinned__"

@Composable
fun SavedScreen(
    state: MainUiState,
    bottomPadding: Dp,
    onPlayChannel: (Channel, List<Channel>) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onChannelMenu: (Channel) -> Unit,
    onSaveFolder: (id: String?, name: String, colorHex: Long) -> Unit,
    onDeleteFolder: (String) -> Unit,
    onClearHistory: () -> Unit,
    onDeleteReminder: (String) -> Unit,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    var tab by remember { mutableIntStateOf(0) }
    var activeFolderFilter by remember { mutableStateOf(FILTER_ALL) }
    var editingFolder by remember { mutableStateOf<FavoriteFolder?>(null) }
    var creatingFolder by remember { mutableStateOf(false) }

    val channelMap = remember(state.allChannels) { state.allChannels.associateBy { it.key } }
    val pinnedSet = remember(state.pinnedKeys) { state.pinnedKeys.toSet() }

    val favoriteChannels = remember(state.favorites, channelMap) {
        state.favorites.mapNotNull { channelMap[it] }
    }
    val pinnedChannels = remember(state.pinnedKeys, channelMap) {
        state.pinnedKeys.mapNotNull { channelMap[it] }
    }
    val shownFavorites = remember(activeFolderFilter, favoriteChannels, pinnedChannels, state.folderChannelMap, channelMap) {
        when (activeFolderFilter) {
            FILTER_ALL -> favoriteChannels
            FILTER_PINNED -> pinnedChannels
            else -> state.folderChannelMap[activeFolderFilter].orEmpty().mapNotNull { channelMap[it] }
        }
    }
    val selectedFolderObj = remember(activeFolderFilter, state.folders) {
        state.folders.firstOrNull { it.id == activeFolderFilter }
    }
    val historyPairs = remember(state.history, channelMap) {
        state.history.mapNotNull { h -> channelMap[h.channelKey]?.let { it to h } }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("کتابخانه من", "My Library"),
                style = MaterialTheme.typography.headlineMedium,
                color = palette.textPrimary,
            )
            when {
                tab == 0 -> {
                    TextButton(onClick = { creatingFolder = true }) {
                        Icon(AppIcons.FolderPlus, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(tr("پوشه جدید", "New Folder"), color = palette.accent)
                    }
                }
                tab == 1 && historyPairs.isNotEmpty() -> {
                    TextButton(onClick = onClearHistory) {
                        Text(tr("پاک کردن تاریخچه", "Clear history"), color = palette.rose)
                    }
                }
            }
        }

        // Segmented Pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.bgElevated)
                .border(0.75.dp, palette.stroke, RoundedCornerShape(14.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(
                "${tr("علاقه‌مندی", "Favorites")} (${favoriteChannels.size})",
                "${tr("تاریخچه", "History")} (${historyPairs.size})",
                "${tr("یادآورها", "Reminders")} (${state.reminders.size})",
            ).forEachIndexed { idx, label ->
                val selected = tab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) palette.accent else Color.Transparent)
                        .clickable { tab = idx }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) Color(0xFF04101B) else palette.textSecondary,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        when (tab) {
            0 -> {
                // Custom Favorite Folders + Pinned Horizontal Chips
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    item {
                        FolderChip(
                            label = "${tr("همه", "All")} (${favoriteChannels.size})",
                            dotColor = palette.accent,
                            selected = activeFolderFilter == FILTER_ALL,
                            onClick = { activeFolderFilter = FILTER_ALL },
                        )
                    }
                    item {
                        FolderChip(
                            label = "${tr("پین‌شده‌ها", "Pinned")} (${pinnedChannels.size})",
                            dotColor = palette.gold,
                            selected = activeFolderFilter == FILTER_PINNED,
                            onClick = { activeFolderFilter = FILTER_PINNED },
                        )
                    }
                    items(state.folders, key = { it.id }) { folder ->
                        val cnt = state.folderChannelMap[folder.id]?.count { it in channelMap } ?: 0
                        FolderChip(
                            label = "${folder.name} ($cnt)",
                            dotColor = Color(folder.colorHex),
                            selected = activeFolderFilter == folder.id,
                            onClick = { activeFolderFilter = folder.id },
                        )
                    }
                }

                // Edit / Delete Folder Row when viewing a custom folder
                if (selectedFolderObj != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.size(9.dp).clip(CircleShape).background(Color(selectedFolderObj.colorHex)))
                            Text(selectedFolderObj.name, style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                        }
                        Row {
                            IconButton(onClick = { editingFolder = selectedFolderObj }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Edit, null, tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = {
                                    onDeleteFolder(selectedFolderObj.id)
                                    activeFolderFilter = FILTER_ALL
                                },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(AppIcons.Trash, null, tint = palette.rose, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                }

                if (shownFavorites.isEmpty()) {
                    EmptyLibraryState(
                        title = when (activeFolderFilter) {
                            FILTER_PINNED -> tr("شبکه‌ای پین نشده است", "No pinned channels")
                            FILTER_ALL -> tr("هنوز شبکه‌ای ذخیره نکرده‌اید", "No favorites yet")
                            else -> tr("این پوشه خالی است", "This folder is empty")
                        },
                        subtitle = when (activeFolderFilter) {
                            FILTER_PINNED -> tr(
                                "روی دکمه ⋮ یا نگه داشتن هر شبکه بزنید و «پین در صفحه خانه» را انتخاب کنید.",
                                "Tap ⋮ or long-press any channel and choose 'Pin to Home Screen'.",
                            )
                            FILTER_ALL -> tr(
                                "روی آیکون قلب کنار هر شبکه بزنید یا پوشه‌های سفارشی بسازید.",
                                "Tap the heart icon on any channel or organize them into custom folders.",
                            )
                            else -> tr(
                                "روی ⋮ کنار هر شبکه در لیست بزنید و آن را به این پوشه اضافه کنید.",
                                "Tap ⋮ or long-press any channel to add it to this folder.",
                            )
                        },
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPadding + 18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(shownFavorites, key = { "saved_fav_${activeFolderFilter}_${it.key}" }) { ch ->
                            ChannelListRow(
                                channel = ch,
                                nowNext = state.nowNextFor(ch),
                                nowMs = state.nowMs,
                                isFavorite = ch.key in state.favorites,
                                isPinned = ch.key in pinnedSet,
                                showNumber = state.settings.showChannelNumbers,
                                onClick = { onPlayChannel(ch, shownFavorites) },
                                onToggleFavorite = { onToggleFavorite(ch.key) },
                                onLongClick = { onChannelMenu(ch) },
                            )
                        }
                    }
                }
            }
            1 -> {
                if (historyPairs.isEmpty()) {
                    EmptyLibraryState(
                        title = tr("تاریخچه پخش خالی است", "Watch history is empty"),
                        subtitle = tr(
                            "شبکه‌هایی که تماشا کنید به ترتیب آخرین مشاهده اینجا ذخیره می‌شوند.",
                            "Channels you watch will appear here automatically.",
                        ),
                    )
                } else {
                    val queue = remember(historyPairs) { historyPairs.map { it.first } }
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPadding + 18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(historyPairs, key = { "hist_${it.first.key}" }) { (ch, entry) ->
                            Column {
                                ChannelListRow(
                                    channel = ch,
                                    nowNext = state.nowNextFor(ch),
                                    nowMs = state.nowMs,
                                    isFavorite = ch.key in state.favorites,
                                    isPinned = ch.key in pinnedSet,
                                    showNumber = state.settings.showChannelNumbers,
                                    onClick = { onPlayChannel(ch, queue) },
                                    onToggleFavorite = { onToggleFavorite(ch.key) },
                                    onLongClick = { onChannelMenu(ch) },
                                )
                                Text(
                                    text = "${Formatters.formatRelativeAge(entry.lastWatchedMs, lang)} · ${entry.watchCount}× ${tr("تماشا", "views")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted,
                                    modifier = Modifier.padding(start = 12.dp, top = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
            else -> {
                if (state.reminders.isEmpty()) {
                    EmptyLibraryState(
                        title = tr("یادآور فعالی ندارید", "No programme reminders"),
                        subtitle = tr(
                            "در تب راهنما (EPG) روی برنامه‌های آینده بزنید و یادآور ثبت کنید.",
                            "Open the TV Guide tab and tap any upcoming show to schedule an alert.",
                        ),
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPadding + 18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.reminders, key = { it.id }) { rem ->
                            val shape = RoundedCornerShape(16.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(palette.card)
                                    .border(0.75.dp, palette.stroke, shape)
                                    .clickable {
                                        channelMap[rem.channelKey]?.let { onPlayChannel(it, state.allChannels) }
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ChannelLogo(rem.channelName, rem.channelLogo, size = 44.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = rem.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${rem.channelName} · ${Formatters.formatDayClock(rem.startMs, lang)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.gold,
                                        maxLines = 1,
                                    )
                                }
                                IconButton(onClick = { onDeleteReminder(rem.id) }) {
                                    Icon(AppIcons.Trash, null, tint = palette.textMuted, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (creatingFolder || editingFolder != null) {
        FolderEditorDialog(
            initial = editingFolder,
            onDismiss = {
                creatingFolder = false
                editingFolder = null
            },
            onSave = { name, color ->
                onSaveFolder(editingFolder?.id, name, color)
                creatingFolder = false
                editingFolder = null
            },
        )
    }
}

@Composable
fun FolderEditorDialog(
    initial: FavoriteFolder?,
    onDismiss: () -> Unit,
    onSave: (String, Long) -> Unit,
) {
    val palette = LocalOledPalette.current
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var colorHex by remember(initial) { mutableLongStateOf(initial?.colorHex ?: FOLDER_COLORS.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.bgElevated,
        title = {
            Text(
                text = if (initial == null) tr("ساخت پوشه جدید", "Create Folder")
                else tr("ویرایش پوشه", "Edit Folder"),
                color = palette.textPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    singleLine = true,
                    label = { Text(tr("نام پوشه (مثلاً: فوتبال، اخبار، فیلم)", "Folder name (e.g. Sports, Movies)")) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FOLDER_COLORS.forEach { hex ->
                        val active = hex == colorHex
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(hex))
                                .border(if (active) 2.5.dp else 0.dp, Color.White, CircleShape)
                                .clickable { colorHex = hex },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.trim().isNotEmpty(),
                onClick = { onSave(name.trim(), colorHex) },
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color(0xFF04101B)),
            ) {
                Text(tr("ذخیره", "Save"), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("انصراف", "Cancel"), color = palette.textMuted)
            }
        },
    )
}

@Composable
private fun FolderChip(
    label: String,
    dotColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalOledPalette.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(11.dp))
            .background(if (selected) dotColor.copy(alpha = 0.22f) else palette.card)
            .border(
                width = if (selected) 1.dp else 0.7.dp,
                color = if (selected) dotColor else palette.stroke,
                shape = RoundedCornerShape(11.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) dotColor else palette.textSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

@Composable
private fun EmptyLibraryState(title: String, subtitle: String) {
    val palette = LocalOledPalette.current
    Box(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
        }
    }
}
