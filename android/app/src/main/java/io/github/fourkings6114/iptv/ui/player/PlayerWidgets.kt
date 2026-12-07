package io.github.fourkings6114.iptv.ui.player

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.fourkings6114.iptv.ui.components.tvFocusRing
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette
import kotlin.math.roundToInt

/**
 * Modularized reusable player UI widgets extracted from [PlayerActivity] for maintainability.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun TracksSheetContent(
    player: ExoPlayer,
    tracks: Tracks,
    onAudioSelected: (String) -> Unit,
    onSubtitleSelected: (String) -> Unit,
    onDone: () -> Unit,
) {
    val palette = LocalOledPalette.current
    val videoGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
    val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        item {
            Text(
                tr("کیفیت، صدا و زیرنویس", "Video, Audio & Subtitles"),
                style = MaterialTheme.typography.titleLarge,
                color = palette.textPrimary,
            )
        }
        item {
            Spacer(Modifier.height(6.dp))
            Text(tr("کیفیت تصویر", "Video Quality"), style = MaterialTheme.typography.titleSmall, color = palette.accent)
        }
        item {
            TrackOptionRow(
                tr("خودکار (Adaptive)", "Auto (Adaptive)"),
                selected = player.trackSelectionParameters.overrides.values.none { it.type == C.TRACK_TYPE_VIDEO },
            ) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                    .build()
                onDone()
            }
        }
        videoGroups.forEach { group ->
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val f = group.getTrackFormat(i)
                val label = buildString {
                    if (f.height > 0) append("${f.height}p") else append("Video #${i + 1}")
                    if (f.frameRate > 1f) append(" · ${f.frameRate.roundToInt()}fps")
                    val br = Formatters.formatBitrate(f.bitrate)
                    if (br.isNotEmpty()) append(" · $br")
                }
                val sel = group.isTrackSelected(i) &&
                    player.trackSelectionParameters.overrides.values.any { it.type == C.TRACK_TYPE_VIDEO }
                item {
                    TrackOptionRow(label, sel) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                            .build()
                        onDone()
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            Text(tr("ترک صوتی", "Audio Track"), style = MaterialTheme.typography.titleSmall, color = palette.accent)
        }
        if (audioGroups.isEmpty()) {
            item {
                Text(
                    tr("پیش‌فرض استریم", "Default stream audio"),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                )
            }
        }
        audioGroups.forEach { group ->
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                val label = buildString {
                    append(f.label ?: f.language?.uppercase() ?: "Audio #${i + 1}")
                    f.sampleMimeType?.substringAfter('/')?.let { append(" · ${it.uppercase()}") }
                    if (f.channelCount > 0) append(" (${f.channelCount}ch)")
                }
                item {
                    TrackOptionRow(label, group.isTrackSelected(i)) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                            .build()
                        onAudioSelected(f.language.orEmpty())
                        onDone()
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            Text(tr("زیرنویس", "Subtitles / CC"), style = MaterialTheme.typography.titleSmall, color = palette.accent)
        }
        val textDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        item {
            TrackOptionRow(
                tr("خاموش", "Off"),
                textDisabled || textGroups.none { g -> (0 until g.length).any { g.isTrackSelected(it) } },
            ) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .build()
                onSubtitleSelected("off")
                onDone()
            }
        }
        textGroups.forEach { group ->
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                val label = f.label ?: f.language?.uppercase() ?: "Subtitle #${i + 1}"
                item {
                    TrackOptionRow(label, !textDisabled && group.isTrackSelected(i)) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                            .build()
                        onSubtitleSelected(f.language.orEmpty())
                        onDone()
                    }
                }
            }
        }
        item { Spacer(Modifier.height(22.dp)) }
    }
}

@Composable
internal fun TrackOptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(11.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRing(shape, scaleOnFocus = 1.015f)
            .clip(shape)
            .background(if (selected) palette.accent.copy(alpha = 0.18f) else palette.card)
            .border(
                if (selected) 1.dp else 0.6.dp,
                if (selected) palette.accent else palette.stroke,
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) palette.accent else palette.textPrimary,
        )
        if (selected) Text("✓", color = palette.accent, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun GlassCircleButton(icon: ImageVector, size: Dp, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(size)
            .tvFocusRing(CircleShape, scaleOnFocus = 1.08f)
            .clip(CircleShape)
            .background(Color(0x990B0F1A))
            .border(0.9.dp, Color.White.copy(alpha = 0.25f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(size * 0.52f))
    }
}

@Composable
internal fun PlayerPill(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .height(34.dp)
            .tvFocusRing(shape, scaleOnFocus = 1.05f)
            .clip(shape)
            .background(
                if (highlighted) palette.accentSecondary.copy(alpha = 0.24f)
                else Color.White.copy(alpha = 0.12f)
            )
            .border(
                0.7.dp,
                if (highlighted) palette.accentSecondary.copy(alpha = 0.55f)
                else Color.White.copy(alpha = 0.18f),
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(15.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1)
    }
}
