package io.github.fourkings6114.windows

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_S16
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.bytedeco.javacv.Frame
import org.bytedeco.javacv.Java2DFrameConverter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.min

/** A self-contained FFmpeg decoder; it does not use or require an installed media player. */
private val PLAYBACK_USER_AGENTS = listOf(
    // Keep the exact request identity used by the user's confirmed-working 0.2.3 build.
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) 4KingsTV/0.2.3",
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
    "VLC/3.0.21 LibVLC/3.0.21",
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
)

internal fun playbackUserAgent(explicit: String, retry: Int): String =
    explicit.takeIf(String::isNotBlank) ?: PLAYBACK_USER_AGENTS[Math.floorMod(retry, PLAYBACK_USER_AGENTS.size)]

internal class FfmpegStreamPlayer(
    private val url: String,
    private val userAgent: String = playbackUserAgent("", 0),
    private val referer: String = "",
    private val origin: String = "",
) {
    var image by mutableStateOf<ImageBitmap?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var status by mutableStateOf("آماده‌سازی موتور پخش…")
        private set

    private val running = AtomicBoolean(false)
    private val opening = AtomicBoolean(false)
    @Volatile private var connectWatchdog: Thread? = null
    @Volatile private var grabber: FFmpegFrameGrabber? = null
    @Volatile private var audioLine: SourceDataLine? = null
    private var worker: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        opening.set(true)
        connectWatchdog = Thread({
            try {
                Thread.sleep(20_000)
            } catch (_: InterruptedException) {
                return@Thread
            }
            if (running.get() && opening.get()) {
                error = "اتصال بیش از ۲۰ ثانیه طول کشید؛ اینترنت و در دسترس‌بودن نشانی کانال را بررسی کنید."
                status = "مهلت اتصال تمام شد"
                running.set(false)
                abortGrabber()
            }
        }, "4Kings-FFmpeg-Connect-Timeout").apply {
            isDaemon = true
            start()
        }
        worker = Thread(::decodeLoop, "4Kings-FFmpeg-Player").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        opening.set(false)
        connectWatchdog?.interrupt()
        worker?.interrupt()
        runCatching { audioLine?.stop() }
        runCatching { audioLine?.flush() }
        runCatching { audioLine?.close() }
        // Interrupt a blocking network read without stalling the Compose/EDT thread.
        abortGrabber()
    }

    private fun abortGrabber() {
        grabber?.let { activeGrabber ->
            Thread({ runCatching { activeGrabber.stop() } }, "4Kings-FFmpeg-Stop").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun decodeLoop() {
        val activeGrabber = FFmpegFrameGrabber(url)
        grabber = activeGrabber
        val converter = Java2DFrameConverter()
        var audio: SourceDataLine? = null
        var streamInfo = ""
        try {
            status = "در حال اتصال به کانال…"
            activeGrabber.setOption("rw_timeout", "12000000")
            activeGrabber.setOption("user_agent", userAgent.ifBlank { playbackUserAgent("", 0) })
            val requestHeaders = buildString {
                if (referer.isNotBlank()) append("Referer: $referer\r\n")
                if (origin.isNotBlank()) append("Origin: $origin\r\n")
            }
            if (requestHeaders.isNotEmpty()) activeGrabber.setOption("headers", requestHeaders)
            activeGrabber.setOption("reconnect", "1")
            activeGrabber.setOption("reconnect_streamed", "1")
            if (url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)) {
                // HLS defaults to a segment several chunks behind the live edge.
                activeGrabber.setOption("live_start_index", "-1")
            }
            activeGrabber.setSampleFormat(AV_SAMPLE_FMT_S16)
            activeGrabber.setAudioChannels(2)
            activeGrabber.setSampleRate(44_100)
            activeGrabber.start()
            opening.set(false)
            connectWatchdog?.interrupt()
            if (!running.get()) return

            val formatName = activeGrabber.format?.ifBlank { "نامشخص" } ?: "نامشخص"
            val videoCodec = activeGrabber.videoCodecName?.ifBlank { "شناسایی‌نشده" } ?: "شناسایی‌نشده"
            val audioCodec = activeGrabber.audioCodecName?.ifBlank { "ندارد" } ?: "ندارد"
            streamInfo = "قالب: $formatName · تصویر: $videoCodec · صدا: $audioCodec"
            if (activeGrabber.videoStream < 0) {
                throw IllegalStateException("در این نشانی جریان ویدیویی پیدا نشد ($streamInfo).")
            }
            status = "اتصال برقرار شد · $streamInfo"
            audio = createAudioLine(activeGrabber.sampleRate, activeGrabber.audioChannels)
            audioLine = audio
            loading = false
            var firstTimestamp: Long? = null
            var lastTimestamp: Long? = null
            var firstWallClock = System.nanoTime()
            var lastRenderedFrameNanos = 0L
            var fpsWindowStart = firstWallClock
            var renderedFrames = 0
            val videoDeadlineNanos = firstWallClock + 30_000_000_000L
            val minimumFrameIntervalNanos = 1_000_000_000L / 30L

            while (running.get()) {
                val frame = activeGrabber.grab() ?: break
                if (frame.samples != null && audio != null) writeAudio(frame, audio)
                if (frame.image != null) {
                    val timestamp = frame.timestamp
                    var renderFrame = true
                    if (timestamp >= 0L) {
                        val previousTimestamp = lastTimestamp
                        val ptsGap = previousTimestamp?.let { timestamp - it }
                        if (firstTimestamp == null || ptsGap == null || ptsGap < 0L || ptsGap > 1_000_000L) {
                            // Live HLS feeds can reset or jump their PTS at segment discontinuities.
                            firstTimestamp = timestamp
                            firstWallClock = System.nanoTime()
                        } else {
                            paceFrame(timestamp, firstTimestamp!!, firstWallClock)
                        }
                        lastTimestamp = timestamp
                        val targetNanos = firstWallClock + (timestamp - firstTimestamp!!) * 1_000L
                        if (System.nanoTime() - targetNanos > 250_000_000L) renderFrame = false
                    }
                    val now = System.nanoTime()
                    if (lastRenderedFrameNanos != 0L && now - lastRenderedFrameNanos < minimumFrameIntervalNanos) {
                        renderFrame = false
                    }
                    if (renderFrame) {
                        val bitmap = converter.convert(frame)
                        if (bitmap != null && running.get()) {
                            image = bitmap.toComposeImageBitmap()
                            lastRenderedFrameNanos = System.nanoTime()
                            renderedFrames++
                            val fpsWindowNanos = now - fpsWindowStart
                            if (fpsWindowNanos >= 2_000_000_000L) {
                                val fps = (renderedFrames * 1_000_000_000L / fpsWindowNanos).toInt()
                                status = "پخش · $fps FPS · ${bitmap.width}×${bitmap.height} · $streamInfo"
                                renderedFrames = 0
                                fpsWindowStart = now
                            }
                        }
                    }
                }
                if (image == null && System.nanoTime() >= videoDeadlineNanos) {
                    error = "پس از ۳۰ ثانیه فریم تصویری نرسید؛ ممکن است کانال آفلاین یا کدک آن پشتیبانی‌نشده باشد. $streamInfo"
                    break
                }
            }
            if (running.get() && error == null) error = if (image == null) {
                "استریم پیش از دریافت تصویر پایان یافت. $streamInfo"
            } else {
                "این استریم پایان یافت."
            }
            if (error != null) status = "پخش متوقف شد"
        } catch (failure: Throwable) {
            opening.set(false)
            connectWatchdog?.interrupt()
            if (running.get()) {
                error = failure.message?.takeIf(String::isNotBlank)
                    ?: "دریافت یا رمزگشایی استریم ناموفق بود."
                status = "خطا در اتصال یا رمزگشایی"
            }
        } finally {
            loading = false
            opening.set(false)
            connectWatchdog?.interrupt()
            running.set(false)
            runCatching { audio?.stop() }
            runCatching { audio?.flush() }
            runCatching { audio?.close() }
            runCatching { activeGrabber.stop() }
            runCatching { activeGrabber.release() }
            runCatching { converter.close() }
            audioLine = null
            grabber = null
        }
    }

    private fun createAudioLine(sampleRate: Int, channels: Int): SourceDataLine? {
        if (sampleRate <= 0 || channels <= 0) return null
        return runCatching {
            val format = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
            AudioSystem.getSourceDataLine(format).also { line ->
                line.open(format, sampleRate * channels / 4)
                line.start()
            }
        }.getOrNull()
    }

    private fun writeAudio(frame: Frame, line: SourceDataLine) {
        val planes = frame.samples ?: return
        if (planes.isEmpty()) return
        val shorts = planes.mapNotNull { it as? ShortBuffer }.map { it.duplicate() }
        if (shorts.isEmpty()) return

        val channels = frame.audioChannels.coerceAtLeast(1)
        val planar = shorts.size >= channels && channels > 1
        val sampleCount = if (planar) shorts.minOf { it.remaining() } else shorts.first().remaining() / channels
        if (sampleCount <= 0) return

        val output = ByteBuffer.allocate(sampleCount * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        if (planar) {
            repeat(sampleCount) { sample ->
                repeat(channels) { channel -> output.putShort(shorts[channel].get()) }
            }
        } else {
            val packed = shorts.first()
            repeat(sampleCount * channels) { output.putShort(packed.get()) }
        }
        line.write(output.array(), 0, output.position())
    }

    private fun paceFrame(timestamp: Long, firstTimestamp: Long, firstWallClock: Long) {
        val targetNanos = firstWallClock + (timestamp - firstTimestamp) * 1_000L
        while (running.get()) {
            val remaining = targetNanos - System.nanoTime()
            if (remaining <= 0L) return
            try {
                Thread.sleep(min(remaining / 1_000_000L, 20L).coerceAtLeast(1L))
            } catch (_: InterruptedException) {
                if (!running.get()) return
            }
        }
    }
}
