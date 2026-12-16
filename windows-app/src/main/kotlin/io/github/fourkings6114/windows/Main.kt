package io.github.fourkings6114.windows

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.awt.FileDialog
import java.awt.Frame
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import javax.imageio.ImageIO
import java.util.prefs.Preferences

private val Oled = Color(0xFF050608)
private val Panel = Color(0xFF0D1017)
private val PanelRaised = Color(0xFF141923)
private val Gold = Color(0xFFD8B46C)
private val Indigo = Color(0xFF6D72F5)
private val MainText = Color(0xFFF5F3EF)
private val MutedText = Color(0xFF9299A8)
private val Hairline = Color(0xFF252A35)
private val prefs = Preferences.userRoot().node("io/github/fourkings6114/iptv/windows")
private const val DEFAULT_PLAYLIST_URL = "https://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u"

internal data class Channel(
    val name: String,
    val url: String,
    val group: String = "بدون دسته",
    val logo: String? = null,
    val tvgId: String? = null,
    val userAgent: String = "",
    val referer: String = "",
    val origin: String = "",
)

private enum class AppPage(val title: String, val mark: String) {
    HOME("خانه", "⌂"),
    LIVE("پخش زنده", "◉"),
    SAVED("علاقه‌مندی‌ها", "♡"),
    GUIDE("راهنمای برنامه", "▦"),
    SETTINGS("تنظیمات", "⚙"),
}

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "4Kings TV",
        state = rememberWindowState(width = 1440.dp, height = 900.dp),
    ) {
        FourKingsWindowsApp()
    }
}

@Composable
private fun FourKingsWindowsApp() {
    val channels = remember { mutableStateListOf<Channel>() }
    var page by remember { mutableStateOf(AppPage.HOME) }
    var search by remember { mutableStateOf("") }
    var selectedChannel by remember { mutableStateOf<Channel?>(null) }
    var playbackAttempt by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("برای شروع، یک فهرست M3U وارد کنید.") }
    var sourceUrl by remember { mutableStateOf(prefs.get("playlist_url", DEFAULT_PLAYLIST_URL)) }
    var epgUrl by remember { mutableStateOf(prefs.get("epg_url", "")) }
    var epgGuide by remember { mutableStateOf<EpgGuide?>(null) }
    var epgStatus by remember { mutableStateOf("راهنمای XMLTV هنوز بارگذاری نشده است.") }
    var favorites by remember { mutableStateOf(readFavorites()) }
    val scope = rememberCoroutineScope()
    var epgClock by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            epgClock = Instant.now()
        }
    }

    fun setChannels(parsed: List<Channel>, label: String) {
        channels.clear()
        channels.addAll(parsed)
        selectedChannel = parsed.firstOrNull()
        status = if (parsed.isEmpty()) "کانالی در این فهرست پیدا نشد." else "$label · ${parsed.size} کانال بارگذاری شد"
        page = AppPage.LIVE
    }

    fun chooseLocalPlaylist() {
        val dialog = FileDialog(null as Frame?, "انتخاب فایل M3U یا M3U8", FileDialog.LOAD)
        dialog.file = "*.m3u;*.m3u8"
        dialog.isVisible = true
        val chosen = dialog.file?.let { File(dialog.directory, it) } ?: return
        runCatching { parseM3u(chosen.readText(Charsets.UTF_8)) }
            .onSuccess { setChannels(it, chosen.name) }
            .onFailure { status = "خواندن فایل ناموفق بود: ${it.message ?: "خطای نامشخص"}" }
    }

    fun importRemotePlaylistFromUrl(address: String) {
        val requestedUrl = address.trim()
        if (requestedUrl.isEmpty()) {
            status = "ابتدا نشانی M3U را وارد کنید."
            return
        }
        scope.launch {
            status = "در حال دریافت فهرست…"
            runCatching {
                withContext(Dispatchers.IO) { parseM3u(downloadPlaylist(requestedUrl)) }
            }.onSuccess {
                val label = if (requestedUrl == DEFAULT_PLAYLIST_URL) "آخرین فهرست مخزن" else "منبع اینترنتی"
                setChannels(it, label)
            }.onFailure { status = "دریافت فهرست ناموفق بود: ${it.message ?: "خطای نامشخص"}" }
        }
    }

    fun importRemotePlaylist() = importRemotePlaylistFromUrl(sourceUrl)

    LaunchedEffect(Unit) { importRemotePlaylistFromUrl(DEFAULT_PLAYLIST_URL) }

    fun chooseLocalEpg() {
        val dialog = FileDialog(null as Frame?, "انتخاب فایل XMLTV", FileDialog.LOAD)
        dialog.file = "*.xml;*.xml.gz;*.gz"
        dialog.isVisible = true
        val chosen = dialog.file?.let { File(dialog.directory, it) } ?: return
        scope.launch {
            epgStatus = "در حال خواندن XMLTV…"
            runCatching {
                withContext(Dispatchers.IO) {
                    XmltvParser.parse(chosen.inputStream(), gzip = chosen.name.endsWith(".gz", ignoreCase = true))
                }
            }.onSuccess {
                epgGuide = it
                epgStatus = "${it.programs.size} برنامه از ${it.channelNames.size} کانال بارگذاری شد · ${chosen.name}"
                page = AppPage.GUIDE
            }.onFailure { epgStatus = "خواندن XMLTV ناموفق بود: ${it.message ?: "خطای نامشخص"}" }
        }
    }

    fun importRemoteEpg() {
        val requestedUrl = epgUrl.trim()
        if (requestedUrl.isEmpty()) {
            epgStatus = "ابتدا نشانی XMLTV را وارد کنید."
            return
        }
        scope.launch {
            epgStatus = "در حال دریافت راهنمای برنامه…"
            runCatching { withContext(Dispatchers.IO) { downloadXmltvGuide(requestedUrl) } }
                .onSuccess {
                    epgGuide = it
                    epgStatus = "${it.programs.size} برنامه از ${it.channelNames.size} کانال بارگذاری شد"
                    page = AppPage.GUIDE
                }
                .onFailure { epgStatus = "دریافت XMLTV ناموفق بود: ${it.message ?: "خطای نامشخص"}" }
        }
    }

    fun toggleFavorite(channel: Channel) {
        favorites = if (channel.url in favorites) favorites - channel.url else favorites + channel.url
        writeFavorites(favorites)
    }

    val query = search.trim().lowercase()
    val matchingChannels = channels.filter { channel ->
        query.isEmpty() || channel.name.lowercase().contains(query) || channel.group.lowercase().contains(query) ||
            epgGuide?.nowNext(channel.tvgId, channel.name, epgClock)?.let { slot ->
                slot.current?.title?.lowercase()?.contains(query) == true || slot.next?.title?.lowercase()?.contains(query) == true
            } == true
    }
    val savedChannels = matchingChannels.filter { it.url in favorites }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Gold,
            onPrimary = Color(0xFF17130B),
            secondary = Indigo,
            background = Oled,
            surface = Panel,
            surfaceVariant = PanelRaised,
            onSurface = MainText,
            onBackground = MainText,
            outline = Hairline,
        ),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(modifier = Modifier.fillMaxSize(), color = Oled) {
                Column(Modifier.fillMaxSize().background(Oled)) {
                    TopBar(
                        search = search,
                        onSearch = { search = it },
                        onImport = ::chooseLocalPlaylist,
                    )
                    Row(Modifier.fillMaxSize().padding(start = 18.dp, end = 18.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        NavigationPanel(page = page, onSelect = { page = it }, channelCount = channels.size)
                        MainContent(
                            page = page,
                            channels = matchingChannels,
                            savedChannels = savedChannels,
                            favorites = favorites,
                            selected = selectedChannel,
                            status = status,
                            sourceUrl = sourceUrl,
                            onSourceUrl = { sourceUrl = it; prefs.put("playlist_url", it) },
                            epgUrl = epgUrl,
                            onEpgUrl = { epgUrl = it; prefs.put("epg_url", it) },
                            epgGuide = epgGuide,
                            epgClock = epgClock,
                            epgStatus = epgStatus,
                            onImportLocal = ::chooseLocalPlaylist,
                            onImportRemote = ::importRemotePlaylist,
                            onImportEpgLocal = ::chooseLocalEpg,
                            onImportEpgRemote = ::importRemoteEpg,
                            onNavigateToLive = { page = AppPage.LIVE },
                            onNavigateToGuide = { page = AppPage.GUIDE },
                            onNavigateToSaved = { page = AppPage.SAVED },
                            onSelectChannel = {
                                if (selectedChannel?.url == it.url) {
                                    playbackAttempt++
                                } else {
                                    selectedChannel = it
                                    playbackAttempt = 0
                                }
                            },
                            onToggleFavorite = ::toggleFavorite,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                        PlayerPanel(
                            channel = selectedChannel,
                            playbackAttempt = playbackAttempt,
                            nowNext = selectedChannel?.let { epgGuide?.nowNext(it.tvgId, it.name, epgClock) },
                            isFavorite = selectedChannel?.url in favorites,
                            onToggleFavorite = { selectedChannel?.let(::toggleFavorite) },
                            onReplay = { playbackAttempt++ },
                            onStop = { selectedChannel = null },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBar(search: String, onSearch: (String) -> Unit, onImport: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(82.dp).background(Oled).padding(horizontal = 26.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(PanelRaised), contentAlignment = Alignment.Center) {
                Text("♛", color = Gold, fontSize = 25.sp)
            }
            Column {
                Text("4KINGS TV", color = MainText, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Text("تلویزیون، با حال‌وهوای سینما", color = MutedText, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.weight(1f))
        OutlinedTextField(
            value = search,
            onValueChange = onSearch,
            modifier = Modifier.width(290.dp),
            singleLine = true,
            placeholder = { Text("جست‌وجوی کانال یا دسته…", color = MutedText, fontSize = 13.sp) },
            leadingIcon = { Text("⌕", color = Gold, fontSize = 22.sp) },
            shape = RoundedCornerShape(15.dp),
        )
        Spacer(Modifier.width(12.dp))
        GoldButton(text = "＋  افزودن فهرست", onClick = onImport)
    }
}

@Composable
private fun NavigationPanel(page: AppPage, onSelect: (AppPage) -> Unit, channelCount: Int) {
    Column(
        Modifier.width(190.dp).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(Panel).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text("کتابخانه", color = MutedText, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp))
        AppPage.entries.forEach { item ->
            val active = item == page
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                    .background(if (active) Gold.copy(alpha = 0.13f) else Color.Transparent)
                    .clickable { onSelect(item) }.padding(horizontal = 12.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(item.mark, color = if (active) Gold else MutedText, fontSize = 18.sp)
                Text(item.title, color = if (active) MainText else MutedText, fontSize = 13.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
        Spacer(Modifier.height(12.dp))
        HorizontalRule()
        Spacer(Modifier.height(4.dp))
        Text("کتابخانهٔ شما", color = MutedText, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("کانال‌ها", color = MainText, fontSize = 12.sp)
            Text(channelCount.toString(), color = Gold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.weight(1f))
        Surface(color = PanelRaised, shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("نسخهٔ ویندوز", color = Gold, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text("نسخهٔ 0.2.9 · پلیر مستقل", color = MutedText, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun MainContent(
    page: AppPage,
    channels: List<Channel>,
    savedChannels: List<Channel>,
    favorites: Set<String>,
    selected: Channel?,
    status: String,
    sourceUrl: String,
    onSourceUrl: (String) -> Unit,
    epgUrl: String,
    onEpgUrl: (String) -> Unit,
    epgGuide: EpgGuide?,
    epgClock: Instant,
    epgStatus: String,
    onImportLocal: () -> Unit,
    onImportRemote: () -> Unit,
    onImportEpgLocal: () -> Unit,
    onImportEpgRemote: () -> Unit,
    onNavigateToLive: () -> Unit,
    onNavigateToGuide: () -> Unit,
    onNavigateToSaved: () -> Unit,
    onSelectChannel: (Channel) -> Unit,
    onToggleFavorite: (Channel) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.clip(RoundedCornerShape(22.dp)).background(Panel).padding(horizontal = 24.dp, vertical = 20.dp)) {
        when (page) {
            AppPage.HOME -> HomeContent(
                channelCount = channels.size,
                savedCount = favorites.size,
                selected = selected,
                status = status,
                onImport = onImportLocal,
                onUpdatePlaylist = onImportRemote,
                onLive = onNavigateToLive,
                onOpenGuide = onNavigateToGuide,
                onOpenSaved = onNavigateToSaved,
            )
            AppPage.LIVE -> ChannelListContent(
                title = "پخش زنده",
                subtitle = if (channels.isEmpty()) status else "${channels.size} کانال در فهرست فعلی",
                channels = channels,
                favorites = favorites,
                selected = selected,
                epgGuide = epgGuide,
                epgClock = epgClock,
                onSelect = onSelectChannel,
                onToggleFavorite = onToggleFavorite,
                onImport = onImportLocal,
            )
            AppPage.SAVED -> ChannelListContent(
                title = "علاقه‌مندی‌ها",
                subtitle = "کانال‌هایی که برای دسترسی سریع ذخیره کرده‌اید",
                channels = savedChannels,
                favorites = favorites,
                selected = selected,
                epgGuide = epgGuide,
                epgClock = epgClock,
                onSelect = onSelectChannel,
                onToggleFavorite = onToggleFavorite,
                onImport = onImportLocal,
            )
            AppPage.GUIDE -> GuideContent(
                channels = channels,
                guide = epgGuide,
                status = epgStatus,
                now = epgClock,
                selected = selected,
                favorites = favorites,
                onSelect = onSelectChannel,
                onToggleFavorite = onToggleFavorite,
                onImport = onImportEpgLocal,
            )
            AppPage.SETTINGS -> SettingsContent(
                sourceUrl = sourceUrl,
                onSourceUrl = onSourceUrl,
                epgUrl = epgUrl,
                onEpgUrl = onEpgUrl,
                epgStatus = epgStatus,
                onImportLocal = onImportLocal,
                onImportRemote = onImportRemote,
                onImportEpgLocal = onImportEpgLocal,
                onImportEpgRemote = onImportEpgRemote,
                status = status,
            )
        }
    }
}

@Composable
private fun HomeContent(
    channelCount: Int,
    savedCount: Int,
    selected: Channel?,
    status: String,
    onImport: () -> Unit,
    onUpdatePlaylist: () -> Unit,
    onLive: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenSaved: () -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("خوش آمدید به 4Kings TV", color = MainText, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text("فهرست‌های خودتان را اضافه کنید و تماشا را شروع کنید.", color = MutedText, fontSize = 13.sp)
            }
            Text("●  پخش‌کنندهٔ شخصی", color = Gold, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
        }
        Card(
            modifier = Modifier.fillMaxWidth().height(250.dp),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF111624)),
        ) {
            Box(Modifier.fillMaxSize().background(Color(0xFF101522)).padding(26.dp)) {
                Column(Modifier.align(Alignment.CenterEnd).width(360.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("ادامهٔ تماشا", color = Gold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(selected?.name ?: "صفحهٔ بزرگ، تجربهٔ سینمایی", color = MainText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text(selected?.group ?: "پلی‌لیست M3U خودت را وارد کن تا کانال‌هایت اینجا نمایش داده شوند.", color = MutedText, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GoldButton(text = if (selected == null) "افزودن اولین فهرست" else "بازگشت به پخش زنده", onClick = if (selected == null) onImport else onLive)
                        OutlinedButton(onClick = onImport, shape = RoundedCornerShape(12.dp)) { Text("انتخاب فایل M3U", color = MainText) }
                    }
                }
                Box(Modifier.align(Alignment.CenterStart).size(190.dp).clip(CircleShape).background(Indigo.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(138.dp).clip(CircleShape).background(Indigo.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                        Text("♛", color = Gold.copy(alpha = 0.9f), fontSize = 72.sp)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard(title = "کانال‌ها", value = channelCount.toString(), note = "در فهرست فعلی", modifier = Modifier.weight(1f))
            StatCard(title = "علاقه‌مندی‌ها", value = savedCount.toString(), note = "دسترسی سریع", modifier = Modifier.weight(1f))
            StatCard(title = "وضعیت", value = if (channelCount > 0) "آماده" else "شروع کنید", note = status, modifier = Modifier.weight(1f))
        }
        Text("دسترسی سریع", color = MainText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuickTile("↻", "به‌روزرسانی پلی‌لیست", "فهرست آنلاین پیش‌فرض", Modifier.weight(1f), onUpdatePlaylist)
            QuickTile("◷", "راهنمای برنامه", "اکنون و برنامهٔ بعدی", Modifier.weight(1f), onOpenGuide)
            QuickTile("♡", "علاقه‌مندی‌ها", "کانال‌های منتخب شما", Modifier.weight(1f), onOpenSaved)
        }
    }
}

@Composable
private fun ChannelListContent(
    title: String,
    subtitle: String,
    channels: List<Channel>,
    favorites: Set<String>,
    selected: Channel?,
    epgGuide: EpgGuide?,
    epgClock: Instant,
    onSelect: (Channel) -> Unit,
    onToggleFavorite: (Channel) -> Unit,
    onImport: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 15.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, color = MainText, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = MutedText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            GoldButton(text = "＋  افزودن", onClick = onImport)
        }
        HorizontalRule()
        if (channels.isEmpty()) {
            EmptyState(
                title = "هنوز کانالی اینجا نیست",
                message = "یک فایل M3U/M3U8 انتخاب کنید یا در تنظیمات نشانی اینترنتی فهرست را وارد کنید.",
                onImport = onImport,
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize().padding(top = 14.dp)) {
                items(channels, key = { it.url }) { channel ->
                    ChannelRow(
                        channel = channel,
                        selected = selected?.url == channel.url,
                        favorite = channel.url in favorites,
                        nowNext = epgGuide?.nowNext(channel.tvgId, channel.name, epgClock),
                        onSelect = { onSelect(channel) },
                        onToggleFavorite = { onToggleFavorite(channel) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GuideContent(
    channels: List<Channel>,
    guide: EpgGuide?,
    status: String,
    now: Instant,
    selected: Channel?,
    favorites: Set<String>,
    onSelect: (Channel) -> Unit,
    onToggleFavorite: (Channel) -> Unit,
    onImport: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("راهنمای برنامه", color = MainText, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text(status, color = MutedText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            GoldButton("＋  بارگذاری XMLTV", onImport)
        }
        HorizontalRule()
        when {
            guide == null -> EmptyState(
                title = "راهنمای برنامه بارگذاری نشده",
                message = "در تنظیمات، فایل XMLTV یا نشانی XMLTV/XMLTV.GZ را اضافه کنید.",
                onImport = onImport,
            )
            channels.isEmpty() -> EmptyState(
                title = "ابتدا پلی‌لیست را وارد کنید",
                message = "برای نمایش EPG باید فهرست کانال‌ها بارگذاری شده باشد.",
                onImport = onImport,
            )
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize().padding(top = 14.dp)) {
                items(channels, key = { it.url }) { channel ->
                    val slot = guide.nowNext(channel.tvgId, channel.name, now)
                    EpgChannelRow(
                        channel = channel,
                        slot = slot,
                        selected = selected?.url == channel.url,
                        favorite = channel.url in favorites,
                        onSelect = { onSelect(channel) },
                        onToggleFavorite = { onToggleFavorite(channel) },
                    )
                }
            }
        }
    }
}

@Composable
private fun EpgChannelRow(
    channel: Channel,
    slot: EpgNowNext?,
    selected: Boolean,
    favorite: Boolean,
    onSelect: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
            .background(if (selected) Gold.copy(alpha = 0.09f) else PanelRaised)
            .clickable(onClick = onSelect).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ChannelLogo(channel, Modifier.size(42.dp), RoundedCornerShape(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(channel.name, color = MainText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val current = slot?.current
            val next = slot?.next
            Text(
                current?.let { "${formatEpgTime(it.start)}  اکنون · ${it.title}" } ?: "${channel.group} · برنامهٔ جاری در دسترس نیست",
                color = if (current != null) Gold else MutedText,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (next != null) Text(
                "${formatEpgTime(next.start)}  بعدی · ${next.title}",
                color = MutedText,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButtonLike(if (favorite) "♥" else "♡", onToggleFavorite, if (favorite) Gold else MutedText)
        Button(
            onClick = onSelect,
            colors = ButtonDefaults.buttonColors(containerColor = Gold.copy(alpha = 0.15f), contentColor = Gold),
            shape = RoundedCornerShape(11.dp),
        ) { Text("پخش", fontSize = 11.sp) }
    }
}

@Composable
private fun SettingsContent(
    sourceUrl: String,
    onSourceUrl: (String) -> Unit,
    epgUrl: String,
    onEpgUrl: (String) -> Unit,
    epgStatus: String,
    onImportLocal: () -> Unit,
    onImportRemote: () -> Unit,
    onImportEpgLocal: () -> Unit,
    onImportEpgRemote: () -> Unit,
    status: String,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("تنظیمات", color = MainText, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text("مدیریت فهرست‌ها و تجربهٔ پخش", color = MutedText, fontSize = 13.sp)
        SettingsCard(title = "منابع پلی‌لیست", description = "فایل محلی یا پیوند مستقیم HTTP(S) به M3U/M3U8") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = sourceUrl,
                    onValueChange = onSourceUrl,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("https://example.com/playlist.m3u", color = MutedText, fontSize = 12.sp) },
                    shape = RoundedCornerShape(12.dp),
                )
                GoldButton(text = "دریافت", onClick = onImportRemote)
            }
            OutlinedButton(onClick = onImportLocal, shape = RoundedCornerShape(12.dp)) { Text("انتخاب فایل از رایانه", color = MainText) }
            Text(status, color = MutedText, fontSize = 11.sp)
        }
        SettingsCard(title = "راهنمای برنامهٔ XMLTV", description = "فایل یا URL راهنمای برنامه را اضافه کنید؛ تطبیق ابتدا با tvg-id و سپس با نام کانال انجام می‌شود.") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = epgUrl,
                    onValueChange = onEpgUrl,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("https://example.com/guide.xml.gz", color = MutedText, fontSize = 12.sp) },
                    shape = RoundedCornerShape(12.dp),
                )
                GoldButton(text = "دریافت EPG", onClick = onImportEpgRemote)
            }
            OutlinedButton(onClick = onImportEpgLocal, shape = RoundedCornerShape(12.dp)) { Text("انتخاب XMLTV از رایانه", color = MainText) }
            Text(epgStatus, color = MutedText, fontSize = 11.sp)
        }
        SettingsCard(title = "نمایش و دسترس‌پذیری", description = "هویت بصری نسخهٔ 4Kings TV") {
            SettingLine("تم نمایش", "تیرهٔ OLED")
            SettingLine("زبان رابط", "فارسی · راست‌چین")
            SettingLine("وضعیت نسخه", "Windows · 0.2.9")
        }
        SettingsCard(title = "موتور پخش", description = "پخش‌کنندهٔ داخلی بر پایهٔ FFmpeg است و به نصب VLC یا برنامهٔ پخش جداگانه نیاز ندارد.") {
            Text("تصویر و صدا درون برنامه رمزگشایی می‌شوند. پشتیبانی نهایی به پروتکل، کدک و توان دستگاه بستگی دارد.", color = MutedText, fontSize = 12.sp)
        }
    }
}

@Composable
private fun PlayerPanel(channel: Channel?, playbackAttempt: Int, nowNext: EpgNowNext?, isFavorite: Boolean, onToggleFavorite: () -> Unit, onReplay: () -> Unit, onStop: () -> Unit) {
    Column(
        Modifier.width(350.dp).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(Panel).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("در حال تماشا", color = MainText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("پخش زندهٔ شما", color = MutedText, fontSize = 10.sp)
            }
            Text("● LIVE", color = if (channel == null) MutedText else Color(0xFFFF6B65), fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth().height(205.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF050609))) {
            if (channel == null) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("▶", color = Gold, fontSize = 38.sp)
                    Text("یک کانال را برای پخش انتخاب کنید", color = MutedText, fontSize = 11.sp)
                }
            } else {
                FfmpegVideoSurface(channel, playbackAttempt, Modifier.fillMaxSize())
            }
        }
        if (channel == null) {
            Text("وقتی کانالی را از فهرست انتخاب کنید، پخش‌کننده در این پنل باز می‌شود.", color = MutedText, fontSize = 12.sp, lineHeight = 19.sp)
        } else {
            Text(channel.name, color = MainText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(channel.group, color = MutedText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            nowNext?.current?.let { program ->
                Text("اکنون · ${program.title}", color = Gold, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            nowNext?.next?.let { program ->
                Text("بعدی · ${formatEpgTime(program.start)} · ${program.title}", color = MutedText, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onToggleFavorite, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                    Text(if (isFavorite) "♥  ذخیره‌شده" else "♡  افزودن به علاقه‌مندی", color = if (isFavorite) Gold else MainText, fontSize = 11.sp)
                }
                OutlinedButton(onClick = onReplay, shape = RoundedCornerShape(12.dp)) { Text("بازپخش", color = Gold, fontSize = 11.sp) }
                OutlinedButton(onClick = onStop, shape = RoundedCornerShape(12.dp)) { Text("توقف", color = MainText, fontSize = 11.sp) }
            }
            Surface(color = PanelRaised, shape = RoundedCornerShape(12.dp)) {
                Text(channel.url, color = MutedText, fontSize = 9.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(10.dp))
            }
        }
        Spacer(Modifier.weight(1f))
        HorizontalRule()
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("4Kings TV", color = Gold, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text("OLED · Windows", color = MutedText, fontSize = 10.sp)
        }
    }
}

@Composable
private fun FfmpegVideoSurface(channel: Channel, playbackAttempt: Int, modifier: Modifier = Modifier) {
    val player = remember(channel.url, channel.userAgent, channel.referer, channel.origin, playbackAttempt) {
        FfmpegStreamPlayer(channel.url, playbackUserAgent(channel.userAgent, playbackAttempt), channel.referer, channel.origin)
    }
    DisposableEffect(player) {
        player.start()
        onDispose { player.stop() }
    }

    Box(modifier.background(Color(0xFF050609)), contentAlignment = Alignment.Center) {
        val frame = player.image
        if (frame != null) {
            Image(
                bitmap = frame,
                contentDescription = "پخش زنده",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        } else if (player.error == null) {
            Text(player.status, color = MutedText, fontSize = 10.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(10.dp))
        }
        player.error?.let { message ->
            Surface(color = Color(0xDD141923), shape = RoundedCornerShape(10.dp), modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp)) {
                Text("پخش این استریم ناموفق بود: $message", color = MainText, fontSize = 10.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(9.dp))
            }
        }
    }
}

@Composable
private fun ChannelLogo(channel: Channel, modifier: Modifier, shape: RoundedCornerShape) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, channel.logo) {
        value = withContext(Dispatchers.IO) { loadChannelLogo(channel.logo) }
    }
    Box(
        modifier.clip(shape).background(Color(0xFF202737)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap = bitmap!!, contentDescription = "لوگوی ${channel.name}", modifier = Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit)
        } else {
            Text(channel.name.firstOrNull()?.uppercase() ?: "4", color = Gold, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private fun loadChannelLogo(rawUrl: String?): ImageBitmap? {
    val uri = runCatching { URI(rawUrl?.trim().orEmpty()) }.getOrNull() ?: return null
    if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) return null
    val connection = runCatching { uri.toURL().openConnection() as? HttpURLConnection }.getOrNull() ?: return null
    return try {
        connection.connectTimeout = 4_000
        connection.readTimeout = 4_000
        connection.instanceFollowRedirects = true
        if (connection.responseCode !in 200..299 || connection.contentLengthLong > 4L * 1024 * 1024) return null
        val bytes = connection.inputStream.use { it.readNBytes(4 * 1024 * 1024 + 1) }
        if (bytes.size > 4 * 1024 * 1024) return null
        val image = ImageIO.read(ByteArrayInputStream(bytes)) ?: return null
        if (image.width > 2048 || image.height > 2048) return null
        image.toComposeImageBitmap()
    } catch (_: Exception) {
        null
    } finally {
        connection.disconnect()
    }
}

@Composable
private fun ChannelRow(
    channel: Channel,
    selected: Boolean,
    favorite: Boolean,
    nowNext: EpgNowNext?,
    onSelect: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
            .background(if (selected) Gold.copy(alpha = 0.09f) else PanelRaised)
            .clickable(onClick = onSelect).padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ChannelLogo(channel, Modifier.size(43.dp), RoundedCornerShape(13.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(channel.name, color = MainText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                nowNext?.current?.let { "اکنون · ${it.title}" }
                    ?: nowNext?.next?.let { "بعدی · ${it.title}" }
                    ?: channel.group,
                color = if (nowNext?.current != null) Gold else MutedText,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButtonLike(text = if (favorite) "♥" else "♡", onClick = onToggleFavorite, color = if (favorite) Gold else MutedText)
        Button(
            onClick = onSelect,
            colors = ButtonDefaults.buttonColors(containerColor = Gold.copy(alpha = 0.15f), contentColor = Gold),
            shape = RoundedCornerShape(11.dp),
        ) { Text("پخش", fontSize = 11.sp) }
    }
}

@Composable
private fun TextButtonLike(text: String, onClick: () -> Unit, color: Color) {
    Box(Modifier.size(35.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, color = color, fontSize = 19.sp)
    }
}

@Composable
private fun EmptyState(title: String, message: String, onImport: () -> Unit) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("▤", color = Gold, fontSize = 34.sp)
        Spacer(Modifier.height(10.dp))
        Text(title, color = MainText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(message, color = MutedText, fontSize = 12.sp, maxLines = 2)
        Spacer(Modifier.height(14.dp))
        GoldButton("＋  افزودن فهرست", onImport)
    }
}

@Composable
private fun StatCard(title: String, value: String, note: String, modifier: Modifier = Modifier) {
    Surface(modifier, color = PanelRaised, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, Hairline)) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = MutedText, fontSize = 11.sp)
            Text(value, color = Gold, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text(note, color = MutedText, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun QuickTile(mark: String, title: String, subtitle: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(modifier.clickable(onClick = onClick), color = PanelRaised, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, Hairline)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(mark, color = Gold, fontSize = 22.sp)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = MainText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = MutedText, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, description: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = PanelRaised),
    ) {
        Column(Modifier.fillMaxWidth().padding(17.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, color = MainText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(description, color = MutedText, fontSize = 11.sp)
            content()
        }
    }
}

@Composable
private fun SettingLine(name: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, color = MutedText, fontSize = 12.sp)
        Text(value, color = MainText, fontSize = 12.sp)
    }
}

@Composable
private fun GoldButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color(0xFF17130B)),
        shape = RoundedCornerShape(12.dp),
    ) { Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun HorizontalRule() {
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
}

internal fun parseM3u(text: String): List<Channel> {
    val result = ArrayList<Channel>()
    var pendingName: String? = null
    var pendingGroup = "بدون دسته"
    var pendingLogo: String? = null
    var pendingTvgId: String? = null
    var pendingUserAgent = ""
    var pendingReferer = ""
    var pendingOrigin = ""

    fun setRequestHeader(name: String, value: String, decode: Boolean = false) {
        val decoded = if (decode) runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value) else value
        when (name.trim().lowercase()) {
            "user-agent", "http-user-agent" -> pendingUserAgent = decoded.trim()
            "referer", "referrer", "http-referrer", "http-referer" -> pendingReferer = decoded.trim()
            "origin", "http-origin" -> pendingOrigin = decoded.trim()
        }
    }

    fun parseHeaderList(value: String) {
        value.split('&').forEach { pair ->
            val separator = pair.indexOf('=')
            if (separator > 0) setRequestHeader(pair.substring(0, separator), pair.substring(separator + 1), decode = true)
        }
    }

    val attributePattern = Regex("""([A-Za-z0-9_-]+)="([^"]*)""" )

    text.lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { line ->
        when {
            line.startsWith("#EXTINF", ignoreCase = true) -> {
                val metadata = line.substringBefore(',', line)
                val title = line.substringAfter(',', "").trim()
                val attrs = attributePattern.findAll(metadata).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                pendingName = attrs["tvg-name"]?.takeIf(String::isNotBlank) ?: title.ifBlank { null }
                pendingGroup = attrs["group-title"]?.takeIf(String::isNotBlank) ?: "بدون دسته"
                pendingLogo = attrs["tvg-logo"]?.takeIf(String::isNotBlank)
                pendingTvgId = attrs["tvg-id"]?.takeIf(String::isNotBlank)
            }
            line.startsWith("#EXTGRP:", ignoreCase = true) -> pendingGroup = line.substringAfter(':').trim().ifBlank { "بدون دسته" }
            line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                val option = line.substringAfter(':')
                val separator = option.indexOf('=')
                if (separator > 0) setRequestHeader(option.substring(0, separator), option.substring(separator + 1))
            }
            line.startsWith("#KODIPROP:", ignoreCase = true) -> {
                val property = line.substringAfter(':')
                val key = property.substringBefore('=', "")
                if (key.endsWith("stream_headers", true) || key.endsWith("manifest_headers", true)) {
                    parseHeaderList(property.substringAfter('=', ""))
                }
            }
            line.startsWith('#') -> Unit
            line.startsWith("http://", ignoreCase = true) || line.startsWith("https://", ignoreCase = true) || line.startsWith("rtsp://", ignoreCase = true) -> {
                val parts = line.split('|', limit = 2)
                val streamUrl = parts.first().trim()
                if (parts.size == 2) parseHeaderList(parts[1])
                val name = pendingName ?: streamUrl.substringAfterLast('/').substringBefore('?').ifBlank { "کانال ${result.size + 1}" }
                result += Channel(
                    name = name,
                    url = streamUrl,
                    group = pendingGroup,
                    logo = pendingLogo,
                    tvgId = pendingTvgId,
                    userAgent = pendingUserAgent,
                    referer = pendingReferer,
                    origin = pendingOrigin,
                )
                pendingName = null
                pendingGroup = "بدون دسته"
                pendingLogo = null
                pendingTvgId = null
                pendingUserAgent = ""
                pendingReferer = ""
                pendingOrigin = ""
            }
            else -> Unit
        }
    }
    return result.distinctBy(Channel::url)
}

private fun downloadPlaylist(address: String): String {
    val uri = URI(address)
    require(uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) { "فقط نشانی HTTP یا HTTPS پشتیبانی می‌شود." }
    val connection = uri.toURL().openConnection() as HttpURLConnection
    connection.connectTimeout = 12_000
    connection.readTimeout = 20_000
    connection.instanceFollowRedirects = true
    connection.useCaches = false
    connection.setRequestProperty("Cache-Control", "no-cache, no-store")
    connection.setRequestProperty("Pragma", "no-cache")
    connection.setRequestProperty("User-Agent", playbackUserAgent("", 0))
    return try {
        val code = connection.responseCode
        require(code in 200..299) { "پاسخ سرور: HTTP $code" }
        connection.inputStream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= 16 * 1024 * 1024) { "حجم فهرست بیشتر از سقف ۱۶ مگابایت است." }
                output.write(buffer, 0, count)
            }
            output.toString(Charsets.UTF_8.name())
        }
    } finally {
        connection.disconnect()
    }
}

private fun readFavorites(): Set<String> = runCatching {
    prefs.get("favorite_urls", "").split(',').filter(String::isNotBlank).mapNotNull { encoded ->
        runCatching { String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8) }.getOrNull()
    }.toSet()
}.getOrDefault(emptySet())

private fun writeFavorites(urls: Set<String>) {
    runCatching {
        val encoded = urls.map { Base64.getUrlEncoder().withoutPadding().encodeToString(it.toByteArray(Charsets.UTF_8)) }
        prefs.put("favorite_urls", encoded.joinToString(","))
        prefs.flush()
    }
}
