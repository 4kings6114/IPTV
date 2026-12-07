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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import io.github.fourkings6114.iptv.ui.MainUiState
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.ChannelListRow
import io.github.fourkings6114.iptv.ui.components.ChannelLogo
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

@Composable
fun SavedScreen(
    state: MainUiState,
    bottomPadding: Dp,
    onPlayChannel: (Channel, List<Channel>) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onClearHistory: () -> Unit,
    onDeleteReminder: (String) -> Unit,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    var tab by remember { mutableIntStateOf(0) }
    val channelMap = remember(state.allChannels) { state.allChannels.associateBy { it.key } }

    val favoriteChannels = remember(state.favorites, channelMap) {
        state.favorites.mapNotNull { channelMap[it] }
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
            if (tab == 1 && historyPairs.isNotEmpty()) {
                TextButton(onClick = onClearHistory) {
                    Text(tr("پاک کردن تاریخچه", "Clear history"), color = palette.rose)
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
                if (favoriteChannels.isEmpty()) {
                    EmptyLibraryState(
                        title = tr("هنوز شبکه‌ای ذخیره نکرده‌اید", "No favorites yet"),
                        subtitle = tr(
                            "روی آیکون قلب کنار هر شبکه بزنید تا اینجا نمایش داده شود.",
                            "Tap the heart icon on any channel to pin it here.",
                        ),
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPadding + 18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(favoriteChannels, key = { "saved_fav_${it.key}" }) { ch ->
                            ChannelListRow(
                                channel = ch,
                                nowNext = state.nowNextFor(ch),
                                nowMs = state.nowMs,
                                isFavorite = true,
                                showNumber = state.settings.showChannelNumbers,
                                onClick = { onPlayChannel(ch, favoriteChannels) },
                                onToggleFavorite = { onToggleFavorite(ch.key) },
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
                                    showNumber = state.settings.showChannelNumbers,
                                    onClick = { onPlayChannel(ch, queue) },
                                    onToggleFavorite = { onToggleFavorite(ch.key) },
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
}

@Composable
private fun EmptyLibraryState(title: String, subtitle: String) {
    val palette = LocalOledPalette.current
    Box(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
        }
    }
}
