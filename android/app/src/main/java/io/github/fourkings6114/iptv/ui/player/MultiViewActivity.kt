package io.github.fourkings6114.iptv.ui.player

import io.github.fourkings6114.iptv.ui.i18n.groupTitle
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.speech.RecognizerIntent
import android.app.Activity
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import io.github.fourkings6114.iptv.data.ChannelSearch
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.PlaybackAttempt
import io.github.fourkings6114.iptv.data.PlaybackProtocolSupport
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.ChannelLogo
import io.github.fourkings6114.iptv.ui.components.tvFocusRing
import io.github.fourkings6114.iptv.ui.components.LivePulseDot
import io.github.fourkings6114.iptv.ui.components.QualityBadge
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.i18n.trLang
import io.github.fourkings6114.iptv.ui.theme.FourKingsTheme
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope

private data class SlotUiState(
    val channel: Channel? = null,
    val buffering: Boolean = false,
    val errorTag: String? = null,
)

@OptIn(UnstableApi::class)
class MultiViewActivity : ComponentActivity() {
    private lateinit var app: FourKingsApp
    private val players = arrayOfNulls<ExoPlayer>(4)
    private val attempts = Array<List<PlaybackAttempt>>(4) { emptyList() }
    private val attemptIdx = IntArray(4) { 0 }
    private val resumeSlots = BooleanArray(4)
    private var activityStarted = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkCallbackHandler: Handler? = null
    private var playbackCapSettingsJob: Job? = null

    private val allChannelsState = MutableStateFlow<List<Channel>>(emptyList())
    private val slotsState = MutableStateFlow(List(4) { SlotUiState() })
    private val layoutCountState = MutableStateFlow(2)
    private val activeAudioSlotState = MutableStateFlow(0)
    private val muteAllState = MutableStateFlow(false)
    private var maxLayoutCount = 4

    private fun syncKeepScreenOn() {
        val anyActive = players.any { p ->
            p != null && (p.isPlaying || p.playbackState == Player.STATE_BUFFERING)
        }
        if (anyActive) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        FloatingPlayerService.stop(this)
        hideSystemBars()

        app = application as FourKingsApp
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val appHeapMiB = (Runtime.getRuntime().maxMemory() / (1024L * 1024L))
            .coerceIn(64L, Int.MAX_VALUE.toLong())
            .toInt()
        val lowRamDevice = activityManager?.isLowRamDevice == true ||
            (activityManager?.memoryClass ?: appHeapMiB) < 256 || appHeapMiB < 192
        maxLayoutCount = PlaybackResourcePolicy.maxMultiViewTiles(appHeapMiB, lowRamDevice)
        val requestedLayout = intent.getIntExtra(EXTRA_LAYOUT, app.prefs.current.multiViewLayout)
            .let { if (it == 4) 4 else 2 }
        layoutCountState.value = if (requestedLayout <= maxLayoutCount) requestedLayout else 2
        if (requestedLayout > maxLayoutCount) {
            Toast.makeText(
                this,
                trLang(app.prefs.current.language, "برای حفظ پایداری این گوشی، حالت دوصفحه‌ای فعال شد", "Two-view mode is enabled to protect this phone's memory"),
                Toast.LENGTH_LONG,
            ).show()
        }

        val seedKey = intent.getStringExtra(EXTRA_SEED_KEY)
        lifecycleScope.launch {
            val settings = app.prefs.current
            val packId = settings.activePackId
            // A playback queue may be a search result or a handful of previous slots.
            // Slot history must never become the catalog for the next picker.
            val rawChannels = app.repository.loadCachedChannels(packId).ifEmpty {
                PlaybackSession.state.value.queue.filter { it.packId == packId }
            }
            val channels = if (settings.parentalEnabled && !PlaybackSession.parentalUnlocked.value) {
                val overrides = app.repository.getChannelOverridesMap()
                val folders = app.repository.getFolders()
                val folderMap = app.repository.getFolderChannelMap()
                rawChannels.filter { ch ->
                    !io.github.fourkings6114.iptv.data.ParentalLock.isChannelLocked(
                        ch, settings, overrides[ch.key], folders, folderMap
                    )
                }
            } else {
                rawChannels
            }
            val visibilityOverrides = app.repository.getChannelOverridesMap()
            val visibleChannels = channels.filter { ch ->
                visibilityOverrides[ch.key]?.hidden != true && ch.group !in settings.hiddenGroups &&
                    (!settings.kidsMode || PlaybackSession.parentalUnlocked.value ||
                        io.github.fourkings6114.iptv.data.ParentalLock.isChannelKidsFriendly(ch))
            }
            allChannelsState.value = visibleChannels
            val byKey = visibleChannels.associateBy { it.key }

            // Restore only this Activity instance (e.g. configuration recreation), never a new visit.
            val initialKeys = MultiViewSelectionPolicy.initialKeys(
                savedInstanceState?.getStringArrayList("multiview_session_keys"), seedKey)
            initialKeys.take(maxLayoutCount).forEachIndexed { idx, key ->
                byKey[key]?.let { assignChannel(idx, it, persist = false) }
            }
            persistSlots()
        }

        setContent {
            val settings by app.prefs.settings.collectAsState()
            val allChannels by allChannelsState.collectAsState()
            val slots by slotsState.collectAsState()
            val layoutCount by layoutCountState.collectAsState()
            val activeAudioSlot by activeAudioSlotState.collectAsState()
            val muteAll by muteAllState.collectAsState()
            val session by PlaybackSession.state.collectAsState()

            FourKingsTheme(
                language = settings.language,
                accent = settings.accent,
                appFontScale = settings.appFontScale,
                reducedMotion = settings.batterySaver,
            ) {
                MultiViewRoot(
                    layoutCount = layoutCount,
                    slots = slots,
                    players = players,
                    activeAudioSlot = activeAudioSlot,
                    muteAll = muteAll,
                    allChannels = allChannels,
                    nowNextMap = session.nowNext,
                    onBack = { finish() },
                    onSetLayout = { count ->
                        if (count > maxLayoutCount) {
                            Toast.makeText(
                                this@MultiViewActivity,
                                trLang(app.prefs.current.language, "این گوشی برای پخش پایدار حداکثر دو تصویر هم‌زمان را پشتیبانی می‌کند", "This phone is capped at two simultaneous videos for stable playback"),
                                Toast.LENGTH_LONG,
                            ).show()
                            return@MultiViewRoot
                        }
                        layoutCountState.value = count
                        app.prefs.update { it.copy(multiViewLayout = count) }
                        if (count == 2) {
                            releaseSlotPlayer(2)
                            releaseSlotPlayer(3)
                            if (activeAudioSlotState.value >= 2) {
                                activeAudioSlotState.value = 0
                                applyAudioFocus()
                            }
                        } else {
                            // Re-start slots 2 & 3 if they already hold channels
                            slotsState.value.getOrNull(2)?.channel?.let { startSlot(2, it) }
                            slotsState.value.getOrNull(3)?.channel?.let { startSlot(3, it) }
                        }
                    },
                    onToggleMuteAll = {
                        muteAllState.value = !muteAllState.value
                        applyAudioFocus()
                    },
                    onSwapFirstTwo = { swapSlots(0, 1) },
                    onToggleOrientation = { toggleOrientation() },
                    onFocusSlot = { idx ->
                        activeAudioSlotState.value = idx
                        muteAllState.value = false
                        applyAudioFocus()
                    },
                    onAssignChannel = { idx, ch -> assignChannel(idx, ch, persist = true) },
                    onClearSlot = { idx -> clearSlot(idx) },
                    onRetrySlot = { idx ->
                        slotsState.value.getOrNull(idx)?.channel?.let { startSlot(idx, it) }
                    },
                    onExpandSlot = { idx ->
                        val ch = slotsState.value.getOrNull(idx)?.channel ?: return@MultiViewRoot
                        PlaybackSession.open(
                            packId = settings.activePackId,
                            epgPath = session.epgPath,
                            queue = allChannels.ifEmpty { listOf(ch) },
                            channel = ch,
                            nowNext = session.nowNext,
                        )
                        PlayerActivity.launch(this@MultiViewActivity)
                        finish()
                    },
                )
            }
        }
    }

    private var streamGuardHandle: io.github.fourkings6114.iptv.data.StreamingTrafficGuard.SessionHandle? = null

    override fun onStop() {
        activityStarted = false
        playbackCapSettingsJob?.cancel()
        playbackCapSettingsJob = null
        unregisterNetworkCapCallback()
        super.onStop()
        if (!isChangingConfigurations) {
            for (i in players.indices) {
                val player = players[i]
                resumeSlots[i] = PlaybackLifecyclePolicy.onStop(
                    finishing = isFinishing, changingConfiguration = false,
                    floatingHandoff = false, backgroundAudio = false,
                    wantedPlayback = player?.playWhenReady == true,
                ).resumeOnStart
                player?.pause()
            }
            streamGuardHandle?.release()
            streamGuardHandle = null
        }
    }

    override fun onStart() {
        super.onStart()
        activityStarted = true
        if (streamGuardHandle == null) {
            streamGuardHandle = app.acquireStreamGuard()
        }
        registerNetworkCapCallback()
        playbackCapSettingsJob?.cancel()
        playbackCapSettingsJob = lifecycleScope.launch {
            app.prefs.settings.collect { reapplyCurrentPlaybackCaps() }
        }
        reapplyCurrentPlaybackCaps()
        val limit = layoutCountState.value
        for (i in 0 until limit) {
            if (resumeSlots[i] && slotsState.value[i].channel != null) {
                if (players[i]?.playerError != null) playAttempt(i) else players[i]?.play()
            }
            resumeSlots[i] = false
        }
    }

    private fun reapplyCurrentPlaybackCaps() {
        if (!::app.isInitialized || isFinishing || isDestroyed) return
        val cap = ExoPlayerFactory.effectivePlaybackQualityCap(this, app, capForMultiTile = true)
        players.forEach { player ->
            if (player != null) {
                ExoPlayerFactory.applyWeakNetCap(
                    player = player,
                    userCap = cap,
                    level = io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL,
                )
            }
        }
    }

    private fun registerNetworkCapCallback() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val handler = Handler(Looper.getMainLooper())
        val cb = object : ConnectivityManager.NetworkCallback() {
            private fun scheduleReapply() {
                handler.post {
                    if (activityStarted && !isFinishing && !isDestroyed) reapplyCurrentPlaybackCaps()
                }
            }
            override fun onAvailable(network: Network) = scheduleReapply()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = scheduleReapply()
            override fun onLost(network: Network) = scheduleReapply()
        }
        networkCallback = cb
        networkCallbackHandler = handler
        runCatching { cm.registerDefaultNetworkCallback(cb) }.onFailure {
            networkCallback = null
            networkCallbackHandler?.removeCallbacksAndMessages(null)
            networkCallbackHandler = null
        }
    }

    private fun unregisterNetworkCapCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) runCatching { cm.unregisterNetworkCallback(cb) }
        networkCallbackHandler?.removeCallbacksAndMessages(null)
        networkCallbackHandler = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList("multiview_session_keys",
            ArrayList(slotsState.value.map { it.channel?.key.orEmpty() }))
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        playbackCapSettingsJob?.cancel()
        playbackCapSettingsJob = null
        unregisterNetworkCapCallback()
        streamGuardHandle?.release()
        streamGuardHandle = null
        for (i in players.indices) releaseSlotPlayer(i)
        super.onDestroy()
    }

    private fun ensurePlayer(idx: Int): ExoPlayer {
        players[idx]?.let { return it }
        val p = ExoPlayerFactory.buildPlayer(
            this,
            app,
            lightweight = true,
            handleAudioFocus = false,
            capForMultiTile = true,
        ).apply {
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    updateSlot(idx) {
                        it.copy(
                            buffering = state == Player.STATE_BUFFERING,
                            errorTag = if (state == Player.STATE_READY) null else it.errorTag,
                        )
                    }
                    syncKeepScreenOn()
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    syncKeepScreenOn()
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (activityStarted && !isFinishing && !isDestroyed &&
                        players[idx]?.playWhenReady == true && app.prefs.current.autoFailover &&
                        attemptIdx[idx] + 1 < attempts[idx].size) {
                        attemptIdx[idx]++
                        playAttempt(idx)
                    } else {
                        val code = ExoPlayerFactory.extractHttpStatusCode(error)
                        updateSlot(idx) {
                            it.copy(
                                buffering = false,
                                errorTag = trLang(app.prefs.current.language, "پخش در دسترس نیست", "Playback unavailable"),
                            )
                        }
                    }
                }
            })
        }
        players[idx] = p
        return p
    }

    private fun assignChannel(idx: Int, ch: Channel, persist: Boolean) {
        updateSlot(idx) { SlotUiState(channel = ch, buffering = true, errorTag = null) }
        if (idx < layoutCountState.value) {
            startSlot(idx, ch)
        }
        if (persist) persistSlots()
    }

    private fun startSlot(idx: Int, ch: Channel) {
        val list = ArrayList<PlaybackAttempt>()
        for (src in ch.sources) list.addAll(StreamUrlHelper.buildAttempts(src))
        attempts[idx] = list
        attemptIdx[idx] = 0
        playAttempt(idx)
        applyAudioFocus()
    }

    private fun playAttempt(idx: Int) {
        val attempt = attempts[idx].getOrNull(attemptIdx[idx]) ?: return
        val unsupportedScheme = PlaybackProtocolSupport.unsupportedInternalScheme(attempt.url)
        if (unsupportedScheme != null) {
            players[idx]?.let { player ->
                player.stop()
                player.clearMediaItems()
            }
            updateSlot(idx) {
                it.copy(
                    buffering = false,
                    errorTag = trLang(
                        app.prefs.current.language,
                        "پروتکل $unsupportedScheme در پخش داخلی پشتیبانی نمی‌شود؛ از پخش‌کنندهٔ خارجی استفاده کنید.",
                        "The built-in player does not support $unsupportedScheme; use an external player.",
                    ),
                )
            }
            syncKeepScreenOn()
            return
        }
        val p = ensurePlayer(idx)
        updateSlot(idx) { it.copy(buffering = true, errorTag = null) }
        p.stop()
        p.clearMediaItems()
        p.setMediaSource(ExoPlayerFactory.createMediaSource(app, attempt))
        p.prepare()
        p.playWhenReady = true
    }

    private fun clearSlot(idx: Int) {
        releaseSlotPlayer(idx)
        updateSlot(idx) { SlotUiState() }
        persistSlots()
    }

    private fun swapSlots(a: Int, b: Int) {
        val chA = slotsState.value[a].channel
        val chB = slotsState.value[b].channel
        if (chA == null && chB == null) return
        if (chB != null) assignChannel(a, chB, persist = false) else clearSlot(a)
        if (chA != null) assignChannel(b, chA, persist = false) else clearSlot(b)
        persistSlots()
    }

    private fun releaseSlotPlayer(idx: Int) {
        players[idx]?.release()
        players[idx] = null
        attempts[idx] = emptyList()
        attemptIdx[idx] = 0
    }

    private fun applyAudioFocus() {
        val mutedAll = muteAllState.value
        val active = activeAudioSlotState.value
        for (i in players.indices) {
            players[i]?.volume = if (!mutedAll && i == active) 1f else 0f
        }
    }

    private fun updateSlot(idx: Int, transform: (SlotUiState) -> SlotUiState) {
        slotsState.update { list ->
            list.mapIndexed { i, s -> if (i == idx) transform(s) else s }
        }
    }

    private fun persistSlots() {
        // Slot selection belongs to this Activity only, never the next MultiView visit.
        app.prefs.update { it.copy(multiViewKeys = emptyList(), multiViewLayout = layoutCountState.value) }
    }

    private fun toggleOrientation() {
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (isLand) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val ctrl = WindowInsetsControllerCompat(window, window.decorView)
        ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctrl.hide(WindowInsetsCompat.Type.systemBars())
    }

    companion object {
        private const val EXTRA_SEED_KEY = "seed_channel_key"
        private const val EXTRA_LAYOUT = "layout_count"

        fun launch(context: Context, seedChannelKey: String? = null, layoutCount: Int? = null) {
            val intent = Intent(context, MultiViewActivity::class.java).apply {
                if (!seedChannelKey.isNullOrBlank()) putExtra(EXTRA_SEED_KEY, seedChannelKey)
                if (layoutCount != null) putExtra(EXTRA_LAYOUT, layoutCount)
            }
            context.startActivity(intent)
        }
    }
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MultiViewRoot(
    layoutCount: Int,
    slots: List<SlotUiState>,
    players: Array<ExoPlayer?>,
    activeAudioSlot: Int,
    muteAll: Boolean,
    allChannels: List<Channel>,
    nowNextMap: Map<String, io.github.fourkings6114.iptv.data.NowNext>,
    onBack: () -> Unit,
    onSetLayout: (Int) -> Unit,
    onToggleMuteAll: () -> Unit,
    onSwapFirstTwo: () -> Unit,
    onToggleOrientation: () -> Unit,
    onFocusSlot: (Int) -> Unit,
    onAssignChannel: (Int, Channel) -> Unit,
    onClearSlot: (Int) -> Unit,
    onRetrySlot: (Int) -> Unit,
    onExpandSlot: (Int) -> Unit,
) {
    val palette = LocalOledPalette.current
    val lang = io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var pickingForSlot by remember { mutableIntStateOf(-1) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .safeDrawingPadding(),
    ) {
        // Sleek compact top toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xF0080C15))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Text(
                text = tr("چندشبکه‌ای", "Multi-View"),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            // 2× / 4× Toggle
            LayoutChip("2×", selected = layoutCount == 2) { onSetLayout(2) }
            LayoutChip("4×", selected = layoutCount == 4) { onSetLayout(4) }
            IconButton(onClick = onSwapFirstTwo, modifier = Modifier.size(34.dp)) {
                Icon(AppIcons.Swap, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onToggleMuteAll, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = if (muteAll) AppIcons.VolumeOff else AppIcons.Volume,
                    contentDescription = null,
                    tint = if (muteAll) palette.rose else palette.accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onToggleOrientation, modifier = Modifier.size(34.dp)) {
                Icon(AppIcons.Rotate, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }

        // Video Grid
        Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(4.dp)) {
            if (layoutCount == 2) {
                if (isLandscape) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0..1) {
                            MultiViewTile(
                                index = i,
                                slot = slots[i],
                                player = players[i],
                                isAudioFocused = !muteAll && activeAudioSlot == i,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                onFocus = { onFocusSlot(i) },
                                onPick = { pickingForSlot = i },
                                onRetry = { onRetrySlot(i) },
                                onExpand = { onExpandSlot(i) },
                                onClear = { onClearSlot(i) },
                            )
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0..1) {
                            MultiViewTile(
                                index = i,
                                slot = slots[i],
                                player = players[i],
                                isAudioFocused = !muteAll && activeAudioSlot == i,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                onFocus = { onFocusSlot(i) },
                                onPick = { pickingForSlot = i },
                                onRetry = { onRetrySlot(i) },
                                onExpand = { onExpandSlot(i) },
                                onClear = { onClearSlot(i) },
                            )
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (row in 0..1) {
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (col in 0..1) {
                                val idx = row * 2 + col
                                MultiViewTile(
                                    index = idx,
                                    slot = slots[idx],
                                    player = players[idx],
                                    isAudioFocused = !muteAll && activeAudioSlot == idx,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    onFocus = { onFocusSlot(idx) },
                                    onPick = { pickingForSlot = idx },
                                    onRetry = { onRetrySlot(idx) },
                                    onExpand = { onExpandSlot(idx) },
                                    onClear = { onClearSlot(idx) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (pickingForSlot in 0..3) {
        var q by remember(pickingForSlot) { mutableStateOf("") }
        val context = LocalContext.current
        val searchScope = rememberCoroutineScope()
        val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val results = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).orEmpty()
                searchScope.launch {
                    val spoken = withContext(Dispatchers.Default) { ChannelSearch.bestSpeechResult(results, allChannels) }
                    if (spoken.isNotBlank()) q = spoken
                }
            }
        }
        val filtered by produceState(initialValue = emptyList<Channel>(), allChannels, q) {
            value = withContext(Dispatchers.Default) {
                val search = ChannelSearch.prepare(q)
                allChannels.filter { coroutineContext.ensureActive(); search.matches(it) }
            }
        }
        ModalBottomSheet(
            onDismissRequest = { pickingForSlot = -1 },
            containerColor = palette.bgElevated,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(480.dp)
                    .padding(horizontal = 16.dp),
            ) {
                Text(
                    text = "${tr("انتخاب شبکه برای صفحه", "Pick Channel for Slot")} #${pickingForSlot + 1}",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(palette.card)
                        .border(0.7.dp, palette.stroke, RoundedCornerShape(11.dp))
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Search, null, tint = palette.textMuted, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (q.isEmpty()) {
                            Text(tr("جستجوی شبکه...", "Search channel..."), style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                        }
                        BasicTextField(
                            value = q,
                            onValueChange = { q = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                            cursorBrush = SolidColor(palette.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    IconButton(onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, io.github.fourkings6114.iptv.data.VoiceSearchConfig.LANGUAGE)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, io.github.fourkings6114.iptv.data.VoiceSearchConfig.LANGUAGE)
                            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, io.github.fourkings6114.iptv.data.VoiceSearchConfig.MAX_RESULTS)
                        }
                        runCatching { voiceLauncher.launch(intent) }.onFailure {
                            Toast.makeText(context, io.github.fourkings6114.iptv.ui.i18n.trLang(lang, "جستجوی صوتی در دسترس نیست؛ نام را تایپ کنید", "Voice search unavailable; type a name"), Toast.LENGTH_LONG).show()
                        }
                    }) {
                        Icon(io.github.fourkings6114.iptv.ui.components.AppIcons.Mic,
                            contentDescription = tr("جستجوی صوتی", "Voice search"), tint = palette.accent)
                    }
                    if (q.isNotEmpty()) {
                        IconButton(onClick = { q = "" }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Filled.Close, null, tint = palette.textMuted, modifier = Modifier.size(15.dp))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(filtered, key = { "mv_${it.key}" }) { ch ->
                        val nn = ch.epgLookupKeys().firstNotNullOfOrNull { nowNextMap[it] }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.card)
                                .clickable {
                                    onAssignChannel(pickingForSlot, ch)
                                    pickingForSlot = -1
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ChannelLogo(ch.cleanName, ch.logoUrl, size = 34.dp, cornerRadius = 8.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(ch.cleanName, style = MaterialTheme.typography.titleSmall, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = nn?.now?.title ?: groupTitle(ch.group),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            QualityBadge(ch.quality)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun MultiViewTile(
    index: Int,
    slot: SlotUiState,
    player: ExoPlayer?,
    isAudioFocused: Boolean,
    modifier: Modifier,
    onFocus: () -> Unit,
    onPick: () -> Unit,
    onRetry: () -> Unit,
    onExpand: () -> Unit,
    onClear: () -> Unit,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(12.dp)
    val ch = slot.channel

    Box(
        modifier = modifier
            .tvFocusRing(shape, scaleOnFocus = 1.015f)
            .clip(shape)
            .background(Color(0xFF0A0E17))
            .border(
                width = if (isAudioFocused && ch != null) 1.8.dp else 0.75.dp,
                color = if (isAudioFocused && ch != null) palette.accent else palette.stroke,
                shape = shape,
            )
            .clickable {
                if (ch == null) onPick() else onFocus()
            },
    ) {
        if (ch == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(palette.accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Add, null, tint = palette.accent, modifier = Modifier.size(22.dp))
                }
                Text(
                    text = "${tr("افزودن شبکه", "Add Channel")} #${index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                )
            }
        } else {
            if (player != null) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            this.player = player
                        }
                    },
                    update = { view ->
                        if (view.player !== player) view.player = player
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (slot.buffering && slot.errorTag == null) {
                CircularProgressIndicator(
                    color = palette.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.align(Alignment.Center).size(28.dp),
                )
            }

            if (slot.errorTag != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xCC0D111C))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(slot.errorTag, style = MaterialTheme.typography.labelSmall, color = palette.rose)
                    IconButton(onClick = onRetry, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Refresh, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Bottom subtle info & quick actions bar
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDC000000))))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LivePulseDot(if (isAudioFocused) palette.accent else palette.textMuted, 5.dp)
                Icon(
                    imageVector = if (isAudioFocused) AppIcons.Volume else AppIcons.VolumeOff,
                    contentDescription = null,
                    tint = if (isAudioFocused) palette.accent else Color.White.copy(alpha = 0.45f),
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = ch.cleanName,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TileIconBtn(AppIcons.Swap, onPick)
                TileIconBtn(AppIcons.Expand, onExpand)
                TileIconBtn(Icons.Filled.Close, onClear)
            }
        }
    }
}

@Composable
private fun TileIconBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.14f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(13.dp))
    }
}

@Composable
private fun LayoutChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalOledPalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) palette.accent else Color.White.copy(alpha = 0.10f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) Color(0xFF04101B) else Color.White,
            fontWeight = FontWeight.Bold,
        )
    }
}
