package io.github.fourkings6114.iptv.ui.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.data.LibVlcPlaybackSpec
import io.github.fourkings6114.iptv.data.StreamSource
import io.github.fourkings6114.iptv.data.StreamingTrafficGuard
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.theme.FourKingsTheme
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette
import java.lang.reflect.Constructor
import java.lang.reflect.Proxy
import kotlinx.coroutines.delay

private const val LIBVLC_DIAGNOSTICS_TAG = "FourKingsLibVlc"

private enum class LibVlcPlaybackStatus {
    LOADING,
    PLAYING,
    PAUSED,
    ENDED,
    ERROR,
    LIBRARY_MISSING,
}

/** Optional embedded LibVLC player. The LibVLC AAR is supplied locally by the app builder. */
class LibVlcPlayerActivity : ComponentActivity() {
    private lateinit var app: FourKingsApp
    private var spec: LibVlcPlaybackSpec? = null
    private var automaticFallback = false
    private var videoHost: FrameLayout? = null
    private var controller: ReflectiveLibVlcController? = null
    private var streamGuardHandle: StreamingTrafficGuard.SessionHandle? = null
    private var appliedDisplayModeId: Int? = null

    private var playbackStatus by mutableStateOf(LibVlcPlaybackStatus.LOADING)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as FourKingsApp
        automaticFallback = intent.getBooleanExtra(EXTRA_AUTOMATIC_FALLBACK, false)
        spec = readPlaybackSpec()
        if (spec == null) {
            finish()
            return
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        setContent {
            val settings by app.prefs.settings.collectAsState()
            FourKingsTheme(
                language = settings.language,
                accent = settings.accent,
                appFontScale = settings.appFontScale,
                reducedMotion = settings.batterySaver,
            ) {
                LibVlcPlayerScreen(
                    spec = spec!!,
                    status = playbackStatus,
                    automaticFallback = automaticFallback,
                    onBack = { finish() },
                    onTogglePlayback = { controller?.togglePlayback() },
                    onRetry = {
                        val active = controller
                        if (active == null) videoHost?.let(::attachPlayer)
                        else active.retry()
                    },
                    onVideoHost = { host ->
                        videoHost = host
                        if (controller == null && playbackStatus != LibVlcPlaybackStatus.LIBRARY_MISSING) {
                            attachPlayer(host)
                        }
                    },
                )
            }
        }
    }

    private fun readPlaybackSpec(): LibVlcPlaybackSpec? {
        val url = intent.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() } ?: return null
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val userAgent = intent.getStringExtra(EXTRA_USER_AGENT).orEmpty()
        val cacheMs = intent.getIntExtra(
            EXTRA_NETWORK_CACHING_MS,
            LibVlcPlaybackSpec.DEFAULT_NETWORK_CACHING_MS,
        )
        return LibVlcPlaybackSpec.from(
            source = StreamSource(url = url, label = title, userAgent = userAgent),
            title = title,
            networkCachingMs = cacheMs,
            deinterlace = intent.getBooleanExtra(EXTRA_DEINTERLACE, false),
        )
    }

    /** v0.6.6+ AFR for LibVLC: same panel-mode policy as the Media3 player. */
    private fun applyLibVlcFrameRate(contentFps: Float) {
        if (!app.prefs.current.autoFrameRate) {
            resetLibVlcDisplayMode()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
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

    private fun resetLibVlcDisplayMode() {
        if (appliedDisplayModeId == null) return
        appliedDisplayModeId = null
        runCatching {
            window.attributes = window.attributes.apply { preferredDisplayModeId = 0 }
        }
    }

    private fun attachPlayer(host: FrameLayout) {
        if (!ReflectiveLibVlcController.isAvailable(this)) {
            playbackStatus = LibVlcPlaybackStatus.LIBRARY_MISSING
            return
        }
        val created = ReflectiveLibVlcController(
            this,
            spec!!,
            onVideoFps = { fps ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) applyLibVlcFrameRate(fps)
                }
            },
        ) { next ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) playbackStatus = next
            }
        }
        try {
            created.attach(host)
            controller = created
        } catch (error: Exception) {
            Log.e(
                LIBVLC_DIAGNOSTICS_TAG,
                "LibVLC setup failed at ${created.setupStage} (${error.javaClass.simpleName}); stream details omitted",
            )
            created.release()
            playbackStatus = LibVlcPlaybackStatus.ERROR
        } catch (error: LinkageError) {
            Log.e(
                LIBVLC_DIAGNOSTICS_TAG,
                "LibVLC native setup failed at ${created.setupStage} (${error.javaClass.simpleName}); stream details omitted",
            )
            created.release()
            playbackStatus = LibVlcPlaybackStatus.ERROR
        }
    }

    override fun onStart() {
        super.onStart()
        if (streamGuardHandle == null) streamGuardHandle = app.acquireStreamGuard()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        controller?.onActivityResumed()
    }

    override fun onPause() {
        controller?.onActivityPaused()
        super.onPause()
    }

    override fun onStop() {
        resetLibVlcDisplayMode()
        streamGuardHandle?.release()
        streamGuardHandle = null
        super.onStop()
    }

    override fun onDestroy() {
        controller?.release()
        controller = null
        streamGuardHandle?.release()
        streamGuardHandle = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                controller?.togglePlayback()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                controller?.resumeByUser()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                controller?.pauseByUser()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    companion object {
        private const val EXTRA_URL = "libvlc_url"
        private const val EXTRA_TITLE = "libvlc_title"
        private const val EXTRA_USER_AGENT = "libvlc_user_agent"
        private const val EXTRA_NETWORK_CACHING_MS = "libvlc_network_caching_ms"
        private const val EXTRA_AUTOMATIC_FALLBACK = "libvlc_automatic_fallback"
        private const val EXTRA_DEINTERLACE = "libvlc_deinterlace"

        fun isLibVlcAvailable(context: Context): Boolean =
            ReflectiveLibVlcController.isAvailable(context)

        fun createIntent(
            context: Context,
            spec: LibVlcPlaybackSpec,
            automaticFallback: Boolean = false,
        ): Intent = Intent(context, LibVlcPlayerActivity::class.java).apply {
            putExtra(EXTRA_URL, spec.streamUrl)
            putExtra(EXTRA_TITLE, spec.title)
            putExtra(EXTRA_USER_AGENT, spec.userAgent)
            putExtra(EXTRA_NETWORK_CACHING_MS, spec.networkCachingMs)
            putExtra(EXTRA_AUTOMATIC_FALLBACK, automaticFallback)
            putExtra(EXTRA_DEINTERLACE, spec.deinterlace)
        }
    }
}

@Composable
private fun LibVlcPlayerScreen(
    spec: LibVlcPlaybackSpec,
    status: LibVlcPlaybackStatus,
    automaticFallback: Boolean,
    onBack: () -> Unit,
    onTogglePlayback: () -> Unit,
    onRetry: () -> Unit,
    onVideoHost: (FrameLayout) -> Unit,
) {
    val palette = LocalOledPalette.current
    val isFa = LocalAppLanguage.current.code == "fa"
    var controlsVisible by remember { mutableStateOf(true) }
    // v0.6.6: once any frame has played, later buffering shows a small corner pill instead
    // of a big center spinner (matches the built-in player's behaviour).
    var everPlayed by remember { mutableStateOf(false) }

    // Mirror the built-in player: controls fade away while playing and return on tap/status change.
    LaunchedEffect(status) {
        if (status == LibVlcPlaybackStatus.ERROR) everPlayed = false
        if (status == LibVlcPlaybackStatus.PLAYING) everPlayed = true
        if (status != LibVlcPlaybackStatus.PLAYING) controlsVisible = true
    }
    LaunchedEffect(controlsVisible, status) {
        if (controlsVisible && status == LibVlcPlaybackStatus.PLAYING) {
            delay(4_500L)
            controlsVisible = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        AndroidView(
            factory = { context ->
                FrameLayout(context).apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    onVideoHost(this)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Tap anywhere to show/hide the controls while playing (Media3-like behaviour).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(status) {
                    detectTapGestures(
                        onTap = {
                            if (status == LibVlcPlaybackStatus.PLAYING) {
                                controlsVisible = !controlsVisible
                            }
                        },
                    )
                },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xC9080B12))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isFa) "بازگشت" else "Back", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = spec.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                automaticFallback && isFa -> "Media3 ناموفق بود؛ انتقال خودکار به LibVLC"
                                automaticFallback -> "Media3 failed; switched automatically to LibVLC"
                                isFa -> "موتور جایگزین LibVLC"
                                else -> "LibVLC fallback engine"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                    Spacer(Modifier.size(6.dp))
                    // Engine indicator: this screen always plays through LibVLC.
                    Text(
                        text = "LibVLC",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accent,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.accent.copy(alpha = 0.16f))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }

            when (status) {
                LibVlcPlaybackStatus.LIBRARY_MISSING -> MissingLibVlcCard(isFa = isFa, onBack = onBack)
                LibVlcPlaybackStatus.ERROR -> ErrorLibVlcCard(isFa = isFa, onRetry = onRetry)
                else -> {
                    if (status == LibVlcPlaybackStatus.LOADING && !everPlayed) {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.CenterHorizontally).size(44.dp),
                            color = palette.accent,
                            strokeWidth = 3.dp,
                        )
                    }
                    if (status == LibVlcPlaybackStatus.LOADING && everPlayed) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.End)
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
                                text = if (isFa) "بافرینگ…" else "Buffering…",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                            )
                        }
                    }
                    AnimatedVisibility(
                        visible = controlsVisible,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(0xD9080B12))
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(onClick = onTogglePlayback) {
                                Icon(
                                    imageVector = if (status == LibVlcPlaybackStatus.PLAYING) AppIcons.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp),
                                )
                                Spacer(Modifier.size(6.dp))
                                Text(
                                    if (status == LibVlcPlaybackStatus.PLAYING) {
                                        if (isFa) "مکث" else "Pause"
                                    } else {
                                        if (isFa) "پخش" else "Play"
                                    },
                                )
                            }
                            OutlinedButton(onClick = onRetry) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text(if (isFa) "تلاش دوباره" else "Retry")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MissingLibVlcCard(isFa: Boolean, onBack: () -> Unit) {
    val palette = LocalOledPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(palette.bgElevated.copy(alpha = 0.97f))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (isFa) "کتابخانهٔ LibVLC اضافه نشده است" else "LibVLC library is not installed",
            style = MaterialTheme.typography.titleLarge,
            color = palette.textPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = if (isFa) {
                "این build بدون موتور LibVLC ساخته شده است (نسخه‌های عادی آن را به‌صورت پیش‌فرض دارند). برای فعال‌سازی، پروژه را بدون گزینهٔ PlibVlcEnabled=false دوباره بسازید یا یک فایل AAR محلی در android/app/libs/libvlc-all.aar قرار دهید."
            } else {
                "This build was produced without the LibVLC engine (default builds include it). To enable it, rebuild without -PlibVlcEnabled=false or place a local AAR at android/app/libs/libvlc-all.aar."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textSecondary,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onBack) {
            Text(if (isFa) "بازگشت به پخشگر" else "Back to player")
        }
    }
}

@Composable
private fun ErrorLibVlcCard(isFa: Boolean, onRetry: () -> Unit) {
    val palette = LocalOledPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(palette.bgElevated.copy(alpha = 0.97f))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (isFa) "این لینک با LibVLC پخش نشد" else "LibVLC could not play this stream",
            style = MaterialTheme.typography.titleMedium,
            color = palette.textPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = if (isFa) "لینک، نسخهٔ LibVLC یا ABI دستگاه را بررسی کنید؛ برای بازگشت از دکمهٔ برگشت استفاده کنید." else "Check the stream, LibVLC version, and device ABI. Use Back to return to the built-in player.",
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary,
            textAlign = TextAlign.Center,
        )
        OutlinedButton(onClick = onRetry) {
            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text(if (isFa) "تلاش دوباره" else "Retry")
        }
    }
}

/** LibVLC 3 adapter kept reflection-only so default builds need no VLC binary or network fetch. */
private class ReflectiveLibVlcController(
    private val context: Context,
    private val spec: LibVlcPlaybackSpec,
    private val onVideoFps: (Float) -> Unit = {},
    private val onStatus: (LibVlcPlaybackStatus) -> Unit,
) {
    private var libVlc: Any? = null
    private var mediaPlayer: Any? = null
    private var eventListener: Any? = null
    private var videoView: View? = null
    @Volatile
    private var userWantsPlayback = true
    @Volatile
    private var pausedForLifecycle = false
    @Volatile
    private var latestStatus = LibVlcPlaybackStatus.LOADING
    @Volatile
    private var hasPlayedOnce = false
    @Volatile
    private var lastReportedFps = 0f
    @Volatile
    private var released = false
    // Every native call (play/pause/stop/isPlaying/release) runs on this single serial thread:
    // libvlc stop()/play() can block for seconds on a stalled stream and must never freeze the UI.
    private val nativeThread = HandlerThread("FourKingsLibVlcNative").apply { start() }
    private val nativeHandler = Handler(nativeThread.looper)
    @Volatile
    private var pollingActive = false
    private val pollRunnable = object : Runnable {
        override fun run() {
            if (released) return
            syncPlaybackStateFromNative()
            if (pollingActive && !released) nativeHandler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    var setupStage: String = "load LibVLC classes"
        private set

    fun attach(host: FrameLayout) {
        setupStage = "load LibVLC classes"
        val loader = context.classLoader
        val libVlcClass = Class.forName(LIBVLC_CLASS, true, loader)
        val playerClass = Class.forName(MEDIA_PLAYER_CLASS, true, loader)
        val videoLayoutClass = Class.forName(VIDEO_LAYOUT_CLASS, true, loader)

        setupStage = "find LibVLC constructor"
        val vlcConstructor = libVlcClass.constructors.firstOrNull { constructor ->
            val params = constructor.parameterTypes
            params.size == 2 && params[0].isAssignableFrom(context.javaClass) &&
                params[1].isAssignableFrom(ArrayList::class.java)
        } ?: error("Unsupported LibVLC constructor")
        setupStage = "create LibVLC instance"
        val instance = vlcConstructor.newInstance(context, ArrayList(spec.libVlcOptions()))
        libVlc = instance

        setupStage = "find MediaPlayer constructor"
        val playerConstructor = playerClass.constructors.firstOrNull { constructor ->
            constructor.parameterTypes.size == 1 && constructor.parameterTypes[0].isInstance(instance)
        } ?: error("Unsupported LibVLC MediaPlayer constructor")
        setupStage = "create MediaPlayer"
        val player = playerConstructor.newInstance(instance)
        mediaPlayer = player

        setupStage = "create video layout"
        val layout = createVideoLayout(videoLayoutClass)
        videoView = layout
        setupStage = "add video layout"
        host.addView(
            layout,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        setupStage = "attach video views"
        attachViews(player, layout)
        setupStage = "install playback listener"
        installEventListener(player, playerClass)
        setupStage = "create and start media"
        // play() blocks while the stream starts; run it (and the status polling) on the
        // native thread so the UI can never be frozen by libvlc.
        postNative {
            try {
                loadAndPlay()
                startStatePolling()
            } catch (error: Throwable) {
                Log.e(
                    LIBVLC_DIAGNOSTICS_TAG,
                    "LibVLC start failed (${error.javaClass.simpleName}); stream details omitted",
                )
                setStatus(LibVlcPlaybackStatus.ERROR)
            }
        }
        setupStage = "ready"
    }

    /** Runs [block] on the single native-access thread; never on the UI thread. */
    private fun postNative(block: () -> Unit) {
        nativeHandler.post {
            if (!released) block()
        }
    }

    /**
     * Ground-truth polling: LibVLC events alone can leave the UI stuck on LOADING (repeated
     * Buffering/cache updates or a dropped Playing event), so the visible status is reconciled
     * with MediaPlayer.isPlaying() on the native thread.
     */
    private fun startStatePolling() {
        if (pollingActive || released) return
        pollingActive = true
        nativeHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
    }

    private fun stopStatePolling() {
        pollingActive = false
        nativeHandler.removeCallbacks(pollRunnable)
    }

    /** Reports the native frame rate (when the binding exposes getFps) for display AFR. */
    private fun reportVideoFps(player: Any) {
        if (released) return
        val fps = runCatching {
            (invokeNoArg(player, "getFps") as? Number)?.toFloat() ?: 0f
        }.getOrDefault(0f)
        if (fps > 1f && fps != lastReportedFps) {
            lastReportedFps = fps
            onVideoFps(fps)
        }
    }

    private fun syncPlaybackStateFromNative() {
        if (released) return
        val player = mediaPlayer ?: return
        val playing = invokeNoArg(player, "isPlaying") == true
        if (playing) {
            if (userWantsPlayback && !pausedForLifecycle) {
                hasPlayedOnce = true
                reportVideoFps(player)
                if (latestStatus != LibVlcPlaybackStatus.PLAYING) setStatus(LibVlcPlaybackStatus.PLAYING)
            } else if (latestStatus != LibVlcPlaybackStatus.PAUSED) {
                // A pause was requested; the native side just has not caught up yet.
                setStatus(LibVlcPlaybackStatus.PAUSED)
            }
            return
        }
        when (latestStatus) {
            LibVlcPlaybackStatus.ERROR,
            LibVlcPlaybackStatus.ENDED,
            LibVlcPlaybackStatus.LIBRARY_MISSING,
            -> return
            LibVlcPlaybackStatus.PLAYING -> {
                // Dropped out of play: show the rebuffer spinner while the viewer still wants
                // playback, otherwise reflect the pause.
                if (userWantsPlayback && !pausedForLifecycle) {
                    setStatus(LibVlcPlaybackStatus.LOADING)
                } else {
                    setStatus(LibVlcPlaybackStatus.PAUSED)
                }
            }
            LibVlcPlaybackStatus.LOADING,
            LibVlcPlaybackStatus.PAUSED,
            -> Unit
        }
    }

    fun togglePlayback() {
        when {
            latestStatus == LibVlcPlaybackStatus.ENDED || latestStatus == LibVlcPlaybackStatus.ERROR -> retry()
            userWantsPlayback -> pauseByUser()
            else -> resumeByUser()
        }
    }

    fun pauseByUser() {
        userWantsPlayback = false
        pausedForLifecycle = false
        postNative { invokeNoArg(mediaPlayer, "pause") }
        setStatus(LibVlcPlaybackStatus.PAUSED)
    }

    fun resumeByUser() {
        if (latestStatus == LibVlcPlaybackStatus.ENDED || latestStatus == LibVlcPlaybackStatus.ERROR) {
            retry()
            return
        }
        userWantsPlayback = true
        pausedForLifecycle = false
        setStatus(LibVlcPlaybackStatus.LOADING)
        postNative {
            val result = invokeNoArg(mediaPlayer, "play")
            if (result == false) setStatus(LibVlcPlaybackStatus.ERROR)
        }
    }

    fun retry() {
        userWantsPlayback = true
        pausedForLifecycle = false
        setStatus(LibVlcPlaybackStatus.LOADING)
        postNative {
            invokeNoArg(mediaPlayer, "stop")
            loadAndPlay()
        }
    }

    fun onActivityPaused() {
        stopStatePolling()
        if (userWantsPlayback && mediaPlayer != null) {
            pausedForLifecycle = true
            postNative { invokeNoArg(mediaPlayer, "pause") }
        }
    }

    fun onActivityResumed() {
        if (mediaPlayer != null) startStatePolling()
        if (pausedForLifecycle && userWantsPlayback) {
            pausedForLifecycle = false
            setStatus(LibVlcPlaybackStatus.LOADING)
            postNative {
                val result = invokeNoArg(mediaPlayer, "play")
                if (result == false) setStatus(LibVlcPlaybackStatus.ERROR)
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        stopStatePolling()
        nativeHandler.removeCallbacksAndMessages(null)
        val player = mediaPlayer
        val libVlcInstance = libVlc
        mediaPlayer = null
        eventListener = null
        libVlc = null
        // stop()/detachViews() can block for seconds waiting for the input/vout threads;
        // teardown runs on the native thread so onDestroy never triggers an ANR.
        nativeHandler.post {
            if (player != null) {
                runCatching { setEventListener(player, null) }
                runCatching { invokeNoArg(player, "stop") }
                runCatching { invokeNoArg(player, "detachViews") }
                runCatching { invokeNoArg(player, "release") }
            }
            libVlcInstance?.let { runCatching { invokeNoArg(it, "release") } }
            nativeThread.quitSafely()
        }
        videoView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
        }
        videoView = null
    }

    private fun loadAndPlay() {
        val player = mediaPlayer ?: run {
            setStatus(LibVlcPlaybackStatus.ERROR)
            return
        }
        val mediaClass = Class.forName(MEDIA_CLASS, true, context.classLoader)
        val media = createMedia(mediaClass)
        try {
            val addOption = mediaClass.getMethod("addOption", String::class.java)
            spec.mediaOptions().forEach { option -> addOption.invoke(media, option) }
            val setMedia = player.javaClass.methods.firstOrNull { method ->
                method.name == "setMedia" && method.parameterTypes.size == 1 &&
                    method.parameterTypes[0].isAssignableFrom(media.javaClass)
            } ?: error("Unsupported LibVLC setMedia API")
            setMedia.invoke(player, media)
        } finally {
            invokeNoArg(media, "release")
        }
        val result = invokeNoArg(player, "play")
        if (result == false) setStatus(LibVlcPlaybackStatus.ERROR)
    }

    private fun createMedia(mediaClass: Class<*>): Any {
        val vlc = libVlc ?: error("LibVLC is not initialized")
        val constructor = mediaClass.constructors.firstOrNull { candidate ->
            val params = candidate.parameterTypes
            params.size == 2 && params[0].isInstance(vlc) &&
                (params[1].isAssignableFrom(Uri::class.java) || params[1] == String::class.java)
        } ?: error("Unsupported LibVLC Media constructor")
        val secondArg = if (constructor.parameterTypes[1] == String::class.java) {
            spec.streamUrl
        } else {
            Uri.parse(spec.streamUrl)
        }
        return constructor.newInstance(vlc, secondArg)
    }

    private fun createVideoLayout(layoutClass: Class<*>): View {
        val constructor: Constructor<*> = layoutClass.constructors.firstOrNull { candidate ->
            candidate.parameterTypes.size == 1 && candidate.parameterTypes[0].isAssignableFrom(context.javaClass)
        } ?: layoutClass.constructors.firstOrNull { candidate ->
            val params = candidate.parameterTypes
            params.size == 2 && params[0].isAssignableFrom(context.javaClass) &&
                params[1].name == "android.util.AttributeSet"
        } ?: error("Unsupported VLCVideoLayout constructor")

        val view = if (constructor.parameterTypes.size == 1) {
            constructor.newInstance(context)
        } else {
            constructor.newInstance(context, null)
        }
        return view as? View ?: error("VLCVideoLayout is not an Android View")
    }

    private fun attachViews(player: Any, layout: View) {
        val method = player.javaClass.methods.firstOrNull { candidate ->
            val params = candidate.parameterTypes
            candidate.name == "attachViews" && params.size == 4 &&
                params[0].isAssignableFrom(layout.javaClass) && !params[1].isPrimitive &&
                params[2] == Boolean::class.javaPrimitiveType &&
                params[3] == Boolean::class.javaPrimitiveType
        } ?: error("Unsupported LibVLC attachViews API")
        method.invoke(player, layout, null, false, false)
    }

    private fun installEventListener(player: Any, playerClass: Class<*>) {
        val listenerClass = Class.forName(EVENT_LISTENER_CLASS, true, context.classLoader)
        val eventClass = Class.forName(EVENT_CLASS, true, context.classLoader)
        val method = playerClass.methods.firstOrNull { candidate ->
            candidate.name == "setEventListener" && candidate.parameterTypes.contentEquals(arrayOf(listenerClass))
        } ?: error("Unsupported LibVLC event listener API")
        // Resolve the event codes once; a reflective miss falls back to the stable libvlc C values.
        val openingCode = eventCode(eventClass, "Opening")
        val bufferingCode = eventCode(eventClass, "Buffering")
        val playingCode = eventCode(eventClass, "Playing")
        val pausedCode = eventCode(eventClass, "Paused")
        val endedCode = eventCode(eventClass, "EndReached")
        val errorCode = eventCode(eventClass, "EncounteredError")
        val proxy = Proxy.newProxyInstance(
            listenerClass.classLoader,
            arrayOf(listenerClass),
        ) { proxyInstance, called, args ->
            when (called.name) {
                "toString" -> "FourKingsLibVlcEventListener"
                "hashCode" -> System.identityHashCode(proxyInstance)
                "equals" -> proxyInstance === args?.firstOrNull()
                else -> {
                    // Deliver any single-event callback (onEvent or a renamed variant); events are
                    // recognized by their declared class so a listener-API rename cannot silently
                    // drop status updates.
                    val event = args?.firstOrNull { arg -> arg != null && arg.javaClass.name == EVENT_CLASS }
                    val eventType = event?.let(::readEventType)
                    val nextStatus = when (eventType) {
                        null -> null
                        playingCode -> {
                            hasPlayedOnce = true
                            LibVlcPlaybackStatus.PLAYING
                        }
                        pausedCode -> LibVlcPlaybackStatus.PAUSED
                        endedCode -> LibVlcPlaybackStatus.ENDED
                        errorCode -> LibVlcPlaybackStatus.ERROR
                        // Opening/Buffering before the first frame simply mean "still starting";
                        // after playback has begun, repeated cache updates must not pin the UI
                        // back to the loading spinner (the polling loop owns state from then on).
                        openingCode, bufferingCode ->
                            if (hasPlayedOnce) null else LibVlcPlaybackStatus.LOADING
                        else -> null
                    }
                    if (nextStatus != null) setStatus(nextStatus)
                    null
                }
            }
        }
        method.invoke(player, proxy)
        eventListener = proxy
    }

    private fun setEventListener(player: Any, listener: Any?) {
        val listenerClass = Class.forName(EVENT_LISTENER_CLASS, true, context.classLoader)
        val method = player.javaClass.methods.firstOrNull { candidate ->
            candidate.name == "setEventListener" && candidate.parameterTypes.contentEquals(arrayOf(listenerClass))
        } ?: return
        method.invoke(player, listener)
    }

    private fun readEventType(event: Any): Int? {
        runCatching { event.javaClass.getField("type").getInt(event) }.getOrNull()?.let { return it }
        var current: Class<*>? = event.javaClass
        while (current != null) {
            val cls = current
            val fromDeclared = runCatching {
                val field = cls.getDeclaredField("type")
                field.isAccessible = true
                field.getInt(event)
            }.getOrNull()
            if (fromDeclared != null) return fromDeclared
            current = cls.superclass
        }
        return runCatching { event.javaClass.getMethod("getType").invoke(event) as? Int }.getOrNull()
    }

    private fun eventCode(eventClass: Class<*>, name: String): Int? =
        runCatching { eventClass.getField(name).getInt(null) }.getOrNull()
            ?: runCatching {
                val field = eventClass.getDeclaredField(name)
                field.isAccessible = true
                field.getInt(null)
            }.getOrNull()
            ?: FALLBACK_EVENT_CODES[name]

    private fun invokeNoArg(target: Any?, methodName: String): Any? {
        if (target == null) return null
        val method = target.javaClass.methods.firstOrNull {
            it.name == methodName && it.parameterTypes.isEmpty()
        } ?: return null
        return method.invoke(target)
    }

    private fun setStatus(status: LibVlcPlaybackStatus) {
        latestStatus = status
        if (status == LibVlcPlaybackStatus.ERROR) {
            Log.e(LIBVLC_DIAGNOSTICS_TAG, "LibVLC reported a playback error; stream URL and headers omitted")
        }
        onStatus(status)
    }

    companion object {
        /** Poll interval used to reconcile the visible status with native isPlaying(). */
        private const val POLL_INTERVAL_MS = 700L

        /** Stable libvlc C event values, used only when the Java constants cannot be read. */
        private val FALLBACK_EVENT_CODES = mapOf(
            "Opening" to 0x102,
            "Buffering" to 0x103,
            "Playing" to 0x104,
            "Paused" to 0x105,
            "Stopped" to 0x106,
            "EndReached" to 0x109,
            "EncounteredError" to 0x10A,
        )

        private const val LIBVLC_CLASS = "org.videolan.libvlc.LibVLC"
        private const val MEDIA_PLAYER_CLASS = "org.videolan.libvlc.MediaPlayer"
        private const val MEDIA_CLASS = "org.videolan.libvlc.Media"
        private const val VIDEO_LAYOUT_CLASS = "org.videolan.libvlc.util.VLCVideoLayout"
        private const val EVENT_CLASS = "org.videolan.libvlc.MediaPlayer\$Event"
        private const val EVENT_LISTENER_CLASS = "org.videolan.libvlc.MediaPlayer\$EventListener"

        fun isAvailable(context: Context): Boolean = runCatching {
            Class.forName(LIBVLC_CLASS, false, context.classLoader)
            Class.forName(MEDIA_PLAYER_CLASS, false, context.classLoader)
            Class.forName(MEDIA_CLASS, false, context.classLoader)
            Class.forName(VIDEO_LAYOUT_CLASS, false, context.classLoader)
        }.isSuccess
    }
}
