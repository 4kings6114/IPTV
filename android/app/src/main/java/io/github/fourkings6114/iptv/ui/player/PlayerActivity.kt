package io.github.fourkings6114.iptv.ui.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon as AndroidIcon
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.cast.CastController
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.AspectMode
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.HttpErrorDiagnosis
import io.github.fourkings6114.iptv.data.LibVlcAutoFallbackPolicy
import io.github.fourkings6114.iptv.data.BufferPreset
import io.github.fourkings6114.iptv.data.LibVlcPlaybackSpec
import io.github.fourkings6114.iptv.data.StreamPreWarmer
import io.github.fourkings6114.iptv.data.LogoUrlHelper
import io.github.fourkings6114.iptv.data.MaxStreamQuality
import io.github.fourkings6114.iptv.data.MirrorProbeResult
import io.github.fourkings6114.iptv.data.PlaybackAttempt
import io.github.fourkings6114.iptv.data.PlaybackProtocolSupport
import io.github.fourkings6114.iptv.data.ProbeStatus
import io.github.fourkings6114.iptv.data.RecordingUiState
import io.github.fourkings6114.iptv.data.StreamHealthChecker
import io.github.fourkings6114.iptv.data.StreamSource
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.data.SubtitleSizePreset
import io.github.fourkings6114.iptv.data.SubtitleStylePreset
import io.github.fourkings6114.iptv.dvr.StreamRecorderService
import io.github.fourkings6114.iptv.dvr.TimeshiftBufferEngine
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.components.CastPickerSheet
import io.github.fourkings6114.iptv.ui.components.ChannelLogo
import io.github.fourkings6114.iptv.ui.components.EpgProgressBar
import io.github.fourkings6114.iptv.ui.components.LivePulseDot
import io.github.fourkings6114.iptv.ui.components.MirrorProbeBadge
import io.github.fourkings6114.iptv.ui.components.QualityBadge
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.i18n.trLang
import io.github.fourkings6114.iptv.ui.theme.FourKingsTheme
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import okhttp3.OkHttpClient
import kotlin.math.roundToInt

private data class CodecTelemetry(
    val width: Int = 0,
    val height: Int = 0,
    val fps: Float = 0f,
    val videoCodec: String = "",
    val audioCodec: String = "",
    val audioChannels: Int = 0,
    val bitrateBps: Int = 0,
    /** v0.6.6: mid-playback buffering stalls since open (HUD buffer-health line). */
    val rebufferCount: Int = 0,
) {
    fun summary(): String {
        val parts = ArrayList<String>(5)
        if (width > 0 && height > 0) parts.add("${width}×${height}")
        if (fps > 1f) parts.add("${fps.roundToInt()}fps")
        if (videoCodec.isNotBlank()) parts.add(videoCodec.uppercase())
        if (audioCodec.isNotBlank()) {
            val ch = when (audioChannels) {
                1 -> "1.0"
                2 -> "2.0"
                6 -> "5.1"
                8 -> "7.1"
                else -> ""
            }
            parts.add(if (ch.isNotEmpty()) "${audioCodec.uppercase()} $ch" else audioCodec.uppercase())
        }
        val br = Formatters.formatBitrate(bitrateBps)
        if (br.isNotEmpty()) parts.add(br)
        return parts.joinToString(" · ")
    }
}

private enum class PlayerSheet {
    NONE, TRACKS, MIRRORS, SCHEDULE, SLEEP_TIMER, CAST, TOOLS
}

private data class PlayerToolTile(
    val icon: ImageVector,
    val label: String,
    val active: Boolean = false,
    val tint: Color,
    val onClick: () -> Unit,
)

private enum class HudKind {
    NONE, BRIGHTNESS, VOLUME, ZOOM, ASPECT
}

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    private lateinit var app: FourKingsApp
    private var exoPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private lateinit var audioManager: AudioManager
    private var inPipModeState = MutableStateFlow(false)
    private var currentChannelState = MutableStateFlow<Channel?>(null)
    private var currentMirrorIdxState = MutableStateFlow(0)
    private var isBufferingState = MutableStateFlow(true)
    private var isPlayingState = MutableStateFlow(true)
    private var errorDiagnosisState = MutableStateFlow<HttpErrorDiagnosis?>(null)
    private var statusToastState = MutableStateFlow<String?>(null)
    private var tracksState = MutableStateFlow<Tracks>(Tracks.EMPTY)
    private var telemetryState = MutableStateFlow(CodecTelemetry())
    // v0.6.6: monotonic "a frame has rendered at least once" for the corner buffering pill;
    // unlike hasPlayedFirstFrame it is NOT reset per attempt (keep-frame zaps stay calm).
    private var firstFrameEverState = MutableStateFlow(false)
    private var channelBufferPresetIdState = MutableStateFlow("")
    // v0.6.6+ synchronous per-channel buffer-preset cache: the async override load in
    // playChannel finishes after the first attempt starts, so without this map a zap's
    // first attempt (and its prewarm) would inherit the previous channel's preset.
    private var bufferPresetByChannelState = MutableStateFlow<Map<String, String>>(emptyMap())
    private var resumeSaveJob: Job? = null
    private var resumeSeekDoneThisAttempt = false
    private var appliedDisplayModeId: Int? = null
    private var favoritesState = MutableStateFlow<Set<String>>(emptySet())
    private var audioOnlyState = MutableStateFlow(false)
    private var audioBoostPctState = MutableStateFlow(100)
    private var savedAspectState = MutableStateFlow<AspectMode?>(null)
    private var digitBufferState = MutableStateFlow("")
    private var remoteOsdToggleNonce = MutableStateFlow(0)
    private var weakNetLevelState = MutableStateFlow(io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL)
    private var digitCommitJob: Job? = null
    private var stallWatchdogJob: Job? = null
    private var reconnectJob: Job? = null
    private var smoothRecoveryJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val weakNetAdvisor = io.github.fourkings6114.iptv.data.WeakNetworkAdvisor()
    private val predictiveBandwidthAdvisor = io.github.fourkings6114.iptv.data.PredictiveBandwidthAdvisor()
    private val weakNetAudioPolicy = io.github.fourkings6114.iptv.data.WeakNetworkAudioOnlyPolicy()
    private var lastPredictiveMirrorSwitchAtMs = 0L
    private var thermalStatusMonitor: ThermalStatusMonitor? = null
    private var thermalQualityCap: MaxStreamQuality? = null
    private var measuredBandwidthBps = -1L
    private var bandwidthMeasuredAtMs = 0L
    private var hasPlayedFirstFrame = false
    private var reconnectAttemptCount = 0
    private var waitingForReconnect = false
    private var audioOnlyHintShown = false
    private var triedMirrors = HashSet<Int>()
    private var mirrorAttempts: List<PlaybackAttempt> = emptyList()
    private var mirrorAttemptIdx = 0
    private var activeAttemptUrl = ""
    private var attemptStartedAtMs = 0L
    private var attemptTtffRecorded = false
    private var activityStarted = false
    private var resumeAfterLifecycleStop = false
    private var enteringFloatingOverlay = false
    private var handingOffToLibVlc = false
    private var libVlcResumeOnReturn = false
    private var autoLibVlcFallbackKey: String? = null
    private var appliedAudioSessionId = C.AUDIO_SESSION_ID_UNSET
    private var timeshiftEngine: TimeshiftBufferEngine? = null
    private var inDiskTimeshiftReplay = false
    private var catchupUrlOverride: String? = null
    private var catchupTitleOverride: String? = null
    private var streamGuardHandle: io.github.fourkings6114.iptv.data.StreamingTrafficGuard.SessionHandle? = null
    private var hostQosByHost: Map<String, io.github.fourkings6114.iptv.data.HostQosStats> = emptyMap()
    private var parentalOverrides: Map<String, io.github.fourkings6114.iptv.data.ChannelOverride> = emptyMap()
    private var parentalFolders: List<io.github.fourkings6114.iptv.data.FavoriteFolder> = emptyList()
    private var parentalFolderMap: Map<String, Set<String>> = emptyMap()

    private fun refreshParentalCache() {
        lifecycleScope.launch {
            parentalOverrides = app.repository.getChannelOverridesMap()
            parentalFolders = app.repository.getFolders()
            parentalFolderMap = app.repository.getFolderChannelMap()
        }
    }

    private fun isChannelParentalBlocked(channel: Channel): Boolean {
        val s = app.prefs.current
        if (!s.hasParentalPin || PlaybackSession.parentalUnlocked.value) return false
        return io.github.fourkings6114.iptv.data.ParentalLock.isChannelLocked(
            channel,
            s,
            parentalOverrides[channel.key],
            parentalFolders,
            parentalFolderMap,
        )
    }

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_PIP_PLAY_PAUSE -> togglePlayPause()
                ACTION_PIP_NEXT -> zapRelative(1)
                ACTION_PIP_PREV -> zapRelative(-1)
            }
        }
    }

    private fun updateKeepScreenOn() {
        val keepAwake = (isPlayingState.value || isBufferingState.value) && !audioOnlyState.value
        if (keepAwake) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app = application as FourKingsApp
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        lifecycleScope.launch {
            runCatching {
                val overrides = app.repository.getChannelOverridesMap()
                bufferPresetByChannelState.value = overrides.mapValues { (_, ov) -> ov.bufferPresetId }
            }
        }

        // Close any floating overlay player so audio never doubles.
        FloatingPlayerService.stop(this)

        val savedBright = app.prefs.current.lastBrightness
        if (savedBright in 0.02f..1f) {
            window.attributes = window.attributes.apply { screenBrightness = savedBright }
        }

        hideSystemBars()

        val snapshot = PlaybackSession.state.value
        val initial = snapshot.currentChannel
        if (initial == null) {
            finish()
            return
        }

        catchupUrlOverride = intent.getStringExtra(EXTRA_CATCHUP_URL)?.takeIf { it.isNotBlank() }
        catchupTitleOverride = intent.getStringExtra(EXTRA_CATCHUP_TITLE)?.takeIf { it.isNotBlank() }
        timeshiftEngine = TimeshiftBufferEngine(this)
        streamGuardHandle = app.acquireStreamGuard()

        lifecycleScope.launch {
            favoritesState.value = app.repository.getFavorites()
            hostQosByHost = app.repository.getTopHostQos(limit = 200).associateBy { it.host }
            parentalOverrides = app.repository.getChannelOverridesMap()
            parentalFolders = app.repository.getFolders()
            parentalFolderMap = app.repository.getFolderChannelMap()
            val active = currentChannelState.value
            if (active != null && isChannelParentalBlocked(active)) {
                exoPlayer?.stop()
                finish()
            }
        }

        registerPipReceiver()
        registerNetworkRecoveryCallback()
        startSmoothRecoveryLoop()
        seedWeakNetworkAdvisor()
        exoPlayer = ExoPlayerFactory.buildPlayer(this, app, lightweight = false, handleAudioFocus = true).apply {
            addAnalyticsListener(object : AnalyticsListener {
                override fun onBandwidthEstimate(
                    eventTime: AnalyticsListener.EventTime,
                    totalLoadTimeMs: Int,
                    totalBytesLoaded: Long,
                    bitrateEstimate: Long,
                ) {
                    if (totalLoadTimeMs > 0 && totalBytesLoaded > 0 && bitrateEstimate > 0) {
                        measuredBandwidthBps = bitrateEstimate
                        bandwidthMeasuredAtMs = android.os.SystemClock.elapsedRealtime()
                        if (hasPlayedFirstFrame && app.prefs.current.smartWeakNetworkMode) {
                            val player = exoPlayer
                            val selectedBitrate = maxOf(
                                player?.videoFormat?.bitrate ?: 0,
                                player?.audioFormat?.bitrate ?: 0,
                                telemetryState.value.bitrateBps,
                            ).toLong()
                            val prediction = predictiveBandwidthAdvisor.observe(
                                availableBps = bitrateEstimate,
                                selectedStreamBps = selectedBitrate,
                            )
                            if (prediction != null) {
                                val previous = weakNetLevelState.value
                                val next = weakNetAdvisor.applyPrediction(prediction)
                                if (next > previous) {
                                    syncWeakNetworkLevel(next)
                                    statusToastState.value = trLang(
                                        app.prefs.current.language,
                                        "پیش‌بینی افت پهنای‌باند؛ کیفیت پیش از توقف پخش کاهش یافت (${next.labelFa})",
                                        "Bandwidth drop predicted; quality lowered before playback stalls (${next.labelEn})",
                                    )
                                    tryPredictiveMirrorFailover()
                                }
                            }
                        }
                    }
                }
            })
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    isBufferingState.value = state == Player.STATE_BUFFERING
                    updateKeepScreenOn()
                    if (state == Player.STATE_ENDED && isResumablePlayback()) {
                        val resumeKey = currentChannelState.value?.key
                        if (resumeKey != null) {
                            lifecycleScope.launch {
                                runCatching { app.repository.putMetaValue(resumeMetaKey(resumeKey), "0") }
                            }
                        }
                    }
                    if (state == Player.STATE_BUFFERING) {
                        if (hasPlayedFirstFrame && app.prefs.current.smartWeakNetworkMode) {
                            onMidPlaybackStall()
                        }
                        if (hasPlayedFirstFrame) {
                            telemetryState.value = telemetryState.value.copy(
                                rebufferCount = telemetryState.value.rebufferCount + 1,
                            )
                        }
                        armStallWatchdog()
                    } else {
                        stallWatchdogJob?.cancel()
                    }
                    if (state == Player.STATE_READY) {
                        hasPlayedFirstFrame = true
                        firstFrameEverState.value = true
                        reconnectAttemptCount = 0
                        waitingForReconnect = false
                        reconnectJob?.cancel()
                        errorDiagnosisState.value = null
                        updateTelemetry(this@apply)
                        if (isResumablePlayback() && !resumeSeekDoneThisAttempt) {
                            resumeSeekDoneThisAttempt = true
                            val resumeKey = currentChannelState.value?.key
                            if (resumeKey != null) {
                                lifecycleScope.launch {
                                    val saved = runCatching {
                                        app.repository.getMetaValue(resumeMetaKey(resumeKey))
                                    }.getOrNull()?.toLongOrNull() ?: 0L
                                    if (saved > 15_000L) exoPlayer?.seekTo(saved)
                                }
                            }
                        }
                        startResumeSaver()
                        applyLoudnessBoost(this@apply.audioSessionId, audioBoostPctState.value)
                        updatePipParams()
                        if (thermalQualityCap != null || (app.prefs.current.smartWeakNetworkMode &&
                                weakNetLevelState.value != io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL)
                        ) {
                            ExoPlayerFactory.applyWeakNetCap(
                                player = this@apply,
                                userCap = ExoPlayerFactory.effectivePlaybackQualityCap(this@PlayerActivity, app),
                                level = weakNetLevelState.value,
                                forceAudioOnly = audioOnlyState.value,
                                thermalCap = thermalQualityCap,
                            )
                        }
                        if (!attemptTtffRecorded && attemptStartedAtMs > 0L && activeAttemptUrl.startsWith("http")) {
                            attemptTtffRecorded = true
                            val ttff = (System.currentTimeMillis() - attemptStartedAtMs).coerceIn(1L, 60_000L)
                            val recordedUrl = activeAttemptUrl
                            lifecycleScope.launch {
                                app.repository.recordHostQos(recordedUrl, ok = true, ttffMs = ttff, httpCode = 200)
                            }
                        }
                        currentChannelState.value?.let { ch ->
                            lifecycleScope.launch {
                                app.repository.recordChannelHealth(ch.key, ProbeStatus.OK, httpCode = 200)
                            }
                        }
                    }
                }

                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    applyLoudnessBoost(audioSessionId, audioBoostPctState.value)
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    isPlayingState.value = isPlaying
                    // The floating service owns the session after handoff; an old Activity pause
                    // must not overwrite the new owner's playing state.
                    if (!enteringFloatingOverlay) PlaybackSession.setPlaying(isPlaying)
                    updateKeepScreenOn()
                    updatePipParams()
                }

                override fun onTracksChanged(tracks: Tracks) {
                    tracksState.value = tracks
                    updateTelemetry(this@apply)
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    telemetryState.value = telemetryState.value.copy(
                        width = videoSize.width,
                        height = videoSize.height,
                    )
                    updatePipParams()
                }

                override fun onPlayerError(error: PlaybackException) {
                    handleStreamError(error)
                }
            })
        }
        exoPlayer?.let { p ->
            val sessionPlayer = object : ForwardingPlayer(p) {
                override fun getAvailableCommands(): Player.Commands =
                    super.getAvailableCommands().buildUpon()
                        .add(Player.COMMAND_SEEK_TO_NEXT)
                        .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                        .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                        .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                        .build()

                override fun hasNextMediaItem(): Boolean = PlaybackSession.state.value.queue.size > 1
                override fun hasPreviousMediaItem(): Boolean = PlaybackSession.state.value.queue.size > 1
                override fun seekToNext() = zapRelative(1)
                override fun seekToNextMediaItem() = zapRelative(1)
                override fun seekToPrevious() = zapRelative(-1)
                override fun seekToPreviousMediaItem() = zapRelative(-1)
                override fun getMediaMetadata(): MediaMetadata {
                    val ch = currentChannelState.value
                    val live = ch?.epgLookupKeys()?.firstNotNullOfOrNull {
                        PlaybackSession.state.value.nowNext[it]?.now?.title
                    }
                    return MediaMetadata.Builder()
                        .setTitle(ch?.cleanName ?: "4Kings TV")
                        .setSubtitle(live ?: ch?.group?.let { io.github.fourkings6114.iptv.data.GroupNames.display(it, app.prefs.current.language) } ?: "Live TV")
                        .setArtist("4Kings TV")
                        .apply {
                            val logo = ch?.logoUrl.orEmpty()
                            if (logo.startsWith("https://")) setArtworkUri(logo.toUri())
                        }
                        .build()
                }
            }
            mediaSession = runCatching {
                MediaSession.Builder(this, sessionPlayer)
                    .setId("fourkings_player_session")
                    .build()
            }.getOrNull()
        }
        playChannel(initial, snapshot.preferredMirrorIndex)

        setContent {
            val settings by app.prefs.settings.collectAsState()
            val session by PlaybackSession.state.collectAsState()
            val channel by currentChannelState.collectAsState()
            val mirrorIdx by currentMirrorIdxState.collectAsState()
            val buffering by isBufferingState.collectAsState()
            val playing by isPlayingState.collectAsState()
            val diagnosis by errorDiagnosisState.collectAsState()
            val statusToast by statusToastState.collectAsState()
            val tracks by tracksState.collectAsState()
            val telemetry by telemetryState.collectAsState()
            val inPip by inPipModeState.collectAsState()
            val favs by favoritesState.collectAsState()
            val audioOnly by audioOnlyState.collectAsState()
            val audioBoostPct by audioBoostPctState.collectAsState()
            val savedAspect by savedAspectState.collectAsState()
            val digitBuffer by digitBufferState.collectAsState()
            val remoteNonce by remoteOsdToggleNonce.collectAsState()
            val weakNetLevel by weakNetLevelState.collectAsState()
            val firstFrameEver by firstFrameEverState.collectAsState()
            val channelBufferPresetId by channelBufferPresetIdState.collectAsState()
            val recordingState by StreamRecorderService.state.collectAsState()

            LaunchedEffect(recordingState.recordingId, recordingState.errorEn, settings.language) {
                if (!recordingState.isRecording) {
                    val recordingError = if (settings.language == AppLanguage.FA) {
                        recordingState.errorFa
                    } else {
                        recordingState.errorEn
                    }
                    if (!recordingError.isNullOrBlank()) statusToastState.value = recordingError
                }
            }

            FourKingsTheme(
                language = settings.language,
                accent = settings.accent,
                appFontScale = settings.appFontScale,
                reducedMotion = settings.batterySaver,
            ) {
                val active = channel ?: initial
                PlayerRoot(
                    player = exoPlayer,
                    channel = active,
                    queue = session.queue,
                    nowNextMap = session.nowNext,
                    mirrorIdx = mirrorIdx,
                    isBuffering = buffering,
                    isPlaying = playing,
                    isFavorite = active.key in favs,
                    inPip = inPip,
                    diagnosis = diagnosis,
                    statusToast = statusToast,
                    tracks = tracks,
                    telemetry = telemetry,
                    showCodecHudInitial = settings.showCodecHud,
                    defaultAspect = savedAspect ?: settings.defaultAspect,
                    subtitleSize = settings.subtitleSize,
                    subtitleStyle = settings.subtitleStyle,
                    subtitleDelayMs = settings.subtitleDelayMs,
                    audioOnly = audioOnly,
                    audioBoostPct = audioBoostPct,
                    digitBuffer = digitBuffer,
                    remoteOsdNonce = remoteNonce,
                    smartWeakNetEnabled = settings.smartWeakNetworkMode,
                    weakNetLevel = weakNetLevel,
                    firstFrameEver = firstFrameEver,
                    channelBufferPresetId = channelBufferPresetId,
                    sportModeActive = settings.autoFrameRate &&
                        channelBufferPresetId == BufferPreset.LOW_LATENCY.id,
                    recordingState = recordingState,
                    streamClient = app.streamHttpClient,
                    castController = app.castController,
                    onBack = {
                        if (!enteringFloatingOverlay && !app.prefs.current.backgroundAudio) {
                            PlaybackSession.clear()
                        }
                        finish()
                    },
                    onToggleSmartWeakNet = { toggleSmartWeakNetMode() },
                    onTogglePlayPause = { togglePlayPause() },
                    onPrev = { zapRelative(-1) },
                    onNext = { zapRelative(1) },
                    onSeekRelativeMs = { delta -> seekRelativeMs(delta) },
                    onJumpToLive = { jumpToLive() },
                    onToggleAudioOnly = { toggleAudioOnly() },
                    onCycleAudioBoost = { cycleAudioBoost(active.key) },
                    onCycleChannelBuffer = { cycleChannelBufferPreset(active.key) },
                    onToggleSportMode = { toggleSportMode(active.key) },
                    onToggleRecording = { toggleRecording(active, mirrorIdx) },
                    onSaveChannelAspect = { mode -> saveChannelAspect(active.key, mode) },
                    onSaveChannelAudioLang = { code -> saveChannelTrackLang(active.key, isAudio = true, code = code) },
                    onSaveChannelSubLang = { code -> saveChannelTrackLang(active.key, isAudio = false, code = code) },
                    onPickChannel = { ch ->
                        PlaybackSession.selectChannel(ch)
                        val startIdx = if (app.prefs.current.smartMirrorQos && hostQosByHost.isNotEmpty() && ch.sources.size > 1) {
                            io.github.fourkings6114.iptv.data.MirrorQosRanker.bestInitialMirrorIndex(ch.sources, hostQosByHost)
                        } else 0
                        playChannel(ch, startIdx)
                    },
                    onPickMirror = { idx ->
                        playChannel(active, idx, resetTried = false)
                    },
                    onRetry = {
                        playChannel(active, mirrorIdx, resetTried = true)
                    },
                    onToggleFavorite = { toggleFavorite(active.key) },
                    onEnterPip = { enterPipSafe() },
                    onEnterFloating = { enterFloatingOverlay(active, mirrorIdx) },
                    onOpenMultiView = {
                        exoPlayer?.pause()
                        MultiViewActivity.launch(this@PlayerActivity, seedChannelKey = active.key)
                        finish()
                    },
                    onOpenExternal = { openInExternalPlayer(active, active.sources.getOrElse(mirrorIdx) { active.primarySource }) },
                    onOpenLibVlc = { openInLibVlcFallback(active, active.sources.getOrElse(mirrorIdx) { active.primarySource }) },
                    preferLibVlcSaved = parentalOverrides[active.key]?.preferLibVlc == true,
                    onToggleOrientation = { toggleOrientation() },
                    onSleepExpire = {
                        exoPlayer?.pause()
                        finish()
                    },
                    onAdjustBrightness = { delta -> adjustBrightness(delta) },
                    onAdjustVolume = { delta -> adjustVolume(delta) },
                    onLoadSchedule = { ch ->
                        app.repository.loadChannelSchedule(session.epgPath, ch, settings.epgOffsetMinutes)
                    },
                    onDismissStatusToast = { statusToastState.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val ch = PlaybackSession.state.value.currentChannel ?: return
        if (ch.key != currentChannelState.value?.key) {
            playChannel(ch, PlaybackSession.state.value.preferredMirrorIndex)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!enteringFloatingOverlay && !app.prefs.current.backgroundAudio && isPlayingState.value) {
            enterPipSafe()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipModeState.value = isInPictureInPictureMode
        if (!isInPictureInPictureMode) hideSystemBars()
    }

    override fun onStart() {
        super.onStart()
        activityStarted = true
        registerThermalMonitor()
        if (streamGuardHandle == null) streamGuardHandle = app.acquireStreamGuard()
        if (resumeAfterLifecycleStop && !isFinishing && !enteringFloatingOverlay) {
            resumeAfterLifecycleStop = false
            exoPlayer?.let { player ->
                if (player.playerError != null || player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
    }

    override fun onStop() {
        activityStarted = false
        resetDisplayMode()
        saveResumePosition()
        unregisterThermalMonitor()
        val decision = PlaybackLifecyclePolicy.onStop(
            finishing = isFinishing,
            changingConfiguration = isChangingConfigurations,
            floatingHandoff = enteringFloatingOverlay,
            backgroundAudio = app.prefs.current.backgroundAudio && !handingOffToLibVlc,
            wantedPlayback = exoPlayer?.playWhenReady == true || waitingForReconnect || libVlcResumeOnReturn,
        )
        resumeAfterLifecycleStop = decision.resumeOnStart
        if (decision.pause) {
            waitingForReconnect = false
            reconnectJob?.cancel()
            stallWatchdogJob?.cancel()
            exoPlayer?.pause()
            if (!enteringFloatingOverlay) PlaybackSession.setPlaying(false)
            streamGuardHandle?.release()
            streamGuardHandle = null
        }
        if (decision.clearSession) PlaybackSession.clear()
        super.onStop()
    }

    private fun canAutoRecover(): Boolean = PlaybackLifecyclePolicy.canRecover(
        activityStarted, app.prefs.current.backgroundAudio, isFinishing, isDestroyed, enteringFloatingOverlay,
    )

    override fun onResume() {
        super.onResume()
        // Resuming Media3 must wait until the LibVLC activity has torn down its native player;
        // resuming immediately lets both engines fight over codecs/audio and can crash the app.
        if (libVlcResumeOnReturn && exoPlayer?.playWhenReady != true && !isFinishing) {
            lifecycleScope.launch {
                delay(450L)
                if (!activityStarted || isFinishing || isDestroyed) return@launch
                val player = exoPlayer ?: return@launch
                if (player.playWhenReady != true) player.play()
            }
        }
        libVlcResumeOnReturn = false
        handingOffToLibVlc = false
        enteringFloatingOverlay = false
        // Returning from a LibVLC handoff (or any lifecycle pause) can leave Media3 buffering
        // without a fresh STATE_BUFFERING event; re-arm the watchdog so the spinner stays bounded.
        if (!isFinishing && !isDestroyed && exoPlayer?.playbackState == Player.STATE_BUFFERING) {
            armStallWatchdog()
        }
        refreshParentalCache()
        if (app.prefs.current.smartWeakNetworkMode) {
            seedWeakNetworkAdvisor()
            syncWeakNetworkLevel(weakNetLevelState.value)
        } else {
            weakNetAdvisor.reset()
            syncWeakNetworkLevel(io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL)
        }
        reapplyCurrentPlaybackCaps()
        hideSystemBars()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                zapRelative(1)
                return true
            }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                zapRelative(-1)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                togglePlayPause()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                exoPlayer?.play()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                exoPlayer?.pause()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_RECORD -> {
                currentChannelState.value?.let { toggleRecording(it, currentMirrorIdxState.value) }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                seekRelativeMs(-15_000L)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                seekRelativeMs(15_000L)
                return true
            }
            KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_MENU -> {
                remoteOsdToggleNonce.value++
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (digitBufferState.value.isNotEmpty()) {
                    commitDigitBuffer()
                    return true
                }
            }
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                pushRemoteDigit((keyCode - KeyEvent.KEYCODE_0).toString())
                return true
            }
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> {
                pushRemoteDigit((keyCode - KeyEvent.KEYCODE_NUMPAD_0).toString())
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun pushRemoteDigit(d: String) {
        val next = (digitBufferState.value + d).take(4)
        digitBufferState.value = next
        digitCommitJob?.cancel()
        digitCommitJob = lifecycleScope.launch {
            delay(1_650L)
            commitDigitBuffer()
        }
    }

    private fun commitDigitBuffer() {
        digitCommitJob?.cancel()
        val raw = digitBufferState.value
        digitBufferState.value = ""
        val num = raw.toIntOrNull() ?: return
        val queue = PlaybackSession.state.value.queue
        val match = queue.firstOrNull { it.number == num }
            ?: queue.getOrNull(num - 1)
        if (match != null) {
            PlaybackSession.selectChannel(match)
            playChannel(match, 0)
        } else {
            val lang = app.prefs.current.language
            statusToastState.value = trLang(lang, "شبکه #$num پیدا نشد", "Channel #$num not found")
        }
    }

    override fun onDestroy() {
        activityStarted = false
        waitingForReconnect = false
        resumeAfterLifecycleStop = false
        digitCommitJob?.cancel()
        stallWatchdogJob?.cancel()
        reconnectJob?.cancel()
        smoothRecoveryJob?.cancel()
        resumeSaveJob?.cancel()
        StreamPreWarmer.cancelAll()
        weakNetAudioPolicy.reset()
        unregisterThermalMonitor()
        unregisterNetworkRecoveryCallback()
        streamGuardHandle?.release()
        streamGuardHandle = null
        runCatching { timeshiftEngine?.release() }
        timeshiftEngine = null
        runCatching { unregisterReceiver(pipActionReceiver) }
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        runCatching { mediaSession?.release() }
        mediaSession = null
        exoPlayer?.release()
        exoPlayer = null
        if (!enteringFloatingOverlay && !isChangingConfigurations) {
            PlaybackSession.clear()
        }
        super.onDestroy()
    }

    private fun registerThermalMonitor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || thermalStatusMonitor != null) return
        val monitor = ThermalStatusMonitor(this) { status ->
            runOnUiThread { applyThermalStatus(status) }
        }
        try {
            thermalStatusMonitor = monitor
            monitor.start()?.let(::applyThermalStatus)
        } catch (_: RuntimeException) {
            monitor.stop()
            thermalStatusMonitor = null
        }
    }

    private fun unregisterThermalMonitor() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            thermalStatusMonitor?.stop()
        }
        thermalStatusMonitor = null
    }

    private fun applyThermalStatus(status: Int) {
        if (isDestroyed) return
        val nextCap = PlaybackResourcePolicy.thermalQualityCeiling(status)
        val previousCap = thermalQualityCap
        if (nextCap == previousCap) return
        thermalQualityCap = nextCap
        ExoPlayerFactory.applyWeakNetCap(
            player = exoPlayer,
            userCap = ExoPlayerFactory.effectivePlaybackQualityCap(this@PlayerActivity, app),
            level = weakNetLevelState.value,
            forceAudioOnly = audioOnlyState.value,
            thermalCap = nextCap,
        )
        val lang = app.prefs.current.language
        statusToastState.value = if (nextCap == null) {
            trLang(lang, "دمای گوشی کاهش یافت؛ محدودیت کیفیت برداشته شد", "Phone temperature recovered; the thermal quality cap was removed")
        } else {
            trLang(
                lang,
                "برای محافظت حرارتی، کیفیت تصویر حداکثر به ${nextCap.labelFa} محدود شد",
                "Thermal protection limits video to ${nextCap.labelEn}",
            )
        }
    }

    private fun reapplyCurrentPlaybackCaps() {
        if (isFinishing || isDestroyed) return
        ExoPlayerFactory.applyWeakNetCap(
            player = exoPlayer,
            userCap = ExoPlayerFactory.effectivePlaybackQualityCap(this, app),
            level = weakNetLevelState.value,
            forceAudioOnly = audioOnlyState.value,
            thermalCap = thermalQualityCap,
        )
    }

    private fun seedWeakNetworkAdvisor() {
        if (!app.prefs.current.smartWeakNetworkMode) {
            weakNetAdvisor.reset()
            syncWeakNetworkLevel(io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL)
            return
        }
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return
        seedWeakNetworkAdvisor(caps)
    }

    private fun seedWeakNetworkAdvisor(caps: NetworkCapabilities) {
        if (!app.prefs.current.smartWeakNetworkMode) return
        val isCell = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val lvl = weakNetAdvisor.seedFromLinkKbps(caps.linkDownstreamBandwidthKbps, isCell)
        syncWeakNetworkLevel(lvl)
    }

    private fun freshBandwidthEstimate(): Long =
        if (android.os.SystemClock.elapsedRealtime() - bandwidthMeasuredAtMs in 0L..30_000L) {
            measuredBandwidthBps
        } else -1L

    private fun syncWeakNetworkLevel(level: io.github.fourkings6114.iptv.data.WeakNetLevel): Boolean {
        val levelChanged = weakNetLevelState.value != level
        weakNetLevelState.value = level
        val audioModeChanged = applyWeakNetworkAudioPolicy(level)
        if (levelChanged || audioModeChanged) {
            ExoPlayerFactory.applyWeakNetCap(
                player = exoPlayer,
                userCap = ExoPlayerFactory.effectivePlaybackQualityCap(this@PlayerActivity, app),
                level = level,
                forceAudioOnly = audioOnlyState.value,
                thermalCap = thermalQualityCap,
            )
        }
        if (audioModeChanged) {
            val lang = app.prefs.current.language
            statusToastState.value = if (audioOnlyState.value) {
                trLang(lang, "اینترنت بسیار ضعیف است؛ حالت رادیو خودکار شد", "Very weak connection; switched to audio-only mode")
            } else {
                trLang(lang, "اتصال بهتر شد؛ پخش ویدیو دوباره فعال شد", "Connection recovered; video playback resumed")
            }
        }
        return audioModeChanged
    }

    /** Opportunistically switches to a demonstrably healthier mirror while playback is still smooth. */
    private fun tryPredictiveMirrorFailover() {
        val settings = app.prefs.current
        val channel = currentChannelState.value ?: return
        if (!settings.autoFailover || !settings.smartMirrorQos || hostQosByHost.isEmpty() ||
            channel.sources.size < 2 || !hasPlayedFirstFrame || catchupUrlOverride != null
        ) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastPredictiveMirrorSwitchAtMs > 0L && now - lastPredictiveMirrorSwitchAtMs < 120_000L) return
        val currentIndex = currentMirrorIdxState.value
        val currentSource = channel.sources.getOrNull(currentIndex) ?: return
        val currentScore = io.github.fourkings6114.iptv.data.MirrorQosRanker.scoreHost(
            hostQosByHost[io.github.fourkings6114.iptv.data.MirrorQosRanker.extractHost(currentSource.url)],
            currentIndex,
        )
        val bestIndex = io.github.fourkings6114.iptv.data.MirrorQosRanker
            .rankMirrorIndices(channel.sources, hostQosByHost)
            .firstOrNull { it != currentIndex && it !in triedMirrors } ?: return
        val bestSource = channel.sources[bestIndex]
        val bestScore = io.github.fourkings6114.iptv.data.MirrorQosRanker.scoreHost(
            hostQosByHost[io.github.fourkings6114.iptv.data.MirrorQosRanker.extractHost(bestSource.url)],
            bestIndex,
        )
        if (bestScore < currentScore + 8.0) return
        lastPredictiveMirrorSwitchAtMs = now
        statusToastState.value = trLang(
            settings.language,
            "افت اتصال پیش‌بینی شد؛ در حال جابه‌جایی به آینهٔ سالم‌تر...",
            "Connection drop predicted; switching to a healthier mirror...",
        )
        playChannel(channel, bestIndex, resetTried = false)
    }

    private fun onMidPlaybackStall() {
        val prev = weakNetLevelState.value
        val estBps = freshBandwidthEstimate()
        val next = weakNetAdvisor.recordStall(estimatedBitrateBps = estBps)
        if (next != prev) {
            val audioModeChanged = syncWeakNetworkLevel(next)
            val lang = app.prefs.current.language
            statusToastState.value = when {
                audioModeChanged && audioOnlyState.value -> trLang(
                    lang,
                    "اینترنت بسیار ضعیف است؛ برای ادامهٔ روان‌تر، حالت رادیو خودکار شد",
                    "Very weak connection; switched to audio-only to keep playback going",
                )
                next.suggestAudioOnly && !audioOnlyState.value && !audioOnlyHintShown -> {
                    audioOnlyHintShown = true
                    trLang(
                        lang,
                        "اینترنت بسیار ضعیف است (${next.labelFa}) — برای قطع‌نشدن می‌توانید «حالت رادیو» را از بیشتر فعال کنید",
                        "Very weak connection (${next.labelEn}) — try Audio-Only mode from More",
                    )
                }
                else -> trLang(
                    lang,
                    "بهینه‌سازی خودکار ضد لگ: ${next.labelFa}",
                    "Smart anti-stall active: ${next.labelEn}",
                )
            }
        }
    }

    /**
     * Detects streams that stay in BUFFERING without ever raising a Media3 error (silent network
     * stalls) and guarantees the spinner can never become endless: after 22s the watchdog switches
     * to a backup mirror, then hands the same link to the LibVLC engine once, then gently refreshes
     * the live edge, and finally replaces the freeze with a visible retry card. Smart weak-network
     * mode additionally downshifts ABR after 12s before any of those steps.
     */
    private fun armStallWatchdog() {
        stallWatchdogJob?.cancel()
        stallWatchdogJob = lifecycleScope.launch {
            if (app.prefs.current.smartWeakNetworkMode) {
                delay(12_000L)
                val p = exoPlayer ?: return@launch
                if (!canAutoRecover() || p.playbackState != Player.STATE_BUFFERING || !p.playWhenReady) return@launch
                // Step 1: downshift ABR cap live without stopping playback
                onMidPlaybackStall()
                delay(10_000L)
            } else {
                delay(22_000L)
            }
            var refreshedOnce = false
            while (true) {
                val p = exoPlayer ?: return@launch
                if (!canAutoRecover() || p.playbackState != Player.STATE_BUFFERING || !p.playWhenReady) return@launch
                val ch = currentChannelState.value ?: return@launch
                val lang = app.prefs.current.language
                // Step 2: still stuck after 22s total -> try the next backup mirror first
                if (app.prefs.current.autoFailover && ch.sources.size > 1) {
                    val ordered = if (app.prefs.current.smartMirrorQos && hostQosByHost.isNotEmpty()) {
                        io.github.fourkings6114.iptv.data.MirrorQosRanker.rankMirrorIndices(ch.sources, hostQosByHost)
                    } else {
                        ch.sources.indices.toList()
                    }
                    val alt = ordered.firstOrNull { it != currentMirrorIdxState.value && it !in triedMirrors }
                    if (alt != null) {
                        statusToastState.value = trLang(
                            lang,
                            "بافر طولانی شد · انتقال خودکار به لینک ${alt + 1}...",
                            "Long stall · switching to mirror ${alt + 1}...",
                        )
                        playChannel(ch, alt, resetTried = false)
                        return@launch
                    }
                }
                // Step 3: no mirror left -> hand the same link to the LibVLC engine automatically
                // (attempted once per channel+mirror; a missing engine or unsafe URL just continues).
                if (tryAutoLibVlcFallback(ch, libVlcSourceFor(ch, mirrorAttempts.getOrNull(mirrorAttemptIdx)))) {
                    return@launch
                }
                if (!refreshedOnce) {
                    // Step 4: one gentle live-edge refresh, then keep watching for recovery
                    refreshedOnce = true
                    statusToastState.value = trLang(
                        lang,
                        "تازه‌سازی هوشمند اتصال زنده...",
                        "Refreshing live buffer automatically...",
                    )
                    p.seekToDefaultPosition()
                    p.prepare()
                    p.playWhenReady = true
                    delay(25_000L)
                    continue
                }
                // Step 5: automatic recovery is exhausted -> never leave an endless spinner behind.
                // STATE_READY clears this card automatically if the stream recovers on its own.
                errorDiagnosisState.value = HttpErrorDiagnosis(
                    statusCode = null,
                    codeName = "PLAYBACK_STALLED",
                    messageFa = "پخش این شبکه آغاز نشد یا قطع شد و بازیابی خودکار پاسخ نداد. دوباره تلاش کنید یا لینک جایگزین دیگری را انتخاب کنید.",
                    messageEn = "Playback never started or stopped, and automatic recovery did not respond. Retry or choose another link.",
                )
                return@launch
            }
        }
    }

    private fun startSmoothRecoveryLoop() {
        smoothRecoveryJob?.cancel()
        smoothRecoveryJob = lifecycleScope.launch {
            while (isActive) {
                delay(25_000L)
                if (!app.prefs.current.smartWeakNetworkMode) continue
                val p = exoPlayer ?: continue
                if (p.playbackState == Player.STATE_READY && p.isPlaying) {
                    val next = weakNetAdvisor.evaluateSmooth(estimatedBitrateBps = freshBandwidthEstimate())
                    syncWeakNetworkLevel(next)
                }
            }
        }
    }

    private fun toggleSmartWeakNetMode() {
        val next = !app.prefs.current.smartWeakNetworkMode
        app.prefs.update { it.copy(smartWeakNetworkMode = next) }
        val lang = app.prefs.current.language
        if (!next) {
            weakNetAdvisor.reset()
            syncWeakNetworkLevel(io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL)
            reconnectJob?.cancel()
            waitingForReconnect = false
            val p = exoPlayer
            val stuckError = p?.playerError
            when {
                // The bounded-stall guarantee is independent of smart mode: keep watching.
                p != null && p.playbackState == Player.STATE_BUFFERING && p.playWhenReady -> armStallWatchdog()
                // Disabling mid-reconnect must not strand an endless spinner on an IDLE player.
                p != null && stuckError != null &&
                    p.playbackState == Player.STATE_IDLE && isBufferingState.value -> {
                    isBufferingState.value = false
                    errorDiagnosisState.value = ExoPlayerFactory.diagnoseError(stuckError, activeAttemptUrl)
                }
                else -> stallWatchdogJob?.cancel()
            }
            statusToastState.value = trLang(lang, "حالت هوشمند اینترنت ضعیف خاموش شد", "Smart weak-internet mode disabled")
        } else {
            seedWeakNetworkAdvisor()
            ExoPlayerFactory.applyWeakNetCap(
                player = exoPlayer,
                userCap = ExoPlayerFactory.effectivePlaybackQualityCap(this@PlayerActivity, app),
                level = weakNetLevelState.value,
                forceAudioOnly = audioOnlyState.value,
                thermalCap = thermalQualityCap,
            )
            statusToastState.value = trLang(lang, "حالت هوشمند ضد لگ و اینترنت ضعیف فعال شد", "Smart weak-internet anti-stall enabled")
        }
    }

    private fun registerNetworkRecoveryCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread {
                    if (canAutoRecover()) {
                        cm.getNetworkCapabilities(network)?.let { caps -> seedWeakNetworkAdvisor(caps) }
                        reapplyCurrentPlaybackCaps()
                    }
                    // Recheck on the main thread: a queued callback must not resurrect a closed player.
                    if (waitingForReconnect && app.prefs.current.smartWeakNetworkMode && canAutoRecover()) {
                        val ch = currentChannelState.value ?: return@runOnUiThread
                        waitingForReconnect = false
                        reconnectJob?.cancel()
                        reconnectAttemptCount = 0
                        statusToastState.value = trLang(
                            app.prefs.current.language,
                            "اینترنت متصل شد · ادامه خودکار پخش...",
                            "Internet restored · resuming stream...",
                        )
                        playChannel(ch, currentMirrorIdxState.value, resetTried = true)
                    }
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                runOnUiThread {
                    if (canAutoRecover()) {
                        seedWeakNetworkAdvisor(networkCapabilities)
                        reapplyCurrentPlaybackCaps()
                    }
                }
            }
        }
        // Publish the callback only after successful registration so a failed
        // registration cannot leave a stale non-null handle behind.
        runCatching { cm.registerDefaultNetworkCallback(cb) }
            .onSuccess { networkCallback = cb }
    }

    private fun unregisterNetworkRecoveryCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    private fun playChannel(channel: Channel, mirrorIndex: Int, resetTried: Boolean = true) {
        // Defensive guard: a source-less channel must never reach channel.sources[index]
        // (or Channel.primarySource, which throws) and crash the player.
        if (channel.sources.isEmpty()) {
            statusToastState.value = trLang(
                app.prefs.current.language,
                "منبع قابل پخشی برای این شبکه ثبت نشده است",
                "This channel has no playable source",
            )
            if (currentChannelState.value == null) finish()
            return
        }
        if (isChannelParentalBlocked(channel)) {
            statusToastState.value = trLang(
                app.prefs.current.language,
                "این شبکه با قفل والدین محدود شده است",
                "Channel locked by parental PIN",
            )
            if (currentChannelState.value == null) finish()
            return
        }
        val activeRecording = StreamRecorderService.state.value
        if (activeRecording.isRecording && activeRecording.channelKey != channel.key) {
            statusToastState.value = trLang(
                app.prefs.current.language,
                "تماشای ${channel.cleanName}؛ ضبط ${activeRecording.channelName} همچنان ادامه دارد",
                "Watching ${channel.cleanName}; recording continues on ${activeRecording.channelName}",
            )
        }
        if (currentChannelState.value?.key != null && currentChannelState.value?.key != channel.key) {
            if (isResumablePlayback()) {
                saveResumePosition(currentChannelState.value?.key)
            }
            catchupUrlOverride = null
            catchupTitleOverride = null
            autoLibVlcFallbackKey = null
        }
        val safeIdx = mirrorIndex.coerceIn(0, (channel.sources.size - 1).coerceAtLeast(0))
        if (resetTried) {
            triedMirrors.clear()
            autoLibVlcFallbackKey = null
        }
        triedMirrors.add(safeIdx)

        val freshChannelChange = currentChannelState.value?.key != channel.key
        currentChannelState.value = channel
        currentMirrorIdxState.value = safeIdx
        predictiveBandwidthAdvisor.reset()
        errorDiagnosisState.value = null
        isBufferingState.value = true
        telemetryState.value = CodecTelemetry()

        val source = channel.sources[safeIdx]
        // v0.6.6: warm DNS/TCP/TLS for the primary source (and the next mirror on weak
        // networks) so the player's own request starts on a hot connection. Fire-and-forget.
        runCatching {
            val effective = effectivePresetFor(channel.key)
            StreamPreWarmer.warm(app.streamHttpClient, "primary", source.url, source.headers())
            if (effective == BufferPreset.WEAK_NETWORK && channel.sources.size > 1) {
                val nextSource = channel.sources[(safeIdx + 1) % channel.sources.size]
                StreamPreWarmer.warm(app.streamHttpClient, "mirror", nextSource.url, nextSource.headers())
            }
            // Adjacent-channel prewarm (prev/next in the playback queue) so zapping
            // starts on an already-warm DNS/TCP/TLS connection. Range-capped and
            // single-flight inside StreamPreWarmer.
            val queue = PlaybackSession.state.value.queue
            if (queue.size > 1) {
                val qIdx = queue.indexOfFirst { it.key == channel.key }
                if (qIdx >= 0) {
                    val prevChannel = queue[(qIdx - 1 + queue.size) % queue.size]
                    val nextChannel = queue[(qIdx + 1) % queue.size]
                    prevChannel.sources.firstOrNull()?.let { prevSource ->
                        StreamPreWarmer.warm(app.streamHttpClient, "prev", prevSource.url, prevSource.headers())
                    }
                    if (nextChannel.key != prevChannel.key) {
                        nextChannel.sources.firstOrNull()?.let { nextSrc ->
                            StreamPreWarmer.warm(app.streamHttpClient, "next", nextSrc.url, nextSrc.headers())
                        }
                    }
                }
            }
        }
        mirrorAttempts = StreamUrlHelper.buildAttempts(source)
        mirrorAttemptIdx = 0
        startCurrentAttempt()

        lifecycleScope.launch {
            app.repository.recordWatch(channel.key, safeIdx)
            val ov = app.repository.getChannelOverride(channel.key)
            savedAspectState.value = ov?.aspectId?.takeIf { it.isNotBlank() }?.let { AspectMode.fromId(it) }
            val boost = ov?.audioBoostPct ?: 100
            audioBoostPctState.value = boost
            channelBufferPresetIdState.value = ov?.bufferPresetId ?: ""
            bufferPresetByChannelState.value =
                bufferPresetByChannelState.value + (channel.key to (ov?.bufferPresetId ?: ""))
            exoPlayer?.let { p ->
                applyLoudnessBoost(p.audioSessionId, boost)
                val b = p.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, audioOnlyState.value)
                if (!ov?.audioLang.isNullOrBlank()) {
                    b.setPreferredAudioLanguage(ov!!.audioLang)
                }
                when (ov?.subtitleLang) {
                    "off" -> b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    null, "" -> Unit
                    else -> b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(ov.subtitleLang)
                }
                p.trackSelectionParameters = b.build()
            }
            // A saved per-channel engine choice (set by the manual LibVLC switch) opens LibVLC
            // automatically for fresh selections of this channel.
            if (freshChannelChange && ov?.preferLibVlc == true) {
                maybeOpenSavedLibVlcEngine(channel)
            }
        }
    }

    private fun applyLoudnessBoost(audioSessionId: Int, boostPct: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) return
        runCatching {
            if (loudnessEnhancer == null || appliedAudioSessionId != audioSessionId) {
                loudnessEnhancer?.release()
                loudnessEnhancer = LoudnessEnhancer(audioSessionId)
                appliedAudioSessionId = audioSessionId
            }
            val gainMb = ((boostPct - 100).coerceIn(0, 100) * 15) // up to +1500 mB (+15 dB)
            loudnessEnhancer?.setTargetGain(gainMb)
            loudnessEnhancer?.enabled = gainMb > 0
        }
    }

    private fun setAudioOnlyMode(enabled: Boolean) {
        if (audioOnlyState.value == enabled) return
        audioOnlyState.value = enabled
        updateKeepScreenOn()
        exoPlayer?.let { p ->
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, enabled)
                .build()
        }
    }

    /** Applies the optional emergency audio-only fallback and restores video after network recovery. */
    private fun applyWeakNetworkAudioPolicy(level: io.github.fourkings6114.iptv.data.WeakNetLevel): Boolean {
        val requested = weakNetAudioPolicy.sync(
            enabled = app.prefs.current.autoAudioOnlyOnUltraWeak && app.prefs.current.smartWeakNetworkMode,
            level = level,
            currentAudioOnly = audioOnlyState.value,
        ) ?: return false
        if (requested == audioOnlyState.value) return false
        setAudioOnlyMode(requested)
        return true
    }

    private fun toggleAudioOnly() {
        val level = weakNetLevelState.value
        weakNetAudioPolicy.onUserToggle(level)
        val next = !audioOnlyState.value
        setAudioOnlyMode(next)
        val lang = app.prefs.current.language
        statusToastState.value = if (next) {
            trLang(lang, "حالت رادیو (فقط صدا) فعال شد", "Radio / Audio-Only mode enabled")
        } else {
            trLang(lang, "پخش ویدیو فعال شد", "Video playback resumed")
        }
    }

    private fun cycleAudioBoost(channelKey: String) {
        val steps = listOf(100, 125, 150, 175, 200)
        val cur = audioBoostPctState.value
        val next = steps[(steps.indexOf(cur) + 1) % steps.size]
        audioBoostPctState.value = next
        exoPlayer?.let { applyLoudnessBoost(it.audioSessionId, next) }
        lifecycleScope.launch {
            app.repository.updateChannelOverride(channelKey) { it.copy(audioBoostPct = next) }
        }
        val lang = app.prefs.current.language
        statusToastState.value = trLang(lang, "تقویت صدا: $next٪", "Audio Boost: $next%")
    }

    private fun effectivePresetFor(channelKey: String): BufferPreset =
        PlayerEnhancementsPolicy.effectiveBufferPreset(
            bufferPresetByChannelState.value[channelKey].orEmpty(),
            app.prefs.current.bufferPreset,
        )

    private fun setChannelBufferPresetId(channelKey: String, presetId: String) {
        if (currentChannelState.value?.key == channelKey) {
            channelBufferPresetIdState.value = presetId
        }
        bufferPresetByChannelState.value = bufferPresetByChannelState.value + (channelKey to presetId)
        lifecycleScope.launch {
            app.repository.updateChannelOverride(channelKey) { it.copy(bufferPresetId = presetId) }
        }
    }

    /** v0.6.6: cycle this channel's buffer preset override (global → fast → stable → weak). */
    private fun cycleChannelBufferPreset(channelKey: String) {
        val next = PlayerEnhancementsPolicy.nextChannelBufferPreset(channelBufferPresetIdState.value)
        setChannelBufferPresetId(channelKey, next)
        val lang = app.prefs.current.language
        val (fa, en) = when (BufferPreset.entries.firstOrNull { it.id == next }) {
            BufferPreset.LOW_LATENCY -> "بافر: تأخیر کم" to "Buffer: Low latency"
            BufferPreset.HIGH_STABILITY -> "بافر: پایداری بالا" to "Buffer: High stability"
            BufferPreset.WEAK_NETWORK -> "بافر: شبکه ضعیف" to "Buffer: Weak network"
            else -> "بافر: پیش‌فرض همگانی" to "Buffer: Global default"
        }
        statusToastState.value = trLang(lang, "$fa • از پخش بعدی", "$en • applies next play")
    }

    /** v0.6.6+ Sport Mode one-touch preset: AFR on + low-latency buffer for this channel. */
    private fun toggleSportMode(channelKey: String) {
        val lang = app.prefs.current.language
        val sportActive = app.prefs.current.autoFrameRate &&
            bufferPresetByChannelState.value[channelKey] == BufferPreset.LOW_LATENCY.id
        if (sportActive) {
            setChannelBufferPresetId(channelKey, "")
            statusToastState.value = trLang(
                lang,
                "حالت ورزش خاموش شد؛ بافر پیش‌فرض همگانی",
                "Sport Mode off; global buffer default",
            )
        } else {
            app.prefs.update { it.copy(autoFrameRate = true) }
            setChannelBufferPresetId(channelKey, BufferPreset.LOW_LATENCY.id)
            val fps = telemetryState.value.fps
            if (fps > 1f) applyContentFrameRate(fps)
            statusToastState.value = trLang(
                lang,
                "حالت ورزش روشن شد؛ AFR + بافر کم‌تأخیر",
                "Sport Mode on; AFR + low-latency buffer",
            )
        }
    }

    // --- Resume playback (catchup/VOD positions persisted in sync_meta) ---

    private fun resumeMetaKey(channelKey: String) = "resume_pos_$channelKey"

    /** Catchup broadcasts and Xtream VOD movies/episodes both support resume. */
    private fun isResumablePlayback(): Boolean =
        catchupUrlOverride != null || currentChannelState.value?.key?.startsWith("vod:") == true

    private fun saveResumePosition(channelKeyOverride: String? = null) {
        if (!isResumablePlayback() && channelKeyOverride == null) return
        val player = exoPlayer ?: return
        val key = channelKeyOverride ?: currentChannelState.value?.key ?: return
        val pos = player.currentPosition
        val dur = player.duration
        if (pos <= 15_000L) return
        val value = if (dur > 0L && pos >= dur - 15_000L) "0" else pos.toString()
        lifecycleScope.launch {
            runCatching { app.repository.putMetaValue(resumeMetaKey(key), value) }
        }
    }

    private fun startResumeSaver() {
        resumeSaveJob?.cancel()
        resumeSaveJob = null
        if (!isResumablePlayback()) return
        resumeSaveJob = lifecycleScope.launch {
            while (isActive) {
                delay(15_000L)
                saveResumePosition()
            }
        }
    }

    private fun saveChannelAspect(channelKey: String, mode: AspectMode) {
        savedAspectState.value = mode
        lifecycleScope.launch {
            app.repository.updateChannelOverride(channelKey) { it.copy(aspectId = mode.id) }
        }
    }

    private fun saveChannelTrackLang(channelKey: String, isAudio: Boolean, code: String) {
        lifecycleScope.launch {
            app.repository.updateChannelOverride(channelKey) {
                if (isAudio) it.copy(audioLang = code) else it.copy(subtitleLang = code)
            }
        }
    }

    private fun seekRelativeMs(deltaMs: Long) {
        val p = exoPlayer ?: return
        val lang = app.prefs.current.language
        // If disk-backed single-stream timeshift is enabled and user rewinds beyond live player window,
        // switch to our local 2-part rolling .ts buffer (zero extra bandwidth was used!).
        if (deltaMs < 0L && !inDiskTimeshiftReplay && app.prefs.current.timeshiftMode.isDisk) {
            val snaps = timeshiftEngine?.snapshotFiles().orEmpty()
            val canSeekLive = p.isCurrentMediaItemSeekable && p.currentPosition + deltaMs >= 0L
            if (!canSeekLive && snaps.isNotEmpty()) {
                inDiskTimeshiftReplay = true
                val targetFromEndMs = (-deltaMs).coerceAtLeast(15_000L)
                val tsState = timeshiftEngine?.state?.value
                val totalBytes = snaps.sumOf { it.length() }.coerceAtLeast(1L)
                val totalDurMs = ((tsState?.bufferedSec ?: 30L) * 1_000L).coerceAtLeast(targetFromEndMs)
                val lastBytes = snaps.last().length()
                val lastDurMs = ((totalDurMs * lastBytes) / totalBytes).coerceAtLeast(1_000L)
                val targetWindowIdx: Int
                val seekPos: Long
                if (snaps.size == 2 && targetFromEndMs > lastDurMs) {
                    targetWindowIdx = 0
                    val firstDurMs = (totalDurMs - lastDurMs).coerceAtLeast(1_000L)
                    seekPos = (firstDurMs - (targetFromEndMs - lastDurMs)).coerceAtLeast(0L)
                } else {
                    targetWindowIdx = snaps.lastIndex
                    seekPos = (lastDurMs - targetFromEndMs).coerceAtLeast(0L)
                }
                val items = snaps.map { androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(it)) }
                p.setMediaItems(items, targetWindowIdx, seekPos)
                p.prepare()
                p.playWhenReady = true
                val bufMin = (tsState?.bufferedSec ?: 0L) / 60L
                val bufSec = (tsState?.bufferedSec ?: 0L) % 60L
                statusToastState.value = trLang(
                    lang,
                    "تایم‌شیفت دیسکی (بافر %d:%02d · تک‌استریم) — برای زنده LIVE بزنید".format(bufMin, bufSec),
                    "Disk Timeshift (%d:%02d · 1x stream) — tap LIVE to return".format(bufMin, bufSec),
                )
                return
            } else if (!canSeekLive && timeshiftEngine?.state?.value?.encryptedSkipped == true) {
                statusToastState.value = trLang(
                    lang,
                    "این شبکه رمزگذاری‌شده (AES-128) است؛ تایم‌شیفت دیسکی فقط برای MPEG-TS باز فعال است",
                    "Encrypted HLS stream (AES-128); single-stream disk tee requires unencrypted MPEG-TS",
                )
                return
            }
        }
        if (!p.isCurrentMediaItemSeekable) {
            statusToastState.value = trLang(
                lang,
                "این استریم زنده قابلیت عقب/جلو بردن ندارد (تایم‌شیفت دیسکی را از تنظیمات فعال کنید)",
                "Stream is not seekable (enable Disk Timeshift in Settings)",
            )
            return
        }
        val dur = p.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (p.currentPosition + deltaMs).coerceIn(0L, dur)
        p.seekTo(target)
    }

    private fun jumpToLive() {
        val p = exoPlayer ?: return
        val lang = app.prefs.current.language
        if (inDiskTimeshiftReplay || catchupUrlOverride != null) {
            inDiskTimeshiftReplay = false
            catchupUrlOverride = null
            catchupTitleOverride = null
            startCurrentAttempt()
            statusToastState.value = trLang(lang, "بازگشت به پخش زنده", "Returned to live stream")
            return
        }
        runCatching { p.seekToDefaultPosition() }
        statusToastState.value = trLang(lang, "بازگشت به پخش زنده", "Jumped to live edge")
    }

    private fun toggleRecording(channel: Channel, mirrorIdx: Int) {
        val lang = app.prefs.current.language
        if (StreamRecorderService.state.value.isRecording) {
            StreamRecorderService.stop(this)
            statusToastState.value = trLang(lang, "ضبط متوقف و در کتابخانه ذخیره شد", "Recording stopped & saved to Library")
        } else {
            val src = channel.sources.getOrElse(mirrorIdx) { channel.primarySource }
            val liveTitle = channel.epgLookupKeys()
                .firstNotNullOfOrNull { PlaybackSession.state.value.nowNext[it]?.now?.title }
                ?: channel.cleanName
            val folderLabel = app.prefs.current.dvrFolder.relativePath
            StreamRecorderService.start(this, channel, src, liveTitle)
            statusToastState.value = trLang(lang, "ضبط زنده شروع شد ($folderLabel)", "Live recording started ($folderLabel)")
        }
    }

    private fun startCurrentAttempt() {
        // Let ExoPlayer validate the real stream request with its playback headers instead of a
        // separate HEAD/ping that some live hosts reject. STATE_READY records success; errors
        // flow into automatic mirror failover without a protocol/security warning.
        val player = exoPlayer ?: return
        val baseAttempt = mirrorAttempts.getOrNull(mirrorAttemptIdx) ?: return
        val activeCatchup = catchupUrlOverride
        val attempt = if (!activeCatchup.isNullOrBlank()) {
            baseAttempt.copy(url = activeCatchup)
        } else {
            baseAttempt
        }
        activeAttemptUrl = attempt.url
        val activeChannel = currentChannelState.value
        val unsupportedScheme = PlaybackProtocolSupport.unsupportedInternalScheme(attempt.url)
        if (unsupportedScheme != null) {
            stallWatchdogJob?.cancel()
            reconnectJob?.cancel()
            waitingForReconnect = false
            timeshiftEngine?.stop()
            player.stop()
            player.clearMediaItems()
            isBufferingState.value = false
            errorDiagnosisState.value = null
            statusToastState.value = trLang(
                app.prefs.current.language,
                "پروتکل $unsupportedScheme در پلیر داخلی پشتیبانی نمی‌شود؛ از پخش‌کنندهٔ خارجی استفاده کنید.",
                "$unsupportedScheme is not supported by the built-in player; try an external player.",
            )
            if (activeChannel != null) {
                tryAutoLibVlcFallback(activeChannel, libVlcSourceFor(activeChannel, attempt))
            }
            return
        }
        measuredBandwidthBps = -1L
        bandwidthMeasuredAtMs = 0L
        activeAttemptUrl = attempt.url
        attemptStartedAtMs = System.currentTimeMillis()
        attemptTtffRecorded = false
        hasPlayedFirstFrame = false
        inDiskTimeshiftReplay = false
        stallWatchdogJob?.cancel()
        reconnectJob?.cancel()
        resumeSaveJob?.cancel()
        resumeSeekDoneThisAttempt = false
        waitingForReconnect = false
        isBufferingState.value = true
        errorDiagnosisState.value = null

        val ch = currentChannelState.value
        val liveTitle = catchupTitleOverride?.let { "⏪ $it" }
            ?: ch?.epgLookupKeys()?.firstNotNullOfOrNull { PlaybackSession.state.value.nowNext[it]?.now?.title }
        val artwork = ch?.logoUrl?.takeIf { it.isNotBlank() }?.let { LogoUrlHelper.resolvePreferredLogoUrl(it) }

        val tsMode = app.prefs.current.timeshiftMode
        val activeTee = if (tsMode.isDisk && activeCatchup.isNullOrBlank()) {
            timeshiftEngine?.also { it.prepareSession(tsMode.minutes, app.prefs.current.timeshiftMaxMb) }
        } else {
            timeshiftEngine?.stop()
            null
        }

        // v0.6.6 keep-frame zap: do NOT stop()/clearMediaItems() here — replacing the
        // media source directly keeps the previous frame on screen until the new
        // channel's first frame renders (no black flash). The unsupported-scheme path
        // above still stops explicitly.
        player.setMediaSource(
            ExoPlayerFactory.createMediaSource(
                app = app,
                attempt = attempt,
                title = ch?.cleanName,
                subtitle = liveTitle ?: ch?.group?.let { io.github.fourkings6114.iptv.data.GroupNames.display(it, app.prefs.current.language) },
                artworkUrl = artwork,
                timeshiftTee = activeTee,
                bufferPresetOverride = effectivePresetFor(ch?.key.orEmpty()),
            )
        )
        player.prepare()
        player.playWhenReady = true
    }

    private fun handleStreamError(error: PlaybackException) {
        val ch = currentChannelState.value ?: return
        val lang = app.prefs.current.language
        val diag = ExoPlayerFactory.diagnoseError(error, activeAttemptUrl)

        if (app.prefs.current.autoFailover) {
            // 1) Try smart per-mirror retry attempts (Pluto TV gateway/fresh web session, or VLC User-Agent on 401/403).
            val nextAttemptIdx = mirrorAttemptIdx + 1
            if (nextAttemptIdx < mirrorAttempts.size) {
                val shouldTry = StreamUrlHelper.extractPlutoChannelId(ch.sources[currentMirrorIdxState.value].url) != null ||
                    diag.retryWithAlternateUa ||
                    diag.statusCode in listOf(400, 401, 403, 406)
                if (shouldTry) {
                    mirrorAttemptIdx = nextAttemptIdx
                    val next = mirrorAttempts[nextAttemptIdx]
                    statusToastState.value = trLang(lang, next.tagFa, next.tagEn)
                    startCurrentAttempt()
                    return
                }
            }

            // 2) Try next playlist backup mirror (ranked by host QoS when enabled).
            if (ch.sources.size > 1) {
                val ordered = if (app.prefs.current.smartMirrorQos && hostQosByHost.isNotEmpty()) {
                    io.github.fourkings6114.iptv.data.MirrorQosRanker.rankMirrorIndices(ch.sources, hostQosByHost)
                } else {
                    ch.sources.indices.toList()
                }
                val nextMirror = ordered.firstOrNull { it !in triedMirrors }
                if (nextMirror != null) {
                    statusToastState.value = trLang(
                        lang,
                        "در حال اتصال خودکار به لینک جایگزین ${nextMirror + 1} از ${ch.sources.size}...",
                        "Switching automatically to backup mirror ${nextMirror + 1}/${ch.sources.size}...",
                    )
                    playChannel(ch, nextMirror, resetTried = false)
                    return
                }
            }
        }

        // 3) Smart Weak-Internet auto-reconnect for transient disconnects / timeouts / 5xx blips
        //    (never loops on permanent 401/403/404/410/451 geo-block or offline links).
        val canReconnect = PlaybackRecoveryPolicy.shouldReconnect(error.errorCode, diag.statusCode, diag.likelyGeoBlocked)
        if (app.prefs.current.smartWeakNetworkMode && canReconnect && canAutoRecover() && reconnectAttemptCount < 12) {
            reconnectAttemptCount++
            waitingForReconnect = true
            val nextLevel = weakNetAdvisor.recordStall()
            val audioModeChanged = syncWeakNetworkLevel(nextLevel)
            if (audioModeChanged && audioOnlyState.value) {
                statusToastState.value = trLang(
                    lang,
                    "اینترنت بسیار ضعیف است؛ حالت رادیو خودکار شد",
                    "Very weak connection; switched to audio-only mode",
                )
            }
            val delayMs = io.github.fourkings6114.iptv.data.WeakNetworkAdvisor.reconnectDelayMs(reconnectAttemptCount)
            val delaySec = (delayMs / 1000L).coerceAtLeast(1L)
            isBufferingState.value = true
            errorDiagnosisState.value = null
            statusToastState.value = trLang(
                lang,
                "اتصال ضعیف شد · تلاش خودکار مجدد ($reconnectAttemptCount/12) تا ${delaySec}ث دیگر...",
                "Weak connection · auto-reconnecting ($reconnectAttemptCount/12) in ${delaySec}s...",
            )
            reconnectJob?.cancel()
            reconnectJob = lifecycleScope.launch {
                delay(delayMs)
                if (!waitingForReconnect || !canAutoRecover()) return@launch
                triedMirrors.clear()
                triedMirrors.add(currentMirrorIdxState.value)
                startCurrentAttempt()
            }
            return
        }

        isBufferingState.value = false
        errorDiagnosisState.value = diag

        // Persist smart stream-health status (Geo-block / Offline / Server error) for list badges & filter
        val mapped = when {
            diag.likelyGeoBlocked || diag.statusCode in listOf(401, 403, 451) -> ProbeStatus.GEO_BLOCKED
            diag.statusCode in listOf(404, 410) -> ProbeStatus.OFFLINE
            diag.statusCode != null && diag.statusCode in 500..599 -> ProbeStatus.SERVER_ERROR
            else -> ProbeStatus.ERROR
        }
        val failedUrl = activeAttemptUrl
        lifecycleScope.launch {
            app.repository.recordChannelHealth(ch.key, mapped, httpCode = diag.statusCode)
            if (failedUrl.startsWith("http")) {
                app.repository.recordHostQos(failedUrl, ok = false, httpCode = diag.statusCode)
            }
        }
        tryAutoLibVlcFallback(ch, libVlcSourceFor(ch, mirrorAttempts.getOrNull(mirrorAttemptIdx)))
    }

    private fun enterFloatingOverlay(channel: Channel, mirrorIdx: Int) {
        val lang = app.prefs.current.language
        if (!FloatingPlayerService.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                trLang(
                    lang,
                    "لطفاً مجوز نمایش روی سایر برنامه‌ها را فعال کنید و دوباره بزنید.",
                    "Please allow 'Display over other apps' permission and tap again.",
                ),
                Toast.LENGTH_LONG,
            ).show()
            FloatingPlayerService.requestOverlayPermission(this)
            return
        }
        enteringFloatingOverlay = true
        PlaybackSession.selectChannel(channel, mirrorIdx)
        exoPlayer?.pause()
        FloatingPlayerService.start(this)
        finish()
    }

    private fun togglePlayPause() {
        val p = exoPlayer ?: return
        if (p.isPlaying) {
            saveResumePosition()
            p.pause()
        } else {
            p.play()
        }
    }

    private fun zapRelative(delta: Int) {
        val cur = PlaybackSession.state.value
        val size = cur.queue.size
        if (size == 0) return
        val step = if (delta >= 0) 1 else -1
        val initialOffset = if (delta == 0) 0 else delta
        var targetIdx = -1
        for (attempt in 0 until size) {
            val raw = cur.currentIndex + initialOffset + attempt * step
            val wrapped = ((raw % size) + size) % size
            if (!isChannelParentalBlocked(cur.queue[wrapped])) {
                targetIdx = wrapped
                break
            }
        }
        if (targetIdx < 0) {
            statusToastState.value = trLang(
                app.prefs.current.language,
                "شبکهٔ مجاز دیگری در صف نیست (قفل والدین)",
                "No unlocked channels available in queue",
            )
            return
        }
        val next = PlaybackSession.selectIndex(targetIdx) ?: return
        val startIdx = if (app.prefs.current.smartMirrorQos && hostQosByHost.isNotEmpty() && next.sources.size > 1) {
            io.github.fourkings6114.iptv.data.MirrorQosRanker.bestInitialMirrorIndex(next.sources, hostQosByHost)
        } else 0
        playChannel(next, startIdx)
    }

    private fun toggleFavorite(key: String) {
        lifecycleScope.launch {
            val isFav = key in favoritesState.value
            app.repository.toggleFavorite(key, !isFav)
            favoritesState.value = if (isFav) favoritesState.value - key else favoritesState.value + key
        }
    }

    private fun updateTelemetry(player: ExoPlayer) {
        val vf: Format? = player.videoFormat
        val af: Format? = player.audioFormat
        val vCodec = vf?.sampleMimeType?.substringAfter('/') ?: vf?.codecs?.substringBefore('.') ?: ""
        val aCodec = af?.sampleMimeType?.substringAfter('/') ?: af?.codecs?.substringBefore('.') ?: ""
        val bitrate = listOf(vf?.bitrate ?: 0, af?.bitrate ?: 0).filter { it > 0 }.sum()
        telemetryState.value = CodecTelemetry(
            width = vf?.width?.takeIf { it > 0 } ?: telemetryState.value.width,
            height = vf?.height?.takeIf { it > 0 } ?: telemetryState.value.height,
            fps = vf?.frameRate?.takeIf { it > 0f } ?: 0f,
            videoCodec = vCodec,
            audioCodec = aCodec,
            audioChannels = af?.channelCount?.takeIf { it > 0 } ?: 0,
            bitrateBps = bitrate,
            rebufferCount = telemetryState.value.rebufferCount,
        )
        val fps = vf?.frameRate?.takeIf { it > 0f } ?: 0f
        if (fps > 1f) applyContentFrameRate(fps)
    }

    /**
     * v0.6.6 AFR: switch the panel to an exact/integer-multiple refresh mode for the
     * content rate (25/50/60fps broadcasts) when the autoFrameRate preference is on.
     * Every failure is swallowed — a wrong guess must never break playback.
     */
    private fun applyContentFrameRate(contentFps: Float) {
        if (!app.prefs.current.autoFrameRate) {
            resetDisplayMode()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return
        runCatching {
            val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION") windowManager.defaultDisplay
            }
            val mode = currentDisplay?.mode ?: return
            val candidates = currentDisplay.supportedModes
                .filter { it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight }
                .map { PlayerEnhancementsPolicy.RefreshMode(modeId = it.modeId, refreshHz = it.refreshRate) }
            val chosen = PlayerEnhancementsPolicy.chooseRefreshMode(candidates, contentFps, mode.refreshRate) ?: return
            window.attributes = window.attributes.apply { preferredDisplayModeId = chosen.modeId }
            appliedDisplayModeId = chosen.modeId
        }
    }

    private fun resetDisplayMode() {
        if (appliedDisplayModeId == null) return
        appliedDisplayModeId = null
        runCatching {
            window.attributes = window.attributes.apply { preferredDisplayModeId = 0 }
        }
    }

    private fun adjustBrightness(deltaFraction: Float): Float {
        val current = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
        val next = (current + deltaFraction).coerceIn(0.02f, 1.0f)
        window.attributes = window.attributes.apply { screenBrightness = next }
        app.prefs.update { it.copy(lastBrightness = next) }
        return next
    }

    private var fractionalVolume = -1f
    private fun adjustVolume(deltaFraction: Float): Float {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        if (fractionalVolume < 0f) {
            fractionalVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        }
        fractionalVolume = (fractionalVolume + deltaFraction).coerceIn(0f, 1f)
        val target = (fractionalVolume * max).roundToInt().coerceIn(0, max)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        return fractionalVolume
    }

    private fun toggleOrientation() {
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (isLand) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun openInExternalPlayer(channel: Channel, source: StreamSource) {
        val url = StreamUrlHelper.normalizeUrl(source.url)
        if (!StreamUrlHelper.isSafeExternalStreamUrl(url)) return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(url.toUri(), "video/*")
            putExtra("title", channel.cleanName)
            val headerList = ArrayList<String>()
            source.headers().forEach { (k, v) ->
                headerList.add(k)
                headerList.add(v)
            }
            if (headerList.isNotEmpty()) {
                putExtra("headers", headerList.toTypedArray())
            }
        }
        runCatching {
            startActivity(Intent.createChooser(intent, channel.cleanName))
        }.onFailure {
            Toast.makeText(this, "No external video player found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openInLibVlcFallback(channel: Channel, source: StreamSource) {
        val spec = createLibVlcSpec(channel, source)
        if (spec == null) {
            Toast.makeText(
                this,
                trLang(
                    app.prefs.current.language,
                    "این لینک به‌دلیل قالب یا اطلاعات ورودِ جاسازی‌شده به LibVLC منتقل نمی‌شود.",
                    "This URL cannot be handed to LibVLC because of its format or embedded credentials.",
                ),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        val launched = launchLibVlc(
            spec = spec,
            resumeMedia3OnReturn = errorDiagnosisState.value == null,
            automaticFallback = false,
            manualHandoff = true,
        )
        if (launched) {
            // Remember the explicit engine choice: some streams play video-only on Media3
            // but have sound on LibVLC, so this channel reopens on LibVLC automatically.
            lifecycleScope.launch {
                app.repository.updateChannelOverride(channel.key) { it.copy(preferLibVlc = true) }
                refreshParentalCache()
            }
            Toast.makeText(
                this,
                trLang(
                    app.prefs.current.language,
                    "برای ${channel.cleanName} ذخیره شد؛ دفعهٔ بعد خودکار با LibVLC باز می‌شود",
                    "Saved for ${channel.cleanName}; it auto-opens with LibVLC next time",
                ),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    /**
     * Opens LibVLC for channels whose engine choice was saved by the manual switch, so streams
     * that are silent or broken on Media3 keep playing correctly without extra taps.
     */
    private fun maybeOpenSavedLibVlcEngine(channel: Channel) {
        if (handingOffToLibVlc || isFinishing || isDestroyed) return
        if (enteringFloatingOverlay || isInPictureInPictureMode) return
        if (!LibVlcPlayerActivity.isLibVlcAvailable(this)) return
        val spec = createLibVlcSpec(
            channel,
            libVlcSourceFor(channel, mirrorAttempts.getOrNull(mirrorAttemptIdx)),
        ) ?: return
        val opened = launchLibVlc(
            spec = spec,
            resumeMedia3OnReturn = true,
            automaticFallback = false,
            manualHandoff = true,
        )
        if (opened) {
            Toast.makeText(
                this,
                trLang(
                    app.prefs.current.language,
                    "باز شد با موتور ذخیره‌شدهٔ LibVLC",
                    "Opened with the saved LibVLC engine",
                ),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun tryAutoLibVlcFallback(channel: Channel, source: StreamSource): Boolean {
        val mirrorIdx = currentMirrorIdxState.value
        val attemptKey = "${channel.key}::$mirrorIdx"
        val alreadyAttempted = autoLibVlcFallbackKey == attemptKey
        if (alreadyAttempted) return false
        autoLibVlcFallbackKey = attemptKey

        val available = LibVlcPlayerActivity.isLibVlcAvailable(this)
        val spec = createLibVlcSpec(channel, source)
        if (!LibVlcAutoFallbackPolicy.shouldAttempt(available, alreadyAttempted, spec)) {
            if (!available) {
                statusToastState.value = trLang(
                    app.prefs.current.language,
                    "انتقال خودکار ممکن نیست؛ موتور LibVLC در این build فعال نیست (راهنمای LIBVLC_OPTIONAL_INTEGRATION).",
                    "Automatic fallback is unavailable; the LibVLC engine is not enabled in this build (see LIBVLC_OPTIONAL_INTEGRATION).",
                )
            } else if (spec == null) {
                statusToastState.value = trLang(
                    app.prefs.current.language,
                    "این لینک برای انتقال امن به LibVLC مناسب نیست؛ پخشگر داخلی را امتحان کنید.",
                    "This URL is not safe to hand to LibVLC; retry with the built-in player.",
                )
            }
            return false
        }

        statusToastState.value = trLang(
            app.prefs.current.language,
            "پخشگر داخلی ناموفق بود؛ انتقال خودکار به LibVLC...",
            "Built-in playback failed; switching to LibVLC...",
        )
        return launchLibVlc(
            spec = spec!!,
            // Resume Media3 when the user returns so a recovered stall keeps playing; the
            // fallback key still blocks any surprise re-handoff loop for this channel+mirror.
            resumeMedia3OnReturn = true,
            automaticFallback = true,
            manualHandoff = false,
        )
    }

    private fun createLibVlcSpec(channel: Channel, source: StreamSource): LibVlcPlaybackSpec? =
        LibVlcPlaybackSpec.from(
            source = source,
            title = channel.cleanName,
            networkCachingMs = LibVlcPlaybackSpec.cachingFor(effectivePresetFor(channel.key)),
            deinterlace = app.prefs.current.libVlcDeinterlace,
        )

    private fun libVlcSourceFor(channel: Channel, attempt: PlaybackAttempt?): StreamSource {
        val sourceIdx = currentMirrorIdxState.value.coerceIn(0, (channel.sources.size - 1).coerceAtLeast(0))
        val source = channel.sources.getOrElse(sourceIdx) { channel.primarySource }
        return source.copy(
            url = activeAttemptUrl.takeIf { it.isNotBlank() } ?: attempt?.url ?: source.url,
            userAgent = attempt?.userAgent?.takeIf { it.isNotBlank() } ?: source.userAgent,
            referer = attempt?.referer ?: source.referer,
            origin = attempt?.origin ?: source.origin,
        )
    }

    private fun launchLibVlc(
        spec: LibVlcPlaybackSpec,
        resumeMedia3OnReturn: Boolean,
        automaticFallback: Boolean,
        manualHandoff: Boolean,
    ): Boolean {
        val wantedPlayback = exoPlayer?.playWhenReady == true || isPlayingState.value || waitingForReconnect
        libVlcResumeOnReturn = resumeMedia3OnReturn && wantedPlayback
        handingOffToLibVlc = true
        reconnectJob?.cancel()
        stallWatchdogJob?.cancel()
        waitingForReconnect = false
        exoPlayer?.pause()
        PlaybackSession.setPlaying(false)
        if (manualHandoff) isBufferingState.value = false

        val started = runCatching {
            startActivity(LibVlcPlayerActivity.createIntent(this, spec, automaticFallback))
        }.isSuccess
        if (started) return true

        handingOffToLibVlc = false
        if (automaticFallback) autoLibVlcFallbackKey = null
        if (libVlcResumeOnReturn) {
            exoPlayer?.let { player ->
                if (player.playerError != null || player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
        libVlcResumeOnReturn = false
        Toast.makeText(
            this,
            trLang(app.prefs.current.language, "بازکردن موتور LibVLC ممکن نشد.", "Could not open the LibVLC player."),
            Toast.LENGTH_SHORT,
        ).show()
        return false
    }

    private fun enterPipSafe() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching { enterPictureInPictureMode(buildPipParams()) }
    }

    private fun updatePipParams() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            runCatching { setPictureInPictureParams(buildPipParams()) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildPipParams(): PictureInPictureParams {
        val t = telemetryState.value
        val ratio = if (t.width > 0 && t.height > 0) {
            val r = t.width.toFloat() / t.height.toFloat()
            when {
                r < 0.5f -> Rational(1, 2)
                r > 2.3f -> Rational(23, 10)
                else -> Rational(t.width, t.height)
            }
        } else {
            Rational(16, 9)
        }
        val prevPi = PendingIntent.getBroadcast(
            this, 1, Intent(ACTION_PIP_PREV).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE
        )
        val playPi = PendingIntent.getBroadcast(
            this, 2, Intent(ACTION_PIP_PLAY_PAUSE).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE
        )
        val nextPi = PendingIntent.getBroadcast(
            this, 3, Intent(ACTION_PIP_NEXT).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE
        )
        val playIcon = if (isPlayingState.value) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val actions = listOf(
            RemoteAction(AndroidIcon.createWithResource(this, android.R.drawable.ic_media_previous), "Prev", "Previous", prevPi),
            RemoteAction(AndroidIcon.createWithResource(this, playIcon), "Play", "Play/Pause", playPi),
            RemoteAction(AndroidIcon.createWithResource(this, android.R.drawable.ic_media_next), "Next", "Next", nextPi),
        )
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(ratio)
            .setActions(actions)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(!app.prefs.current.backgroundAudio && isPlayingState.value)
        }
        return builder.build()
    }

    private fun registerPipReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_PIP_PLAY_PAUSE)
            addAction(ACTION_PIP_NEXT)
            addAction(ACTION_PIP_PREV)
        }
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            pipActionReceiver,
            filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val ctrl = WindowInsetsControllerCompat(window, window.decorView)
        ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctrl.hide(WindowInsetsCompat.Type.systemBars())
    }

    companion object {
        private const val ACTION_PIP_PLAY_PAUSE = "io.github.fourkings6114.iptv.PIP_PLAY_PAUSE"
        private const val ACTION_PIP_NEXT = "io.github.fourkings6114.iptv.PIP_NEXT"
        private const val ACTION_PIP_PREV = "io.github.fourkings6114.iptv.PIP_PREV"
        private const val EXTRA_CATCHUP_URL = "catchup_url"
        private const val EXTRA_CATCHUP_TITLE = "catchup_title"

        fun launch(context: Context, catchupUrl: String? = null, catchupTitle: String? = null) {
            val intent = Intent(context, PlayerActivity::class.java)
            if (!catchupUrl.isNullOrBlank()) intent.putExtra(EXTRA_CATCHUP_URL, catchupUrl)
            if (!catchupTitle.isNullOrBlank()) intent.putExtra(EXTRA_CATCHUP_TITLE, catchupTitle)
            context.startActivity(intent)
        }
    }
}

/** v0.6.6+ mini sparkline for the codec HUD: buffered seconds (emerald) and bitrate (accent). */
@Composable
private fun HudSparkline(
    bitrates: List<Float>,
    bufferedSec: List<Float>,
    accent: Color,
    secondary: Color,
) {
    val bitratePoints = PlayerEnhancementsPolicy.normalizeSparkline(bitrates)
    val bufferedPoints = PlayerEnhancementsPolicy.normalizeSparkline(bufferedSec)
    if (bitratePoints.size < 2 || bufferedPoints.size < 2) return
    Canvas(modifier = Modifier.width(160.dp).height(26.dp)) {
        fun strokePath(points: List<Float>): Path {
            val path = Path()
            val stepX = if (points.size > 1) size.width / (points.size - 1) else size.width
            points.forEachIndexed { index, fraction ->
                val x = index * stepX
                val y = size.height - fraction * size.height
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            return path
        }
        drawPath(strokePath(bufferedPoints), color = secondary.copy(alpha = 0.85f), style = Stroke(width = 1.5.dp.toPx()))
        drawPath(strokePath(bitratePoints), color = accent, style = Stroke(width = 1.5.dp.toPx()))
    }
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerRoot(
    player: ExoPlayer?,
    channel: Channel,
    queue: List<Channel>,
    nowNextMap: Map<String, io.github.fourkings6114.iptv.data.NowNext>,
    mirrorIdx: Int,
    isBuffering: Boolean,
    isPlaying: Boolean,
    isFavorite: Boolean,
    inPip: Boolean,
    diagnosis: HttpErrorDiagnosis?,
    statusToast: String?,
    tracks: Tracks,
    telemetry: CodecTelemetry,
    showCodecHudInitial: Boolean,
    defaultAspect: AspectMode,
    subtitleSize: SubtitleSizePreset = SubtitleSizePreset.NORMAL,
    subtitleStyle: SubtitleStylePreset = SubtitleStylePreset.DARK_BOX,
    subtitleDelayMs: Int = 0,
    audioOnly: Boolean,
    audioBoostPct: Int,
    preferLibVlcSaved: Boolean = false,
    digitBuffer: String,
    remoteOsdNonce: Int,
    smartWeakNetEnabled: Boolean = true,
    weakNetLevel: io.github.fourkings6114.iptv.data.WeakNetLevel = io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL,
    firstFrameEver: Boolean = false,
    channelBufferPresetId: String = "",
    onCycleChannelBuffer: () -> Unit = {},
    sportModeActive: Boolean = false,
    onToggleSportMode: () -> Unit = {},
    recordingState: RecordingUiState,
    streamClient: OkHttpClient,
    castController: CastController,
    onBack: () -> Unit,
    onToggleSmartWeakNet: () -> Unit = {},
    onTogglePlayPause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeekRelativeMs: (Long) -> Unit,
    onJumpToLive: () -> Unit,
    onToggleAudioOnly: () -> Unit,
    onCycleAudioBoost: () -> Unit,
    onToggleRecording: () -> Unit,
    onSaveChannelAspect: (AspectMode) -> Unit,
    onSaveChannelAudioLang: (String) -> Unit,
    onSaveChannelSubLang: (String) -> Unit,
    onPickChannel: (Channel) -> Unit,
    onPickMirror: (Int) -> Unit,
    onRetry: () -> Unit,
    onToggleFavorite: () -> Unit,
    onEnterPip: () -> Unit,
    onEnterFloating: () -> Unit,
    onOpenMultiView: () -> Unit,
    onOpenExternal: () -> Unit,
    onOpenLibVlc: () -> Unit,
    onToggleOrientation: () -> Unit,
    onSleepExpire: () -> Unit,
    onAdjustBrightness: (Float) -> Float,
    onAdjustVolume: (Float) -> Float,
    onLoadSchedule: suspend (Channel) -> List<EpgProgramme>,
    onDismissStatusToast: () -> Unit,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    val scope = rememberCoroutineScope()

    var controlsVisible by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var unlockHintNonce by remember { mutableIntStateOf(0) }
    var showUnlockHint by remember { mutableStateOf(false) }
    var showMiniEpgZap by remember { mutableStateOf(false) }
    var zapPillVisible by remember { mutableStateOf(false) }
    val crossfadeAnim = remember { Animatable(0f) }
    var miniEpgSeenFirst by remember { mutableStateOf(false) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var interactionNonce by remember { mutableIntStateOf(0) }
    var aspectMode by remember(channel.key, defaultAspect) { mutableStateOf(defaultAspect) }

    LaunchedEffect(channel.key) {
        zapPillVisible = true
        if (miniEpgSeenFirst) {
            showMiniEpgZap = true
            delay(1_600L)
            zapPillVisible = false
            delay(2_400L)
            showMiniEpgZap = false
        } else {
            miniEpgSeenFirst = true
            delay(1_600L)
            zapPillVisible = false
        }
    }

    // v0.6.6+ crossfade: dim the outgoing frame briefly on zap, then clear the dim
    // once the new channel reports its first frame (telemetry height) or an error
    // card takes over. A black overlay is used because SurfaceView ignores alpha.
    LaunchedEffect(channel.key, inPip) {
        if (!inPip) crossfadeAnim.animateTo(0.55f, animationSpec = tween(140))
    }
    LaunchedEffect(telemetry.height, diagnosis, inPip) {
        if (inPip || diagnosis != null || telemetry.height > 0) {
            crossfadeAnim.animateTo(0f, animationSpec = tween(240))
        }
    }

    DisposableEffect(player, subtitleDelayMs, channel.key) {
        if (player != null && subtitleDelayMs > 0) {
            val listener = SubtitleDelayListener({ playerViewRef?.subtitleView }, subtitleDelayMs)
            player.addListener(listener)
            onDispose {
                player.removeListener(listener)
                listener.release()
            }
        } else {
            onDispose {}
        }
    }

    BackHandler(enabled = locked && !inPip) {
        controlsVisible = true
        showUnlockHint = true
        unlockHintNonce++
        interactionNonce++
    }

    LaunchedEffect(unlockHintNonce) {
        if (showUnlockHint) {
            delay(2_200L)
            showUnlockHint = false
        }
    }

    LaunchedEffect(remoteOsdNonce) {
        if (remoteOsdNonce > 0) {
            controlsVisible = !controlsVisible
            interactionNonce++
        }
    }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var showCodecHud by remember { mutableStateOf(showCodecHudInitial) }
    var drawerOpen by remember { mutableStateOf(false) }
    var activeSheet by remember { mutableStateOf(PlayerSheet.NONE) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    var hudKind by remember { mutableStateOf(HudKind.NONE) }
    var hudValue by remember { mutableFloatStateOf(0f) }
    var hudText by remember { mutableStateOf("") }
    var hudNonce by remember { mutableIntStateOf(0) }

    var sleepRemainingSec by remember { mutableLongStateOf(0L) }
    var scheduleList by remember { mutableStateOf<List<EpgProgramme>>(emptyList()) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val headerClockText = remember(nowMs) {
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(nowMs))
    }

    var probeResults by remember(channel.key) { mutableStateOf<Map<Int, MirrorProbeResult>>(emptyMap()) }
    var probingMirrors by remember(channel.key) { mutableStateOf(false) }

    val castState by castController.state.collectAsState()
    val nowNext = remember(channel, nowNextMap) {
        channel.epgLookupKeys().firstNotNullOfOrNull { nowNextMap[it] }
    }

    LaunchedEffect(controlsVisible, interactionNonce, isPlaying, drawerOpen, activeSheet, diagnosis) {
        if (controlsVisible && isPlaying && diagnosis == null && !drawerOpen && activeSheet == PlayerSheet.NONE) {
            delay(4_500L)
            controlsVisible = false
        }
    }

    LaunchedEffect(hudNonce) {
        if (hudKind != HudKind.NONE) {
            delay(1_100L)
            hudKind = HudKind.NONE
        }
    }

    LaunchedEffect(statusToast) {
        if (statusToast != null) {
            delay(3_200L)
            onDismissStatusToast()
        }
    }

    LaunchedEffect(sleepRemainingSec > 0L) {
        while (sleepRemainingSec > 0L) {
            delay(1_000L)
            sleepRemainingSec--
            if (sleepRemainingSec == 0L) onSleepExpire()
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    var hudBufferText by remember { mutableStateOf("") }
    var hudGraphBitrates by remember { mutableStateOf<List<Float>>(emptyList()) }
    var hudGraphBuffered by remember { mutableStateOf<List<Float>>(emptyList()) }
    // Localized HUD labels resolved in composition (tr() is @Composable; the ticker
    // effect below runs outside composition and must only use plain strings).
    val hudBufferLabel = tr("بافر", "Buffer")
    val hudBehindLabel = tr("عقب از زنده", "Behind live")
    val hudStallsLabel = tr("توقف‌ها", "Stalls")

    // v0.6.6 HUD buffer-health line, refreshed every second while the HUD is visible.
    LaunchedEffect(player, showCodecHud, telemetry.rebufferCount, telemetry.bitrateBps) {
        val p = player
        if (!showCodecHud || p == null) {
            hudBufferText = ""
            return@LaunchedEffect
        }
        while (true) {
            hudBufferText = runCatching {
                val pos = p.currentPosition
                val buf = p.bufferedPosition
                val bufferedSec = if (buf == C.TIME_UNSET || buf < 0L) 0L else (buf - pos).coerceAtLeast(0L) / 1000L
                val dur = p.duration
                val behindSec = if (p.isCurrentWindowDynamic && dur != C.TIME_UNSET && dur > 0L) {
                    (dur - pos).coerceAtLeast(0L) / 1000L
                } else {
                    -1L
                }
                val parts = ArrayList<String>(3)
                parts.add("$hudBufferLabel ${bufferedSec}s")
                if (behindSec >= 0L) parts.add("$hudBehindLabel ${behindSec}s")
                parts.add("$hudStallsLabel ${telemetry.rebufferCount}")
                hudGraphBitrates = (hudGraphBitrates + telemetry.bitrateBps.toFloat()).takeLast(60)
                hudGraphBuffered = (hudGraphBuffered + bufferedSec.toFloat()).takeLast(60)
                parts.joinToString(" · ")
            }.getOrDefault("")
            delay(1_000L)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerSize = it }
    ) {
        val videoModifier = when (aspectMode) {
            AspectMode.RATIO_16_9 -> Modifier.fillMaxWidth().aspectRatio(16f / 9f).align(Alignment.Center)
            AspectMode.RATIO_4_3 -> Modifier.fillMaxHeight().aspectRatio(4f / 3f).align(Alignment.Center)
            else -> Modifier.fillMaxSize()
        }.graphicsLayer(scaleX = zoomScale, scaleY = zoomScale)

        val resizeMode = when (aspectMode) {
            AspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            AspectMode.FILL, AspectMode.RATIO_16_9, AspectMode.RATIO_4_3 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            AspectMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        }

        if (player != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        keepScreenOn = true
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        this.player = player
                        this.resizeMode = resizeMode
                        applySubtitleAppearance(this, subtitleSize, subtitleStyle)
                        playerViewRef = this
                    }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                    view.resizeMode = resizeMode
                    applySubtitleAppearance(view, subtitleSize, subtitleStyle)
                    if (playerViewRef !== view) playerViewRef = view
                },
                modifier = videoModifier,
            )
            DisposableEffect(Unit) { onDispose {} }
        }

        // Crossfade dim overlay: above the video, below gestures and controls.
        if (!inPip && player != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = crossfadeAnim.value)),
            )
        }

        // Gesture Layer (disabled in PiP)
        if (!inPip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(locked) {
                        detectTapGestures(
                            onTap = {
                                if (drawerOpen) {
                                    drawerOpen = false
                                } else {
                                    controlsVisible = !controlsVisible
                                    interactionNonce++
                                }
                            },
                            onDoubleTap = {
                                if (!locked) {
                                    if (zoomScale > 1.05f) {
                                        zoomScale = 1f
                                        hudKind = HudKind.ZOOM
                                        hudText = "1.0×"
                                        hudNonce++
                                    } else {
                                        aspectMode = aspectMode.next()
                                        hudKind = HudKind.ASPECT
                                        hudText = if (lang == AppLanguage.FA) aspectMode.labelFa else aspectMode.labelEn
                                        hudNonce++
                                    }
                                }
                            },
                        )
                    }
                    .pointerInput(locked, containerSize) {
                        if (locked) return@pointerInput
                        detectVerticalDragGestures { change, dragAmount ->
                            if (drawerOpen || containerSize.width <= 0 || containerSize.height <= 0) return@detectVerticalDragGestures
                            val delta = -dragAmount / (containerSize.height * 0.65f)
                            val isLeftHalf = change.position.x < containerSize.width * 0.5f
                            if (isLeftHalf) {
                                hudValue = onAdjustBrightness(delta)
                                hudKind = HudKind.BRIGHTNESS
                                hudText = "${(hudValue * 100).roundToInt()}%"
                            } else {
                                hudValue = onAdjustVolume(delta)
                                hudKind = HudKind.VOLUME
                                hudText = "${(hudValue * 100).roundToInt()}%"
                            }
                            hudNonce++
                        }
                    }
                    .pointerInput(locked) {
                        if (locked) return@pointerInput
                        detectTransformGestures { _, _, zoom, _ ->
                            if (zoom != 1f && !drawerOpen) {
                                zoomScale = (zoomScale * zoom).coerceIn(1f, 2.5f)
                                hudKind = HudKind.ZOOM
                                hudText = String.format(java.util.Locale.US, "%.1f×", zoomScale)
                                hudNonce++
                            }
                        }
                    }
            )
        }

        if (isBuffering && diagnosis == null && !inPip && !firstFrameEver) {
            CircularProgressIndicator(
                color = palette.accent,
                strokeWidth = 3.dp,
                modifier = Modifier.align(Alignment.Center).size(46.dp),
            )
        }

        // v0.6.6: after the first frame has rendered, buffering is a small corner pill
        // over the (kept) last frame instead of a big center spinner.
        if (isBuffering && diagnosis == null && !inPip && firstFrameEver) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .safeDrawingPadding()
                    .padding(start = 14.dp, top = 62.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color(0xB3000000))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = palette.accent,
                    strokeWidth = 2.dp,
                )
                Text(
                    text = tr("بافرینگ…", "Buffering…"),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
            }
        }

        // Calm playback recovery card with automatic mirror checks and a simple retry path
        if (diagnosis != null && !inPip) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xF00B101B))
                    .border(
                        1.dp,
                        (if (diagnosis.likelyGeoBlocked) palette.gold else palette.liveRed).copy(alpha = 0.55f),
                        RoundedCornerShape(22.dp),
                    )
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = channel.cleanName,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Text(
                    text = if (lang == AppLanguage.FA) diagnosis.messageFa else diagnosis.messageEn,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (diagnosis.likelyGeoBlocked) Color(0xFFFDE68A) else Color(0xFFFCA5A5),
                    textAlign = TextAlign.Center,
                )
                diagnosis.statusCode?.let { statusCode ->
                    val statusDetail = when (statusCode) {
                        401 -> tr(
                            "کد 401: ممکن است ورود یا مجوز منبع لازم باشد.",
                            "HTTP 401: the source may require valid authorization.",
                        )
                        403 -> tr(
                            "کد 403: منبع دسترسی را نپذیرفت؛ ممکن است هدر یا مجوز لازم باشد.",
                            "HTTP 403: the source denied access; a required header or permission may be missing.",
                        )
                        451 -> tr(
                            "کد 451: منبع محدودیت منطقه‌ای یا قانونی اعلام کرده است.",
                            "HTTP 451: the source reports a regional or legal restriction.",
                        )
                        else -> tr(
                            "کد پاسخ سرور: HTTP $statusCode",
                            "Server response: HTTP $statusCode",
                        )
                    }
                    Text(
                        text = statusDetail,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                        textAlign = TextAlign.Center,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color(0xFF04101B)),
                    ) {
                        Icon(Icons.Filled.Refresh, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr("تلاش مجدد", "Retry"), fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = onOpenExternal) {
                        Text("VLC/MX", color = palette.accent)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(onClick = { activeSheet = PlayerSheet.MIRRORS }) {
                        Icon(AppIcons.Radar, null, tint = palette.textSecondary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "${tr("تست لینک‌ها", "Ping Mirrors")} (${channel.sources.size})",
                            color = palette.textSecondary,
                        )
                    }
                    TextButton(onClick = onBack) {
                        Text(tr("بازگشت", "Back"), color = palette.textMuted)
                    }
                }
            }
        }

        // Failover / Status Toast Pill
        AnimatedVisibility(
            visible = statusToast != null && !inPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 64.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xE0101728))
                    .border(1.dp, palette.accent.copy(alpha = 0.6f), RoundedCornerShape(24.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(statusToast.orEmpty(), style = MaterialTheme.typography.labelMedium, color = palette.accent)
            }
        }

        // Gesture HUD Pill
        AnimatedVisibility(
            visible = hudKind != HudKind.NONE && !inPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xD90A0E18))
                    .border(1.dp, palette.strokeStrong, RoundedCornerShape(18.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val icon = when (hudKind) {
                    HudKind.BRIGHTNESS -> AppIcons.Brightness
                    HudKind.VOLUME -> if (hudValue <= 0.01f) AppIcons.VolumeOff else AppIcons.Volume
                    HudKind.ZOOM, HudKind.ASPECT, HudKind.NONE -> AppIcons.Aspect
                }
                Icon(icon, null, tint = palette.accent, modifier = Modifier.size(22.dp))
                Text(hudText, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
            }
        }

        // Codec Nerd HUD
        if (showCodecHud && !inPip && telemetry.summary().isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .safeDrawingPadding()
                    .padding(top = if (controlsVisible) 62.dp else 12.dp, end = 14.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xB3000000))
                    .border(0.6.dp, palette.accent.copy(alpha = 0.4f), RoundedCornerShape(9.dp))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Column {
                    Text(telemetry.summary(), style = MaterialTheme.typography.labelSmall, color = palette.accent)
                    if (hudBufferText.isNotBlank()) {
                        Text(
                            hudBufferText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.78f),
                        )
                    }
                    if (hudGraphBitrates.size >= 2 && hudGraphBuffered.size >= 2) {
                        Spacer(Modifier.height(4.dp))
                        HudSparkline(
                            bitrates = hudGraphBitrates,
                            bufferedSec = hudGraphBuffered,
                            accent = palette.accent,
                            secondary = palette.emerald,
                        )
                    }
                }
            }
        }

        // Main Frosted Cinema Controls Overlay
        AnimatedVisibility(
            visible = (controlsVisible || diagnosis != null) && !inPip && !drawerOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (locked) {
                Box(Modifier.fillMaxSize().safeDrawingPadding().padding(18.dp)) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .clip(RoundedCornerShape(26.dp))
                            .background(Color(0xD90A0E18))
                            .border(1.2.dp, palette.accent, RoundedCornerShape(26.dp))
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = {
                                        showUnlockHint = true
                                        unlockHintNonce++
                                        interactionNonce++
                                    },
                                    onDoubleTap = {
                                        locked = false
                                        showUnlockHint = false
                                        interactionNonce++
                                    },
                                    onLongPress = {
                                        locked = false
                                        showUnlockHint = false
                                        interactionNonce++
                                    },
                                )
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(AppIcons.Unlock, null, tint = palette.accent, modifier = Modifier.size(20.dp))
                        Column {
                            Text(
                                text = tr("صفحه قفل است", "Touch Locked"),
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = if (showUnlockHint) {
                                    tr("دوبار لمس یا نگه دارید تا باز شود", "Double-tap or hold to unlock")
                                } else {
                                    tr("دوبار لمس / نگه‌داشتن", "Double-tap / hold")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (showUnlockHint) palette.gold else palette.accent,
                            )
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize()) {
                    // Top Gradient & Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Brush.verticalGradient(listOf(Color(0xDC000000), Color.Transparent)))
                            .safeDrawingPadding()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White)
                        }
                        ChannelLogo(channel.cleanName, channel.logoUrl, size = 36.dp, cornerRadius = 9.dp)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                LivePulseDot()
                                channel.number?.let {
                                    Text(
                                        "#$it",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.accent,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                Text(
                                    text = channel.cleanName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                QualityBadge(channel.quality)
                                // Engine indicator: the built-in player is the default Media3 engine.
                                Text(
                                    text = "Media3",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.accent,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(palette.accent.copy(alpha = 0.14f))
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                                // v0.6.6 live quality chip: resolution + fps + bitrate from telemetry.
                                val qualityChip = buildString {
                                    if (telemetry.height > 0) append("${telemetry.height}p")
                                    if (telemetry.fps > 1f) {
                                        if (isNotEmpty()) append(" · ")
                                        append("${telemetry.fps.roundToInt()}fps")
                                    }
                                    val br = Formatters.formatBitrate(telemetry.bitrateBps)
                                    if (br.isNotEmpty()) {
                                        if (isNotEmpty()) append(" · ")
                                        append(br)
                                    }
                                }
                                if (qualityChip.isNotBlank()) {
                                    Text(
                                        text = qualityChip,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.emerald,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(palette.emerald.copy(alpha = 0.14f))
                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                            if (channel.sources.size > 1) {
                                Text(
                                    text = "${tr("لینک", "Mirror")} ${mirrorIdx + 1}/${channel.sources.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.72f),
                                    maxLines = 1,
                                )
                            }
                            // v0.6.6 header EPG progress: slim bar + programme end time.
                            nowNext?.now?.let { live ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    EpgProgressBar(
                                        live.progress(nowMs),
                                        modifier = Modifier.weight(1f),
                                        height = 2.5.dp,
                                    )
                                    Text(
                                        text = Formatters.formatClock(live.stopMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.72f),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        // v0.6.6 header wall-clock (updates with the shared minute ticker).
                        Text(
                            text = headerClockText,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                            modifier = Modifier.padding(end = 2.dp),
                        )
                        IconButton(onClick = { onToggleFavorite(); interactionNonce++ }, modifier = Modifier.size(36.dp)) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                contentDescription = tr("علاقه‌مندی", "Favorite"),
                                tint = if (isFavorite) palette.rose else Color.White,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        // v0.6.6 share: send the current mirror link via the system chooser.
                        val shareContext = LocalContext.current
                        IconButton(
                            onClick = {
                                interactionNonce++
                                runCatching {
                                    if (channel.sources.isNotEmpty()) {
                                        val shareUrl = channel.sources.getOrElse(mirrorIdx) { channel.sources.first() }.url
                                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, shareUrl)
                                            putExtra(Intent.EXTRA_TITLE, channel.cleanName)
                                        }
                                        shareContext.startActivity(Intent.createChooser(sendIntent, channel.cleanName))
                                    }
                                }
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Share,
                                contentDescription = tr("اشتراک‌گذاری لینک", "Share link"),
                                tint = Color.White,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        IconButton(onClick = { activeSheet = PlayerSheet.CAST; interactionNonce++ }, modifier = Modifier.size(36.dp)) {
                            Icon(
                                AppIcons.Cast,
                                tr("ارسال به تلویزیون", "Cast"),
                                tint = if (castState.connectedDevice != null) palette.emerald else Color.White,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            IconButton(onClick = onEnterPip, modifier = Modifier.size(36.dp)) {
                                Icon(AppIcons.PiP, tr("تصویر در تصویر", "PiP"), tint = Color.White, modifier = Modifier.size(19.dp))
                            }
                        }
                        IconButton(onClick = { locked = true; interactionNonce++ }, modifier = Modifier.size(36.dp)) {
                            Icon(AppIcons.Lock, tr("قفل لمس", "Lock"), tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }

                    // Center Quick Zap Controls (hidden while error card is shown in center)
                    if (diagnosis == null) {
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalArrangement = Arrangement.spacedBy(26.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassCircleButton(AppIcons.SkipPrev, 48.dp) { onPrev(); interactionNonce++ }
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(palette.accent.copy(alpha = 0.92f))
                                    .clickable { onTogglePlayPause(); interactionNonce++ },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) AppIcons.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = null,
                                    tint = Color(0xFF04101B),
                                    modifier = Modifier.size(34.dp),
                                )
                            }
                            GlassCircleButton(AppIcons.SkipNext, 48.dp) { onNext(); interactionNonce++ }
                        }
                    }

                    // Bottom Gradient: Now/Next EPG + Horizontally Scrollable Action Pills
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE8000000))))
                            .safeDrawingPadding()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (audioOnly && !inPip) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xCC070B14))
                                    .border(1.dp, palette.accent.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(AppIcons.Radio, null, tint = palette.accent, modifier = Modifier.size(22.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = tr("حالت رادیو (فقط صدا)", "Radio / Audio-Only Mode"),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = palette.accent,
                                        )
                                        Text(
                                            text = tr("دکود ویدیو برای صرفه‌جویی در باتری و اینترنت متوقف است", "Video decoding paused to save battery & data"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White.copy(alpha = 0.7f),
                                        )
                                    }
                                    TextButton(onClick = onToggleAudioOnly) {
                                        Text(tr("ویدیو", "Video"), color = palette.accent)
                                    }
                                }
                            }
                        }
                        if (digitBuffer.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xEE0B1222))
                                    .border(1.5.dp, palette.accent, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = "CH ${digitBuffer}_",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = palette.accent,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        if (recordingState.isRecording) {
                            val rMin = recordingState.elapsedSec / 60
                            val rSec = recordingState.elapsedSec % 60
                            val rMb = Formatters.formatBytes(recordingState.bytesWritten)
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.liveRed.copy(alpha = 0.24f))
                                    .border(0.9.dp, palette.liveRed, RoundedCornerShape(10.dp))
                                    .clickable { onToggleRecording() }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LivePulseDot(color = palette.liveRed, size = 7.dp)
                                Text(
                                    text = if (recordingState.channelKey == channel.key) {
                                        "REC %02d:%02d · %s".format(rMin, rSec, rMb.ifBlank { "0 MB" })
                                    } else {
                                        "${tr("ضبط", "REC")} ${recordingState.channelName} · %02d:%02d · %s".format(
                                            rMin, rSec, rMb.ifBlank { "0 MB" },
                                        )
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (sleepRemainingSec > 0L || (smartWeakNetEnabled && weakNetLevel != io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (smartWeakNetEnabled && weakNetLevel != io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL) {
                                    Text(
                                        text = "🛡 ${if (lang == AppLanguage.FA) weakNetLevel.labelFa else weakNetLevel.labelEn}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.emerald,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(99.dp))
                                            .background(palette.emerald.copy(alpha = 0.18f))
                                            .border(0.6.dp, palette.emerald.copy(alpha = 0.45f), RoundedCornerShape(99.dp))
                                            .clickable { activeSheet = PlayerSheet.TOOLS }
                                            .padding(horizontal = 9.dp, vertical = 3.dp),
                                    )
                                }
                                if (sleepRemainingSec > 0L) {
                                    val mins = (sleepRemainingSec + 59) / 60
                                    Text(
                                        text = "⏱ ${mins}m",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.gold,
                                    )
                                }
                            }
                        }
                        nowNext?.now?.let { live ->
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = live.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "${Formatters.formatClock(live.startMs)} – ${Formatters.formatClock(live.stopMs)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.72f),
                                    )
                                }
                                Spacer(Modifier.height(5.dp))
                                EpgProgressBar(live.progress(nowMs), modifier = Modifier.fillMaxWidth(), height = 3.dp)
                            }
                        }

                        // Calm, decluttered bottom controls: 4 essentials + Rotate (all extra tools live in More sheet)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlayerPill(AppIcons.ChannelsDrawer, tr("شبکه‌ها", "Channels")) {
                                drawerOpen = true
                            }
                            PlayerPill(AppIcons.Tracks, tr("کیفیت", "Quality")) {
                                activeSheet = PlayerSheet.TRACKS
                            }
                            PlayerPill(
                                AppIcons.Mirror,
                                if (channel.sources.size > 1) "${tr("لینک‌ها", "Mirrors")} (${channel.sources.size})"
                                else tr("لینک", "Source"),
                                highlighted = channel.sources.size > 1,
                            ) {
                                activeSheet = PlayerSheet.MIRRORS
                            }
                            PlayerPill(
                                Icons.Filled.MoreVert,
                                tr("بیشتر", "More"),
                                highlighted = recordingState.isRecording || audioOnly || sleepRemainingSec > 0L,
                            ) {
                                activeSheet = PlayerSheet.TOOLS
                            }
                            IconButton(
                                onClick = { onToggleOrientation(); interactionNonce++ },
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White.copy(alpha = 0.14f)),
                            ) {
                                Icon(
                                    AppIcons.Rotate,
                                    contentDescription = tr("چرخش صفحه", "Rotate"),
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Compact Android TV / mobile Mini-EPG zap preview when switching channels with controls hidden
        val zapNowNext = remember(channel.key, nowNextMap) {
            channel.epgLookupKeys().firstNotNullOfOrNull { nowNextMap[it] }
        }
        val zapQuality = if (telemetry.height > 0) "${telemetry.height}p" else ""
        PlayerMiniEpgBar(
            visible = showMiniEpgZap && !controlsVisible && !inPip && !drawerOpen && !locked && diagnosis == null,
            channel = channel,
            displayName = channel.cleanName,
            nowNext = zapNowNext,
            mirrorIndex = mirrorIdx,
            qualityLabel = zapQuality,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 18.dp),
        )

        // v0.6.6 zap OSD: brief channel pill on every switch, also with controls visible.
        AnimatedVisibility(
            visible = zapPillVisible && !inPip && !locked && diagnosis == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .safeDrawingPadding()
                .padding(top = 62.dp),
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = 340.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color(0xCC0A0E18))
                    .border(0.7.dp, palette.stroke, RoundedCornerShape(99.dp))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                channel.number?.let {
                    Text(
                        "#$it",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
                Text(
                    channel.cleanName,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (channel.sources.size > 1) {
                    Text(
                        "${tr("لینک", "Mirror")} ${mirrorIdx + 1}/${channel.sources.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                    )
                }
                zapNowNext?.now?.let { prog ->
                    Text(
                        prog.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Slide-over In-Player Channel Drawer
        AnimatedVisibility(
            visible = drawerOpen && !inPip,
            enter = slideInHorizontally { -it } + fadeIn(),
            exit = slideOutHorizontally { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterStart).fillMaxHeight(),
        ) {
            var q by remember { mutableStateOf("") }
            val visible = remember(queue, q, lang) {
                val query = q.trim().lowercase()
                if (query.isEmpty()) queue
                else queue.filter {
                    it.cleanName.lowercase().contains(query) ||
                        io.github.fourkings6114.iptv.data.GroupNames.display(it.group, lang).lowercase().contains(query) ||
                        it.number?.toString() == query
                }
            }
            Column(
                modifier = Modifier
                    .width(305.dp)
                    .fillMaxHeight()
                    .background(Color(0xEC090D16))
                    .border(1.dp, palette.stroke)
                    .safeDrawingPadding()
                    .padding(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${tr("لیست شبکه‌ها", "Channels")} (${visible.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                    IconButton(onClick = { drawerOpen = false }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Search, null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    BasicTextField(
                        value = q,
                        onValueChange = { q = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(color = Color.White),
                        cursorBrush = SolidColor(palette.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    items(visible, key = { "dr_${it.key}" }) { item ->
                        val active = item.key == channel.key
                        val nn = item.epgLookupKeys().firstNotNullOfOrNull { nowNextMap[it] }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(11.dp))
                                .background(if (active) palette.accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.04f))
                                .border(
                                    if (active) 1.dp else 0.dp,
                                    if (active) palette.accent else Color.Transparent,
                                    RoundedCornerShape(11.dp),
                                )
                                .clickable {
                                    onPickChannel(item)
                                    drawerOpen = false
                                }
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ChannelLogo(item.cleanName, item.logoUrl, size = 32.dp, cornerRadius = 7.dp)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = item.cleanName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) palette.accent else Color.White,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                nn?.now?.let {
                                    Text(
                                        text = it.title,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.55f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            QualityBadge(item.quality)
                        }
                    }
                }
            }
        }
    }

    // Bottom Sheets inside Player
    when (activeSheet) {
        PlayerSheet.MIRRORS -> {
            val fastestIdx = remember(probeResults) { StreamHealthChecker.fastestPlayableIndex(probeResults) }
            ModalBottomSheet(
                onDismissRequest = { activeSheet = PlayerSheet.NONE },
                containerColor = palette.bgElevated,
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = tr("لینک‌ها و تست سرعت", "Mirrors & Speed Test"),
                                style = MaterialTheme.typography.titleLarge,
                                color = palette.textPrimary,
                            )
                            TextButton(
                                enabled = !probingMirrors,
                                onClick = {
                                    probingMirrors = true
                                    probeResults = channel.sources.indices.associateWith {
                                        MirrorProbeResult(it, ProbeStatus.CHECKING)
                                    }
                                    scope.launch {
                                        val res = StreamHealthChecker.probeAll(streamClient, channel.sources) { i, r ->
                                            probeResults = probeResults + (i to r)
                                        }
                                        probeResults = res
                                        probingMirrors = false
                                    }
                                },
                            ) {
                                if (probingMirrors) {
                                    CircularProgressIndicator(strokeWidth = 2.dp, color = palette.accent, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                } else {
                                    Icon(AppIcons.Radar, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(tr("تست همه", "Ping All"), color = palette.accent)
                            }
                        }
                        if (fastestIdx != null && fastestIdx != mirrorIdx) {
                            Spacer(Modifier.height(4.dp))
                            Button(
                                onClick = {
                                    activeSheet = PlayerSheet.NONE
                                    onPickMirror(fastestIdx)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.emerald,
                                    contentColor = Color(0xFF04101B),
                                ),
                            ) {
                                Text(
                                    text = "${tr("انتخاب سریع‌ترین لینک", "Switch to Fastest")} (#${fastestIdx + 1} · ${probeResults[fastestIdx]?.latencyMs ?: 0}ms)",
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    itemsIndexed(channel.sources) { idx, src ->
                        val active = idx == mirrorIdx
                        val probe = probeResults[idx]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) palette.accent.copy(alpha = 0.18f) else palette.card)
                                .border(
                                    if (active) 1.2.dp else 0.7.dp,
                                    if (active) palette.accent else palette.stroke,
                                    RoundedCornerShape(14.dp),
                                )
                                .clickable {
                                    activeSheet = PlayerSheet.NONE
                                    onPickMirror(idx)
                                }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = src.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (active) palette.accent else palette.textPrimary,
                                )
                                val host = runCatching { src.url.toUri().host.orEmpty() }.getOrDefault("")
                                Text(
                                    text = host.ifBlank { src.url.take(48) },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (probe != null) {
                                MirrorProbeBadge(probe)
                                Spacer(Modifier.width(6.dp))
                            }
                            QualityBadge(src.quality)
                            if (active) {
                                Spacer(Modifier.width(8.dp))
                                Text("✓", color = palette.accent, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    item { Spacer(Modifier.height(20.dp)) }
                }
            }
        }
        PlayerSheet.CAST -> {
            val activeSource = channel.sources.getOrElse(mirrorIdx) { channel.primarySource }
            CastPickerSheet(
                castController = castController,
                channel = channel,
                source = activeSource,
                liveTitle = nowNext?.now?.title,
                onDismiss = { activeSheet = PlayerSheet.NONE },
            )
        }
        PlayerSheet.TRACKS -> {
            if (player != null) {
                ModalBottomSheet(
                    onDismissRequest = { activeSheet = PlayerSheet.NONE },
                    containerColor = palette.bgElevated,
                ) {
                    TracksSheetContent(
                        player = player,
                        tracks = tracks,
                        onAudioSelected = { langCode -> if (langCode.isNotBlank()) onSaveChannelAudioLang(langCode) },
                        onSubtitleSelected = { langCode -> onSaveChannelSubLang(langCode) },
                        onDone = { activeSheet = PlayerSheet.NONE },
                    )
                }
            }
        }
        PlayerSheet.SCHEDULE -> {
            ModalBottomSheet(
                onDismissRequest = { activeSheet = PlayerSheet.NONE },
                containerColor = palette.bgElevated,
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        Text(
                            text = "${tr("جدول پخش", "Schedule")} · ${channel.cleanName}",
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.textPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    if (scheduleList.isEmpty()) {
                        item {
                            Text(
                                text = tr("راهنمای برنامه‌ای برای این شبکه ثبت نشده است.", "No EPG schedule available for this channel."),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted,
                                modifier = Modifier.padding(vertical = 20.dp),
                            )
                        }
                    } else {
                        items(scheduleList) { prog ->
                            val live = prog.isLive(nowMs)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(if (live) palette.accent.copy(alpha = 0.16f) else palette.card)
                                    .border(
                                        if (live) 1.dp else 0.6.dp,
                                        if (live) palette.accent else palette.stroke,
                                        RoundedCornerShape(13.dp),
                                    )
                                    .padding(12.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (live) LivePulseDot(palette.accent, 6.dp, animated = false)
                                    Text(
                                        text = "${Formatters.formatDayClock(prog.startMs, lang)} – ${Formatters.formatClock(prog.stopMs)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (live) palette.accent else palette.textMuted,
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(prog.title, style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                                if (prog.description.isNotBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(prog.description, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(22.dp)) }
                }
            }
        }
        PlayerSheet.SLEEP_TIMER -> {
            ModalBottomSheet(
                onDismissRequest = { activeSheet = PlayerSheet.NONE },
                containerColor = palette.bgElevated,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = tr("تایمر خواب (توقف خودکار)", "Sleep Timer"),
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary,
                    )
                    listOf(0, 15, 30, 45, 60, 90, 120).forEach { mins ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.card)
                                .clickable {
                                    sleepRemainingSec = mins * 60L
                                    activeSheet = PlayerSheet.NONE
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (mins == 0) tr("خاموش", "Off") else "$mins ${tr("دقیقه", "minutes")}",
                                style = MaterialTheme.typography.bodyLarge,
                                color = palette.textPrimary,
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
        PlayerSheet.TOOLS -> {
            ModalBottomSheet(
                onDismissRequest = { activeSheet = PlayerSheet.NONE },
                containerColor = palette.bgElevated,
            ) {
                val tools = listOf(
                    PlayerToolTile(
                        AppIcons.Guide,
                        tr("راهنمای EPG", "TV Guide"),
                        tint = palette.textPrimary,
                    ) {
                        scope.launch {
                            scheduleList = onLoadSchedule(channel)
                            activeSheet = PlayerSheet.SCHEDULE
                        }
                    },
                    PlayerToolTile(
                        AppIcons.Aspect,
                        if (lang == AppLanguage.FA) aspectMode.labelFa else aspectMode.labelEn,
                        tint = palette.textPrimary,
                    ) {
                        aspectMode = aspectMode.next()
                        onSaveChannelAspect(aspectMode)
                        zoomScale = 1f
                        interactionNonce++
                    },
                    PlayerToolTile(
                        AppIcons.Radio,
                        if (audioOnly) tr("پخش ویدیو", "Show Video") else tr("حالت رادیو", "Audio Only"),
                        active = audioOnly,
                        tint = if (audioOnly) palette.accent else palette.textPrimary,
                    ) {
                        onToggleAudioOnly()
                        activeSheet = PlayerSheet.NONE
                    },
                    PlayerToolTile(
                        AppIcons.Speed,
                        if (smartWeakNetEnabled) tr("ضدلگ: روشن", "Anti-Stall: ON") else tr("ضدلگ: خاموش", "Anti-Stall: OFF"),
                        active = smartWeakNetEnabled,
                        tint = if (smartWeakNetEnabled) palette.emerald else palette.textPrimary,
                    ) {
                        onToggleSmartWeakNet()
                    },
                    PlayerToolTile(
                        AppIcons.Record,
                        if (recordingState.isRecording) tr("توقف ضبط", "Stop REC") else tr("ضبط REC", "Record"),
                        active = recordingState.isRecording,
                        tint = if (recordingState.isRecording) palette.liveRed else palette.textPrimary,
                    ) {
                        onToggleRecording()
                        activeSheet = PlayerSheet.NONE
                    },
                    PlayerToolTile(
                        AppIcons.FloatingWindow,
                        tr("پنجره شناور", "Float"),
                        tint = palette.textPrimary,
                    ) {
                        activeSheet = PlayerSheet.NONE
                        onEnterFloating()
                    },
                    PlayerToolTile(
                        AppIcons.MultiView,
                        tr("چندتصویره", "Multi-View"),
                        tint = palette.textPrimary,
                    ) {
                        activeSheet = PlayerSheet.NONE
                        onOpenMultiView()
                    },
                    PlayerToolTile(
                        AppIcons.Equalizer,
                        if (audioBoostPct > 100) "${tr("صدا", "Boost")} ${audioBoostPct}%" else tr("تقویت صدا", "Audio Boost"),
                        active = audioBoostPct > 100,
                        tint = if (audioBoostPct > 100) palette.accent else palette.textPrimary,
                    ) {
                        onCycleAudioBoost()
                    },
                    PlayerToolTile(
                        AppIcons.Rewind,
                        tr("عقب ۱۵ ثانیه", "Rewind 15s"),
                        tint = palette.textPrimary,
                    ) {
                        onSeekRelativeMs(-15_000L)
                        activeSheet = PlayerSheet.NONE
                    },
                    PlayerToolTile(
                        AppIcons.Forward,
                        tr("پرش به زنده", "Jump Live"),
                        tint = palette.textPrimary,
                    ) {
                        onJumpToLive()
                        activeSheet = PlayerSheet.NONE
                    },
                    PlayerToolTile(
                        AppIcons.Timer,
                        if (sleepRemainingSec > 0L) "${(sleepRemainingSec + 59) / 60}m" else tr("تایمر خواب", "Sleep Timer"),
                        active = sleepRemainingSec > 0L,
                        tint = if (sleepRemainingSec > 0L) palette.gold else palette.textPrimary,
                    ) {
                        activeSheet = PlayerSheet.SLEEP_TIMER
                    },
                    PlayerToolTile(
                        AppIcons.Activity,
                        if (preferLibVlcSaved) {
                            tr("موتور LibVLC (ذخیره‌شده)", "LibVLC engine (saved)")
                        } else {
                            tr("موتور جایگزین LibVLC", "LibVLC fallback")
                        },
                        tint = if (preferLibVlcSaved) palette.accent else palette.textPrimary,
                        active = preferLibVlcSaved,
                    ) {
                        activeSheet = PlayerSheet.NONE
                        onOpenLibVlc()
                    },
                    PlayerToolTile(
                        AppIcons.External,
                        "VLC / MX",
                        tint = palette.textPrimary,
                    ) {
                        activeSheet = PlayerSheet.NONE
                        onOpenExternal()
                    },
                    // v0.6.6 per-channel buffer preset cycle (saved override; global default when blank).
                    PlayerToolTile(
                        AppIcons.Activity,
                        when (channelBufferPresetId) {
                            BufferPreset.LOW_LATENCY.id -> tr("بافر: تأخیر کم", "Buffer: Low latency")
                            BufferPreset.HIGH_STABILITY.id -> tr("بافر: پایداری بالا", "Buffer: High stability")
                            BufferPreset.WEAK_NETWORK.id -> tr("بافر: شبکه ضعیف", "Buffer: Weak network")
                            else -> tr("بافر: پیش‌فرض همگانی", "Buffer: Global default")
                        },
                        active = channelBufferPresetId.isNotBlank(),
                        tint = if (channelBufferPresetId.isNotBlank()) palette.accent else palette.textPrimary,
                    ) {
                        activeSheet = PlayerSheet.NONE
                        onCycleChannelBuffer()
                    },
                    // v0.6.6+ Sport Mode one-touch preset (AFR + low-latency buffer).
                    PlayerToolTile(
                        AppIcons.Activity,
                        if (sportModeActive) tr("حالت ورزش ✓", "Sport Mode ✓") else tr("حالت ورزش", "Sport Mode"),
                        active = sportModeActive,
                        tint = if (sportModeActive) palette.emerald else palette.textPrimary,
                    ) {
                        activeSheet = PlayerSheet.NONE
                        onToggleSportMode()
                    },
                )
                PlayerToolsContainer {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tr("ابزارهای پخش", "Player Tools"),
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                        TextButton(
                            onClick = {
                                showCodecHud = !showCodecHud
                                activeSheet = PlayerSheet.NONE
                            },
                        ) {
                            Text(
                                text = if (showCodecHud) tr("مخفی آمار کدک", "Hide Stats") else tr("آمار کدک", "Codec Stats"),
                                color = palette.accent,
                            )
                        }
                    }
                    tools.chunked(3).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowItems.forEach { tile ->
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (tile.active) tile.tint.copy(alpha = 0.16f) else palette.card)
                                        .border(
                                            if (tile.active) 1.dp else 0.7.dp,
                                            if (tile.active) tile.tint else palette.stroke,
                                            RoundedCornerShape(14.dp),
                                        )
                                        .clickable(onClick = tile.onClick)
                                        .padding(horizontal = 6.dp, vertical = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(tile.icon, contentDescription = null, tint = tile.tint, modifier = Modifier.size(21.dp))
                                    Text(
                                        text = tile.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (tile.active) tile.tint else palette.textSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
        PlayerSheet.NONE -> {}
    }
}

