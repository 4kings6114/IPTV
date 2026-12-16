package io.github.fourkings6114.iptv.tv

import android.content.Context
import android.media.tv.TvContract
import android.media.tv.TvInputManager
import android.media.tv.TvInputService
import android.net.Uri
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.ui.player.ExoPlayerFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android TV / Google TV Live Channels (TV Input Framework / TIF) service allowing
 * system Live TV launchers to tune and play cached 4Kings TV channels directly.
 */
@OptIn(UnstableApi::class)
class FourKingsTvInputService : TvInputService() {
    override fun onCreateSession(inputId: String): Session = FourKingsTvSession(this)

    private inner class FourKingsTvSession(private val ctx: Context) : Session(ctx) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var tuneJob: Job? = null
        private var player: ExoPlayer? = null
        private var streamGuard: io.github.fourkings6114.iptv.data.StreamingTrafficGuard.SessionHandle? = null
        private var surface: Surface? = null
        private var volume: Float = 1f

        override fun onRelease() {
            tuneJob?.cancel()
            releasePlayer()
            streamGuard?.release()
            streamGuard = null
            scope.cancel()
        }

        override fun onSetSurface(surface: Surface?): Boolean {
            this.surface = surface
            player?.setVideoSurface(surface)
            return true
        }

        override fun onSetStreamVolume(volume: Float) {
            this.volume = volume.coerceIn(0f, 1f)
            player?.volume = this.volume
        }

        override fun onSetCaptionEnabled(enabled: Boolean) {
            // Captions managed inside PlayerActivity / ExoPlayer track defaults.
        }

        override fun onTune(channelUri: Uri): Boolean {
            tuneJob?.cancel()
            notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING)
            val app = ctx.applicationContext as? FourKingsApp ?: return false
            tuneJob = scope.launch {
                val internalId = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.query(
                            channelUri,
                            arrayOf(TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID),
                            null,
                            null,
                            null,
                        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    }.getOrNull()
                }
                if (internalId.isNullOrBlank()) {
                    notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN)
                    return@launch
                }
                val parts = internalId.split('|', limit = 2)
                val packId = if (parts.size == 2) parts[0] else app.prefs.current.activePackId
                val chKey = if (parts.size == 2) parts[1] else parts[0]
                val channel = withContext(Dispatchers.IO) {
                    app.repository.loadCachedChannels(packId).firstOrNull { it.key == chKey }
                }
                if (channel == null) {
                    notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN)
                    return@launch
                }
                notifyTuned(channelUri)

                // Enforce Parental Controls / Kids Mode so system Live Channels cannot bypass PIN lock.
                val settings = app.prefs.current
                if (settings.parentalEnabled && !io.github.fourkings6114.iptv.ui.player.PlaybackSession.parentalUnlocked.value) {
                    val isLocked = withContext(Dispatchers.IO) {
                        val ov = app.repository.getChannelOverride(channel.key)
                        val folders = app.repository.getFolders()
                        val folderMap = app.repository.getFolderChannelMap()
                        io.github.fourkings6114.iptv.data.ParentalLock.isChannelLocked(
                            channel, settings, ov, folders, folderMap
                        )
                    }
                    if (isLocked) {
                        releasePlayer()
                        notifyContentBlocked(android.media.tv.TvContentRating.UNRATED)
                        return@launch
                    }
                }

                val playbackChannel = try {
                    withContext(Dispatchers.IO) {
                        app.repository.prepareProviderPlayback(channel, listOf(channel)).first
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN)
                    return@launch
                }

                releasePlayer()
                if (streamGuard == null) streamGuard = app.acquireStreamGuard()
                val exo = ExoPlayerFactory.buildPlayer(ctx, app, lightweight = true, handleAudioFocus = false)
                exo.volume = volume
                surface?.let { exo.setVideoSurface(it) }
                exo.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        notifyVideoAvailable()
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_BUFFERING) {
                            notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_BUFFERING)
                        } else if (playbackState == Player.STATE_READY) {
                            notifyVideoAvailable()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_WEAK_SIGNAL)
                    }
                })
                val attempt = StreamUrlHelper.buildAttempts(playbackChannel.primarySource).first()
                exo.setMediaSource(ExoPlayerFactory.createMediaSource(app, attempt, title = playbackChannel.cleanName))
                exo.prepare()
                exo.playWhenReady = true
                player = exo
            }
            return true
        }

        private fun releasePlayer() {
            player?.let {
                it.setVideoSurface(null)
                it.release()
            }
            player = null
        }
    }
}
