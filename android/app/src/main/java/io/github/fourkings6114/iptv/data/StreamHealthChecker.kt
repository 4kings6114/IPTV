package io.github.fourkings6114.iptv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Lightweight concurrent mirror latency & HTTP status prober.
 * Cancels the HTTP body right after reading response headers + tiny first chunk (<= 2 KB)
 * so probing multiple HLS/TS mirrors is fast and consumes negligible mobile data.
 */
object StreamHealthChecker {
    suspend fun probeAll(
        baseClient: OkHttpClient,
        sources: List<StreamSource>,
        onSingleResult: ((Int, MirrorProbeResult) -> Unit)? = null,
    ): Map<Int, MirrorProbeResult> = coroutineScope {
        val probeClient = baseClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .build()

        sources.mapIndexed { idx, source ->
            async(Dispatchers.IO) {
                val res = probeSingle(probeClient, idx, source)
                if (onSingleResult != null) {
                    withContext(Dispatchers.Main.immediate) { onSingleResult(idx, res) }
                }
                idx to res
            }
        }.awaitAll().toMap()
    }

    fun probeSingle(client: OkHttpClient, index: Int, source: StreamSource): MirrorProbeResult {
        val url = StreamUrlHelper.normalizeUrl(source.url)
        val startNs = System.nanoTime()
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", source.userAgent.ifBlank { StreamUrlHelper.UA_DESKTOP_CHROME })
            .header("Accept", "*/*")
            .header("Range", "bytes=0-2047")
        if (source.referer.isNotBlank()) reqBuilder.header("Referer", source.referer)
        if (source.origin.isNotBlank()) reqBuilder.header("Origin", source.origin)

        return try {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val code = resp.code
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                val hint = detectStreamHint(url, contentType)
                val status = when {
                    code in 200..299 || code == 206 -> ProbeStatus.OK
                    code == 401 || code == 403 || code == 451 -> ProbeStatus.GEO_BLOCKED
                    code == 400 && StreamUrlHelper.isFastServiceUrl(url) -> ProbeStatus.GEO_BLOCKED
                    code == 404 || code == 410 -> ProbeStatus.OFFLINE
                    code in 500..599 -> ProbeStatus.SERVER_ERROR
                    else -> ProbeStatus.ERROR
                }
                MirrorProbeResult(
                    index = index,
                    status = status,
                    httpCode = code,
                    latencyMs = elapsedMs,
                    streamHint = hint,
                )
            }
        } catch (_: SocketTimeoutException) {
            MirrorProbeResult(index = index, status = ProbeStatus.TIMEOUT, latencyMs = 5000L)
        } catch (_: IOException) {
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            MirrorProbeResult(index = index, status = ProbeStatus.ERROR, latencyMs = elapsedMs)
        } catch (_: IllegalArgumentException) {
            MirrorProbeResult(index = index, status = ProbeStatus.ERROR)
        }
    }

    fun fastestPlayableIndex(results: Map<Int, MirrorProbeResult>): Int? =
        results.values
            .filter { it.status == ProbeStatus.OK }
            .minByOrNull { it.latencyMs }
            ?.index

    private fun detectStreamHint(url: String, contentType: String): String = when {
        "mpegurl" in contentType || url.contains(".m3u8", ignoreCase = true) -> "HLS"
        "dash+xml" in contentType || url.contains(".mpd", ignoreCase = true) -> "DASH"
        "mp2t" in contentType || url.contains(".ts", ignoreCase = true) -> "MPEG-TS"
        "mp4" in contentType -> "MP4"
        url.startsWith("rtsp://", ignoreCase = true) -> "RTSP"
        else -> ""
    }
}
