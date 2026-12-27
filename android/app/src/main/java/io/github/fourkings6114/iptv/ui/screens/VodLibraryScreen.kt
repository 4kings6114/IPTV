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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.StreamSource
import io.github.fourkings6114.iptv.data.XtreamCatalog
import io.github.fourkings6114.iptv.data.XtreamEpisode
import io.github.fourkings6114.iptv.data.XtreamSeriesItem
import io.github.fourkings6114.iptv.data.XtreamVodItem
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

private fun movieChannel(packId: String, item: XtreamVodItem): Channel = Channel(
    key = "vod:$packId:movie:${item.id}",
    packId = packId,
    number = null,
    name = item.name,
    cleanName = item.name,
    group = "VOD • ${item.categoryName}",
    tvgId = "",
    originalTvgId = "",
    canonicalId = "",
    logoUrl = item.posterUrl,
    country = "",
    language = "",
    quality = item.containerExtension.uppercase().ifBlank { "VOD" },
    sources = listOf(StreamSource(url = item.url, label = item.name)),
)

private fun episodeChannel(packId: String, series: XtreamSeriesItem, episode: XtreamEpisode): Channel = Channel(
    key = "vod:$packId:series:${series.id}:ep:${episode.id}",
    packId = packId,
    number = null,
    name = "${series.name} — ${episode.title}",
    cleanName = "${series.name} — ${episode.title}",
    group = series.name,
    tvgId = "",
    originalTvgId = "",
    canonicalId = "",
    logoUrl = episode.posterUrl.ifBlank { series.posterUrl },
    country = "",
    language = "",
    quality = "VOD",
    sources = listOf(StreamSource(url = episode.url, label = episode.title)),
)

@Composable
private fun VodPoster(url: String, name: String) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(10.dp)
    if (url.isBlank()) {
        Box(
            modifier = Modifier.fillMaxWidth().height(150.dp).clip(shape).background(palette.cardHighlight),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                name.take(1).uppercase(),
                color = palette.textSecondary,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
        }
        return
    }
    val context = LocalContext.current
    AsyncImage(
        model = ImageRequest.Builder(context).data(url).crossfade(true).build(),
        contentDescription = name,
        contentScale = ContentScale.Crop,
        placeholder = ColorPainter(palette.cardHighlight),
        error = ColorPainter(palette.cardHighlight),
        modifier = Modifier.fillMaxWidth().height(150.dp).clip(shape),
    )
}

/**
 * Movies & Series library for an Xtream source. The catalog is fetched on demand
 * (no local persistence); tapping an item plays it through the regular player,
 * and playback positions resume via the vod: channel keys.
 */
@Composable
fun VodLibraryScreen(
    sourceName: String,
    packId: String,
    loadCatalog: suspend () -> Result<XtreamCatalog>,
    loadEpisodes: suspend (String) -> Result<List<XtreamEpisode>>,
    onBack: () -> Unit,
    onPlay: (Channel) -> Unit,
) {
    val palette = LocalOledPalette.current
    var catalog by remember { mutableStateOf<XtreamCatalog?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var loadNonce by remember { mutableIntStateOf(0) }
    var tab by remember { mutableIntStateOf(0) } // 0 = movies, 1 = series
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var selectedSeries by remember { mutableStateOf<XtreamSeriesItem?>(null) }
    var episodes by remember { mutableStateOf<List<XtreamEpisode>>(emptyList()) }
    var episodesLoading by remember { mutableStateOf(false) }
    var episodesFailed by remember { mutableStateOf(false) }

    LaunchedEffect(loadNonce) {
        loading = true
        loadFailed = false
        loadCatalog()
            .onSuccess { catalog = it }
            .onFailure { loadFailed = true }
        loading = false
    }

    LaunchedEffect(selectedSeries?.id) {
        val series = selectedSeries ?: return@LaunchedEffect
        episodesLoading = true
        episodesFailed = false
        episodes = emptyList()
        loadEpisodes(series.id)
            .onSuccess { episodes = it }
            .onFailure { episodesFailed = true }
        episodesLoading = false
    }

    Column(
        modifier = Modifier.fillMaxSize().background(palette.bg).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("بازگشت", "Back"), tint = Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    tr("فیلم و سریال", "Movies & Series"),
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    sourceName,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        val series = selectedSeries
        if (series != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    series.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { selectedSeries = null }) {
                    Text(tr("بازگشت به فهرست", "Back to List"))
                }
            }
            when {
                episodesLoading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = palette.accent)
                }
                episodesFailed -> Text(
                    tr("دریافت قسمت‌ها ناموفق بود؛ اتصال را بررسی کنید.", "Could not load episodes; check the connection."),
                    color = palette.rose,
                    style = MaterialTheme.typography.bodyMedium,
                )
                episodes.isEmpty() -> Text(
                    tr("قسمتی برای این سری پیدا نشد.", "No episodes found for this series."),
                    color = palette.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                else -> LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(items = episodes, key = { it.id }) { episode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.card)
                                .border(0.8.dp, palette.stroke, RoundedCornerShape(12.dp))
                                .clickable { onPlay(episodeChannel(packId, series, episode)) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(36.dp).clip(CircleShape).background(palette.accent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = palette.accent, modifier = Modifier.size(20.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    episode.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${tr("فصل", "Season")} ${episode.season} • ${tr("قسمت", "Episode")} ${episode.episode}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                )
                            }
                        }
                    }
                }
            }
            return@Column
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(80) },
            label = { Text(tr("جستجو در کاتالوگ...", "Search catalog...")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tab == 0) {
                Button(onClick = { }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                    Text(tr("فیلم‌ها", "Movies"))
                }
                OutlinedButton(
                    onClick = { tab = 1; category = null },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) { Text(tr("سریال‌ها", "Series")) }
            } else {
                OutlinedButton(
                    onClick = { tab = 0; category = null },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) { Text(tr("فیلم‌ها", "Movies")) }
                Button(onClick = { }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                    Text(tr("سریال‌ها", "Series"))
                }
            }
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = palette.accent)
            }
            loadFailed -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr("دریافت کاتالوگ ناموفق بود؛ اتصال و اعتبارنامه را بررسی کنید.", "Could not load the catalog; check the connection and credentials."),
                    color = palette.rose,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = { loadNonce++ }) { Text(tr("تلاش دوباره", "Retry")) }
            }
            catalog == null -> Unit
            else -> {
                val currentCatalog = catalog!!
                val categories = remember(currentCatalog, tab) {
                    val names = if (tab == 0) {
                        currentCatalog.movies.map { it.categoryName }
                    } else {
                        currentCatalog.series.map { it.categoryName }
                    }
                    names.distinct().sorted()
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        CategoryChip(
                            label = tr("همه", "All"),
                            selected = category == null,
                            onClick = { category = null },
                        )
                    }
                    items(items = categories, key = { it }) { name ->
                        CategoryChip(
                            label = name,
                            selected = category == name,
                            onClick = { category = name },
                        )
                    }
                }
                val normalizedQuery = query.trim().lowercase()
                if (tab == 0) {
                    val items = currentCatalog.movies.filter { item ->
                        (category == null || item.categoryName == category) &&
                            (normalizedQuery.isEmpty() || item.name.lowercase().contains(normalizedQuery))
                    }
                    if (items.isEmpty()) {
                        Text(tr("فیلمی پیدا نشد.", "No movies found."), color = palette.textSecondary)
                    } else {
                        LazyVerticalGrid(
                            modifier = Modifier.weight(1f),
                            columns = GridCells.Adaptive(minSize = 112.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 16.dp),
                        ) {
                            items(items = items, key = { it.id }) { item ->
                                Column(modifier = Modifier.clickable { onPlay(movieChannel(packId, item)) }) {
                                    VodPoster(url = item.posterUrl, name = item.name)
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        item.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.textPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val meta = listOf(item.year, item.rating)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" • ")
                                    if (meta.isNotEmpty()) {
                                        Text(meta, style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val items = currentCatalog.series.filter { item ->
                        (category == null || item.categoryName == category) &&
                            (normalizedQuery.isEmpty() || item.name.lowercase().contains(normalizedQuery))
                    }
                    if (items.isEmpty()) {
                        Text(tr("سریالی پیدا نشد.", "No series found."), color = palette.textSecondary)
                    } else {
                        LazyVerticalGrid(
                            modifier = Modifier.weight(1f),
                            columns = GridCells.Adaptive(minSize = 112.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 16.dp),
                        ) {
                            items(items = items, key = { it.id }) { item ->
                                Column(modifier = Modifier.clickable {
                                    episodes = emptyList()
                                    episodesFailed = false
                                    episodesLoading = true
                                    selectedSeries = item
                                }) {
                                    VodPoster(url = item.posterUrl, name = item.name)
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        item.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.textPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val meta = listOf(item.year, item.rating)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" • ")
                                    if (meta.isNotEmpty()) {
                                        Text(meta, style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                                    }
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
private fun CategoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalOledPalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(if (selected) palette.accent else palette.card)
            .border(0.8.dp, if (selected) palette.accent else palette.stroke, RoundedCornerShape(99.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) palette.bg else palette.textSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}
