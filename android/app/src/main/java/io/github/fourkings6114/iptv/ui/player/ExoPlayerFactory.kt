package io.github.fourkings6114.iptv.ui.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.data.BufferPreset
import io.github.fourkings6114.iptv.data.FfmpegMode
import io.github.fourkings6114.iptv.data.HttpErrorDiagnosis
import io.github.fourkings6114.iptv.data.PlaybackAttempt
import io.github.fourkings6114.iptv.data.StreamUrlHelper

@OptIn(UnstableApi::class)
object ExoPlayerFactory {
    fun buildPlayer(
        context: Context,
        app: FourKingsApp,
        lightweight: Boolean = false,
        handleAudioFocus: Boolean = true,
    ): ExoPlayer {
        val s = app.prefs.current
        val extMode = when (s.ffmpegMode) {
            FfmpegMode.AUTO -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            FfmpegMode.PREFER -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
            FfmpegMode.OFF -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
        }
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(extMode)
            .setEnableDecoderFallback(true)

        val buf = if (lightweight) BufferPreset.LOW_LATENCY else s.bufferPreset
        val loadControlBuilder = DefaultLoadControl.Builder()
            .setBufferDurationsMs(buf.minBufferMs, buf.maxBufferMs, buf.playbackStartMs, buf.rebufferMs)
            .setPrioritizeTimeOverSizeThresholds(true)
        if (!lightweight) {
            // Keep up to 2 minutes of already-played media in RAM for instant live timeshift rewind.
            loadControlBuilder.setBackBuffer(120_000, true)
        }
        val loadControl = loadControlBuilder.build()

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        return ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, handleAudioFocus)
            .setHandleAudioBecomingNoisy(handleAudioFocus)
            .build()
    }

    fun createMediaSource(app: FourKingsApp, attempt: PlaybackAttempt): MediaSource {
        val headers = LinkedHashMap<String, String>(4).apply {
            put("User-Agent", attempt.userAgent.ifBlank { StreamUrlHelper.UA_DESKTOP_CHROME })
            put("Accept", "*/*")
            if (attempt.referer.isNotBlank()) put("Referer", attempt.referer)
            if (attempt.origin.isNotBlank()) put("Origin", attempt.origin)
        }
        val okFactory = OkHttpDataSource.Factory(app.streamHttpClient)
            .setDefaultRequestProperties(headers)
        return DefaultMediaSourceFactory(okFactory)
            .createMediaSource(MediaItem.fromUri(attempt.url))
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
