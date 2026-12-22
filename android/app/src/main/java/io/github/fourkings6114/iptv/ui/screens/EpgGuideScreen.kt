package io.github.fourkings6114.iptv.ui.screens

import io.github.fourkings6114.iptv.ui.i18n.groupTitle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.CatchupQueuePolicy
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.ScheduledProgrammeIdentity
import io.github.fourkings6114.iptv.ui.MainUiState
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.ChannelLogo
import io.github.fourkings6114.iptv.ui.components.EpgProgressBar
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import io.github.fourkings6114.iptv.data.CatchupUrlHelper
import io.github.fourkings6114.iptv.ui.components.LivePulseDot
import io.github.fourkings6114.iptv.ui.components.tvFocusRing
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

private const val DP_PER_MINUTE = 3.2f
private val ROW_HEIGHT = 64.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpgGuideScreen(
    state: MainUiState,
    isTablet: Boolean,
    bottomPadding: Dp,
    onPlayChannel: (Channel, List<Channel>) -> Unit,
    onSelectGroup: (String?) -> Unit,
    onSearchChange: (String) -> Unit,
    onShiftHours: (Int) -> Unit,
    onJumpNow: () -> Unit,
    onToggleReminder: (Channel, EpgProgramme) -> Unit,
    onToggleScheduledRec: (Channel, EpgProgramme) -> Unit,
    onSyncEpg: () -> Unit,
    onVoiceSearch: (() -> Unit)? = null,
    onPlayCatchup: ((Channel, EpgProgramme, String) -> Unit)? = null,
    onToggleCatchupQueue: (Channel, EpgProgramme) -> Unit = { _, _ -> },
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    val density = LocalDensity.current
    val hScroll = rememberScrollState()
    val channelColWidth = if (isTablet) 190.dp else 128.dp
    val totalMinutes = state.epgWindowHours * 60
    val timelineWidthDp = (totalMinutes * DP_PER_MINUTE).dp
    val windowStart = state.epgWindowStartMs
    val windowEnd = windowStart + state.epgWindowHours * 3_600_000L

    var selectedSlot by remember { mutableStateOf<Pair<Channel, EpgProgramme>?>(null) }

    LaunchedEffect(windowStart) {
        val nowOffsetMin = ((System.currentTimeMillis() - windowStart) / 60_000f)
        if (nowOffsetMin in 0f..totalMinutes.toFloat()) {
            val targetPx = with(density) { ((nowOffsetMin - 20f).coerceAtLeast(0f) * DP_PER_MINUTE).dp.roundToPx() }
            hScroll.scrollTo(targetPx)
        } else {
            hScroll.scrollTo(0)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.MediaFastForward, Key.PageDown -> {
                        onShiftHours(2)
                        true
                    }
                    Key.MediaRewind, Key.PageUp -> {
                        onShiftHours(-2)
                        true
                    }
                    Key.Zero -> {
                        onJumpNow()
                        true
                    }
                    else -> false
                }
            }
    ) {
        // Top Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = tr("راهنمای پخش زنده (EPG)", "Live TV Guide (EPG)"),
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (state.epgSearch.isNotBlank()) {
                        "${state.epgSearchResults.size} ${tr("نتیجه", "programme matches")}"
                    } else {
                        "${state.epgChannels.size} ${tr("شبکه دارای برنامه", "channels with schedule")}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TimeStepBtn("−6h") { onShiftHours(-6) }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.liveRed.copy(alpha = 0.22f))
                        .border(0.8.dp, palette.liveRed.copy(alpha = 0.6f), RoundedCornerShape(9.dp))
                        .clickable(onClick = onJumpNow)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = tr("الان", "NOW"),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFCA5A5),
                        fontWeight = FontWeight.Bold,
                    )
                }
                TimeStepBtn("+6h") { onShiftHours(6) }
            }
        }

        // Search inside EPG
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.bgElevated)
                .border(0.75.dp, palette.stroke, RoundedCornerShape(12.dp))
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, null, tint = palette.textMuted, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (state.epgSearch.isEmpty()) {
                    Text(
                        text = tr("مثلاً فوتبال زنده امشب یا فیلم کمدی بعد از ساعت ۹…", "Try live football tonight or a comedy movie after 9…"),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                }
                BasicTextField(
                    value = state.epgSearch,
                    onValueChange = onSearchChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = palette.textPrimary),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (state.epgSearch.isNotEmpty()) {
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

        Spacer(Modifier.height(8.dp))

        // Group Filter Chips
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            item {
                EpgChip(tr("همه", "All"), state.epgGroup == null) { onSelectGroup(null) }
            }
            items(state.groups, key = { "epg_${it.name}" }) { grp ->
                EpgChip(groupTitle(grp.name), state.epgGroup == grp.name) {
                    onSelectGroup(if (state.epgGroup == grp.name) null else grp.name)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (state.epgSearch.isNotBlank()) {
            if (state.epgLoading) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(tr("در حال جستجو در برنامه‌های EPG…", "Searching EPG programmes…"), color = palette.textSecondary)
                }
            } else if (state.epgSearchResults.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = tr("برنامه‌ای مطابق جستجو پیدا نشد", "No programmes matched your search"),
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textSecondary,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = bottomPadding + 18.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    items(state.epgSearchResults, key = { "epg_search_${it.channel.key}_${it.programme.startMs}" }) { match ->
                        val channel = match.channel
                        val programme = match.programme
                        val preferred = match.recommendedChannel
                        val preferredProgramme = match.recommendedProgramme
                        val isUpcoming = programme.startMs > state.nowMs
                        val hasReminder = state.reminders.any { it.id == "${preferred.key}@${preferredProgramme.startMs}" }
                        val hasRecording = state.scheduledRecordings.any {
                            ScheduledProgrammeIdentity.matches(it, preferredProgramme)
                        }
                        val queued = state.catchupQueue.any { CatchupQueuePolicy.matches(it, programme) }
                        val catchupUrl = if (CatchupUrlHelper.isProgrammeCatchupAvailable(channel, programme, state.nowMs)) {
                            CatchupUrlHelper.buildCatchupUrl(channel, channel.primarySource.url, programme, state.nowMs)
                        } else null
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(15.dp))
                                .background(palette.card)
                                .border(0.75.dp, palette.stroke, RoundedCornerShape(15.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ChannelLogo(channel.cleanName, channel.logoUrl, size = 42.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = programme.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${channel.cleanName} · ${Formatters.formatDayClock(programme.startMs, lang)}–${Formatters.formatClock(programme.stopMs)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                text = if (lang == AppLanguage.FA) match.reasonFa else match.reasonEn,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accent,
                            )
                            if (match.duplicateCount > 1) {
                                Text(
                                    text = if (lang == AppLanguage.FA) {
                                        "پخش تکراری در ${match.duplicateCount} شبکه · پیشنهاد: ${preferred.cleanName}"
                                    } else {
                                        "Same programme on ${match.duplicateCount} channels · best source: ${preferred.cleanName}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.gold,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                if (programme.isLive(state.nowMs)) {
                                    OutlinedButton(
                                        onClick = { onPlayChannel(preferred, state.allChannels) },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(tr("پخش بهترین شبکه", "Watch best channel")) }
                                }
                                if (catchupUrl != null && onPlayCatchup != null) {
                                    OutlinedButton(
                                        onClick = { onPlayCatchup(channel, programme, catchupUrl) },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(tr("بازپخش", "Replay")) }
                                }
                                if (isUpcoming) {
                                    OutlinedButton(
                                        onClick = { onToggleReminder(preferred, preferredProgramme) },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(if (hasReminder) tr("حذف یادآور", "Cancel alert") else tr("یادآور", "Remind")) }
                                    OutlinedButton(
                                        onClick = { onToggleScheduledRec(preferred, preferredProgramme) },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(if (hasRecording) tr("لغو ضبط", "Cancel REC") else tr("ضبط", "Record")) }
                                }
                                OutlinedButton(
                                    onClick = { onToggleCatchupQueue(preferred, preferredProgramme) },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (queued) tr("حذف از صف", "Remove queue") else tr("صف بازپخش", "Queue replay"))
                                }
                            }
                        }
                    }
                }
            }
            return
        }

        if (state.epgChannels.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (state.lastEpgSyncMs == 0L) {
                            tr("راهنمای پخش هنوز دانلود نشده است", "TV Guide has not synced yet")
                        } else {
                            tr("برنامه‌ای برای این فیلتر پیدا نشد", "No scheduled programmes for this filter")
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onSyncEpg) {
                        Text(tr("به‌روزرسانی EPG", "Sync EPG Now"))
                    }
                }
            }
            return
        }

        // Force LTR strictly for the horizontal chronological time axis (left = earlier, right = later).
        val nowOffsetMin = (state.nowMs - windowStart) / 60_000f
        val showNowLine = nowOffsetMin in 0f..totalMinutes.toFloat()
        val nowLineX = (nowOffsetMin * DP_PER_MINUTE).dp

        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            // Sticky Time Ruler Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(palette.bgElevated)
                    .border(0.6.dp, palette.stroke),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(channelColWidth)
                        .fillMaxHeight()
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = Formatters.formatDayClock(windowStart, lang).substringBefore(' '),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accent,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .horizontalScroll(hScroll),
                ) {
                    Box(modifier = Modifier.width(timelineWidthDp).fillMaxHeight()) {
                        for (halfIdx in 0 until (state.epgWindowHours * 2)) {
                            val tickMs = windowStart + halfIdx * 30L * 60_000L
                            val x = (halfIdx * 30f * DP_PER_MINUTE).dp
                            Box(
                                modifier = Modifier
                                    .offset(x = x)
                                    .width((30f * DP_PER_MINUTE).dp)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(if (halfIdx % 2 == 0) 14.dp else 8.dp)
                                        .align(Alignment.BottomStart)
                                        .background(palette.strokeStrong)
                                )
                                Text(
                                    text = Formatters.formatClock(tickMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (halfIdx % 2 == 0) palette.textPrimary else palette.textMuted,
                                    modifier = Modifier.padding(start = 5.dp),
                                )
                            }
                        }
                        if (showNowLine) {
                            Box(
                                modifier = Modifier
                                    .offset(x = nowLineX)
                                    .width(2.dp)
                                    .fillMaxHeight()
                                    .background(palette.liveRed)
                            )
                        }
                    }
                }
            }

            // Virtualized Channel Rows synced horizontally to `hScroll`
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = bottomPadding + 18.dp),
            ) {
                items(state.epgChannels, key = { "grid_${it.key}" }) { channel ->
                    val progs = state.epgProgrammes[channel.key].orEmpty()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(ROW_HEIGHT)
                            .border(0.5.dp, palette.stroke),
                    ) {
                        // Sticky Left Channel Header
                        Row(
                            modifier = Modifier
                                .width(channelColWidth)
                                .fillMaxHeight()
                                .background(palette.bgElevated)
                                .clickable { onPlayChannel(channel, state.epgChannels) }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ChannelLogo(
                                name = channel.cleanName,
                                logoUrl = channel.logoUrl,
                                size = 34.dp,
                                cornerRadius = 8.dp,
                            )
                            Spacer(Modifier.width(7.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = channel.cleanName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Box(Modifier.width(1.dp).fillMaxHeight().background(palette.stroke))
                        // Horizontally scrolled timeline strip
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .horizontalScroll(hScroll),
                        ) {
                            Box(modifier = Modifier.width(timelineWidthDp).fillMaxHeight()) {
                                progs.forEach { prog ->
                                    val clippedStart = prog.startMs.coerceAtLeast(windowStart)
                                    val clippedStop = prog.stopMs.coerceAtMost(windowEnd)
                                    if (clippedStop <= clippedStart) return@forEach
                                    val xDp = (((clippedStart - windowStart) / 60_000f) * DP_PER_MINUTE).dp
                                    val wDp = (((clippedStop - clippedStart) / 60_000f) * DP_PER_MINUTE).dp.coerceAtLeast(28.dp)
                                    val live = prog.isLive(state.nowMs)
                                    val hasReminder = state.reminders.any { it.id == "${channel.key}@${prog.startMs}" }

                                    Box(
                                        modifier = Modifier
                                            .offset(x = xDp)
                                            .width(wDp)
                                            .fillMaxHeight()
                                            .padding(horizontal = 1.5.dp, vertical = 4.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(
                                                if (live) palette.accent.copy(alpha = 0.19f)
                                                else palette.card
                                            )
                                            .border(
                                                width = if (live) 1.dp else 0.6.dp,
                                                color = if (live) palette.accent.copy(alpha = 0.65f) else palette.stroke,
                                                shape = RoundedCornerShape(9.dp),
                                            )
                                            .clickable { selectedSlot = channel to prog }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxSize(),
                                            verticalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                if (live) LivePulseDot(color = palette.accent, size = 5.dp, animated = false)
                                                if (hasReminder) {
                                                    Icon(
                                                        AppIcons.Bell,
                                                        null,
                                                        tint = palette.gold,
                                                        modifier = Modifier.size(11.dp),
                                                    )
                                                }
                                                Text(
                                                    text = prog.title,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = palette.textPrimary,
                                                    fontWeight = if (live) FontWeight.SemiBold else FontWeight.Normal,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (wDp > 76.dp) {
                                                Text(
                                                    text = "${Formatters.formatClock(prog.startMs)}–${Formatters.formatClock(prog.stopMs)}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.textMuted,
                                                    maxLines = 1,
                                                )
                                            }
                                            if (live) {
                                                EpgProgressBar(
                                                    progress = prog.progress(state.nowMs),
                                                    modifier = Modifier.fillMaxWidth(),
                                                    height = 2.5.dp,
                                                )
                                            }
                                        }
                                    }
                                }
                                if (showNowLine) {
                                    Box(
                                        modifier = Modifier
                                            .offset(x = nowLineX)
                                            .width(1.75.dp)
                                            .fillMaxHeight()
                                            .background(palette.liveRed.copy(alpha = 0.85f))
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Programme Detail Sheet
    selectedSlot?.let { (ch, prog) ->
        val reminderId = "${ch.key}@${prog.startMs}"
        val hasReminder = state.reminders.any { it.id == reminderId }
        val hasRecording = state.scheduledRecordings.any { ScheduledProgrammeIdentity.matches(it, prog) }
        val isQueued = state.catchupQueue.any { CatchupQueuePolicy.matches(it, prog) }
        val isUpcoming = prog.startMs > state.nowMs
        ModalBottomSheet(
            onDismissRequest = { selectedSlot = null },
            containerColor = palette.bgElevated,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChannelLogo(ch.cleanName, ch.logoUrl, size = 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ch.cleanName, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                        Text(
                            text = "${Formatters.formatDayClock(prog.startMs, lang)} – ${Formatters.formatClock(prog.stopMs)} · ${prog.durationMinutes()} ${tr("دقیقه", "min")}",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accent,
                        )
                    }
                }
                Text(
                    text = prog.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.textPrimary,
                )
                if (prog.category.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.card)
                            .border(0.7.dp, palette.stroke, RoundedCornerShape(8.dp))
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        Text(prog.category, style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                    }
                }
                if (prog.description.isNotBlank()) {
                    Text(
                        text = prog.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = {
                            selectedSlot = null
                            onPlayChannel(ch, state.epgChannels)
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = Color(0xFF04101B),
                        ),
                        shape = RoundedCornerShape(13.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr("پخش شبکه", "Watch Channel"), fontWeight = FontWeight.Bold)
                    }
                    if (!isUpcoming && onPlayCatchup != null && CatchupUrlHelper.isProgrammeCatchupAvailable(ch, prog)) {
                        val catchupUrl = CatchupUrlHelper.buildCatchupUrl(ch, ch.primarySource.url, prog)
                        if (catchupUrl != null) {
                            OutlinedButton(
                                onClick = {
                                    selectedSlot = null
                                    onPlayCatchup(ch, prog, catchupUrl)
                                },
                                shape = RoundedCornerShape(13.dp),
                            ) {
                                Icon(
                                    AppIcons.Replay,
                                    null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(tr("بازپخش (Catch-up)", "Catch-up Replay"), color = palette.accent)
                            }
                        }
                    }
                    if (isUpcoming) {
                        OutlinedButton(
                            onClick = { onToggleReminder(ch, prog) },
                            shape = RoundedCornerShape(13.dp),
                        ) {
                            Icon(
                                AppIcons.Bell,
                                null,
                                tint = if (hasReminder) palette.gold else palette.textPrimary,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (hasReminder) tr("حذف یادآور", "Cancel") else tr("یادآور", "Remind"),
                                color = if (hasReminder) palette.gold else palette.textPrimary,
                            )
                        }
                        OutlinedButton(
                            onClick = { onToggleScheduledRec(ch, prog) },
                            shape = RoundedCornerShape(13.dp),
                        ) {
                            Icon(
                                AppIcons.Record,
                                null,
                                tint = if (hasRecording) palette.liveRed else palette.textPrimary,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (hasRecording) tr("لغو ضبط", "Cancel REC") else tr("ضبط خودکار", "Schedule REC"),
                                color = if (hasRecording) palette.liveRed else palette.textPrimary,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { onToggleCatchupQueue(ch, prog) },
                        shape = RoundedCornerShape(13.dp),
                    ) {
                        Icon(AppIcons.Replay, null, tint = if (isQueued) palette.gold else palette.accent, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (isQueued) tr("حذف از صف بازپخش", "Remove from Catch-up queue")
                            else tr("صف بازپخش و اعلان آمادگی", "Queue replay & notify when ready"),
                            color = if (isQueued) palette.gold else palette.accent,
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun TimeStepBtn(label: String, onClick: () -> Unit) {
    val palette = LocalOledPalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(palette.card)
            .border(0.75.dp, palette.stroke, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = palette.textPrimary)
    }
}

@Composable
private fun EpgChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .tvFocusRing(shape)
            .clip(shape)
            .background(if (selected) palette.accent else palette.card)
            .border(0.7.dp, if (selected) palette.accent else palette.stroke, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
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
