package io.github.fourkings6114.iptv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.XtreamEpisode
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

@Composable
fun XtreamSeriesEpisodesDialog(
    title: String,
    episodes: List<XtreamEpisode>,
    isLoading: Boolean,
    errorMessage: String?,
    onSelectEpisode: (XtreamEpisode) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalOledPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.bgElevated,
        title = { Text(title, color = palette.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    isLoading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = palette.accent)
                        Text(tr("در حال دریافت فصل‌ها و قسمت‌ها…", "Loading seasons and episodes…"), color = palette.textMuted)
                    }
                    errorMessage != null -> Text(errorMessage, color = palette.rose, style = MaterialTheme.typography.bodySmall)
                    episodes.isEmpty() -> Text(tr("قسمتی برای این سریال پیدا نشد.", "No episodes were returned for this series."), color = palette.textMuted)
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(episodes, key = { "${it.season}-${it.episodeNumber}-${it.id}" }) { episode ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.cardHighlight)
                                    .clickable { onSelectEpisode(episode) }
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    episode.displayTitle,
                                    color = palette.textPrimary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(tr("بستن", "Close"), color = palette.textMuted) }
        },
    )
}
