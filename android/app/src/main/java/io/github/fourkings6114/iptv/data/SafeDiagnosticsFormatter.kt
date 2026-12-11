package io.github.fourkings6114.iptv.data

/** Shareable diagnostics that deliberately omit provider hostnames, URLs, channel IDs, and credentials. */
object SafeDiagnosticsFormatter {
    private val allowedEndpointIds = setOf("pages", "raw", "mirror", "imgur", "wiki")

    fun format(
        report: NetworkDiagnosticReport?,
        hostQos: List<HostQosStats>,
    ): String = buildString {
        appendLine("4Kings TV — sanitized network diagnostics")
        appendLine("Privacy: stream/provider hosts, source URLs, channel identifiers, IP addresses, and credentials are omitted.")
        if (report == null) {
            appendLine("network_probes=not_run")
        } else {
            val transport = when (report.transportLabel) {
                "Wi-Fi", "Cellular", "Ethernet", "Online", "Offline", "Unknown" -> report.transportLabel
                else -> "Unknown"
            }
            appendLine("transport=$transport")
            appendLine("vpn_active=${report.vpnActive}")
            appendLine("ipv4_available=${report.hasIpv4}")
            appendLine("ipv6_available=${report.hasIpv6}")
            appendLine("logo_mirror_count=${report.logoMirrorCount.coerceAtLeast(0)}")
            report.endpoints
                .asSequence()
                .filter { it.id in allowedEndpointIds }
                .take(allowedEndpointIds.size)
                .forEach { endpoint ->
                    val code = endpoint.httpCode?.takeIf { it in 100..599 }?.toString() ?: "none"
                    appendLine(
                        "endpoint.${endpoint.id}=ok:${endpoint.ok},http:$code,dns_ms:${endpoint.dnsMs.coerceAtLeast(0L)},total_ms:${endpoint.totalMs.coerceAtLeast(0L)}",
                    )
                }
        }

        val safeStats = hostQos.take(500)
        val okSamples = safeStats.sumOf { it.okCount.coerceIn(0, 1_000_000).toLong() }
        val errorSamples = safeStats.sumOf { it.errorCount.coerceIn(0, 1_000_000).toLong() }
        val weightedTtff = safeStats.sumOf { stats ->
            stats.avgTtffMs.coerceIn(0L, 60_000L) * stats.okCount.coerceIn(0, 1_000_000).toLong()
        }
        val meanTtff = if (okSamples > 0L) weightedTtff / okSamples else 0L
        appendLine("qos_host_count=${safeStats.size}")
        appendLine("qos_ok_samples=$okSamples")
        appendLine("qos_error_samples=$errorSamples")
        append("qos_mean_ttff_ms=$meanTtff")
    }
}
