package io.github.fourkings6114.iptv.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.MainActivity
import io.github.fourkings6114.iptv.R
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.RepoCatalog
import io.github.fourkings6114.iptv.reminder.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * OLED Home Screen Widget displaying up to 4 pinned channels (with fallback to watch history / top channels)
 * together with their live EPG programme titles and one-tap deep-link launch into playback.
 */
class PinnedChannelsWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, PinnedChannelsWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                onUpdate(context, mgr, ids)
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val views = buildRemoteViews(context)
                for (id in appWidgetIds) {
                    appWidgetManager.updateAppWidget(id, views)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun buildRemoteViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_pinned)
        val app = context.applicationContext as? FourKingsApp ?: return views
        val settings = app.prefs.current
        val isFa = settings.language == AppLanguage.FA
        val pack = RepoCatalog.byId(settings.activePackId)

        val channels = app.repository.loadCachedChannels(pack.id)
        val overrides = app.repository.getChannelOverridesMap()
        val folders = app.repository.getFolders()
        val folderMap = app.repository.getFolderChannelMap()
        val allowed = channels.filter { ch ->
            overrides[ch.key]?.hidden != true &&
                !io.github.fourkings6114.iptv.data.ParentalLock.isChannelLocked(
                    ch, settings, overrides[ch.key], folders, folderMap
                )
        }
        val byKey = allowed.associateBy { it.key }
        val pinnedKeys = app.repository.getPinnedKeys()
        val historyKeys = app.repository.getHistory().map { it.channelKey }
        val nowNext = app.repository.loadNowNext(pack.epgPath, settings.epgOffsetMinutes)

        val picked = LinkedHashSet<String>(4)
        for (k in pinnedKeys) {
            if (k in byKey && picked.size < 4) picked.add(k)
        }
        for (k in historyKeys) {
            if (k in byKey && picked.size < 4) picked.add(k)
        }
        for (ch in allowed) {
            if (picked.size < 4) picked.add(ch.key)
        }
        val items = picked.mapNotNull { byKey[it] }

        views.setTextViewText(
            R.id.widget_title,
            if (isFa) "4Kings TV · شبکه‌های پین‌شده" else "4Kings TV · Pinned Live",
        )

        val openAppPi = PendingIntent.getActivity(
            context,
            900,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_title, openAppPi)

        val refreshPi = PendingIntent.getBroadcast(
            context,
            901,
            Intent(context, PinnedChannelsWidgetProvider::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_refresh, refreshPi)

        val rowIds = intArrayOf(R.id.widget_row_0, R.id.widget_row_1, R.id.widget_row_2, R.id.widget_row_3)
        val chIds = intArrayOf(R.id.widget_ch_0, R.id.widget_ch_1, R.id.widget_ch_2, R.id.widget_ch_3)
        val epgIds = intArrayOf(R.id.widget_epg_0, R.id.widget_epg_1, R.id.widget_epg_2, R.id.widget_epg_3)

        if (items.isEmpty()) {
            rowIds.forEach { views.setViewVisibility(it, View.GONE) }
            views.setViewVisibility(R.id.widget_empty, View.VISIBLE)
            views.setTextViewText(
                R.id.widget_empty,
                if (isFa) "برای بارگذاری شبکه‌ها 4Kings TV را باز کنید" else "Tap to open 4Kings TV",
            )
            views.setOnClickPendingIntent(R.id.widget_empty, openAppPi)
            return views
        }

        views.setViewVisibility(R.id.widget_empty, View.GONE)
        for (i in 0 until 4) {
            val ch = items.getOrNull(i)
            if (ch == null) {
                views.setViewVisibility(rowIds[i], View.GONE)
                continue
            }
            views.setViewVisibility(rowIds[i], View.VISIBLE)
            val displayName = overrides[ch.key]?.customName?.takeIf { it.isNotBlank() } ?: ch.cleanName
            val live = ch.epgLookupKeys().firstNotNullOfOrNull { nowNext[it]?.now }
            views.setTextViewText(chIds[i], "● $displayName")
            views.setTextViewText(
                epgIds[i],
                live?.title ?: ch.group.ifBlank { if (isFa) "پخش زنده" else "Live TV" },
            )
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(ReminderScheduler.EXTRA_CHANNEL_KEY, ch.key)
                putExtra(ReminderScheduler.EXTRA_PACK_ID, pack.id)
            }
            val rowPi = PendingIntent.getActivity(
                context,
                910 + i,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(rowIds[i], rowPi)
        }
        return views
    }

    companion object {
        const val ACTION_REFRESH = "io.github.fourkings6114.iptv.WIDGET_REFRESH"

        fun requestUpdate(context: Context) {
            runCatching {
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(ComponentName(context, PinnedChannelsWidgetProvider::class.java))
                if (ids.isNotEmpty()) {
                    val intent = Intent(context, PinnedChannelsWidgetProvider::class.java).apply {
                        action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    }
                    context.sendBroadcast(intent)
                }
            }
        }
    }
}
