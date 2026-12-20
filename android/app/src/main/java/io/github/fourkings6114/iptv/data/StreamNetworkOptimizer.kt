package io.github.fourkings6114.iptv.data

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import okhttp3.Dispatcher
import okhttp3.Dns
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory

/**
 * Custom [SocketFactory] for live media streaming sockets:
 * 1) Tags outgoing IP packets with DSCP AF41 (`0x88` = DSCP 34 << 2), mapped by WMM/QoS Wi-Fi
 *    routers and access points to the `AC_VI` (video) priority queue.
 * 2) Requests a larger TCP receive buffer (`SO_RCVBUF`, default 512 KiB) to smooth bursty
 *    HLS/MPEG-TS segments over variable WAN/VPN links, plus `TCP_NODELAY = true` for snappy
 *    playlist/segment requests.
 *
 * Every socket option is best-effort (`runCatching`) so restricted kernels or VPN TUN layers
 * never fail socket creation.
 */
class VideoPrioritySocketFactory(
    private val delegate: SocketFactory = getDefault(),
    private val isDscpEnabled: () -> Boolean,
    private val receiveBufferBytes: Int = DEFAULT_RCVBUF_BYTES,
) : SocketFactory() {

    private fun tune(socket: Socket): Socket {
        runCatching {
            if (receiveBufferBytes > 0) socket.receiveBufferSize = receiveBufferBytes
        }
        runCatching { socket.tcpNoDelay = true }
        runCatching { socket.keepAlive = true }
        if (isDscpEnabled()) {
            runCatching { socket.trafficClass = DSCP_AF41_VIDEO }
        }
        return socket
    }

    override fun createSocket(): Socket = tune(delegate.createSocket())

    override fun createSocket(host: String, port: Int): Socket =
        tune(delegate.createSocket(host, port))

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        tune(delegate.createSocket(host, port, localHost, localPort))

    override fun createSocket(host: InetAddress, port: Int): Socket =
        tune(delegate.createSocket(host, port))

    override fun createSocket(
        address: InetAddress,
        port: Int,
        localAddress: InetAddress,
        localPort: Int,
    ): Socket = tune(delegate.createSocket(address, port, localAddress, localPort))

    companion object {
        /** RFC 2597 AF41 (DSCP 34, ECN 0) -> TOS/TrafficClass 0x88 -> Wi-Fi WMM AC_VI (Video). */
        const val DSCP_AF41_VIDEO = 0x88
        const val DEFAULT_RCVBUF_BYTES = 512 * 1024
    }
}

/**
 * Optional IPv4-first DNS resolver that places [Inet4Address] entries before [Inet6Address]
 * while keeping IPv6 entries as automatic fallback (so IPv6-only / NAT64 networks keep working).
 */
class SmartIpv4FirstDns(
    private val isPreferIpv4: () -> Boolean,
    private val delegate: Dns = Dns.SYSTEM,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val resolved = delegate.lookup(hostname)
        return orderAddresses(resolved, preferIpv4 = isPreferIpv4())
    }

    companion object {
        fun orderAddresses(addresses: List<InetAddress>, preferIpv4: Boolean): List<InetAddress> {
            if (!preferIpv4 || addresses.size <= 1) return addresses
            val v4 = ArrayList<InetAddress>(addresses.size)
            val v6 = ArrayList<InetAddress>(addresses.size)
            for (addr in addresses) {
                when (addr) {
                    is Inet4Address -> v4.add(addr)
                    is Inet6Address -> v6.add(addr)
                    else -> v6.add(addr)
                }
            }
            if (v4.isEmpty() || v6.isEmpty()) return addresses
            v4.addAll(v6)
            return v4
        }
    }
}

/**
 * Coordinates two rootless Android streaming optimizations with safe reference counting:
 * 1) Holds a `WifiManager.WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY` on API 29+, `HIGH_PERF`
 *    on API 24–28) while live video plays so the Wi-Fi radio avoids aggressive power-save jitter.
 * 2) Throttles internal background app traffic (`logoHttpClient` concurrency and `SyncWorker`
 *    auto-sync deferral) while live playback is active.
 */
class StreamingTrafficGuard(
    private val appContext: Context,
    private val logoDispatcher: Dispatcher,
    private val normalLogoMaxRequests: Int = 48,
    private val normalLogoPerHost: Int = 6,
    private val streamingLogoMaxRequests: Int = 4,
    private val streamingLogoPerHost: Int = 2,
) {
    private val lock = Any()
    private var activeSessions = 0
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var streamingNow = false

    fun isStreamingActive(): Boolean = streamingNow

    inner class SessionHandle internal constructor() {
        private val released = AtomicBoolean(false)
        fun release() {
            if (released.compareAndSet(false, true)) {
                releaseInternal()
            }
        }
    }

    fun acquire(enableWifiLock: Boolean, throttleBackground: Boolean): SessionHandle {
        synchronized(lock) {
            activeSessions++
            streamingNow = true
            if (throttleBackground) {
                logoDispatcher.maxRequestsPerHost = streamingLogoPerHost
                logoDispatcher.maxRequests = streamingLogoMaxRequests
            }
            if (enableWifiLock) {
                acquireWifiLockLocked()
            }
        }
        return SessionHandle()
    }

    fun refreshSettings(enableWifiLock: Boolean, throttleBackground: Boolean) {
        synchronized(lock) {
            if (activeSessions <= 0) return
            if (throttleBackground) {
                logoDispatcher.maxRequestsPerHost = streamingLogoPerHost
                logoDispatcher.maxRequests = streamingLogoMaxRequests
            } else {
                restoreLogoDispatcherLocked()
            }
            if (enableWifiLock) {
                acquireWifiLockLocked()
            } else {
                releaseWifiLockLocked()
            }
        }
    }

    private fun releaseInternal() {
        synchronized(lock) {
            if (activeSessions > 0) activeSessions--
            if (activeSessions == 0) {
                streamingNow = false
                restoreLogoDispatcherLocked()
                releaseWifiLockLocked()
            }
        }
    }

    private fun restoreLogoDispatcherLocked() {
        logoDispatcher.maxRequests = normalLogoMaxRequests
        logoDispatcher.maxRequestsPerHost = normalLogoPerHost
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiLockLocked() {
        if (wifiLock?.isHeld == true) return
        runCatching {
            val wm = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            val wl = wifiLock ?: wm.createWifiLock(mode, "FourKingsTV:StreamWifiLock").also {
                it.setReferenceCounted(false)
                wifiLock = it
            }
            if (!wl.isHeld) wl.acquire()
        }
    }

    private fun releaseWifiLockLocked() {
        runCatching {
            wifiLock?.let { if (it.isHeld) it.release() }
        }
    }
}

/**
 * Pure-JVM mirror selector that ranks a channel's [StreamSource] indices using accumulated
 * per-host QoS telemetry (`host_qos`: success rate, average TTFF, recent HTTP errors).
 *
 * Uses Laplace smoothing so a single transient glitch does not bury a healthy primary host,
 * expires stale entries after 7 days, and preserves playlist order on ties or missing data.
 */
object MirrorQosRanker {
    private const val STALE_MS = 7L * 86_400_000L
    private const val NEUTRAL_SCORE = 55.0
    private val HARD_FAIL_CODES = setOf(401, 403, 404, 410, 451)

    fun extractHost(url: String): String =
        runCatching { URI(url.trim()).host.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")

    fun scoreHost(
        stats: HostQosStats?,
        originalIndex: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): Double {
        val orderTieBreaker = originalIndex * 0.05
        if (stats == null || stats.total <= 0) {
            return NEUTRAL_SCORE - orderTieBreaker
        }
        if (stats.updatedAt > 0L && nowMs - stats.updatedAt > STALE_MS) {
            return NEUTRAL_SCORE - orderTieBreaker
        }
        // Smoothed reliability in [0..100]: starts at 50 for 0/0, 66.7 for 1/1, 91.7 for 10/10, 33.3 for 0/1
        val smoothedSuccessPct = ((stats.okCount + 1.0) / (stats.total + 2.0)) * 100.0
        val ttffPenalty = if (stats.okCount > 0 && stats.avgTtffMs > 0L) {
            (stats.avgTtffMs.coerceIn(0L, 15_000L) / 1_000.0) * 2.0
        } else {
            0.0
        }
        val hardFailPenalty = if (stats.lastHttpCode in HARD_FAIL_CODES && stats.okCount == 0) {
            25.0
        } else {
            0.0
        }
        val primaryBonus = if (originalIndex == 0) 1.5 else 0.0
        return smoothedSuccessPct - ttffPenalty - hardFailPenalty + primaryBonus - orderTieBreaker
    }

    fun rankMirrorIndices(
        sources: List<StreamSource>,
        qosByHost: Map<String, HostQosStats>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<Int> {
        if (sources.size <= 1 || qosByHost.isEmpty()) return sources.indices.toList()
        return sources.indices.sortedByDescending { idx ->
            val host = extractHost(sources[idx].url)
            scoreHost(qosByHost[host], idx, nowMs)
        }
    }

    fun bestInitialMirrorIndex(
        sources: List<StreamSource>,
        qosByHost: Map<String, HostQosStats>,
        nowMs: Long = System.currentTimeMillis(),
    ): Int = rankMirrorIndices(sources, qosByHost, nowMs).firstOrNull() ?: 0
}

/**
 * Dynamic anti-stall protection levels computed by [WeakNetworkAdvisor] for weak, high-jitter,
 * or congested mobile/VPN links. Each level progressively caps ABR video resolution/bitrate and
 * increases live-edge cushioning so streams stay playing smoothly instead of freezing or stopping.
 */
enum class WeakNetLevel(
    val maxHeight: Int,
    val maxBitrateBps: Int,
    val labelFa: String,
    val labelEn: String,
    val suggestAudioOnly: Boolean = false,
) {
    NORMAL(Int.MAX_VALUE, Int.MAX_VALUE, "عادی", "Normal"),
    CONSERVATIVE(480, 1_600_000, "ضدلگ · 480p", "Anti-Stall · 480p"),
    SURVIVAL(360, 800_000, "اینترنت ضعیف · 360p", "Weak Net · 360p"),
    ULTRA_EMERGENCY(240, 450_000, "خیلی ضعیف · 240p", "Ultra Weak · 240p", suggestAudioOnly = true);
}

/** Detects sustained throughput risk against the currently selected stream before a rebuffer. */
class PredictiveBandwidthAdvisor(
    private val confirmationSamples: Int = 2,
    private val sampleWindowMs: Long = 20_000L,
) {
    private val riskySamples = ArrayDeque<Long>()

    fun reset() = riskySamples.clear()

    fun observe(
        availableBps: Long,
        selectedStreamBps: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): WeakNetLevel? {
        if (availableBps <= 0L) return null
        val cutoff = nowMs - sampleWindowMs
        while (riskySamples.isNotEmpty() && riskySamples.first() < cutoff) riskySamples.removeFirst()

        var risk = WeakNetworkAdvisor.classifyBandwidthBps(availableBps)
        if (selectedStreamBps > 0L) {
            val headroom = availableBps.toDouble() / selectedStreamBps.toDouble()
            if (headroom < 1.20 && selectedStreamBps >= 2_800_000L) {
                risk = maxOf(risk, WeakNetLevel.CONSERVATIVE)
            } else if (headroom < 0.90 && selectedStreamBps >= 1_250_000L) {
                risk = maxOf(risk, WeakNetLevel.SURVIVAL)
            }
        }
        if (risk == WeakNetLevel.NORMAL) {
            riskySamples.clear()
            return null
        }
        riskySamples.addLast(nowMs)
        val severeDrop = availableBps < 480_000L
        if (severeDrop || riskySamples.size >= confirmationSamples.coerceAtLeast(1)) return risk
        return null
    }
}

/**
 * Optional handoff to audio-only during the most severe weak-network state. Remembers whether the
 * mode was enabled automatically so video is restored on recovery, without overriding a manual
 * choice made by the viewer.
 */
class WeakNetworkAudioOnlyPolicy {
    private var autoApplied = false
    private var userOverrideUntilRecovery = false

    /** Returns a new audio-only value when the policy should change it, otherwise null. */
    fun sync(enabled: Boolean, level: WeakNetLevel, currentAudioOnly: Boolean): Boolean? {
        if (!enabled) {
            val restoreVideo = autoApplied
            autoApplied = false
            userOverrideUntilRecovery = false
            return if (restoreVideo) false else null
        }
        if (!level.suggestAudioOnly) {
            val restoreVideo = autoApplied
            autoApplied = false
            userOverrideUntilRecovery = false
            return if (restoreVideo) false else null
        }
        if (userOverrideUntilRecovery || currentAudioOnly) return null
        autoApplied = true
        return true
    }

    fun onUserToggle(level: WeakNetLevel) {
        autoApplied = false
        if (level.suggestAudioOnly) userOverrideUntilRecovery = true
    }

    fun reset() {
        autoApplied = false
        userOverrideUntilRecovery = false
    }
}

/**
 * Pure sliding-window stall tracker + bandwidth estimator that steps down stream quality
 * automatically during repeated buffering and safely steps back up once the link stays smooth.
 */
class WeakNetworkAdvisor(
    private val windowMs: Long = 60_000L,
    private val recoveryQuietMs: Long = 75_000L,
) {
    private val stallTimesMs = ArrayDeque<Long>()
    private var lastStallMs: Long = 0L
    private var linkEstimateLevel: WeakNetLevel? = null
    private var currentLevel: WeakNetLevel = WeakNetLevel.NORMAL

    fun level(): WeakNetLevel = currentLevel

    fun reset() {
        stallTimesMs.clear()
        lastStallMs = 0L
        linkEstimateLevel = null
        currentLevel = WeakNetLevel.NORMAL
    }

    private fun prune(nowMs: Long) {
        val cutoff = nowMs - windowMs
        while (stallTimesMs.isNotEmpty() && stallTimesMs.first() < cutoff) {
            stallTimesMs.removeFirst()
        }
    }

    /** Records a mid-playback rebuffer event and returns the resulting [WeakNetLevel]. */
    fun recordStall(nowMs: Long = System.currentTimeMillis(), estimatedBitrateBps: Long = -1L): WeakNetLevel {
        prune(nowMs)
        stallTimesMs.addLast(nowMs)
        lastStallMs = nowMs
        val count = stallTimesMs.size
        val byStalls = when {
            count >= 6 -> WeakNetLevel.ULTRA_EMERGENCY
            count >= 4 -> WeakNetLevel.SURVIVAL
            count >= 2 -> WeakNetLevel.CONSERVATIVE
            else -> currentLevel
        }
        val byBw = classifyBandwidthBps(estimatedBitrateBps)
        currentLevel = maxOf(currentLevel, byStalls, byBw)
        return currentLevel
    }

    /** Applies a pre-stall risk prediction without counting it as an observed buffering event. */
    fun applyPrediction(predicted: WeakNetLevel, nowMs: Long = System.currentTimeMillis()): WeakNetLevel {
        if (predicted > currentLevel) {
            currentLevel = predicted
            lastStallMs = nowMs
        }
        return currentLevel
    }

    /** Called periodically during smooth playback to adapt to measured throughput or recover quality. */
    fun evaluateSmooth(nowMs: Long = System.currentTimeMillis(), estimatedBitrateBps: Long = -1L): WeakNetLevel {
        prune(nowMs)
        val byBw = if (estimatedBitrateBps > 0L) {
            classifyBandwidthBps(estimatedBitrateBps)
        } else {
            linkEstimateLevel ?: WeakNetLevel.NORMAL
        }
        if (byBw > currentLevel) {
            currentLevel = byBw
            lastStallMs = nowMs
            return currentLevel
        }
        if (currentLevel != WeakNetLevel.NORMAL &&
            stallTimesMs.isEmpty() &&
            lastStallMs > 0L &&
            (nowMs - lastStallMs) >= recoveryQuietMs &&
            byBw < currentLevel
        ) {
            val prevOrd = (currentLevel.ordinal - 1).coerceAtLeast(byBw.ordinal)
            currentLevel = WeakNetLevel.entries[prevOrd]
            lastStallMs = nowMs // pace subsequent step-ups cleanly
        }
        return currentLevel
    }

    /** Initial recommendation from Android [android.net.NetworkCapabilities] downstream Kbps estimate. */
    fun seedFromLinkKbps(
        downstreamKbps: Int,
        isMeteredCellular: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): WeakNetLevel {
        if (downstreamKbps <= 0) return currentLevel
        val seeded = when {
            downstreamKbps < 550 -> WeakNetLevel.ULTRA_EMERGENCY
            downstreamKbps < 1_400 -> WeakNetLevel.SURVIVAL
            downstreamKbps < 3_000 || (isMeteredCellular && downstreamKbps < 4_500) -> WeakNetLevel.CONSERVATIVE
            else -> WeakNetLevel.NORMAL
        }
        val previousLinkEstimate = linkEstimateLevel
        linkEstimateLevel = seeded
        if (seeded > currentLevel) currentLevel = seeded
        if (seeded != previousLinkEstimate && currentLevel != WeakNetLevel.NORMAL) {
            // Treat a network-capability change as the start of a new stability window. Repeated
            // callbacks with the same estimate do not postpone recovery indefinitely.
            lastStallMs = nowMs
        }
        return currentLevel
    }

    companion object {
        fun classifyBandwidthBps(bitrateBps: Long): WeakNetLevel {
            if (bitrateBps <= 0L) return WeakNetLevel.NORMAL
            return when {
                bitrateBps < 480_000L -> WeakNetLevel.ULTRA_EMERGENCY
                bitrateBps < 1_250_000L -> WeakNetLevel.SURVIVAL
                bitrateBps < 2_800_000L -> WeakNetLevel.CONSERVATIVE
                else -> WeakNetLevel.NORMAL
            }
        }

        /** True when the device currently appears to be on a slow cellular / constrained link. */
        fun isDeviceLinkWeak(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                ?: return false
            val net = cm.activeNetwork ?: return true
            val caps = cm.getNetworkCapabilities(net) ?: return false
            val kbps = caps.linkDownstreamBandwidthKbps
            val isCellular = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
            return (kbps in 1..2_999) || (isCellular && kbps in 1..4_500)
        }

        /** Exponential backoff delay in ms for auto-reconnecting transient live stream disconnects. */
        fun reconnectDelayMs(attempt: Int): Long = when (attempt.coerceAtLeast(1)) {
            1 -> 2_500L
            2 -> 5_000L
            3 -> 9_000L
            4 -> 15_000L
            else -> 24_000L
        }
    }
}
