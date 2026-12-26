package io.github.fourkings6114.iptv.ui.player

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import androidx.core.net.toUri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.data.BufferPreset
import io.github.fourkings6114.iptv.data.FfmpegMode
import io.github.fourkings6114.iptv.data.HttpErrorDiagnosis
import io.github.fourkings6114.iptv.data.MaxStreamQuality
import io.github.fourkings6114.iptv.data.MeteredDataPolicy
import io.github.fourkings6114.iptv.data.PlaybackAttempt
import io.github.fourkings6114.iptv.data.UserSettings
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.data.StreamHeaderPolicy
import io.github.fourkings6114.iptv.data.WeakNetLevel
import io.github.fourkings6114.iptv.data.WeakNetworkAdvisor
import io.github.fourkings6114.iptv.dvr.TimeshiftBufferEngine

@OptIn(UnstableApi::class)
object ExoPlayerFactory {
    private val PERMANENT_HTTP_FAIL_CODES = setOf(401, 403, 404, 410, 451)

    /**
     * Faster, smarter retry policy for live IPTV streams:
     * - Immediately stops retrying permanent HTTP status errors (401/403/404/410/451) so
     *   `PlayerActivity` switches to alternate User-Agent / backup mirror without wasting time.
     * - In smart weak-network mode, absorbs up to 8 transient socket drops / timeouts / 5xx blips
     *   with progressive backoff so unstable mobile or VPN connections do not stop playback.
     */
    private class SmartStreamLoadErrorPolicy(
        private val weakNetwork: Boolean,
    ) : DefaultLoadErrorHandlingPolicy(if (weakNetwork) 8 else 4) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val ex = loadErrorInfo.exception
            if (ex is HttpDataSource.InvalidResponseCodeException &&
                ex.responseCode in PERMANENT_HTTP_FAIL_CODES
            ) {
                return C.TIME_UNSET
            }
            return if (weakNetwork) {
                when (loadErrorInfo.errorCount) {
                    1 -> 300L
                    2 -> 700L
                    3 -> 1_200L
                    4 -> 2_000L
                    5 -> 3_000L
                    6 -> 4_000L
                    7 -> 5_000L
                    else -> 6_000L
                }
            } else {
                when (loadErrorInfo.errorCount) {
                    1 -> 250L
                    2 -> 700L
                    3 -> 1_400L
                    else -> 2_600L
                }
            }
        }
    }

    fun isActiveNetworkMetered(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        if (manager.activeNetwork == null) return false
        return runCatching { manager.isActiveNetworkMetered }.getOrDefault(false)
    }

    fun effectiveQualityCap(context: Context, settings: UserSettings): MaxStreamQuality =
        MeteredDataPolicy.effectiveQualityCap(
            requested = settings.maxStreamQuality,
            enabled = settings.mobileDataSaver,
            isMetered = isActiveNetworkMetered(context),
        )

    /** Current cap including device, multi-tile and battery-saver ceilings; safe to reapply after changes. */
    fun effectivePlaybackQualityCap(
        context: Context,
        app: FourKingsApp,
        capForMultiTile: Boolean = false,
    ): MaxStreamQuality {
        val settings = app.prefs.current
        val requested = effectiveQualityCap(context, settings)
        val appHeapMiB = (Runtime.getRuntime().maxMemory() / (1024L * 1024L))
            .coerceIn(64L, Int.MAX_VALUE.toLong())
            .toInt()
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val lowRam = activityManager?.isLowRamDevice == true ||
            (activityManager?.memoryClass ?: appHeapMiB) < 256 || appHeapMiB < 192
        return deviceQualityCap(
            baseCap = requested,
            capForMultiTile = capForMultiTile,
            multiTileCap = PlaybackResourcePolicy.multiTileQualityCeiling(appHeapMiB, lowRam),
            batterySaver = app.isEffectiveBatterySaver(),
        )
    }

    private fun deviceQualityCap(
        baseCap: MaxStreamQuality,
        capForMultiTile: Boolean,
        multiTileCap: MaxStreamQuality,
        batterySaver: Boolean,
    ): MaxStreamQuality = when {
        capForMultiTile && (baseCap == MaxStreamQuality.AUTO || baseCap.maxHeight > multiTileCap.maxHeight) -> multiTileCap
        batterySaver && (baseCap == MaxStreamQuality.AUTO || baseCap.maxHeight > MaxStreamQuality.P720.maxHeight) ->
            MaxStreamQuality.P720
        else -> baseCap
    }

    /** Dynamically adjusts ABR max height/bitrate on a live player without restarting playback. */
    fun applyWeakNetCap(
        player: ExoPlayer?,
        userCap: MaxStreamQuality,
        level: WeakNetLevel,
        forceAudioOnly: Boolean = false,
        thermalCap: MaxStreamQuality? = null,
    ) {
        val ts = player?.trackSelector as? DefaultTrackSelector ?: return
        val effectiveHeight = minOf(userCap.maxHeight, level.maxHeight, thermalCap?.maxHeight ?: Int.MAX_VALUE)
        val effectiveBitrate = minOf(userCap.maxBitrateBps, level.maxBitrateBps, thermalCap?.maxBitrateBps ?: Int.MAX_VALUE)
        val pb = ts.buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, forceAudioOnly)
        if (effectiveHeight == Int.MAX_VALUE && effectiveBitrate == Int.MAX_VALUE) {
            pb.clearVideoSizeConstraints()
                .setMaxVideoBitrate(Int.MAX_VALUE)
        } else {
            pb.setMaxVideoSize(Int.MAX_VALUE, effectiveHeight)
                .setMaxVideoBitrate(effectiveBitrate)
        }
        ts.setParameters(pb)
    }

    fun isWeakNetworkActive(context: Context, app: FourKingsApp): Boolean {
        val s = app.prefs.current
        if (s.bufferPreset == BufferPreset.WEAK_NETWORK) return true
        return s.smartWeakNetworkMode && WeakNetworkAdvisor.isDeviceLinkWeak(context)
    }

    fun buildPlayer(
        context: Context,
        app: FourKingsApp,
        lightweight: Boolean = false,
        handleAudioFocus: Boolean = true,
        capForMultiTile: Boolean = false,
    ): ExoPlayer {
        val s = app.prefs.current
        val powerSave = app.isEffectiveBatterySaver()
        // In Battery Saver mode avoid forcing software FFmpeg ahead of hardware audio decoders.
        val extMode = when {
            powerSave && s.ffmpegMode == FfmpegMode.PREFER -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            s.ffmpegMode == FfmpegMode.AUTO -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            s.ffmpegMode == FfmpegMode.PREFER -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
            else -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
        }
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(extMode)
            .setEnableDecoderFallback(true)

        val linkWeak = isWeakNetworkActive(context, app)
        val buf = when {
            lightweight && linkWeak -> BufferPreset.BALANCED
            lightweight -> BufferPreset.LOW_LATENCY
            linkWeak && (s.bufferPreset == BufferPreset.LOW_LATENCY || s.bufferPreset == BufferPreset.BALANCED) ->
                BufferPreset.WEAK_NETWORK
            // Batch HLS fetches slightly longer in Battery Saver so the radio sleeps between chunks.
            powerSave && s.bufferPreset == BufferPreset.LOW_LATENCY -> BufferPreset.BALANCED
            else -> s.bufferPreset
        }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val appHeapMiB = (Runtime.getRuntime().maxMemory() / (1024L * 1024L))
            .coerceIn(64L, Int.MAX_VALUE.toLong())
            .toInt()
        val isLowRam = am?.isLowRamDevice == true ||
            (am?.memoryClass ?: appHeapMiB) < 256 || appHeapMiB < 192
        val loadControlBuilder = DefaultLoadControl.Builder()
            .setBufferDurationsMs(buf.minBufferMs, buf.maxBufferMs, buf.playbackStartMs, buf.rebufferMs)
            .setPrioritizeTimeOverSizeThresholds(!isLowRam)
        val requestedTargetBytes = if (lightweight) {
            if (linkWeak) 20 * 1024 * 1024 else 12 * 1024 * 1024
        } else {
            when {
                powerSave -> 24 * 1024 * 1024
                isLowRam && (buf == BufferPreset.ULTRA_STABLE || buf == BufferPreset.WEAK_NETWORK) -> 36 * 1024 * 1024
                isLowRam -> 24 * 1024 * 1024
                buf == BufferPreset.WEAK_NETWORK -> 112 * 1024 * 1024
                buf == BufferPreset.ULTRA_STABLE -> 96 * 1024 * 1024
                else -> 64 * 1024 * 1024
            }
        }
        val targetBytes = PlaybackResourcePolicy.capTargetBufferBytes(
            requestedBytes = requestedTargetBytes,
            appHeapMiB = appHeapMiB,
            lowRamDevice = isLowRam,
            batterySaver = powerSave,
            lightweight = lightweight,
            multiTile = capForMultiTile,
        )
        loadControlBuilder.setTargetBufferBytes(targetBytes)
        if (!lightweight) {
            // Retain a shorter in-memory rewind window on constrained/battery-saving phones;
            // disk timeshift remains independently bounded by TimeshiftBufferEngine.
            val backBufferMs = PlaybackResourcePolicy.backBufferDurationMs(appHeapMiB, isLowRam, powerSave)
            loadControlBuilder.setBackBuffer(backBufferMs, true)
        }
        val loadControl = loadControlBuilder.build()

        // Conservative initial estimate on weak networks so ABR starts with a smooth lower rendition
        // instead of stalling on the first 1080p segment.
        val bwBuilder = DefaultBandwidthMeter.Builder(context)
            .setResetOnNetworkTypeChange(true)
        if (linkWeak || s.smartWeakNetworkMode) {
            bwBuilder.setInitialBitrateEstimate(if (linkWeak) 900_000L else 1_800_000L)
        }
        val bandwidthMeter = bwBuilder.build()

        // Smart ABR track selector: fast downgrade & cautious upgrade on weak/high-jitter networks.
        val abrFactory = AdaptiveTrackSelection.Factory(
            /* minDurationForQualityIncreaseMs = */ if (linkWeak || s.bufferPreset == BufferPreset.WEAK_NETWORK) 28_000 else 12_000,
            /* maxDurationForQualityDecreaseMs = */ if (linkWeak || s.smartWeakNetworkMode) 5_000 else 18_000,
            /* minDurationToRetainAfterDiscardMs = */ 20_000,
            /* bandwidthFraction = */ when {
                linkWeak || buf == BufferPreset.WEAK_NETWORK -> 0.52f
                buf == BufferPreset.ULTRA_STABLE || buf == BufferPreset.HIGH_STABILITY -> 0.62f
                s.smartWeakNetworkMode -> 0.64f
                else -> 0.72f
            },
        )
        val trackSelector = DefaultTrackSelector(context, abrFactory).apply {
            val baseCap = effectiveQualityCap(context, s)
            val multiTileCap = PlaybackResourcePolicy.multiTileQualityCeiling(appHeapMiB, isLowRam)
            val cap = deviceQualityCap(
                baseCap = baseCap,
                capForMultiTile = capForMultiTile,
                multiTileCap = multiTileCap,
                batterySaver = powerSave,
            )
            val pb = buildUponParameters()
                .setAllowVideoMixedMimeTypeAdaptiveness(true)
                .setAllowAudioMixedMimeTypeAdaptiveness(true)
                .setAllowVideoNonSeamlessAdaptiveness(true)
            if (cap != MaxStreamQuality.AUTO) {
                pb.setMaxVideoSize(Int.MAX_VALUE, cap.maxHeight)
                    .setMaxVideoBitrate(cap.maxBitrateBps)
            }
            if (s.preferredAudioLang.isNotBlank()) {
                pb.setPreferredAudioLanguages(s.preferredAudioLang)
            }
            when (s.preferredSubtitleLang) {
                "off" -> pb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                "" -> pb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                else -> {
                    pb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    pb.setPreferredTextLanguages(s.preferredSubtitleLang)
                }
            }
            setParameters(pb)
        }

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val frameRateStrategy = if (!lightweight && !powerSave && s.autoFrameRate) {
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
        } else {
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        }

        return ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setBandwidthMeter(bandwidthMeter)
            .setAudioAttributes(audioAttrs, handleAudioFocus)
            .setHandleAudioBecomingNoisy(handleAudioFocus)
            .setVideoChangeFrameRateStrategy(frameRateStrategy)
            .build()
    }

    fun createMediaSource(
        app: FourKingsApp,
        attempt: PlaybackAttempt,
        title: String? = null,
        subtitle: String? = null,
        artworkUrl: String? = null,
        timeshiftTee: TimeshiftBufferEngine? = null,
        // v0.6.6: per-channel buffer override (live cushion only; the player's LoadControl
        // is built once and keeps following the global preset/adaptive logic).
        bufferPresetOverride: BufferPreset? = null,
    ): MediaSource {
        val requestHeaders = attempt.headersForRequest()
        val headers = LinkedHashMap<String, String>(requestHeaders.size + 2).apply {
            put("User-Agent", requestHeaders["User-Agent"] ?: StreamUrlHelper.UA_DESKTOP_CHROME)
            put("Accept", "*/*")
            requestHeaders.forEach { (name, value) ->
                if (name != "User-Agent" && !StreamHeaderPolicy.isSensitive(name)) put(name, value)
            }
            val scope = attempt.headerOrigin
            if (
                !scope.isNullOrBlank() &&
                StreamHeaderPolicy.originOf(attempt.url) == scope &&
                requestHeaders.keys.any { it != "User-Agent" }
            ) {
                put(StreamHeaderPolicy.REQUEST_SCOPE_HEADER, scope)
                requestHeaders["Cookie"]?.let { put(StreamHeaderPolicy.REQUEST_COOKIE_HEADER, it) }
                requestHeaders["Authorization"]?.let {
                    put(StreamHeaderPolicy.REQUEST_AUTHORIZATION_HEADER, it)
                }
            }
        }
        val okFactory: DataSource.Factory = OkHttpDataSource.Factory(app.streamHttpClient)
            .setDefaultRequestProperties(headers)
        val finalFactory = if (timeshiftTee != null) {
            timeshiftTee.wrapDataSourceFactory(okFactory)
        } else {
            okFactory
        }

        val itemBuilder = MediaItem.Builder().setUri(attempt.url)
        val s = app.prefs.current
        val effectivePreset = bufferPresetOverride ?: s.bufferPreset
        val weakDetected = s.smartWeakNetworkMode && WeakNetworkAdvisor.isDeviceLinkWeak(app)
        // Cushion behind live edge on stability / weak-network modes to avoid chasing unbuffered segments.
        when {
            effectivePreset == BufferPreset.WEAK_NETWORK || weakDetected -> {
                itemBuilder.setLiveConfiguration(
                    MediaItem.LiveConfiguration.Builder()
                        .setMinOffsetMs(14_000L)
                        .setTargetOffsetMs(26_000L)
                        .setMaxOffsetMs(60_000L)
                        .setMinPlaybackSpeed(0.97f)
                        .setMaxPlaybackSpeed(1.03f)
                        .build()
                )
            }
            effectivePreset == BufferPreset.ULTRA_STABLE -> {
                itemBuilder.setLiveConfiguration(
                    MediaItem.LiveConfiguration.Builder()
                        .setMinOffsetMs(12_000L)
                        .setTargetOffsetMs(24_000L)
                        .setMinPlaybackSpeed(0.97f)
                        .setMaxPlaybackSpeed(1.03f)
                        .build()
                )
            }
            effectivePreset == BufferPreset.HIGH_STABILITY -> {
                itemBuilder.setLiveConfiguration(
                    MediaItem.LiveConfiguration.Builder()
                        .setMinOffsetMs(6_000L)
                        .setTargetOffsetMs(12_000L)
                        .setMinPlaybackSpeed(0.98f)
                        .setMaxPlaybackSpeed(1.03f)
                        .build()
                )
            }
            s.smartWeakNetworkMode -> {
                itemBuilder.setLiveConfiguration(
                    MediaItem.LiveConfiguration.Builder()
                        .setMinOffsetMs(4_000L)
                        .setTargetOffsetMs(9_000L)
                        .setMinPlaybackSpeed(0.98f)
                        .setMaxPlaybackSpeed(1.04f)
                        .build()
                )
            }
        }
        if (!title.isNullOrBlank()) {
            val metaBuilder = MediaMetadata.Builder()
                .setTitle(title)
                .setDisplayTitle(title)
                .setArtist("4Kings TV")
            if (!subtitle.isNullOrBlank()) metaBuilder.setSubtitle(subtitle)
            if (!artworkUrl.isNullOrBlank()) {
                runCatching { artworkUrl.toUri() }.getOrNull()?.let { metaBuilder.setArtworkUri(it) }
            }
            itemBuilder.setMediaMetadata(metaBuilder.build())
        }
        return DefaultMediaSourceFactory(finalFactory)
            .setLoadErrorHandlingPolicy(
                SmartStreamLoadErrorPolicy(weakNetwork = s.smartWeakNetworkMode || effectivePreset == BufferPreset.WEAK_NETWORK)
            )
            .createMediaSource(itemBuilder.build())
    }

    fun extractHttpStatusCode(error: PlaybackException): Int? {
        var cur: Throwable? = error.cause
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur is HttpDataSource.InvalidResponseCodeException) {
                return cur.responseCode
            }
            cur = cur.cause
            depth++
        }
        return null
    }

    fun diagnoseError(error: PlaybackException, url: String): HttpErrorDiagnosis =
        StreamUrlHelper.diagnose(
            codeName = error.errorCodeName,
            httpStatusCode = extractHttpStatusCode(error),
            isPlutoOrFast = StreamUrlHelper.isFastServiceUrl(url),
        )
}
