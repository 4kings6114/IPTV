package io.github.fourkings6114.iptv.cast

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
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

/**
 * Pure open-source (GPL-3.0) casting manager for the `foss` flavor:
 * 1) Pure-Kotlin LAN DLNA / UPnP Smart TVs (Samsung, LG, Sony, Xiaomi, Kodi)
 * 2) External cast app handoff (Web Video Caster, BubbleUPnP, VLC)
 *
 * Intentionally excludes proprietary Google Play Services / Chromecast SDKs.
 */
class CastController(
    private val appContext: Context,
    httpClient: OkHttpClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dlnaEngine = DlnaCastEngine(httpClient)
    private val dlnaDevices = LinkedHashMap<String, DlnaRenderer>()
    private var activeDlna: DlnaRenderer? = null

    private val _state = MutableStateFlow(CastUiState(googleCastAvailable = false))
    val state: StateFlow<CastUiState> = _state.asStateFlow()

    fun startDiscovery() {
        _state.update {
            it.copy(
                scanning = true,
                googleCastAvailable = false,
                statusFa = null,
                statusEn = null,
            )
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
        // LAN SSDP scan is bounded and self-terminating in the `foss` variant.
    }

    fun castToDevice(
        device: CastDeviceItem,
        channel: Channel,
        source: StreamSource,
        liveTitle: String? = null,
    ) {
        if (device.protocol != CastProtocol.DLNA) {
            _state.update {
                it.copy(
                    statusFa = "Chromecast در نسخه متن‌باز (FOSS) غیرفعال است؛ از DLNA یا پلیر خارجی استفاده کنید.",
                    statusEn = "Chromecast is excluded in the FOSS build; use DLNA or an external player.",
                )
            }
            return
        }
        val renderer = dlnaDevices[device.id] ?: return
        activeDlna = renderer
        val streamUrl = StreamUrlHelper.normalizeUrl(source.url)
        val mime = inferMimeType(streamUrl)
        val label = liveTitle?.takeIf { it.isNotBlank() }?.let { "${channel.cleanName} — $it" }
            ?: channel.cleanName
        _state.update {
            it.copy(
                statusFa = "در حال ارسال استریم به ${renderer.name}...",
                statusEn = "Sending stream to ${renderer.name}...",
            )
        }
        scope.launch {
            dlnaEngine.castUrl(renderer, streamUrl, label, mime)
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

    fun togglePlayPause() {
        val dlna = activeDlna ?: return
        val currentlyPlaying = _state.value.isPlaying
        scope.launch {
            val res = if (currentlyPlaying) dlnaEngine.pause(dlna) else dlnaEngine.play(dlna)
            if (res.isSuccess) _state.update { it.copy(isPlaying = !currentlyPlaying) }
        }
    }

    fun disconnect() {
        val dlna = activeDlna
        if (dlna != null) {
            activeDlna = null
            scope.launch { dlnaEngine.stop(dlna) }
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
            setDataAndType(url.toUri(), mime)
            putExtra("title", channel.cleanName)
            putExtra(Intent.EXTRA_TITLE, channel.cleanName)
            val hdr = ArrayList<String>()
            source.headers().forEach { (k, v) ->
                hdr.add(k)
                hdr.add(v)
            }
            if (hdr.isNotEmpty()) putExtra("headers", hdr.toTypedArray())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(
                Intent.createChooser(intent, channel.cleanName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun rebuildDeviceList() {
        val list = ArrayList<CastDeviceItem>(dlnaDevices.size)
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
