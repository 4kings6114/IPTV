package io.github.fourkings6114.iptv.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock

/**
 * Non-exported receiver handling widget refresh taps from our own immutable PendingIntent.
 * Isolating custom refresh broadcasts here prevents third-party apps from triggering repeated
 * database reads via the exported [PinnedChannelsWidgetProvider].
 */
class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PinnedChannelsWidgetProvider.ACTION_REFRESH) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRefreshElapsedMs < MIN_REFRESH_INTERVAL_MS) return
        lastRefreshElapsedMs = now
        PinnedChannelsWidgetProvider.requestUpdate(context)
    }

    companion object {
        private const val MIN_REFRESH_INTERVAL_MS = 2_000L

        @Volatile
        private var lastRefreshElapsedMs: Long = 0L
    }
}
