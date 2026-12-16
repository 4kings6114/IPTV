package io.github.fourkings6114.iptv.tv

import android.content.ComponentName
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.LogoUrlHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Publishes:
 * 1) A native Android TV / Google TV Home Screen preview channel row (API 26+, Leanback only)
 *    deep-linking via `fourkingstv://play?key=...&pack=...`.
 * 2) Live Channels (TV Input Framework / TIF) channel entries for [FourKingsTvInputService].
 *
 * Uses built-in `android.media.tv.TvContract` directly so zero extra AAR dependencies are added,
 * and safely no-ops on phones/tablets without `FEATURE_LEANBACK`.
 */
object TvHomeChannelPublisher {
    private const val META_HOME_CHANNEL_ID = "tv_home_preview_channel_id"
    private const val MAX_PREVIEW_PROGRAMS = 16
    private const val MAX_TIF_CHANNELS = 120

    fun isAndroidTv(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    fun deepLinkUri(channelKey: String, packId: String): String =
        Uri.Builder()
            .scheme("fourkingstv")
            .authority("play")
            .appendQueryParameter("key", channelKey)
            .appendQueryParameter("pack", packId)
            .build()
            .toString()

    fun publishAsync(app: FourKingsApp) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isAndroidTv(app)) return
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { publishHomePreviewRow(app) }
        }
    }

    suspend fun publishHomePreviewRow(app: FourKingsApp): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isAndroidTv(app)) return 0
        val settings = app.prefs.current
        val pack = withContext(Dispatchers.IO) { app.repository.resolvePackSync(settings.activePackId) }
        val all = app.repository.loadCachedChannels(pack.id)
        if (all.isEmpty()) return 0

        val overrides = app.repository.getChannelOverridesMap()
        val folders = app.repository.getFolders()
        val folderMap = app.repository.getFolderChannelMap()
        val visible = all.filter { ch ->
            overrides[ch.key]?.hidden != true &&
                !io.github.fourkings6114.iptv.data.ParentalLock.isChannelLocked(
                    ch, settings, overrides[ch.key], folders, folderMap
                )
        }
        val byKey = visible.associateBy { it.key }
        val pinned = app.repository.getPinnedKeys().mapNotNull { byKey[it] }
        val favs = app.repository.getFavorites().mapNotNull { byKey[it] }
        val picked = (pinned + favs + visible)
            .distinctBy { it.key }
            .take(MAX_PREVIEW_PROGRAMS)
        if (picked.isEmpty()) return 0

        val nowNext = app.repository.loadNowNext(pack.epgPath, settings.epgOffsetMinutes)
        val isFa = settings.language == AppLanguage.FA
        val resolver = app.contentResolver

        val existingId = app.database.getMeta(META_HOME_CHANNEL_ID)?.toLongOrNull()
        val channelId = if (existingId != null && existingId > 0L) {
            existingId
        } else {
            val chValues = ContentValues().apply {
                put(TvContract.Channels.COLUMN_TYPE, TvContract.Channels.TYPE_PREVIEW)
                put(
                    TvContract.Channels.COLUMN_DISPLAY_NAME,
                    if (isFa) "4Kings TV · شبکه‌های زنده" else "4Kings TV · Live Channels",
                )
                put(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI, "fourkingstv://play?pack=${Uri.encode(pack.id)}")
                put(TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID, "fourkings_home_live")
            }
            val inserted = resolver.insert(TvContract.Channels.CONTENT_URI, chValues) ?: return 0
            val newId = ContentUris.parseId(inserted)
            app.database.putMeta(META_HOME_CHANNEL_ID, newId.toString())
            runCatching { TvContract.requestChannelBrowsable(app, newId) }
            newId
        }

        // Replace preview programs on our home row cleanly
        resolver.delete(
            TvContract.buildPreviewProgramsUriForChannel(channelId),
            null,
            null,
        )

        var count = 0
        for ((idx, ch) in picked.withIndex()) {
            val shown = overrides[ch.key]?.customName?.takeIf { it.isNotBlank() } ?: ch.cleanName
            val liveProg = ch.epgLookupKeys().firstNotNullOfOrNull { nowNext[it]?.now }
            val poster = ch.logoUrl.takeIf { it.isNotBlank() }
                ?.let { LogoUrlHelper.resolvePreferredLogoUrl(it) }
            val pv = ContentValues().apply {
                put(TvContract.PreviewPrograms.COLUMN_CHANNEL_ID, channelId)
                put(TvContract.PreviewPrograms.COLUMN_TYPE, TvContract.PreviewPrograms.TYPE_CHANNEL)
                put(TvContract.PreviewPrograms.COLUMN_LIVE, 1)
                put(TvContract.PreviewPrograms.COLUMN_TITLE, shown)
                put(
                    TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION,
                    liveProg?.title ?: io.github.fourkings6114.iptv.data.GroupNames.display(ch.group, settings.language),
                )
                put(TvContract.PreviewPrograms.COLUMN_WEIGHT, MAX_PREVIEW_PROGRAMS - idx)
                put(TvContract.PreviewPrograms.COLUMN_INTENT_URI, deepLinkUri(ch.key, pack.id))
                put(TvContract.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, ch.key)
                put(
                    TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO,
                    TvContract.PreviewPrograms.ASPECT_RATIO_16_9,
                )
                if (!poster.isNullOrBlank()) {
                    put(TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI, poster)
                    put(TvContract.PreviewPrograms.COLUMN_LOGO_URI, poster)
                }
            }
            if (resolver.insert(TvContract.PreviewPrograms.CONTENT_URI, pv) != null) {
                count++
            }
        }
        return count
    }

    /**
     * Syncs top/favorite/pinned channels into Android TV system Live Channels (TIF).
     * Returns the number of channels synced into `TvContract.Channels`.
     */
    suspend fun syncLiveChannelsTif(app: FourKingsApp): Int {
        if (!isAndroidTv(app)) return 0
        val settings = app.prefs.current
        val pack = withContext(Dispatchers.IO) { app.repository.resolvePackSync(settings.activePackId) }
        val all = app.repository.loadCachedChannels(pack.id)
        if (all.isEmpty()) return 0

        val overrides = app.repository.getChannelOverridesMap()
        val folders = app.repository.getFolders()
        val folderMap = app.repository.getFolderChannelMap()
        val visible = all.filter { ch ->
            overrides[ch.key]?.hidden != true &&
                !io.github.fourkings6114.iptv.data.ParentalLock.isChannelLocked(
                    ch, settings, overrides[ch.key], folders, folderMap
                )
        }
        val byKey = visible.associateBy { it.key }
        val pinned = app.repository.getPinnedKeys().mapNotNull { byKey[it] }
        val favs = app.repository.getFavorites().mapNotNull { byKey[it] }
        val chosen = (pinned + favs + visible)
            .distinctBy { it.key }
            .filter { channel ->
                io.github.fourkings6114.iptv.data.ProviderStreamReference
                    .parse(channel.primarySource.url)?.kind !=
                    io.github.fourkings6114.iptv.data.ProviderStreamReference.Kind.XTREAM_SERIES
            }
            .take(MAX_TIF_CHANNELS)

        val inputId = TvContract.buildInputId(
            ComponentName(app, FourKingsTvInputService::class.java),
        )
        val resolver = app.contentResolver
        resolver.delete(TvContract.buildChannelsUriForInput(inputId), null, null)

        var inserted = 0
        for ((idx, ch) in chosen.withIndex()) {
            val cv = ContentValues().apply {
                put(TvContract.Channels.COLUMN_INPUT_ID, inputId)
                put(TvContract.Channels.COLUMN_TYPE, TvContract.Channels.TYPE_OTHER)
                put(TvContract.Channels.COLUMN_SERVICE_TYPE, TvContract.Channels.SERVICE_TYPE_AUDIO_VIDEO)
                put(TvContract.Channels.COLUMN_DISPLAY_NUMBER, (ch.number ?: (idx + 1)).toString())
                put(TvContract.Channels.COLUMN_DISPLAY_NAME, ch.cleanName)
                put(TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID, "${pack.id}|${ch.key}")
                put(TvContract.Channels.COLUMN_ORIGINAL_NETWORK_ID, 4114)
                put(TvContract.Channels.COLUMN_TRANSPORT_STREAM_ID, 1)
                put(TvContract.Channels.COLUMN_SERVICE_ID, idx + 1)
            }
            if (resolver.insert(TvContract.Channels.CONTENT_URI, cv) != null) {
                inserted++
            }
        }
        return inserted
    }
}
