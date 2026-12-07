package io.github.fourkings6114.iptv

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.reminder.ReminderScheduler
import io.github.fourkings6114.iptv.ui.MainViewModel
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.CastPickerSheet
import io.github.fourkings6114.iptv.ui.components.ChannelActionSheet
import io.github.fourkings6114.iptv.ui.components.MiniPlayerBar
import io.github.fourkings6114.iptv.ui.i18n.trLang
import io.github.fourkings6114.iptv.ui.player.FloatingPlayerService
import io.github.fourkings6114.iptv.ui.player.MultiViewActivity
import io.github.fourkings6114.iptv.ui.player.PlaybackSession
import io.github.fourkings6114.iptv.ui.player.PlayerActivity
import io.github.fourkings6114.iptv.ui.screens.ChannelsScreen
import io.github.fourkings6114.iptv.ui.screens.EpgGuideScreen
import io.github.fourkings6114.iptv.ui.screens.FolderEditorDialog
import io.github.fourkings6114.iptv.ui.screens.HomeScreen
import io.github.fourkings6114.iptv.ui.screens.HubSettingsScreen
import io.github.fourkings6114.iptv.ui.screens.SavedScreen
import io.github.fourkings6114.iptv.ui.theme.FourKingsTheme
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette
import io.github.fourkings6114.iptv.update.ApkUpdater
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class NavTab(
    val index: Int,
    val labelFa: String,
    val labelEn: String,
    val icon: ImageVector,
)

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as FourKingsApp
        handleReminderIntent(intent)

        setContent {
            val state by vm.state.collectAsState()
            val session by PlaybackSession.state.collectAsState()
            val scope = rememberCoroutineScope()
            var activeTab by rememberSaveable { mutableIntStateOf(0) }
            var menuChannel by remember { mutableStateOf<Channel?>(null) }
            var castChannel by remember { mutableStateOf<Channel?>(null) }
            var showQuickNewFolder by remember { mutableStateOf(false) }

            val notifPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) {}

            val exportLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/json")
            ) { uri ->
                if (uri != null) {
                    scope.launch {
                        runCatching {
                            val json = vm.exportFavoritesJson()
                            contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                        }
                    }
                }
            }

            val importLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    scope.launch {
                        runCatching {
                            val raw = contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                            if (!raw.isNullOrBlank()) vm.importFavoritesJson(raw)
                        }
                    }
                }
            }

            fun openPlayer(channel: Channel, queue: List<Channel>, mirrorOverride: Int? = null) {
                val mirrorIdx = mirrorOverride
                    ?: state.history.firstOrNull { it.channelKey == channel.key }?.lastMirrorIndex
                    ?: 0
                PlaybackSession.open(
                    packId = state.activePack.id,
                    epgPath = state.activePack.epgPath,
                    queue = queue,
                    channel = channel,
                    nowNext = state.nowNext,
                    mirrorIndex = mirrorIdx,
                )
                vm.recordChannelOpened(channel, mirrorIdx)
                PlayerActivity.launch(this@MainActivity)
            }

            fun openMultiView(seedKey: String? = null, layoutCount: Int? = null) {
                val queue = state.allChannels
                if (queue.isNotEmpty() && PlaybackSession.state.value.queue.isEmpty()) {
                    val seed = seedKey?.let { k -> queue.firstOrNull { it.key == k } } ?: queue.first()
                    PlaybackSession.open(
                        packId = state.activePack.id,
                        epgPath = state.activePack.epgPath,
                        queue = queue,
                        channel = seed,
                        nowNext = state.nowNext,
                    )
                }
                MultiViewActivity.launch(this@MainActivity, seedChannelKey = seedKey, layoutCount = layoutCount)
            }

            fun openFloating(channel: Channel) {
                val lang = state.settings.language
                if (!FloatingPlayerService.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(
                        this@MainActivity,
                        trLang(
                            lang,
                            "لطفاً مجوز «نمایش روی سایر برنامه‌ها» را فعال کنید و دوباره بزنید.",
                            "Enable 'Display over other apps' permission and tap again.",
                        ),
                        Toast.LENGTH_LONG,
                    ).show()
                    FloatingPlayerService.requestOverlayPermission(this@MainActivity)
                    return
                }
                PlaybackSession.open(
                    packId = state.activePack.id,
                    epgPath = state.activePack.epgPath,
                    queue = state.allChannels.ifEmpty { listOf(channel) },
                    channel = channel,
                    nowNext = state.nowNext,
                )
                vm.recordChannelOpened(channel, 0)
                FloatingPlayerService.start(this@MainActivity)
            }

            fun openExternalPlayer(channel: Channel) {
                val src = channel.primarySource
                val url = StreamUrlHelper.normalizeUrl(src.url)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(url), "video/*")
                    putExtra("title", channel.cleanName)
                    val hdr = ArrayList<String>()
                    src.headers().forEach { (k, v) -> hdr.add(k); hdr.add(v) }
                    if (hdr.isNotEmpty()) putExtra("headers", hdr.toTypedArray())
                }
                runCatching { startActivity(Intent.createChooser(intent, channel.cleanName)) }
            }

            fun openUrl(url: String) {
                if (url.startsWith("https://")) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }
            }

            val tabs = listOf(
                NavTab(0, "خانه", "Home", Icons.Filled.Home),
                NavTab(1, "شبکه‌ها", "Live TV", AppIcons.Tv),
                NavTab(2, "راهنما", "Guide", AppIcons.Guide),
                NavTab(3, "کتابخانه", "Library", Icons.Filled.Favorite),
                NavTab(4, "تنظیمات", "Hub", Icons.Filled.Settings),
            )

            FourKingsTheme(
                language = state.settings.language,
                accent = state.settings.accent,
            ) {
                val palette = LocalOledPalette.current
                val toastMsg = state.bannerMessage
                    ?: if (state.settings.language == AppLanguage.FA) state.sync.errorFa else state.sync.errorEn

                LaunchedEffect(toastMsg) {
                    if (toastMsg != null) {
                        delay(4_500L)
                        vm.clearBanner()
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(palette.bg)
                        .statusBarsPadding(),
                ) {
                    val isTablet = maxWidth >= 720.dp
                    val miniChannel = session.currentChannel
                    val bottomSpace = when {
                        isTablet && miniChannel != null -> 74.dp
                        isTablet -> 12.dp
                        miniChannel != null -> 148.dp
                        else -> 86.dp
                    }

                    Row(modifier = Modifier.fillMaxSize()) {
                        // Sleek OLED Navigation Rail on Tablets
                        if (isTablet) {
                            Column(
                                modifier = Modifier
                                    .width(86.dp)
                                    .fillMaxHeight()
                                    .background(palette.bgElevated)
                                    .border(0.75.dp, palette.stroke)
                                    .navigationBarsPadding()
                                    .padding(vertical = 16.dp, horizontal = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(palette.accent.copy(alpha = 0.2f))
                                        .border(1.dp, palette.accent.copy(alpha = 0.5f), RoundedCornerShape(13.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(AppIcons.Crown, null, tint = palette.accent, modifier = Modifier.size(22.dp))
                                }
                                Spacer(Modifier.height(10.dp))
                                tabs.forEach { tab ->
                                    val selected = activeTab == tab.index
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (selected) palette.accent.copy(alpha = 0.18f) else Color.Transparent)
                                            .clickable {
                                                activeTab = tab.index
                                                if (tab.index == 2) vm.refreshEpgGrid()
                                            }
                                            .padding(vertical = 10.dp, horizontal = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            tab.icon,
                                            null,
                                            tint = if (selected) palette.accent else palette.textMuted,
                                            modifier = Modifier.size(21.dp),
                                        )
                                        Text(
                                            text = if (state.settings.language == AppLanguage.FA) tab.labelFa else tab.labelEn,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) palette.accent else palette.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        // Active Screen Content + Floating Bottom Bar / Mini Player
                        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            when (activeTab) {
                                0 -> HomeScreen(
                                    state = state,
                                    isTablet = isTablet,
                                    bottomPadding = bottomSpace,
                                    onPlayChannel = { ch, q -> openPlayer(ch, q) },
                                    onChannelMenu = { menuChannel = it },
                                    onOpenMultiView = { count -> openMultiView(layoutCount = count) },
                                    onSelectPack = { pack ->
                                        vm.selectPack(pack.id)
                                        activeTab = 1
                                    },
                                    onSyncNow = { vm.syncActivePack(forcePlaylist = true, forceEpg = true) },
                                    onToggleLanguage = {
                                        val next = if (state.settings.language == AppLanguage.FA) AppLanguage.EN else AppLanguage.FA
                                        vm.setLanguage(next)
                                    },
                                    onOpenChannelsTab = { activeTab = 1 },
                                    onOpenGuideTab = {
                                        activeTab = 2
                                        vm.refreshEpgGrid()
                                    },
                                    onOpenChangelog = { activeTab = 4 },
                                )
                                1 -> ChannelsScreen(
                                    state = state,
                                    isTablet = isTablet,
                                    bottomPadding = bottomSpace,
                                    onPlayChannel = { ch, q -> openPlayer(ch, q) },
                                    onToggleFavorite = vm::toggleFavorite,
                                    onChannelMenu = { menuChannel = it },
                                    onOpenMultiView = { openMultiView() },
                                    onSearchChange = vm::setSearchQuery,
                                    onSelectGroup = vm::setSelectedGroup,
                                    onSelectPack = { vm.selectPack(it.id) },
                                    onSetViewMode = vm::setViewMode,
                                    onSetSort = vm::setSort,
                                    onSetQuality = vm::setSelectedQuality,
                                    onSetCountry = vm::setSelectedCountry,
                                    onSetOnlyEpg = vm::setOnlyWithEpg,
                                    onSetOnlyBackup = vm::setOnlyWithBackup,
                                    onClearFilters = vm::clearAllFilters,
                                )
                                2 -> EpgGuideScreen(
                                    state = state,
                                    isTablet = isTablet,
                                    bottomPadding = bottomSpace,
                                    onPlayChannel = { ch, q -> openPlayer(ch, q) },
                                    onSelectGroup = vm::setEpgGroup,
                                    onSearchChange = vm::setEpgSearch,
                                    onShiftHours = vm::shiftEpgWindow,
                                    onJumpNow = vm::jumpEpgToNow,
                                    onToggleReminder = { ch, prog ->
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            val granted = ContextCompat.checkSelfPermission(
                                                this@MainActivity,
                                                Manifest.permission.POST_NOTIFICATIONS,
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (!granted) {
                                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        }
                                        vm.toggleReminder(ch, prog)
                                    },
                                    onSyncEpg = { vm.syncActivePack(forcePlaylist = false, forceEpg = true) },
                                )
                                3 -> SavedScreen(
                                    state = state,
                                    bottomPadding = bottomSpace,
                                    onPlayChannel = { ch, q -> openPlayer(ch, q) },
                                    onToggleFavorite = vm::toggleFavorite,
                                    onChannelMenu = { menuChannel = it },
                                    onSaveFolder = vm::saveFolder,
                                    onDeleteFolder = vm::deleteFolder,
                                    onClearHistory = vm::clearHistory,
                                    onDeleteReminder = vm::deleteReminder,
                                )
                                else -> HubSettingsScreen(
                                    state = state,
                                    bottomPadding = bottomSpace,
                                    onSetLanguage = vm::setLanguage,
                                    onSetAccent = vm::setAccent,
                                    onSetAutoFailover = vm::setAutoFailover,
                                    onSetFfmpegMode = vm::setFfmpegMode,
                                    onSetBufferPreset = vm::setBufferPreset,
                                    onSetDefaultAspect = vm::setDefaultAspect,
                                    onSetBackgroundAudio = vm::setBackgroundAudio,
                                    onSetShowNumbers = vm::setShowChannelNumbers,
                                    onSetShowCodecHud = vm::setShowCodecHud,
                                    onSetRefreshHours = vm::setAutoRefreshHours,
                                    onSetEpgOffset = vm::setEpgOffsetMinutes,
                                    onToggleHiddenGroup = vm::toggleHiddenGroup,
                                    onResetHiddenGroups = vm::resetHiddenGroups,
                                    onSyncAllNow = { vm.syncActivePack(forcePlaylist = true, forceEpg = true) },
                                    onClearEpgCache = vm::clearEpgCacheAndResync,
                                    onCheckUpdate = vm::checkForUpdate,
                                    onDownloadUpdate = { upd ->
                                        vm.startApkDownload(upd) { file ->
                                            runOnUiThread { ApkUpdater.launchInstaller(this@MainActivity, file) }
                                        }
                                    },
                                    onCancelDownload = vm::cancelApkDownload,
                                    onInstallUpdate = { vm.installReadyApk() },
                                    onOpenUrl = ::openUrl,
                                    onExportFavorites = { exportLauncher.launch("4kings-tv-library-backup.json") },
                                    onImportFavorites = { importLauncher.launch(arrayOf("application/json", "text/plain")) },
                                )
                            }

                            // Floating Banner Toast
                            if (toastMsg != null) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = 12.dp, start = 16.dp, end = 16.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0xEE131B2E))
                                        .border(1.dp, palette.accent.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                                        .clickable { vm.clearBanner() }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    Text(toastMsg, style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
                                }
                            }

                            // Floating Mini-Player + Bottom Glass Navigation Bar
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (miniChannel != null) {
                                    MiniPlayerBar(
                                        channel = miniChannel,
                                        nowNext = state.nowNextFor(miniChannel),
                                        onResume = { PlayerActivity.launch(this@MainActivity) },
                                    )
                                }
                                if (!isTablet) {
                                    FloatingBottomNav(
                                        tabs = tabs,
                                        activeTab = activeTab,
                                        language = state.settings.language,
                                        onSelect = { idx ->
                                            activeTab = idx
                                            if (idx == 2) vm.refreshEpgGrid()
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // Shared Channel Context Action Sheet (Folders, Pin, Ping Mirrors, Multi-View, Floating, Cast, VLC)
                    menuChannel?.let { ch ->
                        ChannelActionSheet(
                            channel = ch,
                            isFavorite = ch.key in state.favorites,
                            isPinned = ch.key in state.pinnedKeys,
                            folders = state.folders,
                            folderChannelMap = state.folderChannelMap,
                            streamClient = app.streamHttpClient,
                            onDismiss = { menuChannel = null },
                            onPlay = { mirrorIdx -> openPlayer(ch, state.filteredChannels.ifEmpty { state.allChannels }, mirrorIdx) },
                            onToggleFavorite = { vm.toggleFavorite(ch.key) },
                            onTogglePin = { vm.togglePinned(ch.key) },
                            onToggleFolder = { fid, member -> vm.setChannelInFolder(fid, ch.key, member) },
                            onCreateFolderQuick = { showQuickNewFolder = true },
                            onOpenMultiView = { openMultiView(seedKey = ch.key) },
                            onOpenFloating = { openFloating(ch) },
                            onOpenCast = { castChannel = ch },
                            onOpenExternal = { openExternalPlayer(ch) },
                        )
                    }

                    castChannel?.let { ch ->
                        CastPickerSheet(
                            castController = app.castController,
                            channel = ch,
                            source = ch.primarySource,
                            liveTitle = state.nowNextFor(ch)?.now?.title,
                            onDismiss = { castChannel = null },
                        )
                    }

                    if (showQuickNewFolder) {
                        FolderEditorDialog(
                            initial = null,
                            onDismiss = { showQuickNewFolder = false },
                            onSave = { name, color ->
                                vm.saveFolder(null, name, color)
                                showQuickNewFolder = false
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshUserData()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleReminderIntent(intent)
    }

    private fun handleReminderIntent(intent: Intent?) {
        val chKey = intent?.getStringExtra(ReminderScheduler.EXTRA_CHANNEL_KEY) ?: return
        if (chKey.isBlank()) return
        val packId = intent.getStringExtra(ReminderScheduler.EXTRA_PACK_ID)
        if (!packId.isNullOrBlank() && packId != vm.state.value.activePack.id) {
            vm.selectPack(packId)
        }
        val ch = vm.state.value.allChannels.firstOrNull { it.key == chKey } ?: return
        PlaybackSession.open(
            packId = vm.state.value.activePack.id,
            epgPath = vm.state.value.activePack.epgPath,
            queue = vm.state.value.allChannels,
            channel = ch,
            nowNext = vm.state.value.nowNext,
        )
        PlayerActivity.launch(this)
    }
}

@Composable
private fun FloatingBottomNav(
    tabs: List<NavTab>,
    activeTab: Int,
    language: AppLanguage,
    onSelect: (Int) -> Unit,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(62.dp)
            .clip(shape)
            .background(Color(0xF0090D16))
            .border(0.9.dp, palette.strokeStrong, shape)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        tabs.forEach { tab ->
            val selected = activeTab == tab.index
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (selected) palette.accent.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { onSelect(tab.index) }
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = null,
                    tint = if (selected) palette.accent else palette.textMuted,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = if (language == AppLanguage.FA) tab.labelFa else tab.labelEn,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) palette.accent else palette.textMuted,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
