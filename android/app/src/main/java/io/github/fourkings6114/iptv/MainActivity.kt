package io.github.fourkings6114.iptv

import androidx.activity.compose.BackHandler

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import androidx.core.content.FileProvider
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.RecordingEntry
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.data.SafeDiagnosticsFormatter
import io.github.fourkings6114.iptv.data.SyncWorker
import io.github.fourkings6114.iptv.reminder.ReminderScheduler
import io.github.fourkings6114.iptv.ui.MainViewModel
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.CastPickerSheet
import io.github.fourkings6114.iptv.ui.components.ChannelActionSheet
import io.github.fourkings6114.iptv.ui.components.MiniPlayerBar
import io.github.fourkings6114.iptv.data.BackupCrypto
import io.github.fourkings6114.iptv.data.CustomSource
import io.github.fourkings6114.iptv.ui.components.BackupPasswordDialog
import io.github.fourkings6114.iptv.ui.components.PinLockDialog
import io.github.fourkings6114.iptv.ui.components.tvFocusRing
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import io.github.fourkings6114.iptv.ui.i18n.trLang
import io.github.fourkings6114.iptv.ui.player.FloatingPlayerService
import io.github.fourkings6114.iptv.ui.player.MultiViewActivity
import io.github.fourkings6114.iptv.ui.player.PlaybackSession
import io.github.fourkings6114.iptv.ui.player.PlayerActivity
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import io.github.fourkings6114.iptv.ui.screens.ChannelsScreen
import io.github.fourkings6114.iptv.ui.screens.EpgGuideScreen
import io.github.fourkings6114.iptv.ui.screens.FolderEditorDialog
import io.github.fourkings6114.iptv.ui.screens.HomeScreen
import io.github.fourkings6114.iptv.ui.screens.HubSettingsScreen
import io.github.fourkings6114.iptv.ui.screens.VodLibraryScreen
import io.github.fourkings6114.iptv.ui.screens.LocalM3uNameDialog
import io.github.fourkings6114.iptv.ui.screens.SavedScreen
import io.github.fourkings6114.iptv.ui.theme.FourKingsTheme
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette
import io.github.fourkings6114.iptv.update.ApkUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class PendingLocalM3uImport(
    val fileName: String,
    val suggestedName: String,
    val rawText: String,
    val channelCountHint: Int,
)

private data class NavTab(
    val index: Int,
    val labelFa: String,
    val labelEn: String,
    val icon: ImageVector,
)

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val pendingDeepLinkChannelKey = MutableStateFlow<String?>(null)
    private val pendingOpenSettingsUpdate = MutableStateFlow(false)
    private val pendingOpenCatchupQueue = MutableStateFlow(false)

    private fun isBiometricAvailable(): Boolean {
        // canAuthenticate(int) needs API 30; the prompt itself works from API 28.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return runCatching {
            val manager = getSystemService(android.hardware.biometrics.BiometricManager::class.java)
            manager?.canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
    }

    private fun showBiometricPrompt(cancelLabel: String, onSuccess: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        runCatching {
            val prompt = android.hardware.biometrics.BiometricPrompt.Builder(this)
                .setTitle("4Kings TV")
                .setNegativeButton(
                    cancelLabel,
                    mainExecutor,
                    android.content.DialogInterface.OnClickListener { _, _ -> },
                )
                .build()
            prompt.authenticate(
                android.os.CancellationSignal(),
                mainExecutor,
                object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?,
                    ) {
                        runOnUiThread(onSuccess)
                    }
                },
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as FourKingsApp
        handleReminderIntent(intent)

        setContent {
            val state by vm.state.collectAsState()
            LaunchedEffect(
                state.dataLoaded,
                state.activePack.id,
                state.history,
                state.allChannels,
                state.settings.hiddenGroups,
                state.settings.kidsMode,
                state.settings.parentalEnabled,
                state.settings.hasParentalPin,
                state.channelOverrides,
                state.parentalUnlocked,
                state.folders,
                state.folderChannelMap,
            ) {
                if (state.dataLoaded) {
                    val shortcutChannels = state.allChannels.filter { channel ->
                        state.channelOverrides[channel.key]?.hidden != true &&
                            channel.group !in state.settings.hiddenGroups &&
                            (!state.settings.kidsMode || state.parentalUnlocked ||
                                io.github.fourkings6114.iptv.data.ParentalLock.isChannelKidsFriendly(channel)) &&
                            !state.isChannelLocked(channel)
                    }
                    io.github.fourkings6114.iptv.ui.QuickChannelShortcuts.update(
                        context = this@MainActivity,
                        packId = state.activePack.id,
                        history = state.history,
                        channels = shortcutChannels,
                    )
                }
            }
            val session by PlaybackSession.state.collectAsState()
            val pendingChKey by pendingDeepLinkChannelKey.collectAsState()
            val openUpdateTab by pendingOpenSettingsUpdate.collectAsState()
            val openCatchupQueue by pendingOpenCatchupQueue.collectAsState()
            val scope = rememberCoroutineScope()
            var activeTab by rememberSaveable { mutableIntStateOf(0) }
            var savedInitialTab by rememberSaveable { mutableIntStateOf(0) }
            val channelsSaveableStateHolder = rememberSaveableStateHolder()
            var selectedChannelKey by rememberSaveable { mutableStateOf<String?>(null) }
            var inlineChannel by remember { mutableStateOf<Channel?>(null) }
            LaunchedEffect(session.currentChannel?.key) {
                session.currentChannel?.let { selectedChannelKey = it.key }
            }
            var openUpdateSection by remember { mutableStateOf(false) }
            var openUpdateNonce by remember { mutableIntStateOf(0) }
            var openSourcesSection by remember { mutableStateOf(false) }
            var openChangelogInSettings by remember { mutableStateOf(false) }
            var openLiveSearch by remember { mutableStateOf(false) }
            var openLivePackPicker by remember { mutableStateOf(false) }
            var pendingLocalM3u by remember { mutableStateOf<PendingLocalM3uImport?>(null) }
            var menuChannel by remember { mutableStateOf<Channel?>(null) }
            var castChannel by remember { mutableStateOf<Channel?>(null) }
            var showQuickNewFolder by remember { mutableStateOf(false) }
            var showSetPinDialog by remember { mutableStateOf(false) }
            var showDiagnosticsSheet by remember { mutableStateOf(false) }
            var showProfileDialog by remember { mutableStateOf(false) }
            var showWebDavDialog by remember { mutableStateOf(false) }
            var voiceTargetEpg by remember { mutableStateOf(false) }
            var pinUnlockTitle by remember { mutableStateOf<String?>(null) }
            var pendingUnlockedAction by remember { mutableStateOf<(() -> Unit)?>(null) }
            var pinErrorMsg by remember { mutableStateOf<String?>(null) }
            var appUnlocked by remember { mutableStateOf(false) }
            var vodSource by remember { mutableStateOf<CustomSource?>(null) }
            var pendingExportPassword by remember { mutableStateOf<String?>(null) }
            var showExportPasswordDialog by remember { mutableStateOf(false) }
            var pendingImportRaw by remember { mutableStateOf<String?>(null) }
            var showImportPasswordDialog by remember { mutableStateOf(false) }

            val voiceSearchLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) { result ->
                if (result.resultCode != android.app.Activity.RESULT_OK) return@rememberLauncherForActivityResult
                val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                val forEpg = voiceTargetEpg
                val channels = state.allChannels
                scope.launch {
                    val spoken = withContext(Dispatchers.Default) {
                        io.github.fourkings6114.iptv.data.ChannelSearch.bestSpeechResult(matches.orEmpty(), channels)
                    }
                    if (spoken.isNotEmpty()) {
                        if (forEpg) vm.setEpgSearch(spoken) else vm.setSearchQuery(spoken)
                    }
                }
            }

            fun startVoiceSearch(forEpg: Boolean) {
                voiceTargetEpg = forEpg
                val langTag = io.github.fourkings6114.iptv.data.VoiceSearchConfig.LANGUAGE
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, io.github.fourkings6114.iptv.data.VoiceSearchConfig.MAX_RESULTS)
                    putExtra(
                        RecognizerIntent.EXTRA_PROMPT,
                        trLang(state.settings.language, "نام شبکه یا برنامه را بگویید...", "Speak channel or show name..."),
                    )
                }
                runCatching { voiceSearchLauncher.launch(intent) }.onFailure {
                    Toast.makeText(
                        this@MainActivity,
                        trLang(state.settings.language, "سرویس جستجوی صوتی روی این دستگاه نصب نیست", "Voice search is unavailable on this device"),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }

            LaunchedEffect(openUpdateTab) {
                if (openUpdateTab) {
                    openUpdateSection = true
                    openUpdateNonce++
                    activeTab = 4
                    pendingOpenSettingsUpdate.value = false
                    vm.checkForUpdate(notifyIfNew = false)
                }
            }
            LaunchedEffect(openCatchupQueue) {
                if (openCatchupQueue) {
                    activeTab = 3
                    savedInitialTab = 4
                    pendingOpenCatchupQueue.value = false
                }
            }

            // Battery safeguard: release inline ExoPlayer automatically when leaving Live TV tab or turning setting off
            LaunchedEffect(activeTab, state.settings.inlinePlayerEnabled) {
                if (activeTab != 1 || !state.settings.inlinePlayerEnabled) {
                    inlineChannel = null
                }
                if (activeTab != 1) {
                    openLiveSearch = false
                    openLivePackPicker = false
                }
                if (activeTab != 4) {
                    openUpdateSection = false
                    openSourcesSection = false
                    openChangelogInSettings = false
                }
            }

            BackHandler(enabled = activeTab == 2) {
                activeTab = 1
            }

            var pendingUpdateNotificationOptIn by remember { mutableStateOf(false) }
            val notifPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (pendingUpdateNotificationOptIn) {
                    pendingUpdateNotificationOptIn = false
                    if (granted) {
                        vm.setBackgroundUpdateCheck(true)
                    } else {
                        Toast.makeText(
                            this@MainActivity,
                            trLang(
                                state.settings.language,
                                "بدون اجازهٔ اعلان، بررسی خودکار آپدیت فعال نشد.",
                                "Background update notifications were not enabled because notification access was denied.",
                            ),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }

            val exportLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/json")
            ) { uri ->
                if (uri != null) {
                    scope.launch {
                        val lang = vm.state.value.settings.language
                        runCatching {
                            val exportPassword = pendingExportPassword
                            pendingExportPassword = null
                            val json = vm.exportFavoritesJson()
                            val outText = if (exportPassword.isNullOrBlank()) {
                                json
                            } else {
                                withContext(Dispatchers.IO) { BackupCrypto.encrypt(json, exportPassword) }
                            }
                            val output = contentResolver.openOutputStream(uri)
                                ?: throw java.io.IOException("Could not open backup destination")
                            output.use { it.write(outText.toByteArray(Charsets.UTF_8)) }
                        }.onFailure {
                            Toast.makeText(
                                this@MainActivity,
                                trLang(lang, "ذخیرهٔ بکاپ ناموفق بود؛ مقصد را بررسی کنید و سقف ۲ مگابایت را رعایت کنید.", "Could not save backup; check the destination and keep it under 2 MiB."),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }

            val exportSharedFavoritesLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/json")
            ) { uri ->
                if (uri != null) {
                    scope.launch {
                        val lang = vm.state.value.settings.language
                        runCatching {
                            val json = vm.exportSharedFavoritesJson()
                            val output = contentResolver.openOutputStream(uri)
                                ?: throw java.io.IOException("Could not open favorites destination")
                            output.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                        }.onFailure {
                            Toast.makeText(
                                this@MainActivity,
                                trLang(lang, "ذخیرهٔ فایل علاقه‌مندی‌ها ناموفق بود؛ مقصد را بررسی کنید.", "Could not save the favorites file; check the destination."),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }

            val importLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    scope.launch {
                        val lang = vm.state.value.settings.language
                        runCatching {
                            contentResolver.openInputStream(uri)?.use { ins ->
                                io.github.fourkings6114.iptv.data.WebDavSyncClient
                                    .readBoundedBytes(
                                        ins,
                                        io.github.fourkings6114.iptv.data.BackupJsonCodec.MAX_BACKUP_BYTES,
                                    )
                                    .toString(Charsets.UTF_8)
                            }
                        }.onSuccess { raw ->
                            if (!raw.isNullOrBlank()) {
                                if (BackupCrypto.isEncrypted(raw)) {
                                    pendingImportRaw = raw
                                    showImportPasswordDialog = true
                                } else {
                                    vm.importFavoritesJson(raw)
                                }
                            }
                        }.onFailure {
                            Toast.makeText(
                                this@MainActivity,
                                trLang(lang, "خواندن بکاپ ناموفق بود؛ فایل را بررسی کنید (حداکثر ۲ مگابایت).", "Could not read backup; check the file (maximum 2 MiB)."),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }

            val importCustomM3uLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    scope.launch {
                        val lang = vm.state.value.settings.language
                        runCatching {
                            withContext(Dispatchers.IO) {
                                var rawFileName = "playlist.m3u"
                                var suggested = "Local M3U"
                                contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                                    if (c.moveToFirst()) {
                                        val raw = c.getString(0)?.trim().orEmpty()
                                        if (raw.isNotEmpty()) {
                                            rawFileName = raw.take(80)
                                            suggested = raw.substringBeforeLast('.').ifBlank { raw }.take(48)
                                        }
                                    }
                                }
                                val text = contentResolver.openInputStream(uri)?.use { ins ->
                                    io.github.fourkings6114.iptv.data.CustomSourceStore.readBoundedUtf8(ins)
                                }.orEmpty()
                                val countHint = text.lineSequence().count { it.trimStart().startsWith("#EXTINF", ignoreCase = true) }
                                PendingLocalM3uImport(
                                    fileName = rawFileName,
                                    suggestedName = suggested,
                                    rawText = text,
                                    channelCountHint = countHint,
                                )
                            }
                        }.onSuccess { pending ->
                            if (pending.rawText.isNotBlank()) {
                                pendingLocalM3u = pending
                            } else {
                                Toast.makeText(
                                    this@MainActivity,
                                    trLang(lang, "فایل انتخاب‌شده خالی است.", "Selected M3U file is empty."),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }.onFailure {
                            Toast.makeText(
                                this@MainActivity,
                                trLang(lang, "خواندن فایل M3U ناموفق بود (حداکثر ۱۶ مگابایت).", "Failed to read M3U file (max 16 MiB)."),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }

            fun requireParentalPin(title: String, action: () -> Unit) {
                if (state.settings.hasParentalPin && !state.parentalUnlocked) {
                    pinErrorMsg = null
                    pinUnlockTitle = title
                    pendingUnlockedAction = action
                } else {
                    action()
                }
            }

            fun safeQueueForParental(queue: List<Channel>, allowChannelKey: String? = null): List<Channel> {
                if (!state.settings.parentalEnabled || state.parentalUnlocked) return queue
                return queue.filter { it.key == allowChannelKey || !state.isChannelLocked(it) }
            }

            fun launchPlayerNow(
                channel: Channel,
                queue: List<Channel>,
                mirrorOverride: Int? = null,
                catchupUrl: String? = null,
                catchupTitle: String? = null,
            ) {
                selectedChannelKey = channel.key
                inlineChannel = null
                val mirrorIdx = mirrorOverride
                    ?: if (state.settings.smartMirrorQos && channel.sources.size > 1 && state.hostQos.isNotEmpty()) {
                        io.github.fourkings6114.iptv.data.MirrorQosRanker.bestInitialMirrorIndex(
                            channel.sources,
                            state.hostQos.associateBy { it.host },
                        )
                    } else {
                        state.history.firstOrNull { it.channelKey == channel.key }?.lastMirrorIndex ?: 0
                    }
                val filteredQueue = safeQueueForParental(queue, allowChannelKey = channel.key)
                    .ifEmpty { listOf(channel) }
                PlaybackSession.open(
                    packId = state.activePack.id,
                    epgPath = state.activePack.epgPath,
                    queue = filteredQueue,
                    channel = channel,
                    nowNext = state.nowNext,
                    mirrorIndex = mirrorIdx,
                )
                vm.recordChannelOpened(channel, mirrorIdx)
                PlayerActivity.launch(this@MainActivity, catchupUrl = catchupUrl, catchupTitle = catchupTitle)
            }

            fun openCatchup(channel: Channel, queue: List<Channel>, title: String, catchupUrl: String) {
                if (state.isChannelLocked(channel)) {
                    pinErrorMsg = null
                    pinUnlockTitle = state.displayNameFor(channel)
                    pendingUnlockedAction = {
                        launchPlayerNow(channel, queue, catchupUrl = catchupUrl, catchupTitle = title)
                    }
                } else {
                    launchPlayerNow(channel, queue, catchupUrl = catchupUrl, catchupTitle = title)
                }
            }

            fun openPlayer(channel: Channel, queue: List<Channel>, mirrorOverride: Int? = null) {
                selectedChannelKey = channel.key
                if (state.isChannelLocked(channel)) {
                    pinErrorMsg = null
                    pinUnlockTitle = state.displayNameFor(channel)
                    pendingUnlockedAction = { launchPlayerNow(channel, queue, mirrorOverride) }
                } else {
                    launchPlayerNow(channel, queue, mirrorOverride)
                }
            }

            LaunchedEffect(
                pendingChKey,
                state.allChannels,
                appUnlocked,
                state.settings.appLockEnabled,
                state.settings.hasParentalPin,
            ) {
                // App Lock: a deep link (widget shortcut/notification) must not launch
                // the player over the lock gate. Keep the pending key until unlock.
                if (state.settings.appLockEnabled && state.settings.hasParentalPin && !appUnlocked) {
                    return@LaunchedEffect
                }
                val key = pendingChKey ?: return@LaunchedEffect
                val ch = state.allChannels.firstOrNull { it.key == key } ?: return@LaunchedEffect
                pendingDeepLinkChannelKey.value = null
                openPlayer(ch, state.allChannels)
            }

            fun launchMultiViewNow(seedKey: String? = null, layoutCount: Int? = null) {
                inlineChannel = null
                val queue = safeQueueForParental(state.allChannels, allowChannelKey = seedKey)
                if (queue.isNotEmpty()) {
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

            fun openMultiView(seedKey: String? = null, layoutCount: Int? = null) {
                val seedCh = seedKey?.let { k -> state.allChannels.firstOrNull { it.key == k } }
                if (seedCh != null && state.isChannelLocked(seedCh)) {
                    requireParentalPin(state.displayNameFor(seedCh)) {
                        launchMultiViewNow(seedKey, layoutCount)
                    }
                } else {
                    launchMultiViewNow(seedKey, layoutCount)
                }
            }

            fun launchFloatingNow(channel: Channel) {
                selectedChannelKey = channel.key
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
                val safeQueue = safeQueueForParental(state.allChannels, allowChannelKey = channel.key)
                    .ifEmpty { listOf(channel) }
                PlaybackSession.open(
                    packId = state.activePack.id,
                    epgPath = state.activePack.epgPath,
                    queue = safeQueue,
                    channel = channel,
                    nowNext = state.nowNext,
                )
                vm.recordChannelOpened(channel, 0)
                FloatingPlayerService.start(this@MainActivity)
            }

            fun openFloating(channel: Channel) {
                if (state.isChannelLocked(channel)) {
                    requireParentalPin(state.displayNameFor(channel)) { launchFloatingNow(channel) }
                } else {
                    launchFloatingNow(channel)
                }
            }

            fun launchExternalPlayerNow(channel: Channel) {
                val src = channel.primarySource
                val url = StreamUrlHelper.normalizeUrl(src.url)
                if (!StreamUrlHelper.isSafeExternalStreamUrl(url)) return
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(url.toUri(), "video/*")
                    putExtra("title", channel.cleanName)
                    val hdr = ArrayList<String>()
                    src.headers().forEach { (k, v) -> hdr.add(k); hdr.add(v) }
                    if (hdr.isNotEmpty()) putExtra("headers", hdr.toTypedArray())
                }
                runCatching { startActivity(Intent.createChooser(intent, channel.cleanName)) }
            }

            fun openExternalPlayer(channel: Channel) {
                if (state.isChannelLocked(channel)) {
                    requireParentalPin(state.displayNameFor(channel)) { launchExternalPlayerNow(channel) }
                } else {
                    launchExternalPlayerNow(channel)
                }
            }

            fun openUrl(url: String) {
                if (url.startsWith("https://")) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
                }
            }

            val tabs = listOf(
                NavTab(0, "خانه", "Home", Icons.Filled.Home),
                NavTab(1, "پخش زنده", "Live TV", AppIcons.Tv),
                NavTab(2, "راهنما", "Guide", AppIcons.Guide),
                NavTab(3, "علاقه‌مندی", "Saved", Icons.Filled.Favorite),
                NavTab(4, "تنظیمات", "Settings", Icons.Filled.Settings),
            )
            // Streamlined 4-tab OLED phone bar (EPG Guide remains 1 tap away from Home & Live TV header)
            val phoneTabs = remember(tabs) { tabs.filter { it.index != 2 } }

            FourKingsTheme(
                language = state.settings.language,
                accent = state.settings.accent,
                appFontScale = state.settings.appFontScale,
                reducedMotion = state.settings.batterySaver,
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
                    val density = LocalDensity.current
                    var bottomOverlayPx by remember { mutableIntStateOf(0) }
                    // Only show floating MiniPlayer when a stream is genuinely playing in background / floating mode,
                    // and NEVER cover the Settings tab or overlap the inline Live TV player.
                    val miniChannel = when {
                        !session.isPlaying -> null
                        activeTab == 4 -> null
                        activeTab == 1 && inlineChannel != null -> null
                        else -> session.currentChannel
                    }
                    val fallbackBottom = when {
                        isTablet && miniChannel != null -> 88.dp
                        isTablet -> 16.dp
                        miniChannel != null -> 168.dp
                        else -> 96.dp
                    }
                    val bottomSpace = if (bottomOverlayPx > 0) {
                        with(density) { bottomOverlayPx.toDp() } + 16.dp
                    } else {
                        fallbackBottom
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
                                        Box {
                                            Icon(
                                                tab.icon,
                                                null,
                                                tint = if (selected) palette.accent else palette.textMuted,
                                                modifier = Modifier.size(21.dp),
                                            )
                                            if (tab.index == 4 && state.hasUpdateBadge) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(8.dp)
                                                        .align(Alignment.TopEnd)
                                                        .clip(CircleShape)
                                                        .background(palette.liveRed),
                                                )
                                            }
                                        }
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
                                    onOpenChangelog = {
                                        openChangelogInSettings = true
                                        activeTab = 4
                                    },
                                    onOpenSearch = {
                                        openLiveSearch = true
                                        activeTab = 1
                                    },
                                    onOpenSavedTab = { activeTab = 3 },
                                    onOpenCustomSources = {
                                        openSourcesSection = true
                                        activeTab = 4
                                    },
                                    onOpenPackPicker = {
                                        openLivePackPicker = true
                                        activeTab = 1
                                    },
                                    onOpenUpdate = {
                                        openUpdateSection = true
                                        openUpdateNonce++
                                        activeTab = 4
                                    },
                                )
                                1 -> channelsSaveableStateHolder.SaveableStateProvider("channels") {
                                    ChannelsScreen(
                                        state = state,
                                        isTablet = isTablet,
                                        bottomPadding = bottomSpace,
                                        onPlayChannel = { ch, q -> openPlayer(ch, q) },
                                        onToggleFavorite = vm::toggleFavorite,
                                        onChannelMenu = { menuChannel = it },
                                        onOpenMultiView = { openMultiView() },
                                        onSearchChange = vm::setSearchQuery,
                                        onSelectGroup = vm::setSelectedGroup,
                                        onSelectPack = {
                                            selectedChannelKey = null
                                            inlineChannel = null
                                            vm.selectPack(it.id)
                                        },
                                        onSetViewMode = vm::setViewMode,
                                        onSetSort = vm::setSort,
                                        onSetQuality = vm::setSelectedQuality,
                                        onSetCountry = vm::setSelectedCountry,
                                        onSetOnlyEpg = vm::setOnlyWithEpg,
                                        onSetOnlyBackup = vm::setOnlyWithBackup,
                                        onSetOnlyCatchup = vm::setOnlyWithCatchup,
                                        onSaveFilterPreset = vm::saveChannelFilterPreset,
                                        onApplyFilterPreset = vm::applyChannelFilterPreset,
                                        onDeleteFilterPreset = vm::deleteChannelFilterPreset,
                                        onSetLiveTopic = vm::setLiveTopic,
                                        onToggleHideGeo = vm::setHideGeoBlocked,
                                        onClearFilters = vm::clearAllFilters,
                                        onVoiceSearch = { startVoiceSearch(forEpg = false) },
                                        inlineChannel = inlineChannel,
                                        selectedChannelKey = selectedChannelKey,
                                        onSelectInlineChannel = { ch ->
                                            if (ch == null) {
                                                inlineChannel = null
                                            } else if (state.isChannelLocked(ch)) {
                                                selectedChannelKey = ch.key
                                                requireParentalPin(state.displayNameFor(ch)) {
                                                    inlineChannel = ch
                                                    vm.recordChannelOpened(ch, 0)
                                                }
                                            } else {
                                                selectedChannelKey = ch.key
                                                inlineChannel = ch
                                                vm.recordChannelOpened(ch, 0)
                                            }
                                        },
                                        onFullscreenInline = { ch, q, mirrorIdx ->
                                            inlineChannel = null
                                            openPlayer(ch, q, mirrorOverride = mirrorIdx)
                                        },
                                        onFloatingChannel = { ch -> launchFloatingNow(ch) },
                                        onCastChannel = { ch -> castChannel = ch },
                                        onBackHome = {
                                            inlineChannel = null
                                            activeTab = 0
                                        },
                                        onOpenGuide = {
                                            inlineChannel = null
                                            activeTab = 2
                                            vm.refreshEpgGrid()
                                        },
                                        onOpenSettings = {
                                            inlineChannel = null
                                            activeTab = 4
                                        },
                                        initialSearchOpen = openLiveSearch,
                                        initialPackPickerOpen = openLivePackPicker,
                                    )
                                }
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
                                    onToggleScheduledRec = { ch, prog ->
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            val granted = ContextCompat.checkSelfPermission(
                                                this@MainActivity,
                                                Manifest.permission.POST_NOTIFICATIONS,
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (!granted) {
                                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        }
                                        vm.toggleScheduledRecording(ch, prog)
                                    },
                                    onSyncEpg = { vm.syncActivePack(forcePlaylist = false, forceEpg = true) },
                                    onVoiceSearch = { startVoiceSearch(forEpg = true) },
                                    onPlayCatchup = { ch, prog, url -> openCatchup(ch, state.allChannels, prog.title, url) },
                                    onToggleCatchupQueue = { ch, prog ->
                                        val alreadyQueued = state.catchupQueue.any {
                                            io.github.fourkings6114.iptv.data.CatchupQueuePolicy.matches(it, prog)
                                        }
                                        if (!alreadyQueued && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                            ContextCompat.checkSelfPermission(
                                                this@MainActivity,
                                                Manifest.permission.POST_NOTIFICATIONS,
                                            ) != PackageManager.PERMISSION_GRANTED
                                        ) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        vm.toggleCatchupQueue(ch, prog)
                                    },
                                )
                                3 -> SavedScreen(
                                    state = state,
                                    bottomPadding = bottomSpace,
                                    onPlayChannel = { ch, q -> openPlayer(ch, q) },
                                    onToggleFavorite = vm::toggleFavorite,
                                    onChannelMenu = { menuChannel = it },
                                    onSaveFolder = vm::saveFolder,
                                    onToggleFolderLock = { fid ->
                                        if (!state.settings.hasParentalPin) {
                                            showSetPinDialog = true
                                        } else {
                                            vm.toggleFolderLocked(fid)
                                        }
                                    },
                                    onDeleteFolder = vm::deleteFolder,
                                    onRequestUnlockFolder = { folder, onUnlock ->
                                        pinErrorMsg = null
                                        pinUnlockTitle = folder.name
                                        pendingUnlockedAction = onUnlock
                                    },
                                    onMovePinned = vm::movePinned,
                                    onMoveFolderChannel = vm::moveFolderChannel,
                                    onClearHistory = vm::clearHistory,
                                    onDeleteReminder = vm::deleteReminder,
                                    onStopRecording = vm::stopLiveRecording,
                                    onPlayRecording = { rec -> openRecordingExternal(rec, share = false) },
                                    onShareRecording = { rec -> openRecordingExternal(rec, share = true) },
                                    onDeleteRecording = vm::deleteRecording,
                                    onCancelScheduledRecording = vm::cancelScheduledRecording,
                                    onRequestExactAlarmAccess = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                            val settingsIntent = Intent(
                                                android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                                "package:$packageName".toUri(),
                                            )
                                            runCatching { startActivity(settingsIntent) }.onFailure {
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    trLang(state.settings.language, "تنظیم دسترسی آلارم دقیق در این دستگاه در دسترس نیست", "Exact-alarm settings are unavailable on this device"),
                                                    Toast.LENGTH_LONG,
                                                ).show()
                                            }
                                        }
                                    },
                                    onAddKeywordAlert = { kw -> vm.addKeywordAlert(kw) },
                                    onToggleKeywordAlert = vm::toggleKeywordAlert,
                                    onDeleteKeywordAlert = vm::deleteKeywordAlert,
                                    onScheduleKeywordMatch = { ch, prog ->
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            val granted = ContextCompat.checkSelfPermission(
                                                this@MainActivity,
                                                Manifest.permission.POST_NOTIFICATIONS,
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (!granted) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        vm.toggleReminder(ch, prog)
                                    },
                                    onPlayCatchupQueue = { entry ->
                                        val channel = state.allChannels.firstOrNull { it.key == entry.channelKey }
                                        if (channel == null) {
                                            Toast.makeText(
                                                this@MainActivity,
                                                trLang(state.settings.language, "شبکهٔ صف بازپخش در فهرست فعال پیدا نشد", "Queued channel is not in the active playlist"),
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        } else {
                                            val programme = io.github.fourkings6114.iptv.data.EpgProgramme(
                                                channelIdKey = channel.epgLookupKeys().firstOrNull().orEmpty(),
                                                startMs = entry.startMs,
                                                stopMs = entry.stopMs,
                                                title = entry.title,
                                            )
                                            val sourceIndex = io.github.fourkings6114.iptv.data.RecordingSourceSelector.bestIndex(
                                                channel,
                                                state.hostQos.associateBy { it.host },
                                            )
                                            val source = channel.sources.getOrElse(sourceIndex) { channel.primarySource }
                                            val url = io.github.fourkings6114.iptv.data.CatchupUrlHelper.buildCatchupUrl(
                                                channel,
                                                source.url,
                                                programme,
                                            )
                                            if (url != null) openCatchup(channel, state.allChannels, entry.title, url)
                                            else Toast.makeText(
                                                this@MainActivity,
                                                trLang(state.settings.language, "بازپخش این برنامه دیگر در دسترس نیست", "This replay is no longer available"),
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    },
                                    onRemoveCatchupQueue = vm::removeCatchupQueueEntry,
                                    initialTab = savedInitialTab,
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
                                    onClearLogoCache = vm::clearLogoCache,
                                    onCheckUpdate = { vm.checkForUpdate(notifyIfNew = true) },
                                    onDownloadUpdate = { upd ->
                                        vm.startApkDownload(upd) { file ->
                                            runOnUiThread { ApkUpdater.launchInstaller(this@MainActivity, file) }
                                        }
                                    },
                                    onCancelDownload = vm::cancelApkDownload,
                                    onInstallUpdate = { vm.installReadyApk() },
                                    onOpenUrl = ::openUrl,
                                    onExportFavorites = { showExportPasswordDialog = true },
                                    onImportFavorites = {
                                        requireParentalPin(trLang(state.settings.language, "بازیابی نسخه پشتیبان", "Restore Backup")) {
                                            importLauncher.launch(arrayOf("application/json", "text/plain"))
                                        }
                                    },
                                    onExportSharedFavorites = { exportSharedFavoritesLauncher.launch("4kings-favorites-shared.json") },
                                    onSetParentalPin = {
                                        if (state.settings.hasParentalPin && !state.parentalUnlocked) {
                                            pinErrorMsg = null
                                            pinUnlockTitle = trLang(state.settings.language, "تغییر رمز PIN", "Change PIN")
                                            pendingUnlockedAction = { showSetPinDialog = true }
                                        } else {
                                            showSetPinDialog = true
                                        }
                                    },
                                    onClearParentalPin = {
                                        if (!state.parentalUnlocked) {
                                            pinErrorMsg = null
                                            pinUnlockTitle = trLang(state.settings.language, "حذف رمز PIN", "Remove PIN")
                                            pendingUnlockedAction = { vm.clearParentalPin() }
                                        } else {
                                            vm.clearParentalPin()
                                        }
                                    },
                                    onLockParentalNow = vm::lockParentalNow,
                                    onSetKidsMode = { enable ->
                                        if (!enable && state.settings.hasParentalPin && !state.parentalUnlocked) {
                                            pinErrorMsg = null
                                            pinUnlockTitle = trLang(state.settings.language, "خروج از حالت کودک", "Exit Kids Mode")
                                            pendingUnlockedAction = { vm.setKidsMode(false) }
                                        } else {
                                            vm.setKidsMode(enable)
                                        }
                                    },
                                    onToggleLockedGroup = { grp ->
                                        requireParentalPin(trLang(state.settings.language, "تغییر قفل دسته", "Change Group Lock")) {
                                            vm.toggleLockedGroup(grp)
                                        }
                                    },
                                    onUnhideAllChannels = vm::unhideAllChannels,
                                    onSetRecordingMaxMinutes = vm::setRecordingMaxMinutes,
                                    onSetRecordingMaxMb = vm::setRecordingMaxMb,
                                    onSetBackgroundUpdateCheck = { enabled ->
                                        if (!enabled) {
                                            pendingUpdateNotificationOptIn = false
                                            vm.setBackgroundUpdateCheck(false)
                                        } else if (io.github.fourkings6114.iptv.data.NotificationPermissionPolicy.shouldRequestUpdateNotificationPermission(
                                                enableRequested = enabled,
                                                sdkInt = Build.VERSION.SDK_INT,
                                                permissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                                                    ContextCompat.checkSelfPermission(
                                                        this@MainActivity,
                                                        Manifest.permission.POST_NOTIFICATIONS,
                                                    ) == PackageManager.PERMISSION_GRANTED,
                                            )
                                        ) {
                                            pendingUpdateNotificationOptIn = true
                                            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            vm.setBackgroundUpdateCheck(true)
                                        }
                                    },
                                    onSetTimeshiftMode = vm::setTimeshiftMode,
                                    onSetTimeshiftMaxMb = vm::setTimeshiftMaxMb,
                                    onSetDvrFolder = vm::setDvrFolder,
                                    onOpenDiagnostics = {
                                        showDiagnosticsSheet = true
                                        if (state.diagnosticReport == null) vm.runNetworkDiagnostics()
                                    },
                                    onOpenProfiles = { showProfileDialog = true },
                                    onOpenWebDav = { showWebDavDialog = true },
                                    onSyncAndroidTv = vm::syncAndroidTvChannels,
                                    onSetDscpVideoPriority = vm::setDscpVideoPriority,
                                    onSetWifiPerfLock = vm::setWifiPerfLock,
                                    onSetPauseBgDuringPlayback = vm::setPauseBgDuringPlayback,
                                    onSetPreferIpv4 = vm::setPreferIpv4,
                                    onSetMaxStreamQuality = vm::setMaxStreamQuality,
                                    onSetSmartMirrorQos = vm::setSmartMirrorQos,
                                    onSetSubtitleSize = vm::setSubtitleSize,
                                    onSetSubtitleStyle = vm::setSubtitleStyle,
                                    onSetAutoFrameRate = vm::setAutoFrameRate,
                                    onSetLibVlcDeinterlace = vm::setLibVlcDeinterlace,
                                    onSetBlockScreenshotsOnPin = vm::setBlockScreenshotsOnPin,
                                    onSetAppLockEnabled = vm::setAppLockEnabled,
                                    onSetAppLockBiometricEnabled = vm::setAppLockBiometricEnabled,
                                    onAddXtreamSource = vm::addXtreamSource,
                                    onOpenVodSource = { src -> vodSource = src },
                                    onSetPreferredAudioLang = vm::setPreferredAudioLang,
                                    onSetPreferredSubtitleLang = vm::setPreferredSubtitleLang,
                                    onSetSubtitleDelayMs = vm::setSubtitleDelayMs,
                                    onAddCustomUrlSource = vm::addCustomUrlSource,
                                    onImportCustomLocalFile = {
                                        importCustomM3uLauncher.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "text/plain", "*/*"))
                                    },
                                    onOpenCustomSource = { src ->
                                        vm.selectPack(src.packId, forceSync = false)
                                        activeTab = 1
                                    },
                                    onDeleteCustomSource = vm::deleteCustomSource,
                                    onRenameCustomSource = { id, newName, xmltv ->
                                        vm.renameCustomSource(id, newName, xmltv)
                                    },
                                    onSetAppFontScale = vm::setAppFontScale,
                                    onSetInlinePlayerEnabled = vm::setInlinePlayerEnabled,
                                    onSetBatterySaver = vm::setBatterySaver,
                                    onSetSmartWeakNetworkMode = vm::setSmartWeakNetworkMode,
                                    onSetMobileDataSaver = vm::setMobileDataSaver,
                                    onSetAutoAudioOnlyOnUltraWeak = vm::setAutoAudioOnlyOnUltraWeak,
                                    openChangelogInitially = openChangelogInSettings,
                                    openUpdateInitially = openUpdateSection,
                                    openUpdateNonce = openUpdateNonce,
                                    openSourcesInitially = openSourcesSection,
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
                            // Dynamically measured so every tab scrolls cleanly clear even at 152% font scale.
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .onSizeChanged { bottomOverlayPx = it.height }
                                    .navigationBarsPadding()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (miniChannel != null) {
                                    MiniPlayerBar(
                                        channel = miniChannel,
                                        nowNext = state.nowNextFor(miniChannel),
                                        onResume = { PlayerActivity.launch(this@MainActivity) },
                                        onDismiss = {
                                            PlaybackSession.clear()
                                            runCatching {
                                                stopService(Intent(this@MainActivity, FloatingPlayerService::class.java))
                                            }
                                        },
                                    )
                                }
                                if (!isTablet) {
                                    FloatingBottomNav(
                                        tabs = phoneTabs,
                                        activeTab = if (activeTab == 2) 1 else activeTab,
                                        hasUpdateBadge = state.hasUpdateBadge,
                                        language = state.settings.language,
                                        onSelect = { idx ->
                                            activeTab = idx
                                            if (idx != 3) savedInitialTab = 0
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // Shared Channel Context Action Sheet (Folders, Pin, DVR REC, Rename, Lock, Hide, Ping, Multi-View, Floating, Cast, VLC)
                    menuChannel?.let { ch ->
                        val ov = state.channelOverrides[ch.key]
                        ChannelActionSheet(
                            channel = ch,
                            displayName = state.displayNameFor(ch),
                            isFavorite = ch.key in state.favorites,
                            isPinned = ch.key in state.pinnedKeys,
                            isLocked = ov?.locked == true,
                            isHidden = ov?.hidden == true,
                            parentalEnabled = state.settings.hasParentalPin,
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
                            onOpenCast = {
                                if (state.isChannelLocked(ch)) {
                                    requireParentalPin(state.displayNameFor(ch)) { castChannel = ch }
                                } else {
                                    castChannel = ch
                                }
                            },
                            onStartRecording = {
                                val doRecord = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        val granted = ContextCompat.checkSelfPermission(
                                            this@MainActivity,
                                            Manifest.permission.POST_NOTIFICATIONS,
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (!granted) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    vm.startLiveRecording(ch, 0)
                                }
                                if (state.isChannelLocked(ch)) {
                                    requireParentalPin(state.displayNameFor(ch), doRecord)
                                } else {
                                    doRecord()
                                }
                            },
                            onRenameChannel = { newName -> vm.renameChannel(ch.key, newName) },
                            onToggleHidden = { vm.toggleHideChannel(ch.key) },
                            onToggleLocked = {
                                if (!state.settings.hasParentalPin) {
                                    showSetPinDialog = true
                                } else {
                                    requireParentalPin(state.displayNameFor(ch)) {
                                        vm.toggleLockChannel(ch.key)
                                    }
                                }
                            },
                            onProbeCompleted = { bestRes -> vm.recordProbeResults(ch.key, mapOf(bestRes.index to bestRes)) },
                            onOpenExternal = { openExternalPlayer(ch) },
                        )
                    }

                    // v0.6.6+ app-lock gate: PIN (and optional biometrics) on launch.
                    // Dismissing the pad never unlocks; only a correct PIN/biometric does.
                    vodSource?.let { vodSrc ->
                        Box(
                            modifier = Modifier.fillMaxSize().background(palette.bg),
                        ) {
                            VodLibraryScreen(
                                sourceName = vodSrc.name,
                                packId = vodSrc.packId,
                                loadCatalog = { vm.loadXtreamCatalog(vodSrc) },
                                loadEpisodes = { seriesId -> vm.loadXtreamEpisodes(vodSrc, seriesId) },
                                onBack = { vodSource = null },
                                onPlay = { channel ->
                                    launchPlayerNow(channel, listOf(channel), catchupUrl = null, catchupTitle = null)
                                },
                            )
                        }
                    }

                    val appLockGateVisible = state.settings.appLockEnabled &&
                        state.settings.hasParentalPin && !appUnlocked
                    if (appLockGateVisible) {
                        val biometricReady = remember(state.settings.appLockBiometricEnabled) {
                            state.settings.appLockBiometricEnabled && isBiometricAvailable()
                        }
                        Box(
                            modifier = Modifier.fillMaxSize().background(palette.bg),
                        )
                        PinLockDialog(
                            secureWindow = state.settings.blockScreenshotsOnPin,
                            title = trLang(state.settings.language, "قفل اپ", "App Lock"),
                            subtitle = trLang(
                                state.settings.language,
                                "برای ورود به برنامه رمز والدین را وارد کنید",
                                "Enter the parental PIN to open the app",
                            ),
                            errorMessage = pinErrorMsg,
                            onDismiss = { /* Stay locked: dismissing the pad must not unlock the app. */ },
                            onSubmitPin = { pin ->
                                val ok = vm.verifyParentalPin(pin)
                                if (ok) {
                                    appUnlocked = true
                                    pinErrorMsg = null
                                    true
                                } else {
                                    pinErrorMsg = trLang(state.settings.language, "رمز اشتباه است", "Incorrect PIN")
                                    false
                                }
                            },
                            onBiometric = if (biometricReady) {
                                {
                                    showBiometricPrompt(
                                        trLang(state.settings.language, "انصراف", "Cancel"),
                                    ) { appUnlocked = true }
                                }
                            } else {
                                null
                            },
                        )
                    }

                    if (showExportPasswordDialog) {
                        BackupPasswordDialog(
                            title = trLang(state.settings.language, "خروجی بکاپ", "Export Backup"),
                            subtitle = trLang(
                                state.settings.language,
                                "برای رمزنگاری فایل بکاپ پسورد بگذارید؛ خالی گذاشتن یعنی فایل سادهٔ معمولی.",
                                "Set a password to encrypt the backup file; leave empty for a plain backup.",
                            ),
                            confirmLabel = trLang(state.settings.language, "انتخاب مقصد ذخیره", "Choose Save Location"),
                            allowEmpty = true,
                            onDismiss = { showExportPasswordDialog = false },
                            onConfirm = { pwd ->
                                pendingExportPassword = pwd.ifBlank { null }
                                showExportPasswordDialog = false
                                exportLauncher.launch("4kings-tv-library-backup-v6.json")
                            },
                        )
                    }
                    if (showImportPasswordDialog) {
                        BackupPasswordDialog(
                            title = trLang(state.settings.language, "بکاپ رمزنگاری‌شده", "Encrypted Backup"),
                            subtitle = trLang(
                                state.settings.language,
                                "این فایل رمزنگاری‌شده است؛ پسورد بکاپ را وارد کنید.",
                                "This file is encrypted; enter the backup password.",
                            ),
                            confirmLabel = trLang(state.settings.language, "بازگردانی", "Restore"),
                            allowEmpty = false,
                            onDismiss = {
                                showImportPasswordDialog = false
                                pendingImportRaw = null
                            },
                            onConfirm = { pwd ->
                                val encryptedRaw = pendingImportRaw
                                showImportPasswordDialog = false
                                pendingImportRaw = null
                                if (!encryptedRaw.isNullOrBlank()) {
                                    scope.launch {
                                        val lang = state.settings.language
                                        runCatching {
                                            val plain = withContext(Dispatchers.IO) {
                                                BackupCrypto.decrypt(encryptedRaw, pwd)
                                            }
                                            vm.importFavoritesJson(plain)
                                        }.onFailure {
                                            Toast.makeText(
                                                this@MainActivity,
                                                trLang(lang, "پسورد بکاپ اشتباه است یا فایل خراب است.", "Wrong backup password or corrupted file."),
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                    }
                                }
                            },
                        )
                    }

                    if (showSetPinDialog) {
                        val lang = state.settings.language
                        PinLockDialog(
                            secureWindow = state.settings.blockScreenshotsOnPin,
                            title = trLang(lang, "تنظیم رمز ۴ رقمی والدین", "Set 4-Digit Parental PIN"),
                            subtitle = trLang(lang, "برای قفل شبکه‌ها، پوشه‌ها و دسته‌ها", "Protects locked channels, folders & groups"),
                            confirmMode = true,
                            onDismiss = { showSetPinDialog = false },
                            onSubmitPin = { pin ->
                                vm.setParentalPin(pin)
                                showSetPinDialog = false
                                true
                            },
                        )
                    }

                    val pendingUnlock = pendingUnlockedAction
                    if (pendingUnlock != null) {
                        val lang = state.settings.language
                        PinLockDialog(
                            secureWindow = state.settings.blockScreenshotsOnPin,
                            title = trLang(lang, "ورود رمز والدین", "Enter Parental PIN"),
                            subtitle = pinUnlockTitle,
                            confirmMode = false,
                            errorMessage = pinErrorMsg,
                            onDismiss = {
                                pendingUnlockedAction = null
                                pinUnlockTitle = null
                                pinErrorMsg = null
                            },
                            onSubmitPin = { pin ->
                                val ok = vm.verifyParentalPin(pin)
                                if (ok) {
                                    val act = pendingUnlock
                                    pendingUnlockedAction = null
                                    pinUnlockTitle = null
                                    pinErrorMsg = null
                                    act()
                                    true
                                } else {
                                    pinErrorMsg = trLang(lang, "رمز اشتباه است", "Incorrect PIN")
                                    false
                                }
                            },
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

                    if (showDiagnosticsSheet) {
                        io.github.fourkings6114.iptv.ui.components.DiagnosticsSheet(
                            report = state.diagnosticReport,
                            isRunning = state.diagnosticsRunning,
                            hostQos = state.hostQos,
                            onRunProbe = vm::runNetworkDiagnostics,
                            onCopySafeReport = {
                                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                if (clipboard != null) {
                                    val safeReport = SafeDiagnosticsFormatter.format(
                                        state.diagnosticReport,
                                        state.hostQos,
                                    )
                                    clipboard.setPrimaryClip(
                                        ClipData.newPlainText("Sanitized network diagnostics", safeReport),
                                    )
                                    Toast.makeText(
                                        this@MainActivity,
                                        trLang(state.settings.language, "گزارش امن در کلیپ‌بورد کپی شد", "Sanitized report copied"),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                            onClearQos = vm::clearHostQos,
                            onDismiss = { showDiagnosticsSheet = false },
                        )
                    }

                    if (showProfileDialog) {
                        io.github.fourkings6114.iptv.ui.components.ProfilePickerDialog(
                            profiles = state.profiles,
                            activeProfileId = state.settings.activeProfileId,
                            onSelect = { target ->
                                showProfileDialog = false
                                val leavingKids = state.settings.kidsMode && !target.isKids
                                if (leavingKids && state.settings.hasParentalPin && !state.parentalUnlocked) {
                                    pinErrorMsg = null
                                    pinUnlockTitle = trLang(state.settings.language, "تغییر از پروفایل کودک", "Switch from Kids Profile")
                                    pendingUnlockedAction = { vm.switchProfile(target) }
                                } else {
                                    vm.switchProfile(target)
                                }
                            },
                            onCreate = { name, colorHex, isKids, packId ->
                                vm.createProfile(name, colorHex, isKids, packId)
                            },
                            onDelete = vm::deleteProfile,
                            onDismiss = { showProfileDialog = false },
                        )
                    }

                    if (showWebDavDialog) {
                        io.github.fourkings6114.iptv.ui.components.WebDavSyncDialog(
                            initialUrl = state.settings.webdavUrl,
                            initialUser = state.settings.webdavUser,
                            initialPass = state.settings.webdavPass,
                            isBusy = state.webdavBusy,
                            onSave = vm::saveWebDavSettings,
                            onUpload = vm::uploadBackupToWebDav,
                            onDownload = { u, user, pass ->
                                requireParentalPin(trLang(state.settings.language, "بازیابی بکاپ WebDAV", "Restore WebDAV Backup")) {
                                    vm.downloadBackupFromWebDav(u, user, pass)
                                }
                            },
                            onClearCredentials = vm::clearWebDavSettings,
                            onDismiss = { showWebDavDialog = false },
                        )
                    }

                    pendingLocalM3u?.let { pending ->
                        LocalM3uNameDialog(
                            fileName = pending.fileName,
                            suggestedName = pending.suggestedName,
                            channelCountHint = pending.channelCountHint,
                            onDismiss = { pendingLocalM3u = null },
                            onConfirm = { customName, xmltvUrl ->
                                pendingLocalM3u = null
                                vm.importCustomLocalSource(customName, pending.rawText, xmltvUrl)
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.setAppForeground(true)
    }

    override fun onStop() {
        vm.setAppForeground(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        vm.refreshUserData()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleReminderIntent(intent)
    }

    private fun openRecordingExternal(rec: RecordingEntry, share: Boolean) {
        val rawStr = rec.contentUri.ifBlank { rec.filePath }
        val raw = rawStr.toUri()
        val safeUri = if (raw.scheme == "content") {
            raw
        } else {
            val f = File(rec.filePath.ifBlank { raw.path ?: rawStr })
            if (!f.exists()) {
                val msg = trLang(vm.state.value.settings.language, "فایل ضبط‌شده پیدا نشد", "Recording file not found")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                return
            }
            FileProvider.getUriForFile(this, "${packageName}.fileprovider", f)
        }
        val intent = if (share) {
            Intent(Intent.ACTION_SEND).apply {
                type = "video/mp2t"
                putExtra(Intent.EXTRA_STREAM, safeUri)
                putExtra(Intent.EXTRA_SUBJECT, rec.title.ifBlank { rec.channelName })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(safeUri, "video/mp2t")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        runCatching {
            startActivity(Intent.createChooser(intent, rec.title.ifBlank { rec.channelName }))
        }.onFailure {
            val msg = trLang(vm.state.value.settings.language, "اپلیکیشن پخش‌کننده ویدیو پیدا نشد", "No video player found")
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleReminderIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(io.github.fourkings6114.iptv.catchup.CatchupQueueScheduler.EXTRA_OPEN_QUEUE, false)) {
            pendingOpenCatchupQueue.value = true
            return
        }
        if (intent.getBooleanExtra(SyncWorker.EXTRA_OPEN_SETTINGS_UPDATE, false)) {
            pendingOpenSettingsUpdate.value = true
            return
        }
        // Support Android TV Home Screen & Live Channels deep-links: fourkingstv://play?key=...&pack=...
        val data = intent.data
        if (data != null && data.scheme == "fourkingstv" && data.host == "play") {
            val dlKey = data.getQueryParameter("key").orEmpty()
            val dlPack = data.getQueryParameter("pack").orEmpty()
            if (dlPack.isNotBlank() && dlPack != vm.state.value.activePack.id) {
                vm.selectPack(dlPack)
            }
            if (dlKey.isNotBlank()) {
                pendingDeepLinkChannelKey.value = dlKey
                return
            }
        }
        val chKey = intent.getStringExtra(ReminderScheduler.EXTRA_CHANNEL_KEY) ?: return
        if (chKey.isBlank()) return
        val packId = intent.getStringExtra(ReminderScheduler.EXTRA_PACK_ID)
        if (!packId.isNullOrBlank() && packId != vm.state.value.activePack.id) {
            vm.selectPack(packId)
        }
        pendingDeepLinkChannelKey.value = chKey
    }
}

@Composable
private fun FloatingBottomNav(
    tabs: List<NavTab>,
    activeTab: Int,
    hasUpdateBadge: Boolean,
    language: AppLanguage,
    onSelect: (Int) -> Unit,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(shape)
            .background(Color(0xF506080D))
            .border(0.75.dp, palette.strokeStrong, shape)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        tabs.forEach { tab ->
            val selected = activeTab == tab.index
            Column(
                modifier = Modifier
                    .weight(1f)
                    .tvFocusRing(RoundedCornerShape(16.dp))
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (selected) palette.accent.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { onSelect(tab.index) }
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = null,
                        tint = if (selected) palette.accent else palette.textMuted,
                        modifier = Modifier.size(20.dp),
                    )
                    if (tab.index == 4 && hasUpdateBadge) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .align(Alignment.TopEnd)
                                .clip(CircleShape)
                                .background(palette.liveRed),
                        )
                    }
                }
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
