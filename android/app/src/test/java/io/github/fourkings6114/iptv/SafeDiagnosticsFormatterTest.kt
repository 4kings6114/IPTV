package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.EndpointProbe
import io.github.fourkings6114.iptv.data.HostQosStats
import io.github.fourkings6114.iptv.data.NetworkDiagnosticReport
import io.github.fourkings6114.iptv.data.SafeDiagnosticsFormatter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeDiagnosticsFormatterTest {
    @Test
    fun shareableReportOmitsProviderNamesUrlsAndAddresses() {
        val report = NetworkDiagnosticReport(
            checkedAtMs = 1_000L,
            transportLabel = "Cellular",
            vpnActive = true,
            hasIpv4 = true,
            hasIpv6 = false,
            logoMirrorCount = 2,
            endpoints = listOf(
                EndpointProbe(
                    id = "pages",
                    labelFa = "private label",
                    labelEn = "private label",
                    host = "playlist.secret-provider.example",
                    ok = true,
                    httpCode = 200,
                    dnsMs = 17,
                    totalMs = 42,
                    note = "https://provider.example/list?token=super-secret",
                ),
                EndpointProbe(
                    id = "custom-provider",
                    labelFa = "hidden",
                    labelEn = "hidden",
                    host = "203.0.113.8",
                    ok = false,
                    httpCode = null,
                    dnsMs = 0,
                    totalMs = 0,
                ),
            ),
        )
        val text = SafeDiagnosticsFormatter.format(
            report,
            listOf(
                HostQosStats(
                    host = "live.secret-provider.example",
                    okCount = 2,
                    errorCount = 1,
                    avgTtffMs = 1_500,
                ),
            ),
        )

        assertTrue(text.contains("transport=Cellular"))
        assertTrue(text.contains("endpoint.pages=ok:true,http:200,dns_ms:17,total_ms:42"))
        assertTrue(text.contains("qos_ok_samples=2"))
        assertTrue(text.contains("qos_error_samples=1"))
        assertTrue(text.contains("qos_mean_ttff_ms=1500"))
        assertFalse(text.contains("secret-provider"))
        assertFalse(text.contains("provider.example"))
        assertFalse(text.contains("203.0.113.8"))
        assertFalse(text.contains("super-secret"))
        assertFalse(text.contains("custom-provider"))
    }

    @Test
    fun qosOnlyReportDoesNotExposeHostname() {
        val text = SafeDiagnosticsFormatter.format(
            report = null,
            hostQos = listOf(HostQosStats(host = "iptv-user.example", okCount = 1)),
        )

        assertTrue(text.contains("network_probes=not_run"))
        assertTrue(text.contains("qos_host_count=1"))
        assertFalse(text.contains("iptv-user.example"))
    }
}
