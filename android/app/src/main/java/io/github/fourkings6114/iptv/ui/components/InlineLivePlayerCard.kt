package io.github.fourkings6114.iptv.ui.components

import io.github.fourkings6114.iptv.ui.i18n.groupTitle
import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.data.AccentPreset
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.NowNext
import io.github.fourkings6114.iptv.data.PlaybackAttempt
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.data.StreamingTrafficGuard
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.player.ExoPlayerFactory
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette
import kotlinx.coroutines.delay

/**
 * Sticky 16:9 True-OLED inline live player for the Live TV split screen.
 *
 * Battery-safe lifecycle: builds a lightweight ExoPlayer ONLY while [channel] is active and the
 * host lifecycle is at least STARTED, immediately releasing player + stream guard on ON_STOP or
 * disposal (e.g. when switching tabs or opening fullscreen `PlayerActivity`).
 */
@OptIn(UnstableApi::class)
@Composable
fun InlineLivePlayerCard(
    channel: Channel,
    displayName: String,
    nowNext: NowNext?,
    onBack: () -> Unit,
    onFullscreen: (mirrorIdx: Int) -> Unit,
    onFloatingPiP: () -> Unit,
    onOpenCast: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext as FourKingsApp
    val settings by app.prefs.settings.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    var isStarted by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var isBuffering by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var errorLabel by remember { mutableStateOf<String?>(null) }
    var showOverlay by remember { mutableStateOf(true) }
    var overlayNonce by remember { mutableIntStateOf(0) }
    var currentAttemptIdx by remember(channel.key) { mutableIntStateOf(0) }
    var currentMirrorIdx by remember(channel.key) { mutableIntStateOf(0) }
    var retryNonce by remember(channel.key) { mutableIntStateOf(0) }

    val attemptPlan: List<Pair<Int, PlaybackAttempt>> = remember(channel.key, channel.sources) {
        buildList {
            channel.sources.forEachIndexed { mi, src ->
                StreamUrlHelper.buildAttempts(src).forEach { att ->
                    add(mi to att)
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> isStarted = true
                Lifecycle.Event.ON_STOP -> isStarted = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Create lightweight player ONLY while lifecycle is STARTED; release eagerly on ON_STOP/dispose.
    DisposableEffect(isStarted) {
        if (!isStarted) {
            player = null
            isPlaying = false
            isBuffering = false
            return@DisposableEffect onDispose {}
        }
        val guard: StreamingTrafficGuard.SessionHandle = app.acquireStreamGuard()
        val exo = ExoPlayerFactory.buildPlayer(
            context = context,
            app = app,
            lightweight = true,
            handleAudioFocus = true,
            capForMultiTile = true,
        )
        exo.volume = if (isMuted) 0f else 1f
        player = exo
        onDispose {
            runCatching { exo.stop() }
            runCatching { exo.release() }
            runCatching { guard.release() }
            if (player === exo) player = null
            isPlaying = false
            isBuffering = false
        }
    }

    LaunchedEffect(player, settings.maxStreamQuality, settings.mobileDataSaver, settings.batterySaver) {
        val exo = player ?: return@LaunchedEffect
        ExoPlayerFactory.applyWeakNetCap(
            player = exo,
            userCap = ExoPlayerFactory.effectivePlaybackQualityCap(context, app, capForMultiTile = true),
            level = io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL,
        )
    }

    DisposableEffect(player) {
        val exo = player ?: return@DisposableEffect onDispose {}
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val handler = Handler(Looper.getMainLooper())
        fun reapplyCaps() {
            handler.post {
                if (player !== exo) return@post
                ExoPlayerFactory.applyWeakNetCap(
                    player = exo,
                    userCap = ExoPlayerFactory.effectivePlaybackQualityCap(context, app, capForMultiTile = true),
                    level = io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL,
                )
            }
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = reapplyCaps()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: android.net.NetworkCapabilities) = reapplyCaps()
            override fun onLost(network: Network) = reapplyCaps()
        }
        if (cm != null) runCatching { cm.registerDefaultNetworkCallback(callback) }
        reapplyCaps()
        onDispose {
            if (cm != null) runCatching { cm.unregisterNetworkCallback(callback) }
            handler.removeCallbacksAndMessages(null)
        }
    }

    // Bind player listener for automatic backup mirror failover.
    DisposableEffect(player, attemptPlan) {
        val exo = player ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    errorLabel = null
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlayerError(error: PlaybackException) {
                val nextIdx = currentAttemptIdx + 1
                val code = ExoPlayerFactory.extractHttpStatusCode(error)
                val permanent = code in setOf(401, 403, 404, 410, 451)
                if (app.prefs.current.autoFailover && nextIdx < attemptPlan.size) {
                    currentAttemptIdx = nextIdx
                } else if (app.prefs.current.smartWeakNetworkMode && !permanent && retryNonce < 4) {
                    // Gently downshift inline preview quality & retry transient drops automatically.
                    ExoPlayerFactory.applyWeakNetCap(
                        player = exo,
                        userCap = ExoPlayerFactory.effectivePlaybackQualityCap(context, app, capForMultiTile = true),
                        level = io.github.fourkings6114.iptv.data.WeakNetLevel.SURVIVAL,
                    )
                    retryNonce++
                } else {
                    isBuffering = false
                    errorLabel = "UNAVAILABLE"
                    showOverlay = true
                }
            }
        }
        exo.addListener(listener)
        onDispose { exo.removeListener(listener) }
    }

    val localizedGroup = groupTitle(channel.group)
    // Start/switch stream whenever channel, attempt index, or player lifecycle changes.
    LaunchedEffect(player, channel.key, currentAttemptIdx, retryNonce) {
        val exo = player ?: return@LaunchedEffect
        val pair = attemptPlan.getOrNull(currentAttemptIdx) ?: return@LaunchedEffect
        currentMirrorIdx = pair.first
        isBuffering = true
        errorLabel = null
        showOverlay = true
        overlayNonce++
        runCatching {
            val mediaSource = ExoPlayerFactory.createMediaSource(
                app = app,
                attempt = pair.second,
                title = displayName,
                subtitle = nowNext?.now?.title ?: localizedGroup,
            )
            exo.setMediaSource(mediaSource)
            exo.prepare()
            exo.playWhenReady = true
        }.onFailure {
            isBuffering = false
            errorLabel = "UNAVAILABLE"
        }
    }

    // Keep mute state synced.
    LaunchedEffect(player, isMuted) {
        player?.volume = if (isMuted) 0f else 1f
    }

    // Auto-dim top controls while actively playing to avoid clutter & OLED burn-in.
    LaunchedEffect(overlayNonce, isPlaying, errorLabel) {
        if (isPlaying && errorLabel == null) {
            delay(4_500L)
            showOverlay = false
        }
    }

    val keepScreenOn = isPlaying || isBuffering
    val qualityLabel = channel.quality.ifBlank { "LIVE" }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .heightIn(max = 240.dp)
            .background(Color.Black)
            .clickable {
                showOverlay = !showOverlay
                if (showOverlay) overlayNonce++
            },
    ) {
        if (player != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                    view.keepScreenOn = keepScreenOn
                },
                onRelease = { view ->
                    view.keepScreenOn = false
                    view.player = null
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Subtle broadcast vignette scrim (always subtle at bottom for live title + red bar)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to if (showOverlay) Color(0x99000000) else Color.Transparent,
                        0.34f to Color.Transparent,
                        0.62f to Color.Transparent,
                        1.0f to Color(0xD9000000),
                    )
                ),
        )

        // Top action row (visible on tap / channel change)
        if (showOverlay || errorLabel != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SmallVideoIconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0x88000000))
                            .border(0.7.dp, Color(0x38FFFFFF), RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = if (channel.mirrorCount > 1) {
                                "$qualityLabel · ${currentMirrorIdx + 1}/${channel.mirrorCount}"
                            } else {
                                qualityLabel
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    SmallVideoIconButton(onClick = { isMuted = !isMuted; overlayNonce++ }) {
                        Icon(
                            imageVector = if (isMuted) AppIcons.VolumeOff else AppIcons.Volume,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    SmallVideoIconButton(onClick = onOpenCast) {
                        Icon(
                            imageVector = AppIcons.Cast,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    SmallVideoIconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        // Center loading / error / play-pause indicator
        when {
            errorLabel != null -> {
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xCC0E121C))
                        .border(0.8.dp, Color(0x44EF4444), RoundedCornerShape(14.dp))
                        .clickable {
                            currentAttemptIdx = 0
                            retryNonce++
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Refresh, null, tint = Color(0xFFFCA5A5), modifier = Modifier.size(18.dp))
                    Text(
                        text = tr("پخش انجام نشد — دوباره تلاش کنید", "Playback unavailable — Retry"),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                }
            }
            isBuffering -> {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center).size(30.dp),
                    color = Color(0xFF38BDF8),
                    strokeWidth = 2.6.dp,
                )
            }
            showOverlay -> {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0x7A000000))
                        .clickable {
                            player?.let { p ->
                                if (p.isPlaying) p.pause() else p.play()
                            }
                            overlayNonce++
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPlaying) AppIcons.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }

        // Signature bottom broadcast bar (channel title + live dot + red seek line + PiP + Fullscreen)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (channel.quality.isNotBlank()) "$displayName (${channel.quality})" else displayName,
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                LivePulseDot(color = Color(0xFFEF4444), size = 7.dp, animated = isPlaying)
                nowNext?.now?.title?.takeIf { it.isNotBlank() }?.let { epgTitle ->
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = epgTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xCCFFFFFF),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Red live progress track + glowing thumb matching the reference layout
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color(0x44FFFFFF)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.97f)
                                .fillMaxHeight()
                                .background(Color(0xFFEF4444)),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEF4444))
                            .border(1.5.dp, Color(0x88FCA5A5), CircleShape),
                    )
                }

                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onFloatingPiP),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.PiP, null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onFullscreen(currentMirrorIdx) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Expand, null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun SmallVideoIconButton(
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(Color(0x78000000))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/**
 * Clean True-OLED single-row channel item with elevated blue→indigo gradient highlight
 * when [isWatching] is true (matching the approved OLED split-player design).
 */
@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
fun OledChannelListItem(
    channel: Channel,
    displayName: String,
    nowNext: NowNext?,
    isWatching: Boolean,
    isFavorite: Boolean,
    isLocked: Boolean,
    showNumber: Boolean,
    accent: AccentPreset,
    showDivider: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOledPalette.current
    val activeGradient = remember(accent) {
        if (accent == AccentPreset.SAPPHIRE) {
            Brush.horizontalGradient(
                listOf(Color(0xFF0284C7), Color(0xFF2563EB), Color(0xFF6366F1))
            )
        } else {
            Brush.horizontalGradient(
                listOf(Color(accent.watchStartHex), Color(accent.watchEndHex))
            )
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        if (isWatching) {
            val shape = RoundedCornerShape(18.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 5.dp)
                    .shadow(
                        elevation = 14.dp,
                        shape = shape,
                        ambientColor = palette.accent,
                        spotColor = palette.accent,
                    )
                    .tvFocusRingOnLeanback(shape)
                    .clip(shape)
                    .background(activeGradient)
                    .border(1.dp, Color(0x52BAE6FD), shape)
                    .combinedClickable(onClick = onClick, onLongClick = onMenuClick)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    ChannelLogo(
                        name = displayName,
                        logoUrl = channel.logoUrl,
                        size = 46.dp,
                        cornerRadius = 12.dp,
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEF4444))
                            .border(1.5.dp, Color.White, CircleShape),
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (channel.quality.isNotBlank()) "$displayName (${channel.quality})" else displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (channel.hasCatchup) CatchupBadge()
                    }
                    val subtitle = nowNext?.now?.title?.takeIf { it.isNotBlank() }?.let {
                        "${tr("در حال پخش", "Watching")} · $it"
                    } ?: tr("در حال پخش · برای تمام‌صفحه لمس کنید", "Watching · Tap for fullscreen")
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xE0FFFFFF),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleFavorite, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = null,
                            tint = if (isFavorite) Color(0xFFFDE047) else Color(0xE6FFFFFF),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onMenuClick, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = null,
                            tint = Color(0xE6FFFFFF),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        } else {
            val shape = RoundedCornerShape(14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
                    .tvFocusRingOnLeanback(shape)
                    .clip(shape)
                    .combinedClickable(onClick = onClick, onLongClick = onMenuClick)
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ChannelLogo(
                    name = displayName,
                    logoUrl = channel.logoUrl,
                    size = 42.dp,
                    cornerRadius = 11.dp,
                )

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (showNumber && channel.number != null) {
                            Text(
                                text = channel.number.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                            )
                        }
                        Text(
                            text = if (channel.quality.isNotBlank()) "$displayName (${channel.quality})" else displayName,
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (channel.hasCatchup) CatchupBadge()
                        if (isLocked) {
                            Icon(
                                imageVector = AppIcons.Lock,
                                contentDescription = null,
                                tint = palette.gold,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                    val sub = nowNext?.now?.title?.takeIf { it.isNotBlank() }
                        ?: groupTitle(channel.group).takeIf { it.isNotBlank() }
                    if (sub != null) {
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleFavorite, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = null,
                            tint = if (isFavorite) palette.liveRed else palette.textMuted,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(onClick = onMenuClick, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = null,
                            tint = palette.textMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            if (showDivider) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 72.dp, end = 22.dp)
                        .height(0.6.dp)
                        .background(palette.stroke),
                )
            }
        }
    }
}
