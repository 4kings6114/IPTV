package io.github.fourkings6114.iptv.dvr

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.LinkedHashSet
import java.util.Locale

data class DiskTimeshiftState(
    val active: Boolean = false,
    val bufferedSec: Long = 0L,
    val bytesWritten: Long = 0L,
    val maxMinutes: Int = 15,
    val maxMb: Int = 512,
    val filePath: String = "",
    val capped: Boolean = false,
    val singleStream: Boolean = true,
    val encryptedSkipped: Boolean = false,
    val partCount: Int = 0,
)

/**
 * Single-stream disk-backed live timeshift buffer (`cacheDir/timeshift/`).
 *
 * Wraps ExoPlayer's active [DataSource.Factory] as a **local byte tee**, saving incoming live
 * MPEG-TS stream/segment bytes directly into a bounded **2-file rolling disk buffer**
 * (`part0.ts` + `part1.ts`, each capped at `maxMb / 2`) with **ZERO second HTTP connection**
 * and **ZERO double bandwidth usage**.
 *
 * Automatically skips playlists (`.m3u8`/`.mpd`), keys (`.key`), duplicate retried HLS segments,
 * and non-MPEG-TS ciphertext (AES-128/DRM) by verifying MPEG-TS sync byte `0x47`.
 */
@OptIn(UnstableApi::class)
class TimeshiftBufferEngine(
    private val context: Context,
) {
    private val writeLock = Any()
    private val _state = MutableStateFlow(DiskTimeshiftState())
    val state: StateFlow<DiskTimeshiftState> = _state.asStateFlow()

    @Volatile
    private var activeSession = false
    private var activeWriterToken = 0L
    private var nextWriterToken = 1L
    private var maxBytesPerPart = 256L * 1024L * 1024L
    private var maxMinutes = 15
    private var maxMb = 512
    private var sessionPrefix = ""
    private var startedAtMs = 0L
    private var olderFile: File? = null
    private var currentFile: File? = null
    private var currentOut: BufferedOutputStream? = null
    private var currentPartBytes = 0L
    private var olderPartBytes = 0L
    private var partSeq = 0
    private var lastFlushMs = 0L
    private var encryptedDetected = false
    private val seenSegmentUris = LinkedHashSet<String>()

    /** Prepare a fresh single-stream 2-part rolling disk ring for the upcoming channel playback. */
    fun prepareSession(maxMinutes: Int, maxMb: Int) {
        stop()
        synchronized(writeLock) {
            val dir = timeshiftDir(context).apply { mkdirs() }
            val safeMin = maxMinutes.coerceIn(5, 60)
            val safeMb = maxMb.coerceIn(128, 2048)
            this.maxMinutes = safeMin
            this.maxMb = safeMb
            this.maxBytesPerPart = (safeMb.toLong() * 1024L * 1024L) / 2L
            this.sessionPrefix = "ts_${System.currentTimeMillis()}"
            this.startedAtMs = System.currentTimeMillis()
            this.partSeq = 0
            this.olderFile = null
            this.olderPartBytes = 0L
            this.currentPartBytes = 0L
            this.encryptedDetected = false
            this.activeWriterToken = 0L
            this.seenSegmentUris.clear()
            this.lastFlushMs = startedAtMs
            val first = File(dir, "${sessionPrefix}_0.ts")
            this.currentFile = first
            this.currentOut = runCatching { BufferedOutputStream(FileOutputStream(first), 64 * 1024) }.getOrNull()
            this.activeSession = currentOut != null
            emitStateLocked()
        }
    }

    /** Wraps an upstream ExoPlayer [DataSource.Factory] so live video bytes tee straight to disk. */
    fun wrapDataSourceFactory(upstream: DataSource.Factory): DataSource.Factory =
        DataSource.Factory { TeeDataSource(upstream.createDataSource()) }

    /** Returns ordered snapshot files `[older, newer]` suitable for sequential Media3 playback. */
    fun snapshotFiles(): List<File> = synchronized(writeLock) {
        runCatching { currentOut?.flush() }
        val out = ArrayList<File>(2)
        olderFile?.takeIf { it.isFile && it.length() > MIN_PLAYABLE_BYTES }?.let { out.add(it) }
        currentFile?.takeIf { it.isFile && it.length() > MIN_PLAYABLE_BYTES }?.let { out.add(it) }
        out
    }

    fun snapshotFile(): File? = snapshotFiles().lastOrNull()

    fun stop() {
        synchronized(writeLock) {
            activeSession = false
            runCatching { currentOut?.flush() }
            runCatching { currentOut?.close() }
            currentOut = null
            runCatching { olderFile?.delete() }
            runCatching { currentFile?.delete() }
            olderFile = null
            currentFile = null
            currentPartBytes = 0L
            olderPartBytes = 0L
            this.activeWriterToken = 0L
            seenSegmentUris.clear()
            encryptedDetected = false
            _state.value = DiskTimeshiftState()
        }
    }

    fun release() {
        stop()
    }

    private fun tryClaimWriter(uri: String): Long = synchronized(writeLock) {
        if (!activeSession) return 0L
        // Prevent parallel demuxed audio/video DataSources from interleaving bytes into one .ts file.
        if (activeWriterToken != 0L) return 0L
        // Deduplicate HLS segment URLs so ExoPlayer retries/probes do not double-write packets.
        val isSingleContinuous = !uri.substringBefore('?').lowercase(Locale.ROOT).let {
            it.endsWith(".ts") || it.endsWith(".m2ts") || it.endsWith(".aac") || it.endsWith(".m4s")
        }
        if (!isSingleContinuous) {
            if (!seenSegmentUris.add(uri)) return 0L
            if (seenSegmentUris.size > 400) {
                val iter = seenSegmentUris.iterator()
                repeat(150) { if (iter.hasNext()) { iter.next(); iter.remove() } }
            }
        }
        val token = nextWriterToken++
        activeWriterToken = token
        token
    }

    private fun releaseWriter(token: Long) {
        if (token == 0L) return
        synchronized(writeLock) {
            if (activeWriterToken == token) activeWriterToken = 0L
        }
    }

    private fun appendBytes(writerToken: Long, buffer: ByteArray, offset: Int, length: Int) {
        if (length <= 0 || writerToken == 0L) return
        synchronized(writeLock) {
            if (!activeSession || activeWriterToken != writerToken) return
            if (currentOut == null) return
            var pos = offset
            var rem = length
            if (currentPartBytes + rem > maxBytesPerPart) {
                // Split on a 188-byte MPEG-TS packet boundary when possible to avoid visual glitches.
                val space = (maxBytesPerPart - currentPartBytes).coerceAtLeast(0L)
                val alignedBefore = ((space / TS_PACKET_SIZE) * TS_PACKET_SIZE).toInt().coerceAtMost(rem)
                if (alignedBefore > 0 && currentPartBytes % TS_PACKET_SIZE == 0L) {
                    runCatching {
                        currentOut?.write(buffer, pos, alignedBefore)
                        currentPartBytes += alignedBefore
                    }
                    pos += alignedBefore
                    rem -= alignedBefore
                }
                rotatePartLocked()
            }
            val activeOut = currentOut ?: return
            if (rem <= 0) return
            runCatching {
                activeOut.write(buffer, pos, rem)
                currentPartBytes += rem
                val now = System.currentTimeMillis()
                if (now - lastFlushMs >= 1_000L) {
                    activeOut.flush()
                    lastFlushMs = now
                    emitStateLocked(now)
                }
            }
        }
    }

    private fun markEncryptedSkipped() {
        synchronized(writeLock) {
            if (!encryptedDetected) {
                encryptedDetected = true
                emitStateLocked()
            }
        }
    }

    private fun rotatePartLocked() {
        runCatching { currentOut?.flush() }
        runCatching { currentOut?.close() }
        currentOut = null
        // Drop the oldest part so disk usage stays strictly bounded by maxMb while preserving latest window.
        runCatching { olderFile?.delete() }
        olderFile = currentFile
        olderPartBytes = currentPartBytes
        partSeq++
        val dir = timeshiftDir(context).apply { mkdirs() }
        val next = File(dir, "${sessionPrefix}_$partSeq.ts")
        currentFile = next
        currentPartBytes = 0L
        currentOut = runCatching { BufferedOutputStream(FileOutputStream(next), 64 * 1024) }.getOrNull()
        if (currentOut == null) activeSession = false
        emitStateLocked()
    }

    private fun emitStateLocked(nowMs: Long = System.currentTimeMillis()) {
        val totalBytes = olderPartBytes + currentPartBytes
        val elapsedSec = if (startedAtMs > 0L) ((nowMs - startedAtMs) / 1_000L).coerceAtLeast(0L) else 0L
        val cappedByDuration = elapsedSec >= maxMinutes * 60L
        val cappedBySize = olderFile != null
        val effectiveSec = elapsedSec.coerceAtMost(maxMinutes.toLong() * 60L)
        val parts = (if (olderFile != null) 1 else 0) + (if (currentPartBytes > 0L) 1 else 0)
        _state.value = DiskTimeshiftState(
            active = activeSession,
            bufferedSec = if (totalBytes > MIN_PLAYABLE_BYTES) effectiveSec else 0L,
            bytesWritten = totalBytes,
            maxMinutes = maxMinutes,
            maxMb = maxMb,
            filePath = currentFile?.absolutePath.orEmpty(),
            capped = cappedByDuration || cappedBySize,
            singleStream = true,
            encryptedSkipped = encryptedDetected,
            partCount = parts,
        )
    }

    private inner class TeeDataSource(
        private val upstream: DataSource,
    ) : DataSource {
        private var writerToken = 0L
        private var candidateForTee = false
        private var verifiedMpegTs = false
        private var headerProbeBuf: ByteArray? = null
        private var headerProbeLen = 0

        override fun addTransferListener(transferListener: TransferListener) {
            upstream.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            releaseWriter(writerToken)
            writerToken = 0L
            candidateForTee = false
            verifiedMpegTs = false
            headerProbeBuf = null
            headerProbeLen = 0
            val len = upstream.open(dataSpec)
            val uriStr = (upstream.uri ?: dataSpec.uri).toString()
            val contentType = upstream.responseHeaders.entries
                .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                ?.value?.firstOrNull().orEmpty()
            // Skip playlists, encryption keys, byte-range sub-probes, and duplicate retried segments.
            if (activeSession &&
                dataSpec.position == 0L &&
                !shouldSkipUri(uriStr, contentType) &&
                (len == C.LENGTH_UNSET.toLong() || len >= 512L)
            ) {
                val claimed = tryClaimWriter(uriStr)
                if (claimed != 0L) {
                    writerToken = claimed
                    candidateForTee = true
                }
            }
            return len
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = upstream.read(buffer, offset, length)
            if (read > 0 && candidateForTee) {
                if (verifiedMpegTs) {
                    appendBytes(writerToken, buffer, offset, read)
                } else {
                    probeAndMaybeWrite(buffer, offset, read)
                }
            }
            return read
        }

        private fun probeAndMaybeWrite(buffer: ByteArray, offset: Int, read: Int) {
            val existing = headerProbeBuf
            if (existing == null && read >= TS_PROBE_MIN_BYTES) {
                if (isLikelyMpegTs(buffer, offset, read)) {
                    verifiedMpegTs = true
                    appendBytes(writerToken, buffer, offset, read)
                } else {
                    candidateForTee = false
                    releaseWriter(writerToken)
                    writerToken = 0L
                    if (read >= 188) markEncryptedSkipped()
                }
                return
            }
            val acc = existing ?: ByteArray(TS_PROBE_MIN_BYTES * 2).also { headerProbeBuf = it }
            val copyLen = minOf(read, acc.size - headerProbeLen)
            if (copyLen > 0) {
                System.arraycopy(buffer, offset, acc, headerProbeLen, copyLen)
                headerProbeLen += copyLen
            }
            if (headerProbeLen >= TS_PROBE_MIN_BYTES) {
                if (isLikelyMpegTs(acc, 0, headerProbeLen)) {
                    verifiedMpegTs = true
                    appendBytes(writerToken, acc, 0, headerProbeLen)
                    val rem = read - copyLen
                    if (rem > 0) appendBytes(writerToken, buffer, offset + copyLen, rem)
                } else {
                    candidateForTee = false
                    releaseWriter(writerToken)
                    writerToken = 0L
                    markEncryptedSkipped()
                }
                headerProbeBuf = null
                headerProbeLen = 0
            }
        }

        override fun getUri(): Uri? = upstream.uri

        override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

        override fun close() {
            releaseWriter(writerToken)
            writerToken = 0L
            candidateForTee = false
            verifiedMpegTs = false
            headerProbeBuf = null
            headerProbeLen = 0
            upstream.close()
        }
    }

    companion object {
        private const val MIN_PLAYABLE_BYTES = 65_536L
        private const val TS_SYNC_BYTE: Byte = 0x47
        private const val TS_PACKET_SIZE = 188
        private const val TS_PROBE_MIN_BYTES = TS_PACKET_SIZE + 1

        /**
         * Pure-JVM check identifying unencrypted MPEG-TS streams/segments (`0x47` sync byte at
         * offset `0` and offset `188`, or 192-byte M2TS sync at `4` and `196`). Rejects AES-128
         * ciphertext, HTML error pages, playlists, and WebVTT captions cleanly.
         */
        fun isLikelyMpegTs(buf: ByteArray, offset: Int = 0, length: Int = buf.size - offset): Boolean {
            if (offset < 0 || length < TS_PROBE_MIN_BYTES || offset + length > buf.size) return false
            if (buf[offset] == TS_SYNC_BYTE && buf[offset + TS_PACKET_SIZE] == TS_SYNC_BYTE) {
                return true
            }
            if (length >= 197 && buf[offset + 4] == TS_SYNC_BYTE && buf[offset + 196] == TS_SYNC_BYTE) {
                return true
            }
            return false
        }

        /** Pure-JVM filter skipping manifests, keys, subtitles, images, and local `file://` replay URIs. */
        fun shouldSkipUri(uri: String, contentType: String = ""): Boolean {
            val lower = uri.trim().lowercase(Locale.ROOT)
            if (lower.startsWith("file:") || lower.startsWith("content:") || lower.startsWith("rtmp:")) return true
            val path = lower.substringBefore('?').substringBefore('#')
            if (path.endsWith(".m3u8") ||
                path.endsWith(".m3u") ||
                path.endsWith(".mpd") ||
                path.endsWith(".key") ||
                path.endsWith(".vtt") ||
                path.endsWith(".srt") ||
                path.endsWith(".ttml") ||
                path.endsWith(".json") ||
                path.endsWith(".xml") ||
                path.endsWith(".jpg") ||
                path.endsWith(".png") ||
                path.endsWith(".webp")
            ) {
                return true
            }
            val ct = contentType.lowercase(Locale.ROOT)
            if ("mpegurl" in ct ||
                "dash+xml" in ct ||
                ct.startsWith("text/") ||
                "application/json" in ct ||
                "application/xml" in ct ||
                "image/" in ct
            ) {
                return true
            }
            return false
        }

        private fun timeshiftDir(context: Context): File = File(context.cacheDir, "timeshift")

        fun cleanupStaleFiles(context: Context) {
            val dir = timeshiftDir(context)
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { f -> runCatching { f.delete() } }
            }
        }
    }
}
