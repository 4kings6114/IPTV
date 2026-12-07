package io.github.fourkings6114.iptv.dvr

import android.content.Context
import io.github.fourkings6114.iptv.data.PlaybackAttempt
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.LinkedHashSet
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class DiskTimeshiftState(
    val active: Boolean = false,
    val bufferedSec: Long = 0L,
    val bytesWritten: Long = 0L,
    val maxMinutes: Int = 15,
    val maxMb: Int = 512,
    val filePath: String = "",
    val capped: Boolean = false,
)

/**
 * Lightweight disk-backed live timeshift buffer (`cacheDir/timeshift/`).
 * Records the currently watched HLS/MPEG-TS stream to a bounded temporary `.ts` file
 * so viewers can pause/rewind 15–30 minutes behind live and jump right back to LIVE.
 */
class TimeshiftBufferEngine(
    private val context: Context,
    private val httpClient: OkHttpClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var activeFile: File? = null
    private val _state = MutableStateFlow(DiskTimeshiftState())
    val state: StateFlow<DiskTimeshiftState> = _state.asStateFlow()

    fun start(attempt: PlaybackAttempt, maxMinutes: Int, maxMb: Int) {
        stop()
        val dir = timeshiftDir(context).apply { mkdirs() }
        val file = File(dir, "ts_${System.currentTimeMillis()}.ts")
        activeFile = file
        val safeMaxMin = maxMinutes.coerceIn(5, 60)
        val safeMaxMb = maxMb.coerceIn(128, 2048)
        val maxBytes = safeMaxMb.toLong() * 1024L * 1024L
        val maxDurationSec = safeMaxMin.toLong() * 60L
        val startedAt = System.currentTimeMillis()
        _state.value = DiskTimeshiftState(
            active = true,
            maxMinutes = safeMaxMin,
            maxMb = safeMaxMb,
            filePath = file.absolutePath,
        )

        job = scope.launch {
            var written = 0L
            try {
                BufferedOutputStream(FileOutputStream(file), 64 * 1024).use { out ->
                    val req = buildReq(attempt, attempt.url)
                    var firstBodyText: String? = null
                    var resolvedUrl = attempt.url
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@launch
                        resolvedUrl = resp.request.url.toString()
                        val ct = resp.header("Content-Type").orEmpty().lowercase()
                        val isHls = "mpegurl" in ct || resolvedUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
                        if (isHls) {
                            firstBodyText = resp.body?.string()
                        } else {
                            val inp = resp.body?.byteStream() ?: return@launch
                            val buf = ByteArray(32 * 1024)
                            var lastEmit = 0L
                            while (isActive) {
                                val read = inp.read(buf)
                                if (read <= 0) break
                                val elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(0L)
                                if (written + read > maxBytes || elapsedSec >= maxDurationSec) {
                                    out.flush()
                                    _state.value = _state.value.copy(capped = true, bufferedSec = elapsedSec, bytesWritten = written)
                                    return@launch
                                }
                                out.write(buf, 0, read)
                                written += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= 1_000L) {
                                    out.flush()
                                    lastEmit = now
                                    _state.value = _state.value.copy(bufferedSec = elapsedSec, bytesWritten = written)
                                }
                            }
                            out.flush()
                            return@launch
                        }
                    }

                    // HLS media playlist polling loop
                    var mediaUrl = resolvedUrl
                    var mediaText: String = firstBodyText ?: return@launch
                    val seen = LinkedHashSet<String>()
                    val keyCache = HashMap<String, ByteArray>()
                    var wroteInit = false
                    var accumulatedSec = 0.0

                    if (HlsPlaylistParser.isMasterPlaylist(mediaText)) {
                        val variants = HlsPlaylistParser.parseMasterVariants(mediaText, resolvedUrl)
                        mediaUrl = HlsPlaylistParser.pickRecordingVariant(variants)?.url ?: return@launch
                        mediaText = fetchText(attempt, mediaUrl) ?: return@launch
                    }

                    while (isActive) {
                        val pl = HlsPlaylistParser.parseMediaPlaylist(mediaText, mediaUrl)
                        for (seg in pl.segments) {
                            if (!isActive) break
                            if (seg.key != null && seg.key.method !in setOf("NONE", "AES-128")) {
                                return@launch // Skip DRM streams gracefully
                            }
                            if (!seen.add(seg.url)) continue
                            if (seen.size > 400) {
                                val iter = seen.iterator()
                                repeat(150) { if (iter.hasNext()) { iter.next(); iter.remove() } }
                            }
                            if (!wroteInit && seg.initMapUrl != null) {
                                fetchBytes(attempt, seg.initMapUrl)?.let { initData ->
                                    out.write(initData)
                                    written += initData.size
                                }
                                wroteInit = true
                            }
                            val rawSeg = fetchBytes(attempt, seg.url) ?: continue
                            val data = if (seg.key?.method == "AES-128" && !seg.key.uri.isNullOrBlank()) {
                                val k = keyCache.getOrPut(seg.key.uri) {
                                    fetchBytes(attempt, seg.key.uri) ?: return@launch
                                }
                                decryptAes128(rawSeg, k, seg.key.ivHex, seg.sequence)
                            } else {
                                rawSeg
                            }
                            if (written + data.size > maxBytes || accumulatedSec.toLong() >= maxDurationSec) {
                                out.flush()
                                _state.value = _state.value.copy(
                                    capped = true,
                                    bufferedSec = accumulatedSec.toLong(),
                                    bytesWritten = written,
                                )
                                return@launch
                            }
                            out.write(data)
                            out.flush()
                            written += data.size
                            accumulatedSec += seg.durationSec.coerceAtLeast(1.0)
                            _state.value = _state.value.copy(
                                bufferedSec = accumulatedSec.toLong(),
                                bytesWritten = written,
                            )
                        }
                        if (pl.endList) break
                        delay((pl.targetDurationSec * 500.0).toLong().coerceIn(1_200L, 4_500L))
                        mediaText = fetchText(attempt, mediaUrl) ?: break
                    }
                }
            } catch (_: CancellationException) {
                // Normal stop on channel switch / exit
            } catch (_: Throwable) {
                // Live playback continues unaffected if background timeshift fails
            } finally {
                _state.value = _state.value.copy(active = false)
            }
        }
    }

    fun snapshotFile(): File? = activeFile?.takeIf { it.isFile && it.length() > 65_536L }

    fun stop() {
        job?.cancel()
        job = null
        activeFile?.let { f -> runCatching { f.delete() } }
        activeFile = null
        _state.value = DiskTimeshiftState()
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun buildReq(attempt: PlaybackAttempt, url: String): Request {
        val b = Request.Builder()
            .url(url)
            .header("User-Agent", attempt.userAgent.ifBlank { StreamUrlHelper.UA_DESKTOP_CHROME })
            .header("Accept", "*/*")
        if (attempt.referer.isNotBlank()) b.header("Referer", attempt.referer)
        if (attempt.origin.isNotBlank()) b.header("Origin", attempt.origin)
        return b.build()
    }

    private fun fetchText(attempt: PlaybackAttempt, url: String): String? =
        runCatching {
            httpClient.newCall(buildReq(attempt, url)).execute().use { r ->
                if (r.isSuccessful) r.body?.string() else null
            }
        }.getOrNull()

    private fun fetchBytes(attempt: PlaybackAttempt, url: String): ByteArray? =
        runCatching {
            httpClient.newCall(buildReq(attempt, url)).execute().use { r ->
                if (r.isSuccessful) r.body?.bytes() else null
            }
        }.getOrNull()

    private fun decryptAes128(data: ByteArray, key: ByteArray, ivHex: String?, seq: Long): ByteArray {
        val iv = if (!ivHex.isNullOrBlank() && ivHex.length <= 32) {
            val padded = ivHex.padStart(32, '0')
            ByteArray(16) { i -> padded.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        } else {
            ByteBuffer.allocate(16).putLong(0L).putLong(seq).array()
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    companion object {
        private fun timeshiftDir(context: Context): File = File(context.cacheDir, "timeshift")

        fun cleanupStaleFiles(context: Context) {
            val dir = timeshiftDir(context)
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { f -> runCatching { f.delete() } }
            }
        }
    }
}
