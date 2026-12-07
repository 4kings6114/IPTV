package io.github.fourkings6114.iptv.cast

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.images.WebImage
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.StreamSource
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.Executors

enum class CastProtocol { CHROMECAST, DLNA }

data class CastDeviceItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val protocol: CastProtocol,
)

data class CastUiState(
    val scanning: Boolean = false,
    val googleCastAvailable: Boolean = false,
    val devices: List<CastDeviceItem> = emptyList(),
    val connectedDevice: CastDeviceItem? = null,
    val activeTitle: String? = null,
    val isPlaying: Boolean = false,
    val statusFa: String? = null,
    val statusEn: String? = null,
)

/**
 * Unified casting manager combining:
 * 1) Real Google Cast / Chromecast (via Play Services + AndroidX MediaRouter, guarded for non-GMS devices)
 * 2) Pure-Kotlin LAN DLNA / UPnP Smart TVs (Samsung, LG, Sony, Xiaomi, Kodi)
 * 3) External cast app handoff (Web Video Caster, BubbleUPnP, VLC)
 */
class CastController(
    private val appContext: Context,
    httpClient: OkHttpClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val dlnaEngine = DlnaCastEngine(httpClient)
    private val dlnaDevices = LinkedHashMap<String, DlnaRenderer>()
    private val castRoutes = LinkedHashMap<String, MediaRouter.RouteInfo>()

    private var castContext: CastContext? = null
    private var mediaRouter: MediaRouter? = null
    private var routeSelector: MediaRouteSelector? = null
    private var activeDlna: DlnaRenderer? = null
    private var pendingCastMedia: PendingMedia? = null
    private var routerCallbackRegistered = false

    private val _state = MutableStateFlow(CastUiState())
    val state: StateFlow<CastUiState> = _state.asStateFlow()

    private data class PendingMedia(
        val channel: Channel,
        val source: StreamSource,
        val liveTitle: String?,
    )

    private val routeCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = syncRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = syncRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = syncRoutes()
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {}
        override fun onSessionStarted(session: CastSession, sessionId: String) {
            val devName = session.castDevice?.friendlyName ?: "Chromecast"
            _state.update {
                it.copy(
                    connectedDevice = CastDeviceItem("gms:$sessionId", devName, "Chromecast / Google TV", CastProtocol.CHROMECAST),
                    statusFa = "متصل به $devName",
                    statusEn = "Connected to $devName",
                )
            }
            pendingCastMedia?.let { pm ->
                pendingCastMedia = null
                loadOnGoogleCast(session, pm.channel, pm.source, pm.liveTitle)
            }
        }
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            _state.update {
                it.copy(
                    statusFa = "اتصال به Chromecast ناموفق بود (کد $error)",
                    statusEn = "Chromecast connection failed (code $error)",
                )
            }
        }
        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionEnded(session: CastSession, error: Int) {
            if (activeDlna == null) {
                _state.update { it.copy(connectedDevice = null, activeTitle = null, isPlaying = false) }
            }
        }
        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            val devName = session.castDevice?.friendlyName ?: "Chromecast"
            val sid = session.sessionId ?: "resumed"
            _state.update {
                it.copy(connectedDevice = CastDeviceItem("gms:$sid", devName, "Chromecast", CastProtocol.CHROMECAST))
            }
        }
        override fun onSessionResumeFailed(session: CastSession, error: Int) {}
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    private fun ensureGoogleCastInitialized() {
        if (castContext != null) return
        val gmsOk = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(appContext) == ConnectionResult.SUCCESS
        }.getOrDefault(false)
        _state.update { it.copy(googleCastAvailable = gmsOk) }
        if (!gmsOk) return

        runCatching {
            val selector = MediaRouteSelector.Builder()
                .addControlCategory(
                    CastMediaControlIntent.categoryForCast(
                        CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID
                    )
                )
                .build()
            routeSelector = selector
            mediaRouter = MediaRouter.getInstance(appContext)
            CastContext.getSharedInstance(appContext, Executors.newSingleThreadExecutor())
                .addOnSuccessListener { ctx ->
                    mainHandler.post {
                        castContext = ctx
                        runCatching {
                            ctx.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
                        }
                        syncRoutes()
                    }
                }
        }
    }

    fun startDiscovery() {
        ensureGoogleCastInitialized()
        _state.update { it.copy(scanning = true, statusFa = null, statusEn = null) }

        mainHandler.post {
            val mr = mediaRouter
            val sel = routeSelector
            if (mr != null && sel != null && !routerCallbackRegistered) {
                runCatching {
                    mr.addCallback(sel, routeCallback, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
                    routerCallbackRegistered = true
                }
            }
            syncRoutes()
        }

        scope.launch {
            val found = dlnaEngine.discover(appContext, durationMs = 2_800L)
            dlnaDevices.clear()
            for (r in found) dlnaDevices[r.id] = r
            rebuildDeviceList()
            _state.update { it.copy(scanning = false) }
        }
    }

    fun stopDiscovery() {
        mainHandler.post {
            if (routerCallbackRegistered) {
                runCatching { mediaRouter?.removeCallback(routeCallback) }
                routerCallbackRegistered = false
            }
        }
    }

    fun castToDevice(device: CastDeviceItem, channel: Channel, source: StreamSource, liveTitle: String? = null) {
        when (device.protocol) {
            CastProtocol.CHROMECAST -> {
                activeDlna = null
                val session = castContext?.sessionManager?.currentCastSession
                if (session != null && session.isConnected && session.castDevice?.friendlyName == device.name) {
                    loadOnGoogleCast(session, channel, source, liveTitle)
                    return
                }
                pendingCastMedia = PendingMedia(channel, source, liveTitle)
                val route = castRoutes[device.id]
                if (route != null) {
                    _state.update {
                        it.copy(
                            statusFa = "در حال اتصال به ${device.name}...",
                            statusEn = "Connecting to ${device.name}...",
                        )
                    }
                    runCatching { route.select() }
                }
            }
            CastProtocol.DLNA -> {
                val renderer = dlnaDevices[device.id] ?: return
                activeDlna = renderer
                val streamUrl = StreamUrlHelper.normalizeUrl(source.url)
                val mime = inferMimeType(streamUrl)
                _state.update {
                    it.copy(
                        statusFa = "در حال ارسال استریم به ${renderer.name}...",
                        statusEn = "Sending stream to ${renderer.name}...",
                    )
                }
                scope.launch {
                    dlnaEngine.castUrl(renderer, streamUrl, channel.cleanName, mime)
                        .onSuccess {
                            _state.update {
                                it.copy(
                                    connectedDevice = device,
                                    activeTitle = channel.cleanName,
                                    isPlaying = true,
                                    statusFa = "در حال پخش روی ${renderer.name}",
                                    statusEn = "Playing on ${renderer.name}",
                                )
                            }
                        }
                        .onFailure { err ->
                            _state.update {
                                it.copy(
                                    statusFa = "ارسال DLNA ناموفق بود (${err.message ?: "Error"})",
                                    statusEn = "DLNA cast failed (${err.message ?: "Error"})",
                                )
                            }
                        }
                }
            }
        }
    }

    fun togglePlayPause() {
        val dlna = activeDlna
        if (dlna != null) {
            val currentlyPlaying = _state.value.isPlaying
            scope.launch {
                val res = if (currentlyPlaying) dlnaEngine.pause(dlna) else dlnaEngine.play(dlna)
                if (res.isSuccess) _state.update { it.copy(isPlaying = !currentlyPlaying) }
            }
            return
        }
        val rmc = castContext?.sessionManager?.currentCastSession?.remoteMediaClient ?: return
        if (rmc.isPlaying) {
            rmc.pause()
            _state.update { it.copy(isPlaying = false) }
        } else {
            rmc.play()
            _state.update { it.copy(isPlaying = true) }
        }
    }

    fun disconnect() {
        val dlna = activeDlna
        if (dlna != null) {
            activeDlna = null
            scope.launch { dlnaEngine.stop(dlna) }
        }
        runCatching {
            castContext?.sessionManager?.endCurrentSession(true)
            mediaRouter?.unselect(MediaRouter.UNSELECT_REASON_STOPPED)
        }
        _state.update {
            it.copy(
                connectedDevice = null,
                activeTitle = null,
                isPlaying = false,
                statusFa = "اتصال قطع شد",
                statusEn = "Disconnected",
            )
        }
    }

    fun openInExternalCastApp(context: Context, channel: Channel, source: StreamSource) {
        val url = StreamUrlHelper.normalizeUrl(source.url)
        if (!StreamUrlHelper.isSafeExternalStreamUrl(url)) return
        val mime = inferMimeType(url)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(url), mime)
            putExtra("title", channel.cleanName)
            putExtra(Intent.EXTRA_TITLE, channel.cleanName)
            val hdr = ArrayList<String>()
            source.headers().forEach { (k, v) -> hdr.add(k); hdr.add(v) }
            if (hdr.isNotEmpty()) putExtra("headers", hdr.toTypedArray())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(
                Intent.createChooser(intent, channel.cleanName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun loadOnGoogleCast(
        session: CastSession,
        channel: Channel,
        source: StreamSource,
        liveTitle: String?,
    ) {
        val url = StreamUrlHelper.normalizeUrl(source.url)
        val meta = MediaMetadata(MediaMetadata.MEDIA_TYPE_GENERIC).apply {
            putString(MediaMetadata.KEY_TITLE, channel.cleanName)
            putString(MediaMetadata.KEY_SUBTITLE, liveTitle?.takeIf { it.isNotBlank() } ?: channel.group)
            if (channel.logoUrl.startsWith("https://")) {
                addImage(WebImage(Uri.parse(channel.logoUrl)))
            }
        }
        val mediaInfo = MediaInfo.Builder(url)
            .setStreamType(MediaInfo.STREAM_TYPE_LIVE)
            .setContentType(inferMimeType(url))
            .setMetadata(meta)
            .build()
        val req = MediaLoadRequestData.Builder()
            .setMediaInfo(mediaInfo)
            .setAutoplay(true)
            .build()
        session.remoteMediaClient?.load(req)
        _state.update {
            it.copy(
                activeTitle = channel.cleanName,
                isPlaying = true,
                statusFa = "در حال پخش روی ${session.castDevice?.friendlyName ?: "Chromecast"}",
                statusEn = "Casting to ${session.castDevice?.friendlyName ?: "Chromecast"}",
            )
        }
    }

    private fun syncRoutes() {
        val mr = mediaRouter ?: return
        val sel = routeSelector ?: return
        castRoutes.clear()
        for (route in mr.routes) {
            if (!route.isDefault && route.isEnabled && route.matchesSelector(sel)) {
                castRoutes[route.id] = route
            }
        }
        rebuildDeviceList()
    }

    private fun rebuildDeviceList() {
        val list = ArrayList<CastDeviceItem>(castRoutes.size + dlnaDevices.size)
        for ((id, route) in castRoutes) {
            list.add(
                CastDeviceItem(
                    id = id,
                    name = route.name,
                    subtitle = route.description?.takeIf { it.isNotBlank() } ?: "Chromecast / Google TV",
                    protocol = CastProtocol.CHROMECAST,
                )
            )
        }
        for (r in dlnaDevices.values) {
            list.add(
                CastDeviceItem(
                    id = r.id,
                    name = r.name,
                    subtitle = buildString {
                        append("DLNA / Smart TV")
                        if (r.manufacturer.isNotBlank()) append(" · ${r.manufacturer}")
                    },
                    protocol = CastProtocol.DLNA,
                )
            )
        }
        _state.update { it.copy(devices = list) }
    }

    private fun inferMimeType(url: String): String {
        val low = url.lowercase()
        return when {
            ".m3u8" in low -> "application/x-mpegURL"
            ".mpd" in low -> "application/dash+xml"
            ".ts" in low -> "video/mp2t"
            ".mp4" in low -> "video/mp4"
            else -> "application/x-mpegURL"
        }
    }
}
