package io.github.fourkings6114.iptv.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit

data class EndpointProbe(
    val id: String,
    val labelFa: String,
    val labelEn: String,
    val host: String,
    val ok: Boolean,
    val httpCode: Int?,
    val dnsMs: Long,
    val totalMs: Long,
    val note: String = "",
)

data class NetworkDiagnosticReport(
    val checkedAtMs: Long,
    val transportLabel: String,
    val vpnActive: Boolean,
    val hasIpv4: Boolean,
    val hasIpv6: Boolean,
    val logoMirrorCount: Int,
    val endpoints: List<EndpointProbe>,
)

object NetworkDiagnostics {
    private data class Target(
        val id: String,
        val labelFa: String,
        val labelEn: String,
        val url: String,
        val host: String,
        val useLogoUa: Boolean = false,
    )

    private val targets = listOf(
        Target("pages", "گیت‌هاب پیجز (اصلی)", "GitHub Pages (Primary)", RepoCatalog.pagesBaseUrl + "build_summary.json", "4kings6114.github.io"),
        Target("raw", "گیت‌هاب Raw (پشتیبان)", "GitHub Raw (Fallback)", RepoCatalog.rawBaseUrl + "build_summary.json", "raw.githubusercontent.com"),
        Target("mirror", "پک لوگوی خودمیزبان", "Self-Hosted Logo Mirror", RepoCatalog.pagesBaseUrl + RepoCatalog.LOGO_MANIFEST_PATH, "4kings6114.github.io"),
        Target("imgur", "CDN لوگو (Imgur)", "Logo CDN (Imgur)", "https://i.imgur.com/favicon.ico", "i.imgur.com", useLogoUa = true),
        Target("wiki", "CDN لوگو (Wikimedia)", "Logo CDN (Wikimedia)", "https://upload.wikimedia.org/favicon.ico", "upload.wikimedia.org", useLogoUa = true),
    )

    suspend fun run(context: Context, baseClient: OkHttpClient): NetworkDiagnosticReport =
        withContext(Dispatchers.IO) {
            val probeClient = baseClient.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .build()

            val (transport, vpn) = detectTransport(context)
            val (hasV4, hasV6) = detectIpFamilies()

            val probes = targets.map { t ->
                async { probeEndpoint(probeClient, t) }
            }.awaitAll()

            NetworkDiagnosticReport(
                checkedAtMs = System.currentTimeMillis(),
                transportLabel = transport,
                vpnActive = vpn,
                hasIpv4 = hasV4,
                hasIpv6 = hasV6,
                logoMirrorCount = LogoUrlHelper.mirrorCount(),
                endpoints = probes,
            )
        }

    private fun probeEndpoint(client: OkHttpClient, t: Target): EndpointProbe {
        val dnsStart = System.nanoTime()
        val resolved = runCatching { InetAddress.getAllByName(t.host) }.getOrNull()
        val dnsMs = ((System.nanoTime() - dnsStart) / 1_000_000L).coerceAtLeast(0L)
        if (resolved.isNullOrEmpty()) {
            return EndpointProbe(
                id = t.id,
                labelFa = t.labelFa,
                labelEn = t.labelEn,
                host = t.host,
                ok = false,
                httpCode = null,
                dnsMs = dnsMs,
                totalMs = dnsMs,
                note = "DNS failed",
            )
        }

        val reqStart = System.nanoTime()
        return try {
            val req = Request.Builder()
                .url(t.url)
                .head()
                .header(
                    "User-Agent",
                    if (t.useLogoUa) LogoUrlHelper.userAgentForHost(t.host) else "FourKingsTV-Diag/0.4.0",
                )
                .removeHeader("Referer")
                .build()
            client.newCall(req).execute().use { resp ->
                val totalMs = dnsMs + ((System.nanoTime() - reqStart) / 1_000_000L).coerceAtLeast(0L)
                val code = resp.code
                val ok = code in 200..399
                val note = when {
                    t.id == "mirror" && code == 404 -> "Pending first Pages mirror build"
                    code == 403 || code == 429 -> "Rate-limited / Geo / Blocked"
                    ok -> "OK"
                    else -> "Service unavailable"
                }
                EndpointProbe(t.id, t.labelFa, t.labelEn, t.host, ok, code, dnsMs, totalMs, note)
            }
        } catch (e: Throwable) {
            val totalMs = dnsMs + ((System.nanoTime() - reqStart) / 1_000_000L).coerceAtLeast(0L)
            EndpointProbe(
                id = t.id,
                labelFa = t.labelFa,
                labelEn = t.labelEn,
                host = t.host,
                ok = false,
                httpCode = null,
                dnsMs = dnsMs,
                totalMs = totalMs,
                note = e.javaClass.simpleName.ifBlank { "Error" },
            )
        }
    }

    private fun detectTransport(context: Context): Pair<String, Boolean> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "Unknown" to false
        val net = cm.activeNetwork ?: return "Offline" to false
        val caps = cm.getNetworkCapabilities(net) ?: return "Offline" to false
        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val kind = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            else -> "Online"
        }
        return kind to vpn
    }

    private fun detectIpFamilies(): Pair<Boolean, Boolean> {
        var v4 = false
        var v6 = false
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a.isLoopbackAddress || a.isLinkLocalAddress) continue
                    when (a) {
                        is Inet4Address -> v4 = true
                        is Inet6Address -> v6 = true
                    }
                }
            }
        }
        return v4 to v6
    }
}
