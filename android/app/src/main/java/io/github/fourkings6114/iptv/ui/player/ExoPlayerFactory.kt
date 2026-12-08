package io.github.fourkings6114.iptv.ui.player

import android.app.ActivityManager
import android.content.Context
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
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.data.BufferPreset
import io.github.fourkings6114.iptv.data.FfmpegMode
import io.github.fourkings6114.iptv.data.HttpErrorDiagnosis
import io.github.fourkings6114.iptv.data.MaxStreamQuality
import io.github.fourkings6114.iptv.data.PlaybackAttempt
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.dvr.TimeshiftBufferEngine

@OptIn(UnstableApi::class)
object ExoPlayerFactory {
    private val PERMANENT_HTTP_FAIL_CODES = setOf(401, 403, 404, 410, 451)

    /**
     * Faster, smarter retry policy for live IPTV streams:
     * - Immediately stops retrying permanent HTTP status errors (401/403/404/410/451) so
     *   `PlayerActivity` switches to alternate User-Agent / backup mirror without wasting ~12s.
     * - Uses crisp exponential backoff (`400ms`, `900ms`, `1800ms`, `3000ms`) for transient
     *   network blips, socket resets, or brief 5xx glitches before failing over.
     */
    private class SmartStreamLoadErrorPolicy : DefaultLoadErrorHandlingPolicy(4) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val ex = loadErrorInfo.exception
            if (ex is HttpDataSource.InvalidResponseCodeException &&
                ex.responseCode in PERMANENT_HTTP_FAIL_CODES
            ) {
                return C.TIME_UNSET
            }
            return when (loadErrorInfo.errorCount) {
                1 -> 250L
                2 -> 700L
                3 -> 1_400L
                else -> 2_600L
            }
        }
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

        val buf = when {
            lightweight -> BufferPreset.LOW_LATENCY
            // Batch HLS fetches slightly longer in Battery Saver so the radio sleeps between chunks.
            powerSave && s.bufferPreset == BufferPreset.LOW_LATENCY -> BufferPreset.BALANCED
            else -> s.bufferPreset
        }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = am?.isLowRamDevice == true || (am?.memoryClass ?: 256) < 256
        val loadControlBuilder = DefaultLoadControl.Builder()
            .setBufferDurationsMs(buf.minBufferMs, buf.maxBufferMs, buf.playbackStartMs, buf.rebufferMs)
            .setPrioritizeTimeOverSizeThresholds(!isLowRam)
        if (!lightweight) {
            // Keep up to 2 minutes (60s on low-RAM TV boxes, 45s in Battery Saver) in RAM
            // for live timeshift rewind without excess memory or GC churn.
            val backBufferMs = when {
                powerSave -> 45_000
                isLowRam -> 60_000
                else -> 120_000
            }
            val targetBytes = when {
                powerSave -> 24 * 1024 * 1024
                isLowRam && buf == BufferPreset.ULTRA_STABLE -> 32 * 1024 * 1024
                isLowRam -> 24 * 1024 * 1024
                buf == BufferPreset.ULTRA_STABLE -> 96 * 1024 * 1024
                else -> 64 * 1024 * 1024
            }
            loadControlBuilder
                .setTargetBufferBytes(targetBytes)
                .setBackBuffer(backBufferMs, true)
        } else {
            loadControlBuilder.setTargetBufferBytes(12 * 1024 * 1024)
        }
        val loadControl = loadControlBuilder.build()

        // Smart ABR track selector with optional user max-resolution / max-bitrate cap.
        val abrFactory = AdaptiveTrackSelection.Factory(
            /* minDurationForQualityIncreaseMs = */ 12_000,
            /* maxDurationForQualityDecreaseMs = */ 18_000,
            /* minDurationToRetainAfterDiscardMs = */ 20_000,
            /* bandwidthFraction = */ if (buf == BufferPreset.ULTRA_STABLE || buf == BufferPreset.HIGH_STABILITY) 0.65f else 0.72f,
        )
        val trackSelector = DefaultTrackSelector(context, abrFactory).apply {
            val baseCap = s.maxStreamQuality
            val cap = when {
                (capForMultiTile || powerSave) && (baseCap == MaxStreamQuality.AUTO || baseCap.maxHeight > MaxStreamQuality.P720.maxHeight) ->
                    MaxStreamQuality.P720
                else -> baseCap
            }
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
    ): MediaSource {
        val headers = LinkedHashMap<String, String>(4).apply {
            put("User-Agent", attempt.userAgent.ifBlank { StreamUrlHelper.UA_DESKTOP_CHROME })
            put("Accept", "*/*")
            if (attempt.referer.isNotBlank()) put("Referer", attempt.referer)
            if (attempt.origin.isNotBlank()) put("Origin", attempt.origin)
        }
        val okFactory: DataSource.Factory = OkHttpDataSource.Factory(app.streamHttpClient)
            .setDefaultRequestProperties(headers)
        val finalFactory = if (timeshiftTee != null) {
            timeshiftTee.wrapDataSourceFactory(okFactory)
        } else {
            okFactory
        }

        val itemBuilder = MediaItem.Builder().setUri(attempt.url)
        // Cushion slightly behind live edge on High/Ultra stability modes to avoid segment starvation.
        when (app.prefs.current.bufferPreset) {
            BufferPreset.HIGH_STABILITY -> {
                itemBuilder.setLiveConfiguration(
                    MediaItem.LiveConfiguration.Builder()
                        .setMinOffsetMs(6_000L)
                        .setTargetOffsetMs(12_000L)
                        .build()
                )
            }
            BufferPreset.ULTRA_STABLE -> {
                itemBuilder.setLiveConfiguration(
                    MediaItem.LiveConfiguration.Builder()
                        .setMinOffsetMs(12_000L)
                        .setTargetOffsetMs(24_000L)
                        .build()
                )
            }
            else -> Unit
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
            .setLoadErrorHandlingPolicy(SmartStreamLoadErrorPolicy())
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
