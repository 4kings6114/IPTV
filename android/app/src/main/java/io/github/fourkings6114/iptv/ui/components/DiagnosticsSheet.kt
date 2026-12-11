package io.github.fourkings6114.iptv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.HostQosStats
import io.github.fourkings6114.iptv.data.NetworkDiagnosticReport
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DiagnosticsSheet(
    report: NetworkDiagnosticReport?,
    isRunning: Boolean,
    hostQos: List<HostQosStats>,
    onRunProbe: () -> Unit,
    onCopySafeReport: () -> Unit,
    onClearQos: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalOledPalette.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.bgElevated,
    ) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(AppIcons.Activity, null, tint = palette.accent, modifier = Modifier.size(20.dp))
                        Text(
                            tr("تشخیص شبکه و کیفیت (QoS)", "Network & QoS Diagnostics"),
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.textPrimary,
                        )
                    }
                    Button(
                        onClick = onRunProbe,
                        enabled = !isRunning,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = Color(0xFF04101B),
                        ),
                    ) {
                        if (isRunning) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color(0xFF04101B))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(tr("تست الان", "Run Test"), fontWeight = FontWeight.Bold)
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        tr(
                            "گزارش قابل کپی، نام هاست‌های پخش، لینک‌ها، شناسهٔ شبکه‌ها، IP و اطلاعات ورود را حذف می‌کند.",
                            "The copyable report omits stream hosts, source URLs, channel IDs, IP addresses, and credentials.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    OutlinedButton(
                        onClick = onCopySafeReport,
                        enabled = report != null || hostQos.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(tr("کپی گزارش امن", "Copy sanitized report"), color = palette.textPrimary)
                    }
                }
            }

            if (report != null) {
                item {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        DiagPill(report.transportLabel, palette.accent)
                        DiagPill(
                            if (report.vpnActive) tr("VPN فعال", "VPN Active") else tr("بدون VPN", "No VPN"),
                            if (report.vpnActive) palette.emerald else palette.textMuted,
                        )
                        DiagPill("IPv4", if (report.hasIpv4) palette.emerald else palette.rose)
                        DiagPill("IPv6", if (report.hasIpv6) palette.emerald else palette.textMuted)
                        DiagPill(
                            tr("میرور لوگو: ${report.logoMirrorCount}", "Logo Mirror: ${report.logoMirrorCount}"),
                            if (report.logoMirrorCount > 0) palette.emerald else palette.gold,
                        )
                    }
                }
                items(report.endpoints, key = { it.id }) { ep ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.card)
                            .border(0.6.dp, palette.stroke, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (ep.ok) palette.emerald else palette.rose)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                tr(ep.labelFa, ep.labelEn),
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${ep.host} · ${ep.note}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                "${ep.totalMs} ms",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (ep.ok) palette.emerald else palette.rose,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "DNS ${ep.dnsMs}ms",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                            )
                        }
                    }
                }
            } else if (!isRunning) {
                item {
                    Text(
                        tr(
                            "برای بررسی وضعیت DNS، VPN، IPv6 و دسترسی به سرورهای لیست و لوگوها «تست الان» را بزنید.",
                            "Tap 'Run Test' to probe DNS, VPN, IPv6, playlist mirrors, and logo CDNs.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                }
            }

            item {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        tr("آمار کیفیت هاست‌های پخش (QoS)", "Stream Host Quality (QoS)"),
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                    )
                    if (hostQos.isNotEmpty()) {
                        TextButton(onClick = onClearQos) {
                            Text(tr("پاکسازی", "Reset"), color = palette.rose)
                        }
                    }
                }
            }

            if (hostQos.isEmpty()) {
                item {
                    Text(
                        tr(
                            "هنوز آماری ثبت نشده است — با پخش چند شبکه، میانگین زمان بازشدن (TTFF) و نرخ موفقیت هر سرور اینجا نمایش داده می‌شود.",
                            "No stream stats yet — play channels to record average startup time (TTFF) and success rate per host.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                }
            } else {
                items(hostQos, key = { it.host }) { q ->
                    val rateColor = when {
                        q.successRatePct >= 80 -> palette.emerald
                        q.successRatePct >= 50 -> palette.gold
                        else -> palette.rose
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.card)
                            .border(0.6.dp, palette.stroke, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                q.host,
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                buildString {
                                    append("OK ${q.okCount} / Err ${q.errorCount}")
                                    if (q.avgTtffMs > 0) append(" · TTFF ${q.avgTtffMs}ms")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                            )
                        }
                        Text(
                            "${q.successRatePct}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = rateColor,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            item {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(tr("بستن", "Close"), color = palette.textPrimary)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun DiagPill(label: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.16f))
            .border(0.6.dp, color.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.SemiBold)
    }
}
