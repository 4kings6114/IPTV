package io.github.fourkings6114.iptv.ui.player

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import androidx.core.net.toUri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.R
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.PlaybackAttempt
import io.github.fourkings6114.iptv.data.PlaybackProtocolSupport
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.ui.i18n.trLang
import kotlin.math.abs

/**
 * Resizable, draggable, edge-snapping Floating Overlay Mini-Player (works across ANY app
 * independently of system PiP). Uses Media3 ExoPlayer + Jellyfin FFmpeg + smart mirror/Pluto failover.
 */
@OptIn(UnstableApi::class)
class FloatingPlayerService : Service() {
    private lateinit var app: FourKingsApp
    private lateinit var wm: WindowManager
    private var rootView: FrameLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var exoPlayer: ExoPlayer? = null
    private var controlsOverlay: FrameLayout? = null
    private var titleView: TextView? = null
    private var playPauseBtn: ImageButton? = null
    private var muteBtn: ImageButton? = null
    private var spinner: ProgressBar? = null

    private val handler = Handler(Looper.getMainLooper())
    private var hideControlsRunnable: Runnable? = null
    private var sizeTier = 1 // 0=Small, 1=Medium, 2=Large
    private var isMuted = false
    private var activeChannel: Channel? = null
    private var attemptQueue: List<PlaybackAttempt> = emptyList()
    private var attemptIndex = 0

    private var streamGuardHandle: io.github.fourkings6114.iptv.data.StreamingTrafficGuard.SessionHandle? = null

    private var lastKeepScreenOn: Boolean = false

    private fun updateOverlayKeepScreenOn(keepOn: Boolean) {
        if (lastKeepScreenOn == keepOn) return
        val lp = layoutParams ?: return
        val rv = rootView ?: return
        lastKeepScreenOn = keepOn
        lp.flags = if (keepOn) {
            lp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        } else {
            lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        }
        runCatching { wm.updateViewLayout(rv, lp) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        app = application as FourKingsApp
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        ensureChannel()
        streamGuardHandle = app.acquireStreamGuard()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_EXPAND -> {
                expandToFullscreen()
                return START_NOT_STICKY
            }
        }
        val ch = PlaybackSession.state.value.currentChannel
        // Always satisfy startForeground() before any early stopSelf() when launched via startForegroundService().
        startAsForeground(ch?.cleanName ?: "4Kings TV")

        if (!canDrawOverlays(this) || ch == null) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (rootView == null) {
            createOverlayView()
        }
        if (exoPlayer == null) {
            exoPlayer = ExoPlayerFactory.buildPlayer(this, app, lightweight = true, handleAudioFocus = true).apply {
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        spinner?.visibility = if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                        updateOverlayKeepScreenOn(this@apply.isPlaying || state == Player.STATE_BUFFERING)
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        playPauseBtn?.setImageResource(
                            if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
                        )
                        PlaybackSession.setPlaying(isPlaying)
                        updateOverlayKeepScreenOn(isPlaying || this@apply.playbackState == Player.STATE_BUFFERING)
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        tryNextAttempt()
                    }
                })
            }
            (rootView?.getChildAt(0) as? PlayerView)?.player = exoPlayer
        }
        playChannel(ch, PlaybackSession.state.value.preferredMirrorIndex)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        streamGuardHandle?.release()
        streamGuardHandle = null
        hideControlsRunnable?.let { handler.removeCallbacks(it) }
        exoPlayer?.release()
        exoPlayer = null
        rootView?.let { v -> runCatching { wm.removeView(v) } }
        rootView = null
        PlaybackSession.setPlaying(false)
        super.onDestroy()
    }

    private fun playChannel(channel: Channel, startMirrorIdx: Int) {
        activeChannel = channel
        titleView?.text = channel.cleanName
        updateNotification(channel.cleanName)
        val built = ArrayList<PlaybackAttempt>()
        val orderedMirrors = channel.sources.indices.sortedBy { if (it == startMirrorIdx) -1 else it }
        for (mi in orderedMirrors) {
            built.addAll(StreamUrlHelper.buildAttempts(channel.sources[mi]))
        }
        attemptQueue = built
        attemptIndex = 0
        startCurrentAttempt()
    }

    private fun tryNextAttempt() {
        // Always surface a visible failure state: silently keeping the last (dead) attempt
        // on screen makes the overlay look frozen when failover is disabled or exhausted.
        if (app.prefs.current.autoFailover && attemptIndex + 1 < attemptQueue.size) {
            attemptIndex++
            startCurrentAttempt()
        } else {
            spinner?.visibility = View.GONE
            titleView?.text = "${activeChannel?.cleanName.orEmpty()} (⚠)"
            PlaybackSession.setPlaying(false)
            updateOverlayKeepScreenOn(false)
        }
    }

    private fun startCurrentAttempt() {
        val player = exoPlayer ?: return
        val attempt = attemptQueue.getOrNull(attemptIndex) ?: return
        val unsupportedScheme = PlaybackProtocolSupport.unsupportedInternalScheme(attempt.url)
        if (unsupportedScheme != null) {
            player.stop()
            player.clearMediaItems()
            spinner?.visibility = View.GONE
            val message = trLang(
                app.prefs.current.language,
                "پروتکل $unsupportedScheme در پخش داخلی پشتیبانی نمی‌شود؛ از پخش‌کنندهٔ خارجی استفاده کنید.",
                "The built-in player does not support $unsupportedScheme; use an external player.",
            )
            titleView?.text = message
            updateNotification(message)
            PlaybackSession.setPlaying(false)
            updateOverlayKeepScreenOn(false)
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return
        }
        spinner?.visibility = View.VISIBLE
        player.stop()
        player.clearMediaItems()
        player.setMediaSource(ExoPlayerFactory.createMediaSource(app, attempt))
        player.volume = if (isMuted) 0f else 1f
        player.prepare()
        player.playWhenReady = true
    }

    private fun zap(delta: Int) {
        val cur = PlaybackSession.state.value
        val next = PlaybackSession.selectIndex(cur.currentIndex + delta) ?: return
        playChannel(next, 0)
        showControlsTemporarily()
    }

    private fun expandToFullscreen() {
        val intent = Intent(this, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
        stopSelf()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayView() {
        val (wPx, hPx) = dimensionsForTier(sizeTier)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val dm = resources.displayMetrics
        val params = WindowManager.LayoutParams(
            wPx,
            hPx,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS.inv().and(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dm.widthPixels - wPx - dp(12)
            y = dp(90)
        }
        // Keep clean flags: NOT_FOCUSABLE + HARDWARE_ACCELERATED (KEEP_SCREEN_ON added dynamically while playing)
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        lastKeepScreenOn = false
        layoutParams = params

        val container = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#6638BDF8"))
            }
            clipToOutline = true
            elevation = dp(12).toFloat()
        }

        val playerView = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        container.addView(playerView)

        val pb = ProgressBar(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)
            visibility = View.VISIBLE
        }
        spinner = pb
        container.addView(pb)

        // Controls overlay
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#8A04070E"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            visibility = View.VISIBLE
        }

        // Top bar: title + resize + expand + close
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(4), dp(4))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP,
            )
        }
        val title = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleView = title
        topBar.addView(title)
        topBar.addView(miniBtn(android.R.drawable.ic_menu_crop) {
            sizeTier = (sizeTier + 1) % 3
            val (nw, nh) = dimensionsForTier(sizeTier)
            layoutParams?.let { lp ->
                lp.width = nw
                lp.height = nh
                lp.x = lp.x.coerceIn(dp(6), (resources.displayMetrics.widthPixels - nw - dp(6)).coerceAtLeast(dp(6)))
                runCatching { wm.updateViewLayout(container, lp) }
            }
            showControlsTemporarily()
        })
        topBar.addView(miniBtn(android.R.drawable.ic_menu_view) { expandToFullscreen() })
        topBar.addView(miniBtn(android.R.drawable.ic_menu_close_clear_cancel) { stopSelf() })
        overlay.addView(topBar)

        // Center bar: prev / play-pause / next / mute
        val centerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            )
        }
        centerBar.addView(miniBtn(android.R.drawable.ic_media_previous, 34) { zap(-1) })
        val pp = miniBtn(android.R.drawable.ic_media_pause, 40) {
            exoPlayer?.let { p -> if (p.isPlaying) p.pause() else p.play() }
            showControlsTemporarily()
        }
        playPauseBtn = pp
        centerBar.addView(pp)
        centerBar.addView(miniBtn(android.R.drawable.ic_media_next, 34) { zap(1) })
        val mb = miniBtn(android.R.drawable.ic_lock_silent_mode_off, 32) {
            isMuted = !isMuted
            exoPlayer?.volume = if (isMuted) 0f else 1f
            muteBtn?.setImageResource(
                if (isMuted) android.R.drawable.ic_lock_silent_mode else android.R.drawable.ic_lock_silent_mode_off
            )
            showControlsTemporarily()
        }
        muteBtn = mb
        centerBar.addView(mb)
        overlay.addView(centerBar)

        container.addView(overlay)
        controlsOverlay = overlay

        // Smooth drag + edge-snap + tap-to-toggle controls
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var dragged = false
        val slop = dp(8)

        container.setOnTouchListener { _, event ->
            val lp = layoutParams ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = lp.x
                    initY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > slop || abs(dy) > slop) dragged = true
                    if (dragged) {
                        val metrics = resources.displayMetrics
                        lp.x = (initX + dx).coerceIn(0, (metrics.widthPixels - lp.width).coerceAtLeast(0))
                        lp.y = (initY + dy).coerceIn(dp(24), (metrics.heightPixels - lp.height - dp(24)).coerceAtLeast(dp(24)))
                        runCatching { wm.updateViewLayout(container, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        val nextVis = if (controlsOverlay?.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                        controlsOverlay?.visibility = nextVis
                        if (nextVis == View.VISIBLE) showControlsTemporarily()
                    } else {
                        // Snap horizontally to nearest screen edge
                        val metrics = resources.displayMetrics
                        val margin = dp(8)
                        lp.x = if (lp.x + lp.width / 2 < metrics.widthPixels / 2) {
                            margin
                        } else {
                            (metrics.widthPixels - lp.width - margin).coerceAtLeast(margin)
                        }
                        runCatching { wm.updateViewLayout(container, lp) }
                    }
                    true
                }
                else -> false
            }
        }

        wm.addView(container, params)
        rootView = container
        showControlsTemporarily()
    }

    private fun miniBtn(resId: Int, sizeDp: Int = 28, onClick: () -> Unit): ImageButton =
        ImageButton(this).apply {
            setImageResource(resId)
            setColorFilter(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            setOnClickListener { onClick() }
        }

    private fun showControlsTemporarily() {
        controlsOverlay?.visibility = View.VISIBLE
        hideControlsRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable { controlsOverlay?.visibility = View.GONE }
        hideControlsRunnable = r
        handler.postDelayed(r, 3_500L)
    }

    private fun dimensionsForTier(tier: Int): Pair<Int, Int> {
        val screenW = resources.displayMetrics.widthPixels
        val wDp = when (tier) {
            0 -> 196
            2 -> 320
            else -> 252
        }
        val w = dp(wDp).coerceAtMost((screenW * 0.9f).toInt())
        val h = (w * 9f / 16f).toInt()
        return w to h
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                NOTIF_CHANNEL_ID,
                "پخش‌کننده شناور · Floating Player",
                NotificationManager.IMPORTANCE_LOW,
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(channelName: String): Notification {
        val expandPi = PendingIntent.getService(
            this, 10, Intent(this, FloatingPlayerService::class.java).setAction(ACTION_EXPAND), PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this, 11, Intent(this, FloatingPlayerService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, NOTIF_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("4Kings TV")
            .setContentText(channelName)
            .setOngoing(true)
            .setContentIntent(expandPi)
            .addAction(android.R.drawable.ic_menu_view, "Fullscreen", expandPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Close", stopPi)
            .build()
    }

    private fun startAsForeground(channelName: String) {
        val notif = buildNotification(channelName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification(channelName: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(channelName))
    }

    companion object {
        private const val NOTIF_CHANNEL_ID = "floating_player"
        private const val NOTIF_ID = 4102
        private const val ACTION_STOP = "io.github.fourkings6114.iptv.FLOATING_STOP"
        private const val ACTION_EXPAND = "io.github.fourkings6114.iptv.FLOATING_EXPAND"

        fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

        fun requestOverlayPermission(context: Context) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                "package:${context.packageName}".toUri(),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }

        fun start(context: Context) {
            val intent = Intent(context, FloatingPlayerService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, FloatingPlayerService::class.java)) }
        }
    }
}
