package io.github.fourkings6114.iptv.ui.player

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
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
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = am?.isLowRamDevice == true || (am?.memoryClass ?: 256) < 256
        val loadControlBuilder = DefaultLoadControl.Builder()
            .setBufferDurationsMs(buf.minBufferMs, buf.maxBufferMs, buf.playbackStartMs, buf.rebufferMs)
            .setPrioritizeTimeOverSizeThresholds(!isLowRam)
        if (!lightweight) {
            // Keep up to 2 minutes (60s on low-RAM TV boxes) in RAM for live timeshift rewind
            // without risking OOM on high-bitrate 4K/FHD streams.
            val backBufferMs = if (isLowRam) 60_000 else 120_000
            val targetBytes = if (isLowRam) 24 * 1024 * 1024 else 64 * 1024 * 1024
            loadControlBuilder
                .setTargetBufferBytes(targetBytes)
                .setBackBuffer(backBufferMs, true)
        } else {
            loadControlBuilder.setTargetBufferBytes(12 * 1024 * 1024)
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

    fun createMediaSource(
        app: FourKingsApp,
        attempt: PlaybackAttempt,
        title: String? = null,
        subtitle: String? = null,
        artworkUrl: String? = null,
    ): MediaSource {
        val headers = LinkedHashMap<String, String>(4).apply {
            put("User-Agent", attempt.userAgent.ifBlank { StreamUrlHelper.UA_DESKTOP_CHROME })
            put("Accept", "*/*")
            if (attempt.referer.isNotBlank()) put("Referer", attempt.referer)
            if (attempt.origin.isNotBlank()) put("Origin", attempt.origin)
        }
        val okFactory = OkHttpDataSource.Factory(app.streamHttpClient)
            .setDefaultRequestProperties(headers)
        val itemBuilder = MediaItem.Builder().setUri(attempt.url)
        if (!title.isNullOrBlank()) {
            val metaBuilder = MediaMetadata.Builder()
                .setTitle(title)
                .setDisplayTitle(title)
                .setArtist("4Kings TV")
            if (!subtitle.isNullOrBlank()) metaBuilder.setSubtitle(subtitle)
            if (!artworkUrl.isNullOrBlank()) {
                runCatching { Uri.parse(artworkUrl) }.getOrNull()?.let { metaBuilder.setArtworkUri(it) }
            }
            itemBuilder.setMediaMetadata(metaBuilder.build())
        }
        return DefaultMediaSourceFactory(okFactory)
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
