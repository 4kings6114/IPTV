package io.github.fourkings6114.iptv.ui.player

import io.github.fourkings6114.iptv.ui.i18n.groupTitle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.NowNext
import io.github.fourkings6114.iptv.ui.components.ChannelLogo
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

/**
 * Compact floating Android TV / mobile Mini-EPG zap preview bar shown briefly during
 * channel switching (`CH+` / `CH-` / D-pad / numeric `0-9` zapping) while full controls stay hidden.
 */
@Composable
fun PlayerMiniEpgBar(
    visible: Boolean,
    channel: Channel?,
    displayName: String,
    nowNext: NowNext?,
    mirrorIndex: Int,
    qualityLabel: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOledPalette.current
    AnimatedVisibility(
        visible = visible && channel != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        val ch = channel ?: return@AnimatedVisibility
        val nowMs = System.currentTimeMillis()
        val nowProg = nowNext?.now
        val nextProg = nowNext?.next
        Row(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xE60B1220))
                .border(1.dp, palette.accent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChannelLogo(
                name = displayName,
                logoUrl = ch.logoUrl,
                size = 44.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val chNum = ch.number
                    if (chNum != null && chNum > 0) {
                        Text(
                            text = "#$chNum",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accent,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (ch.sources.size > 1) {
                        Text(
                            text = "M${mirrorIndex + 1}/${ch.sources.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                    if (qualityLabel.isNotBlank()) {
                        Text(
                            text = qualityLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.emerald,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                if (nowProg != null) {
                    Spacer(Modifier.height(3.dp))
                    val remMin = ((nowProg.stopMs - nowMs) / 60_000L).coerceAtLeast(0L)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "${tr("اکنون:", "NOW:")} ${nowProg.title}",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${Formatters.formatClock(nowProg.startMs)}–${Formatters.formatClock(nowProg.stopMs)} (${remMin}m)",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { nowProg.progress(nowMs) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(99.dp)),
                        color = palette.accent,
                        trackColor = palette.cardHighlight,
                    )
                } else {
                    Text(
                        text = groupTitle(ch.group).ifBlank { tr("پخش زنده", "Live stream") },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (nextProg != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${tr("بعدی", "NEXT")} ${Formatters.formatClock(nextProg.startMs)}: ${nextProg.title}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
