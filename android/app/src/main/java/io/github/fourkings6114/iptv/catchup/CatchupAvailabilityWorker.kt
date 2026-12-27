package io.github.fourkings6114.iptv.catchup

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.MainActivity
import io.github.fourkings6114.iptv.R
import io.github.fourkings6114.iptv.data.CatchupQueuePolicy
import io.github.fourkings6114.iptv.data.CatchupQueueStatus
import io.github.fourkings6114.iptv.data.CatchupUrlHelper
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.RecordingSourceSelector
import io.github.fourkings6114.iptv.data.StreamHeaderPolicy
import io.github.fourkings6114.iptv.data.StreamSource
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.reminder.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Probes the provider's actual archive URL and notifies only after a replay endpoint responds. */
class CatchupAvailabilityWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as? FourKingsApp ?: return@withContext Result.failure()
        val id = inputData.getString(CatchupQueueScheduler.inputEntryIdKey()).orEmpty()
        if (id.isBlank()) return@withContext Result.failure()
        val entry = app.repository.getCatchupQueue().firstOrNull { it.id == id }
            ?: return@withContext Result.success()
        if (entry.status != CatchupQueueStatus.WAITING) return@withContext Result.success()

        val firstCheckAtMs = CatchupQueuePolicy.firstCheckAtMs(entry.stopMs)
        val earlyStartDelay = firstCheckAtMs - System.currentTimeMillis()
        if (earlyStartDelay > 0L) delay(earlyStartDelay)
        val nowMs = System.currentTimeMillis()
        val queuedProgramme = EpgProgramme(
            channelIdKey = entry.channelKey,
            startMs = entry.startMs,
            stopMs = entry.stopMs,
            title = entry.title,
        )
        if (CatchupQueuePolicy.isExpired(queuedProgramme, entry.catchupDays, nowMs)) {
            app.repository.updateCatchupQueueStatus(id, CatchupQueueStatus.EXPIRED)
            return@withContext Result.success()
        }

        // Pack-scoped lookup only: probing another pack's same-keyed channel could
        // mark a replay ready that then fails to play from the queued pack.
        val channels = app.repository.loadCachedChannels(entry.packId)
        val channel = channels.firstOrNull { it.key == entry.channelKey }
            ?: return@withContext Result.retry()
        val programme = queuedProgramme.copy(channelIdKey = channel.epgLookupKeys().firstOrNull().orEmpty())
        // Retention at enqueue time is persisted in the queue. Do not expire the item based on
        // potentially stale or incomplete playlist metadata after a later cache refresh.
        if (!channel.hasCatchup) {
            app.repository.updateCatchupQueueStatus(id, CatchupQueueStatus.EXPIRED)
            return@withContext Result.success()
        }

        val qosByHost = app.repository.getTopHostQos().associateBy { it.host }
        val sourceIndex = RecordingSourceSelector.bestIndex(channel, qosByHost, nowMs)
        val source = channel.sources.getOrElse(sourceIndex) { channel.primarySource }
        val url = CatchupUrlHelper.buildCatchupUrl(channel, source.url, programme, nowMs)
            ?: return@withContext Result.retry()
        val available = probe(url, source)
        if (!available) return@withContext Result.retry()

        // A queue item may have been removed or replaced while the HTTP probe was in flight.
        val currentEntry = app.repository.getCatchupQueue().firstOrNull { it.id == id }
            ?: return@withContext Result.success()
        if (currentEntry.status != CatchupQueueStatus.WAITING ||
            currentEntry.packId != entry.packId ||
            currentEntry.channelKey != entry.channelKey ||
            currentEntry.startMs != entry.startMs ||
            currentEntry.stopMs != entry.stopMs
        ) return@withContext Result.success()

        app.repository.updateCatchupQueueStatus(id, CatchupQueueStatus.READY)
        if (currentEntry.notifyWhenReady) notifyReplayReady(currentEntry)
        Result.success()
    }

    private fun probe(url: String, source: StreamSource): Boolean = runCatching {
        val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .addInterceptor(StreamHeaderPolicy.scopeTagInterceptor())
            .addNetworkInterceptor(StreamHeaderPolicy.credentialScopeInterceptor())
            .build()
        val request = StreamHeaderPolicy.scopedRequestBuilder(url, source)
            .header("User-Agent", source.headers()["User-Agent"] ?: StreamUrlHelper.UA_DESKTOP_CHROME)
            .header("Range", "bytes=0-0")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use false
            val body = response.body ?: return@use false
            body.source().request(1L) && body.source().buffer.size > 0L
        }
    }.getOrDefault(false)

    private fun notifyReplayReady(entry: io.github.fourkings6114.iptv.data.CatchupQueueEntry) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return

        ReminderScheduler.ensureNotificationChannel(applicationContext)
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(CatchupQueueScheduler.EXTRA_OPEN_QUEUE, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            ("catchup_" + entry.id).hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val isFa = (applicationContext as? FourKingsApp)?.prefs?.current?.language ==
            io.github.fourkings6114.iptv.data.AppLanguage.FA
        val title = if (isFa) "بازپخش آماده شد" else "Replay is ready"
        val text = if (isFa) "${entry.title} · ${entry.channelName}" else "${entry.title} · ${entry.channelName}"
        val notification = NotificationCompat.Builder(applicationContext, ReminderScheduler.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .build()
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(("catchup_" + entry.id).hashCode(), notification)
    }
}
