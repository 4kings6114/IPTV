package io.github.fourkings6114.iptv.dvr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.MainActivity
import io.github.fourkings6114.iptv.R
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.RecordingEntry
import io.github.fourkings6114.iptv.data.RecordingUiState
import io.github.fourkings6114.iptv.data.StreamSource
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin Foreground DVR / Live Stream Recorder supporting:
 * - HLS (.m3u8) master & media playlists (including EXT-X-MAP and standard AES-128 CBC segments)
 * - Continuous MPEG-TS / HTTP video streams
 * - Automatic export into public Movies/4KingsTV via MediaStore on API 29+
 * - Configurable max duration & size limits with clean cancellation and DB metadata tracking
 */
private class RecordingFormatException(
    val messageFa: String,
    val messageEn: String,
) : IOException(messageEn)

private class RecordingStorageException(
    val messageFa: String,
    val messageEn: String,
) : IOException(messageEn)

class StreamRecorderService : Service() {
    private lateinit var app: FourKingsApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var recordJob: Job? = null
    private var timerJob: Job? = null
    private var streamGuard: io.github.fourkings6114.iptv.data.StreamingTrafficGuard.SessionHandle? = null
    private val activeCalls = ConcurrentHashMap.newKeySet<Call>()
    private val lifecycleLock = Any()
    private var activeRecordingId: String? = null
    private var latestStartId = 0
    private var pendingStopStartId: Int? = null
    @Volatile private var cancelRecordingRequests = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        app = application as FourKingsApp
        ensureNotificationChannel(this)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Required on Android 15/16 (API 35+, targetSdk 36) for dataSync 6-hour FGS limit:
        // cancel network work, remove REC immediately, and let the non-cancellable finalizer save data.
        stopActiveRecording(startId)
        removeRecordingNotification()
        stopSelf(startId)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        synchronized(lifecycleLock) { latestStartId = startId }
        when (intent?.action) {
            ACTION_STOP -> {
                stopActiveRecording(startId)
                return START_NOT_STICKY
            }
        }
        val currentRecording = synchronized(lifecycleLock) {
            if (activeRecordingId != null || _state.value.isRecording) _state.value else null
        }
        if (currentRecording != null) {
            // A second start request must not cancel/finalize the existing recording behind the
            // player's global REC indicator. Keep the original recording and notification intact.
            updateNotification(
                currentRecording.channelName,
                "${formatClock(currentRecording.elapsedSec)} · ${formatMb(currentRecording.bytesWritten)}",
            )
            return START_NOT_STICKY
        }
        val chKey = intent?.getStringExtra(EXTRA_CHANNEL_KEY).orEmpty()
        val chName = intent?.getStringExtra(EXTRA_CHANNEL_NAME).orEmpty().ifBlank { "Live TV" }
        val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { chName }
        val url = intent?.getStringExtra(EXTRA_URL).orEmpty()
        val ua = intent?.getStringExtra(EXTRA_UA).orEmpty()
        val ref = intent?.getStringExtra(EXTRA_REF).orEmpty()
        val org = intent?.getStringExtra(EXTRA_ORG).orEmpty()
        val maxCap = io.github.fourkings6114.iptv.data.AppPrefs.MAX_DVR_MINUTES
        val maxMin = intent?.getIntExtra(EXTRA_MAX_MINUTES, app.prefs.current.dvrMaxMinutes)
            ?.coerceIn(5, maxCap)
            ?: app.prefs.current.dvrMaxMinutes.coerceIn(5, maxCap)
        val maxSizeMb = app.prefs.current.dvrMaxSizeMb.coerceIn(128, 8192)

        // Always enter foreground before any early stopSelf() to avoid Android 8-16
        // ForegroundServiceDidNotStartInTimeException crashes after startForegroundService().
        startAsForeground(chName, "00:00 · 0 MB")

        if (url.isBlank() || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            _state.value = RecordingUiState(
                errorFa = "فرمت لینک این شبکه قابل ضبط مستقیم نیست.",
                errorEn = "This stream protocol cannot be directly recorded.",
            )
            removeRecordingNotification()
            stopSelf(startId)
            return START_NOT_STICKY
        }

        // Ensure an expired/stale job cannot keep its socket or traffic guard alive.
        cancelRecordingRequests = false
        recordJob?.cancel()
        timerJob?.cancel()
        activeCalls.forEach { it.cancel() }
        activeCalls.clear()
        streamGuard?.release()
        val recordingGuard = app.acquireStreamGuard()
        streamGuard = recordingGuard

        val recId = "rec_${UUID.randomUUID().toString().take(10)}"
        val startedAt = System.currentTimeMillis()

        synchronized(lifecycleLock) {
            pendingStopStartId = null
            activeRecordingId = recId
            _state.value = RecordingUiState(
                isRecording = true,
                recordingId = recId,
                channelKey = chKey,
                channelName = chName,
                title = title,
                elapsedSec = 0L,
                bytesWritten = 0L,
                segmentCount = 0,
                maxMinutes = maxMin,
            )
        }

        timerJob = scope.launch {
            while (isActive && _state.value.isRecording) {
                delay(1_000L)
                val elapsed = ((System.currentTimeMillis() - startedAt) / 1_000L).coerceAtLeast(0L)
                val cur = _state.value
                _state.value = cur.copy(elapsedSec = elapsed)
                if (elapsed % 3L == 0L) {
                    updateNotification(chName, "${formatClock(elapsed)} · ${formatMb(cur.bytesWritten)}")
                }
                if (elapsed >= maxMin * 60L) {
                    cancelRecordingRequests = true
                    activeCalls.forEach { it.cancel() }
                    recordJob?.cancel()
                    break
                }
            }
        }

        val recordingJob = scope.launch(start = CoroutineStart.LAZY) {
            var rawFile: File? = null
            var entryBase: RecordingEntry? = null
            var totalBytes = 0L
            var maxBytes = maxSizeMb.toLong() * 1024L * 1024L
            val configuredMaxBytes = maxBytes
            var diskLimitedRecording = false
            var reachedSizeLimit = false
            var segCount = 0
            var finalStatus = "COMPLETED"
            var errFa: String? = null
            var errEn: String? = null

            try {
                val outDir = recordingsDir(this@StreamRecorderService)
                maxBytes = RecordingStoragePolicy.safeRecordingLimitBytes(
                    availableBytes = outDir.usableSpace,
                    configuredLimitBytes = configuredMaxBytes,
                ) ?: throw RecordingStorageException(
                    messageFa = "فضای آزاد کافی برای ضبط نیست؛ برای محافظت از گوشی دست‌کم ۱۲۸ مگابایت فضای آزاد نگه دارید.",
                    messageEn = "Not enough free storage to start recording while preserving 128 MiB for the phone.",
                )
                diskLimitedRecording = maxBytes < configuredMaxBytes
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startedAt))
                val safeName = sanitizeFilename("${chName}_${title}").take(54)
                val file = File(outDir, "${safeName}_${stamp}.ts")
                rawFile = file
                val baseEntry = RecordingEntry(
                    id = recId,
                    channelKey = chKey,
                    channelName = chName,
                    title = title,
                    filePath = file.absolutePath,
                    startedAtMs = startedAt,
                    status = "RECORDING",
                )
                entryBase = baseEntry
                app.repository.saveRecording(baseEntry)

                val client = app.streamHttpClient.newBuilder()
                    .connectTimeout(12, TimeUnit.SECONDS)
                    .readTimeout(25, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build()

                val normUrl = StreamUrlHelper.normalizeUrl(url)
                FileOutputStream(file).use { fos ->
                    var nextStorageCheckAt = 0L
                    fun appendBytes(
                        bytes: ByteArray,
                        offset: Int = 0,
                        length: Int = bytes.size,
                        allowPartial: Boolean = false,
                    ): Boolean {
                        if (length <= 0) return true
                        val remaining = (maxBytes - totalBytes).coerceAtLeast(0L)
                        if (remaining == 0L || (!allowPartial && remaining < length.toLong())) {
                            reachedSizeLimit = true
                            return false
                        }
                        val writeCount = minOf(length.toLong(), remaining).toInt()
                        if (totalBytes >= nextStorageCheckAt || writeCount.toLong() >= RecordingStoragePolicy.SPACE_CHECK_INTERVAL_BYTES) {
                            if (!RecordingStoragePolicy.canWrite(outDir.usableSpace, writeCount.toLong())) {
                                throw RecordingStorageException(
                                    messageFa = "ضبط برای حفظ دست‌کم ۱۲۸ مگابایت فضای آزاد متوقف شد.",
                                    messageEn = "Recording stopped to preserve at least 128 MiB of free storage.",
                                )
                            }
                            nextStorageCheckAt = totalBytes + RecordingStoragePolicy.SPACE_CHECK_INTERVAL_BYTES
                        }
                        fos.write(bytes, offset, writeCount)
                        totalBytes += writeCount
                        _state.value = _state.value.copy(bytesWritten = totalBytes)
                        if (writeCount < length || totalBytes >= maxBytes) reachedSizeLimit = true
                        return writeCount == length
                    }

                    val probeReq = buildRequest(normUrl, ua, ref, org)
                    var isHls = false
                    var firstUrl = normUrl
                    var firstBodyText: String? = null

                    executeWithActiveCall(client, probeReq) { resp ->
                        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                        firstUrl = resp.request.url.toString()
                        val ct = resp.header("Content-Type").orEmpty().lowercase()
                        val body = resp.body ?: throw IOException("Empty response")
                        if ("mpegurl" in ct || firstUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)) {
                            isHls = true
                            firstBodyText = readBoundedBytes(body.byteStream(), MAX_PLAYLIST_BYTES)
                                .toString(Charsets.UTF_8)
                        } else {
                            isHls = false
                            // Stream continuous MPEG-TS / HTTP video directly
                            val buf = ByteArray(32 * 1024)
                            body.byteStream().use { ins ->
                                while (isActive && totalBytes < maxBytes) {
                                    val n = ins.read(buf)
                                    if (n == -1) break
                                    if (!appendBytes(buf, length = n, allowPartial = true)) break
                                }
                            }
                        }
                    }

                    val firstText = firstBodyText
                    if (isHls && firstText != null) {
                        var mediaUrl: String = firstUrl
                        var mediaText: String = firstText
                        if (HlsPlaylistParser.isMasterPlaylist(mediaText)) {
                            val variants = HlsPlaylistParser.parseMasterVariants(mediaText, mediaUrl)
                            val chosen = HlsPlaylistParser.pickMuxedAudioRecordingVariant(variants)
                                ?: if (variants.any { it.hasExternalAudio }) {
                                    throw RecordingFormatException(
                                        messageFa = "صدای این HLS جداگانه ارسال می‌شود و این ضبط‌کننده فعلاً نمی‌تواند آن را با تصویر ترکیب کند؛ ضبط بی‌صدا ذخیره نشد.",
                                        messageEn = "This HLS stream sends audio separately; the recorder cannot mux it with video, so a silent recording was not saved.",
                                    )
                                } else {
                                    throw IOException("No playable HLS variants with muxed audio")
                                }
                            mediaUrl = chosen.url
                            mediaText = fetchText(client, mediaUrl, ua, ref, org)
                        }

                        val seenSegments = LinkedHashSet<String>(512)
                        val keyCache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
                            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
                                size > MAX_KEY_CACHE_ENTRIES
                        }
                        var writtenMapUrl: String? = null
                        var consecutiveFailures = 0

                        while (isActive && totalBytes < maxBytes) {
                            val playlist = HlsPlaylistParser.parseMediaPlaylist(mediaText, mediaUrl)
                            var wroteAny = false

                            for (seg in playlist.segments) {
                                if (!isActive || totalBytes >= maxBytes) break
                                val dedupKey = "${seg.sequence}|${seg.url.substringBefore('?')}"
                                if (!seenSegments.add(dedupKey)) continue
                                if (seenSegments.size > 600) {
                                    val iter = seenSegments.iterator()
                                    repeat(150) { if (iter.hasNext()) { iter.next(); iter.remove() } }
                                }

                                // Optional fMP4/CMAF init segment
                                val initUrl = seg.initMapUrl
                                if (initUrl != null && initUrl != writtenMapUrl) {
                                    val initBytes = fetchBytes(client, initUrl, ua, ref, org)
                                    if (initBytes != null) {
                                        if (appendBytes(initBytes)) {
                                            writtenMapUrl = initUrl
                                        } else {
                                            break
                                        }
                                    }
                                }

                                val keyInfo = seg.key
                                if (keyInfo != null && keyInfo.method != "AES-128") {
                                    throw UnsupportedOperationException("DRM (${keyInfo.method})")
                                }
                                val rawSeg = fetchBytes(client, seg.url, ua, ref, org, MAX_SEGMENT_BYTES) ?: continue
                                val data = if (keyInfo != null && keyInfo.method == "AES-128" && !keyInfo.uri.isNullOrBlank()) {
                                    val keyBytes = keyCache.getOrPut(keyInfo.uri) {
                                        val fetched = fetchBytes(client, keyInfo.uri, ua, ref, org, MAX_KEY_BYTES)
                                            ?: throw IOException("Missing AES key")
                                        if (fetched.size != 16) throw IOException("Invalid AES-128 key length (${fetched.size})")
                                        fetched
                                    }
                                    decryptAes128Cbc(rawSeg, keyBytes, keyInfo.ivHex, seg.sequence)
                                } else {
                                    rawSeg
                                }
                                if (!appendBytes(data)) break
                                segCount++
                                wroteAny = true
                                _state.value = _state.value.copy(
                                    bytesWritten = totalBytes,
                                    segmentCount = segCount,
                                )
                            }

                            if (reachedSizeLimit || totalBytes >= maxBytes) break
                            if (playlist.endList) break
                            val waitMs = ((if (wroteAny) playlist.targetDurationSec * 0.55 else playlist.targetDurationSec * 0.85) * 1000.0)
                                .toLong()
                                .coerceIn(1_200L, 12_000L)
                            delay(waitMs)

                            try {
                                mediaText = fetchText(client, mediaUrl, ua, ref, org)
                                consecutiveFailures = 0
                            } catch (e: IOException) {
                                consecutiveFailures++
                                if (consecutiveFailures >= 5) throw e
                                delay(2_000L)
                            }
                        }
                    }
                    fos.flush()
                }
                if (diskLimitedRecording && reachedSizeLimit) {
                    finalStatus = "STOPPED"
                    errFa = "ضبط برای حفظ فضای آزاد گوشی به سقف امن رسید و متوقف شد."
                    errEn = "Recording stopped at its safe limit to preserve free space on the phone."
                }
            } catch (_: CancellationException) {
                finalStatus = if ((rawFile?.length() ?: 0L) > 16_384L) "STOPPED" else "FAILED"
            } catch (storage: RecordingStorageException) {
                finalStatus = if ((rawFile?.length() ?: 0L) > 65_536L) "STOPPED" else "FAILED"
                errFa = storage.messageFa
                errEn = storage.messageEn
            } catch (unsupported: RecordingFormatException) {
                finalStatus = "FAILED"
                errFa = unsupported.messageFa
                errEn = unsupported.messageEn
            } catch (u: UnsupportedOperationException) {
                finalStatus = "FAILED"
                errFa = "این استریم دارای محافظ DRM (${u.message}) است و قابل ضبط نیست."
                errEn = "Stream uses DRM (${u.message}) and cannot be recorded."
            } catch (t: Throwable) {
                val wasRequestedStop = !isActive || cancelRecordingRequests
                finalStatus = if (wasRequestedStop || (rawFile?.length() ?: 0L) > 65_536L) "STOPPED" else "FAILED"
                if (!wasRequestedStop) {
                    errFa = "ضبط متوقف شد (${t.message ?: "خطای شبکه"})"
                    errEn = "Recording stopped (${t.message ?: "Network error"})"
                }
            } finally {
                // Cancellation must not interrupt DB/file cleanup: otherwise a stop tap could leave
                // the service marked REC and its foreground notification visible indefinitely.
                withContext(NonCancellable) {
                    timerJob?.cancel()
                    activeCalls.forEach { it.cancel() }
                    activeCalls.clear()
                    val elapsed = ((System.currentTimeMillis() - startedAt) / 1_000L).coerceAtLeast(1L)
                    val file = rawFile
                    val entry = entryBase
                    var finalSize = file?.length() ?: 0L
                    try {
                        if (file != null && entry != null) {
                            if (finalSize < 16_384L) {
                                runCatching { file.delete() }
                                runCatching { app.repository.deleteRecording(recId) }
                            } else if (hasAudioTrack(file) == false) {
                                // Never advertise a silent capture as a successful DVR recording.
                                finalStatus = "FAILED"
                                errFa = "در فایل ضبط‌شده مسیر صوتی پیدا نشد؛ فایل بی‌صدا ذخیره نشد."
                                errEn = "No audio track was found in the capture; the silent file was discarded."
                                runCatching { file.delete() }
                                runCatching { app.repository.deleteRecording(recId) }
                                finalSize = 0L
                            } else {
                                val hasRoomToExport = RecordingStoragePolicy.canWrite(
                                    availableBytes = file.parentFile?.usableSpace ?: 0L,
                                    writeBytes = finalSize,
                                )
                                val exportedUri = if (hasRoomToExport) exportToMediaStoreIfSupported(file) else null
                                if (!hasRoomToExport) {
                                    errFa = errFa ?: "ضبط در کتابخانهٔ برنامه ذخیره شد؛ برای کپی به پوشهٔ عمومی فضای آزاد کافی نبود."
                                    errEn = errEn ?: "Recording was kept in the app library because there was not enough space to export a second copy."
                                }
                                // Avoid double storage usage on Android 10+: remove private raw copy once
                                // exported cleanly to MediaStore (Movies/4KingsTV).
                                val keptLocalPath = if (exportedUri != null) {
                                    runCatching { file.delete() }
                                    ""
                                } else {
                                    entry.filePath
                                }
                                app.repository.saveRecording(
                                    entry.copy(
                                        filePath = keptLocalPath,
                                        contentUri = exportedUri?.toString().orEmpty(),
                                        durationSec = elapsed,
                                        sizeBytes = finalSize,
                                        status = finalStatus,
                                    )
                                )
                            }
                        }
                    } catch (finalizeError: Throwable) {
                        finalStatus = "FAILED"
                        errFa = errFa ?: "ذخیرهٔ نهایی ضبط کامل نشد (${finalizeError.message ?: "خطای ذخیره‌سازی"})"
                        errEn = errEn ?: "Recording could not be finalized (${finalizeError.message ?: "storage error"})"
                        if (entry != null) {
                            runCatching {
                                app.repository.saveRecording(
                                    entry.copy(
                                        durationSec = elapsed,
                                        sizeBytes = file?.length() ?: 0L,
                                        status = finalStatus,
                                    )
                                )
                            }
                        }
                    } finally {
                        recordingGuard.release()
                        synchronized(lifecycleLock) {
                            if (activeRecordingId == recId) {
                                _state.value = RecordingUiState(
                                    isRecording = false,
                                    recordingId = recId,
                                    channelKey = chKey,
                                    channelName = chName,
                                    title = title,
                                    elapsedSec = elapsed,
                                    bytesWritten = finalSize,
                                    segmentCount = segCount,
                                    maxMinutes = maxMin,
                                    errorFa = errFa,
                                    errorEn = errEn,
                                )
                                activeRecordingId = null
                                if (streamGuard === recordingGuard) streamGuard = null
                                recordJob = null
                                timerJob = null
                                removeRecordingNotification()
                                val stopId = pendingStopStartId ?: latestStartId
                                pendingStopStartId = null
                                stopSelf(stopId)
                            }
                        }
                    }
                }
            }
        }
        recordJob = recordingJob
        recordingJob.invokeOnCompletion { cause ->
            recordingGuard.release()
            synchronized(lifecycleLock) {
                if (activeRecordingId == recId) {
                    val wasStopped = cancelRecordingRequests
                    _state.value = RecordingUiState(
                        isRecording = false,
                        recordingId = recId,
                        channelKey = chKey,
                        channelName = chName,
                        title = title,
                        maxMinutes = maxMin,
                        errorFa = if (!wasStopped && cause != null) "ضبط آغاز نشد (${cause.message ?: "خطای ناشناخته"})" else null,
                        errorEn = if (!wasStopped && cause != null) "Recording did not start (${cause.message ?: "unknown error"})" else null,
                    )
                    activeRecordingId = null
                    if (streamGuard === recordingGuard) streamGuard = null
                    recordJob = null
                    timerJob = null
                    removeRecordingNotification()
                    val stopId = pendingStopStartId ?: latestStartId
                    pendingStopStartId = null
                    stopSelf(stopId)
                }
            }
        }
        recordingJob.start()
        return START_NOT_STICKY
    }

    private fun stopActiveRecording(startId: Int) {
        synchronized(lifecycleLock) { pendingStopStartId = startId }
        cancelRecordingRequests = true
        timerJob?.cancel()
        activeCalls.forEach { it.cancel() }
        val job = recordJob
        job?.cancel()
        if (job == null) {
            synchronized(lifecycleLock) {
                activeRecordingId = null
                _state.value = RecordingUiState(isRecording = false)
                pendingStopStartId = null
            }
            streamGuard?.release()
            streamGuard = null
            removeRecordingNotification()
            stopSelf(startId)
        }
    }

    override fun onDestroy() {
        cancelRecordingRequests = true
        timerJob?.cancel()
        activeCalls.forEach { it.cancel() }
        recordJob?.cancel()
        synchronized(lifecycleLock) {
            if (activeRecordingId != null) {
                _state.value = _state.value.copy(
                    isRecording = false,
                    errorFa = "سرویس ضبط متوقف شد.",
                    errorEn = "The recording service stopped unexpectedly.",
                )
                activeRecordingId = null
                pendingStopStartId = null
            }
        }
        streamGuard?.release()
        streamGuard = null
        removeRecordingNotification()
        scope.cancel()
        super.onDestroy()
    }

    private fun sanitizeHeaderValue(raw: String): String =
        raw.filter { it >= ' ' && it != '\u007F' }.trim().take(512)

    private fun buildRequest(url: String, ua: String, ref: String, org: String): Request {
        val safeUa = sanitizeHeaderValue(ua).ifBlank { StreamUrlHelper.UA_DESKTOP_CHROME }
        val safeRef = sanitizeHeaderValue(ref)
        val safeOrg = sanitizeHeaderValue(org)
        val b = Request.Builder()
            .url(url)
            .header("User-Agent", safeUa)
            .header("Accept", "*/*")
        if (safeRef.isNotBlank()) b.header("Referer", safeRef)
        if (safeOrg.isNotBlank()) b.header("Origin", safeOrg)
        return b.build()
    }

    private fun <T> executeWithActiveCall(
        client: OkHttpClient,
        request: Request,
        block: (Response) -> T,
    ): T {
        if (cancelRecordingRequests) throw CancellationException("Recording stopped")
        val call = client.newCall(request)
        activeCalls.add(call)
        if (cancelRecordingRequests) {
            activeCalls.remove(call)
            call.cancel()
            throw CancellationException("Recording stopped")
        }
        return try {
            call.execute().use(block)
        } finally {
            activeCalls.remove(call)
        }
    }

    private fun fetchText(client: OkHttpClient, url: String, ua: String, ref: String, org: String): String =
        executeWithActiveCall(client, buildRequest(url, ua, ref, org)) { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("Empty playlist")
            readBoundedBytes(body.byteStream(), MAX_PLAYLIST_BYTES).toString(Charsets.UTF_8)
        }

    private fun fetchBytes(
        client: OkHttpClient,
        url: String,
        ua: String,
        ref: String,
        org: String,
        maxBytes: Int = MAX_SEGMENT_BYTES,
    ): ByteArray? = runCatching {
        executeWithActiveCall(client, buildRequest(url, ua, ref, org)) { resp ->
            if (!resp.isSuccessful) {
                null
            } else {
                val body = resp.body
                if (body == null || body.contentLength() > maxBytes) null
                else readBoundedBytes(body.byteStream(), maxBytes)
            }
        }
    }.getOrNull()

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 32 * 1024))
        val buf = ByteArray(16 * 1024)
        var total = 0
        input.use { ins ->
            while (true) {
                val n = ins.read(buf)
                if (n == -1) break
                total += n
                if (total > maxBytes) throw IOException("Response exceeds $maxBytes bytes limit")
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    /** Null means the platform extractor could not identify the container; false is a confirmed no-audio file. */
    private fun hasAudioTrack(file: File): Boolean? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val count = extractor.trackCount
            if (count <= 0) {
                null
            } else {
                (0 until count).any { index ->
                    runCatching {
                        extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                            ?.startsWith("audio/", ignoreCase = true) == true
                    }.getOrDefault(false)
                }
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun decryptAes128Cbc(data: ByteArray, key: ByteArray, ivHex: String?, sequence: Long): ByteArray {
        val iv = if (!ivHex.isNullOrBlank() && ivHex.length <= 32) {
            val padded = ivHex.padStart(32, '0')
            ByteArray(16) { i -> padded.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        } else {
            ByteBuffer.allocate(16).putLong(0L).putLong(sequence).array()
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    private fun exportToMediaStoreIfSupported(sourceFile: File): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val resolver = contentResolver
            val folderPref = (application as? FourKingsApp)?.prefs?.current?.dvrFolder
                ?: io.github.fourkings6114.iptv.data.DvrStorageFolder.MOVIES_4KINGS
            val isDownload = folderPref == io.github.fourkings6114.iptv.data.DvrStorageFolder.DOWNLOAD_4KINGS
            val targetCollection = if (isDownload) {
                MediaStore.Downloads.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, sourceFile.name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp2t")
                put(MediaStore.MediaColumns.RELATIVE_PATH, folderPref.relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(targetCollection, values) ?: return null
            val copied = try {
                val outStream = resolver.openOutputStream(uri)
                    ?: throw IOException("MediaStore returned null OutputStream")
                outStream.use { out ->
                    FileInputStream(sourceFile).use { inp -> inp.copyTo(out, 64 * 1024) }
                }
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
            if (copied <= 0L) {
                runCatching { resolver.delete(uri, null, null) }
                return null
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        }.getOrNull()
    }

    private fun buildNotification(channelName: String, subtitle: String): Notification {
        val openPi = PendingIntent.getActivity(
            this,
            51,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopPi = PendingIntent.getService(
            this,
            52,
            Intent(this, StreamRecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, NOTIF_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("● REC · $channelName")
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_media_pause, "Stop REC", stopPi)
            .build()
    }

    private fun startAsForeground(channelName: String, subtitle: String) {
        val notif = buildNotification(channelName, subtitle)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification(channelName: String, subtitle: String) {
        synchronized(lifecycleLock) {
            if (cancelRecordingRequests || (activeRecordingId == null && !_state.value.isRecording)) return
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(channelName, subtitle))
        }
    }

    private fun removeRecordingNotification() {
        synchronized(lifecycleLock) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            runCatching {
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
            }
        }
    }

    private fun sanitizeFilename(raw: String): String =
        raw.replace(SAFE_FILENAME_RE, "_")
            .replace(MULTI_SPACE_RE, "_")
            .trim('_')
            .ifBlank { "4kings_rec" }

    private fun formatClock(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    private fun formatMb(bytes: Long): String = "%.1f MB".format(bytes / (1024.0 * 1024.0))

    companion object {
        private val SAFE_FILENAME_RE = Regex("[^A-Za-z0-9\\u0600-\\u06FF._ -]")
        private val MULTI_SPACE_RE = Regex("\\s+")
        private const val MAX_PLAYLIST_BYTES = 2 * 1024 * 1024
        private const val MAX_SEGMENT_BYTES = 32 * 1024 * 1024
        private const val MAX_KEY_BYTES = 64
        private const val MAX_KEY_CACHE_ENTRIES = 32
        private const val NOTIF_CHANNEL_ID = "dvr_recording"
        private const val NOTIF_ID = 4109
        private const val ACTION_STOP = "io.github.fourkings6114.iptv.DVR_STOP"
        private const val EXTRA_CHANNEL_KEY = "ch_key"
        private const val EXTRA_CHANNEL_NAME = "ch_name"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_URL = "url"
        private const val EXTRA_UA = "ua"
        private const val EXTRA_REF = "ref"
        private const val EXTRA_ORG = "org"
        private const val EXTRA_MAX_MINUTES = "max_min"

        private val _state = MutableStateFlow(RecordingUiState())
        val state: StateFlow<RecordingUiState> = _state.asStateFlow()

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val ch = NotificationChannel(
                    NOTIF_CHANNEL_ID,
                    "ضبط زنده (DVR) · Live Recording",
                    NotificationManager.IMPORTANCE_LOW,
                )
                nm.createNotificationChannel(ch)
            }
        }

        fun recordingsDir(context: Context): File {
            val ext = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            val base = if (ext != null) File(ext, "4KingsTV") else File(context.filesDir, "recordings")
            return base.apply { mkdirs() }
        }

        fun start(
            context: Context,
            channel: Channel,
            source: StreamSource = channel.primarySource,
            title: String = channel.cleanName,
            maxMinutes: Int? = null,
        ) {
            val intent = Intent(context, StreamRecorderService::class.java).apply {
                putExtra(EXTRA_CHANNEL_KEY, channel.key)
                putExtra(EXTRA_CHANNEL_NAME, channel.cleanName)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_URL, source.url)
                putExtra(EXTRA_UA, source.userAgent)
                putExtra(EXTRA_REF, source.referer)
                putExtra(EXTRA_ORG, source.origin)
                if (maxMinutes != null) putExtra(EXTRA_MAX_MINUTES, maxMinutes)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            if (!_state.value.isRecording) return
            val intent = Intent(context, StreamRecorderService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }

        fun clearError() {
            if (!_state.value.isRecording) {
                _state.value = _state.value.copy(errorFa = null, errorEn = null)
            }
        }
    }
}
