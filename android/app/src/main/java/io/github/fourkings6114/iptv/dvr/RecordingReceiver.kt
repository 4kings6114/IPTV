package io.github.fourkings6114.iptv.dvr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.fourkings6114.iptv.FourKingsApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Triggered by [RecordingScheduler] when a scheduled EPG show begins.
 * Resolves the cached channel from SQLite and starts [StreamRecorderService].
 */
class RecordingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? FourKingsApp ?: return
        val schedId = intent.getStringExtra(RecordingScheduler.EXTRA_SCHEDULE_ID).orEmpty()
        val chKey = intent.getStringExtra(RecordingScheduler.EXTRA_CHANNEL_KEY).orEmpty()
        val packId = intent.getStringExtra(RecordingScheduler.EXTRA_PACK_ID).orEmpty()
            .ifBlank { app.prefs.current.activePackId }
        val title = intent.getStringExtra(RecordingScheduler.EXTRA_TITLE).orEmpty()
        val durationMin = intent.getIntExtra(RecordingScheduler.EXTRA_DURATION_MIN, 60)
        if (chKey.isBlank()) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val channels = app.repository.loadCachedChannels(packId)
                val channel = channels.firstOrNull { it.key == chKey }
                    ?: app.repository.loadCachedChannels("full").firstOrNull { it.key == chKey }
                if (channel != null) {
                    StreamRecorderService.start(
                        context = app,
                        channel = channel,
                        source = channel.primarySource,
                        title = title.ifBlank { channel.cleanName },
                        maxMinutes = durationMin,
                    )
                }
                if (schedId.isNotBlank()) {
                    app.repository.deleteScheduledRecording(schedId)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
