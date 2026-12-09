package io.github.fourkings6114.iptv.ui.components

import io.github.fourkings6114.iptv.ui.i18n.groupTitle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.FavoriteFolder
import io.github.fourkings6114.iptv.data.MirrorProbeResult
import io.github.fourkings6114.iptv.data.ProbeStatus
import io.github.fourkings6114.iptv.data.StreamHealthChecker
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelActionSheet(
    channel: Channel,
    displayName: String = channel.cleanName,
    isFavorite: Boolean,
    isPinned: Boolean,
    isLocked: Boolean = false,
    isHidden: Boolean = false,
    parentalEnabled: Boolean = false,
    folders: List<FavoriteFolder>,
    folderChannelMap: Map<String, Set<String>>,
    streamClient: OkHttpClient,
    onDismiss: () -> Unit,
    onPlay: (Int) -> Unit,
    onToggleFavorite: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleFolder: (String, Boolean) -> Unit,
    onCreateFolderQuick: () -> Unit,
    onOpenMultiView: () -> Unit,
    onOpenFloating: () -> Unit,
    onOpenCast: () -> Unit,
    onStartRecording: (() -> Unit)? = null,
    onRenameChannel: ((String) -> Unit)? = null,
    onToggleHidden: (() -> Unit)? = null,
    onToggleLocked: (() -> Unit)? = null,
    onProbeCompleted: ((MirrorProbeResult) -> Unit)? = null,
    onOpenExternal: () -> Unit,
) {
    val palette = LocalOledPalette.current
    val scope = rememberCoroutineScope()
    var probing by remember { mutableStateOf(false) }
    var probeResults by remember { mutableStateOf<Map<Int, MirrorProbeResult>>(emptyMap()) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.bgElevated,
    ) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChannelLogo(displayName, channel.logoUrl, size = 46.dp, cornerRadius = 11.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(groupTitle(channel.group), style = MaterialTheme.typography.labelSmall, color = palette.textMuted, maxLines = 1)
                            QualityBadge(channel.quality)
                            MirrorBadge(channel.mirrorCount)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            item {
                SheetActionRow(Icons.Filled.PlayArrow, tr("پخش تمام‌صفحه", "Play Fullscreen"), palette.accent) {
                    onDismiss(); onPlay(0)
                }
            }
            item {
                SheetActionRow(
                    AppIcons.MultiView,
                    tr("پخش در حالت چندشبکه‌ای (Multi-View)", "Open in Multi-View (2× / 4×)"),
                    palette.accentSecondary,
                ) {
                    onDismiss(); onOpenMultiView()
                }
            }
            item {
                SheetActionRow(
                    AppIcons.FloatingWindow,
                    tr("پخش‌کننده شناور روی اپ‌ها", "Floating Overlay Player"),
                    palette.emerald,
                ) {
                    onDismiss(); onOpenFloating()
                }
            }
            item {
                SheetActionRow(
                    AppIcons.Cast,
                    tr("ارسال به تلویزیون (Chromecast / DLNA)", "Cast to TV (Chromecast / DLNA)"),
                    palette.accent,
                ) {
                    onDismiss(); onOpenCast()
                }
            }
            item {
                SheetActionRow(
                    icon = AppIcons.Pin,
                    label = if (isPinned) tr("حذف پین از صفحه خانه", "Unpin from Home")
                    else tr("پین کردن در صفحه خانه", "Pin to Home Screen"),
                    tint = if (isPinned) palette.gold else palette.textSecondary,
                ) {
                    onTogglePin()
                }
            }
            item {
                SheetActionRow(
                    icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    label = if (isFavorite) tr("حذف از علاقه‌مندی‌ها", "Remove from Favorites")
                    else tr("افزودن به علاقه‌مندی‌ها", "Add to Favorites"),
                    tint = if (isFavorite) palette.rose else palette.textSecondary,
                ) {
                    onToggleFavorite()
                }
            }
            item {
                SheetActionRow(
                    icon = AppIcons.Folder,
                    label = tr("دسته‌بندی در پوشه سفارشی (${folders.size})", "Assign to Custom Folder (${folders.size})"),
                    tint = palette.gold,
                ) {
                    showFolderPicker = !showFolderPicker
                }
            }

            if (showFolderPicker) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(palette.card)
                            .border(0.7.dp, palette.stroke, RoundedCornerShape(13.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (folders.isEmpty()) {
                            Text(
                                text = tr("هنوز پوشه‌ای نساخته‌اید.", "No custom folders yet."),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted,
                            )
                        } else {
                            folders.forEach { folder ->
                                val member = channel.key in folderChannelMap[folder.id].orEmpty()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (member) Color(folder.colorHex).copy(alpha = 0.18f) else Color.Transparent)
                                        .clickable { onToggleFolder(folder.id, !member) }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.size(10.dp).clip(CircleShape).background(Color(folder.colorHex)))
                                    Spacer(Modifier.width(10.dp))
                                    Text(folder.name, style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary, modifier = Modifier.weight(1f))
                                    Text(if (member) "✓" else "+", color = if (member) Color(folder.colorHex) else palette.textMuted, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        TextButton(onClick = { onDismiss(); onCreateFolderQuick() }) {
                            Icon(AppIcons.FolderPlus, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("ساخت پوشه جدید...", "Create new folder..."), color = palette.accent)
                        }
                    }
                }
            }

            // Quick Mirror Health Check
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${tr("سلامت و سرعت لینک‌ها", "Mirror Health")} (${channel.sources.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textPrimary,
                    )
                    TextButton(
                        enabled = !probing,
                        onClick = {
                            probing = true
                            probeResults = channel.sources.indices.associateWith {
                                MirrorProbeResult(it, ProbeStatus.CHECKING)
                            }
                            scope.launch {
                                val res = StreamHealthChecker.probeAll(streamClient, channel.sources) { idx, single ->
                                    probeResults = probeResults + (idx to single)
                                }
                                probeResults = res
                                val best = res.values.firstOrNull { it.status == ProbeStatus.OK }
                                    ?: res[0]
                                    ?: res.values.firstOrNull()
                                if (best != null) onProbeCompleted?.invoke(best)
                                probing = false
                            }
                        },
                    ) {
                        if (probing) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = palette.accent, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                        } else {
                            Icon(AppIcons.Radar, null, tint = palette.accent, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(tr("تست سرعت", "Ping"), color = palette.accent)
                    }
                }
            }

            if (probeResults.isNotEmpty()) {
                itemsIndexed(channel.sources) { idx, src ->
                    val r = probeResults[idx]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(palette.card)
                            .clickable { onDismiss(); onPlay(idx) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = src.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (r != null) MirrorProbeBadge(r)
                    }
                }
            }

            if (onStartRecording != null) {
                item {
                    SheetActionRow(
                        icon = AppIcons.Record,
                        label = tr("شروع ضبط زنده (REC / DVR)", "Record Live Stream (DVR)"),
                        tint = palette.liveRed,
                    ) {
                        onDismiss(); onStartRecording()
                    }
                }
            }
            if (onRenameChannel != null) {
                item {
                    SheetActionRow(
                        icon = AppIcons.Folder,
                        label = tr("تغییرنام دلخواه شبکه", "Rename Channel"),
                        tint = palette.textSecondary,
                    ) {
                        showRenameDialog = true
                    }
                }
            }
            if (onToggleLocked != null && parentalEnabled) {
                item {
                    SheetActionRow(
                        icon = AppIcons.ShieldLock,
                        label = if (isLocked) tr("باز کردن قفل والدین شبکه", "Unlock Channel (Parental)")
                        else tr("قفل کردن شبکه با PIN والدین", "Lock Channel with PIN"),
                        tint = if (isLocked) palette.gold else palette.textSecondary,
                    ) {
                        onToggleLocked()
                    }
                }
            }
            if (onToggleHidden != null) {
                item {
                    SheetActionRow(
                        icon = AppIcons.EyeOff,
                        label = if (isHidden) tr("نمایش دوباره شبکه", "Unhide Channel")
                        else tr("مخفی کردن این شبکه", "Hide This Channel"),
                        tint = palette.rose,
                    ) {
                        onDismiss(); onToggleHidden()
                    }
                }
            }
            item {
                SheetActionRow(AppIcons.External, tr("باز کردن در VLC / MX Player", "Open in VLC / MX Player"), palette.textSecondary) {
                    onDismiss(); onOpenExternal()
                }
            }
            item { Spacer(Modifier.height(18.dp)) }
        }
    }

    if (showRenameDialog && onRenameChannel != null) {
        var nameInput by remember(displayName) { mutableStateOf(displayName) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = palette.bgElevated,
            title = { Text(tr("تغییرنام شبکه", "Rename Channel"), color = palette.textPrimary) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it.take(80) },
                    singleLine = true,
                    label = { Text(channel.cleanName) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        val trimmed = nameInput.trim()
                        onRenameChannel(if (trimmed == channel.cleanName) "" else trimmed)
                        showRenameDialog = false
                    }
                ) {
                    Text(tr("ذخیره", "Save"), color = palette.accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        onRenameChannel("")
                        showRenameDialog = false
                    }
                ) {
                    Text(tr("بازنشانی", "Reset"), color = palette.textMuted)
                }
            },
        )
    }
}

@Composable
fun MirrorProbeBadge(result: MirrorProbeResult) {
    val palette = LocalOledPalette.current
    val (bg, fg, label) = when (result.status) {
        ProbeStatus.CHECKING -> Triple(palette.cardHighlight, palette.textMuted, "...")
        ProbeStatus.OK -> {
            val c = when {
                result.latencyMs < 400L -> palette.emerald
                result.latencyMs < 1_200L -> palette.gold
                else -> Color(0xFFFB923C)
            }
            val hint = if (result.streamHint.isNotEmpty()) "${result.streamHint} · " else ""
            Triple(c.copy(alpha = 0.16f), c, "\u2066${hint}${result.latencyMs}ms\u2069")
        }
        ProbeStatus.GEO_BLOCKED -> Triple(
            palette.gold.copy(alpha = 0.18f),
            palette.gold,
            tr("محدودیت دسترسی", "Restricted"),
        )
        ProbeStatus.OFFLINE -> Triple(
            palette.liveRed.copy(alpha = 0.18f),
            palette.rose,
            tr("آفلاین", "Offline"),
        )
        ProbeStatus.SERVER_ERROR -> Triple(
            palette.liveRed.copy(alpha = 0.18f),
            palette.rose,
            tr("خطای موقت", "Temporary issue"),
        )
        ProbeStatus.TIMEOUT -> Triple(palette.liveRed.copy(alpha = 0.18f), palette.rose, tr("پاسخ‌نداد", "No reply"))
        ProbeStatus.ERROR -> Triple(palette.liveRed.copy(alpha = 0.18f), palette.rose, tr("ناموفق", "Unavailable"))
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = fg, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SheetActionRow(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    val palette = LocalOledPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(palette.card)
            .border(0.65.dp, palette.stroke, RoundedCornerShape(13.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
    }
}
