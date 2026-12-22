package io.github.fourkings6114.iptv.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import io.github.fourkings6114.iptv.MainActivity
import io.github.fourkings6114.iptv.R
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.HistoryEntry

/** Recent-channel app shortcuts for one-tap mobile launch; labels never include stream URLs. */
object QuickChannelShortcuts {
    const val MAX_SHORTCUTS = 4

    fun selectRecentKeys(
        history: List<HistoryEntry>,
        availableChannelKeys: Set<String>,
        limit: Int = MAX_SHORTCUTS,
    ): List<String> = history
        .asSequence()
        .sortedByDescending { it.lastWatchedMs }
        .map { it.channelKey }
        .filter { it in availableChannelKeys }
        .distinct()
        .take(limit.coerceAtLeast(0))
        .toList()

    fun update(
        context: Context,
        packId: String,
        history: List<HistoryEntry>,
        channels: List<Channel>,
    ) {
        val channelsByKey = channels.associateBy { it.key }
        val selected = selectRecentKeys(history, channelsByKey.keys)
            .mapNotNull(channelsByKey::get)
        val shortcuts = selected.map { channel ->
            val label = channel.cleanName.trim().ifBlank { "Live TV" }
            val deepLink = Uri.Builder()
                .scheme("fourkingstv")
                .authority("play")
                .appendQueryParameter("key", channel.key)
                .appendQueryParameter("pack", packId)
                .build()
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = deepLink
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            ShortcutInfoCompat.Builder(context, "recent_${Integer.toHexString(channel.key.hashCode())}")
                .setShortLabel(label.take(25))
                .setLongLabel(label.take(100))
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(launchIntent)
                .build()
        }
        ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
    }
}
