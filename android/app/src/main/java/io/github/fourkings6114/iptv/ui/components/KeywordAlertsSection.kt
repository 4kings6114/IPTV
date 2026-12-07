package io.github.fourkings6114.iptv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.KeywordAlert
import io.github.fourkings6114.iptv.data.KeywordAlertMatcher
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeywordAlertsCard(
    alerts: List<KeywordAlert>,
    matches: List<KeywordAlertMatcher.Match>,
    onAddKeyword: (String) -> Unit,
    onToggleKeyword: (String) -> Unit,
    onDeleteKeyword: (String) -> Unit,
    onScheduleMatch: (Channel, EpgProgramme) -> Unit,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    var draft by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.card)
            .border(0.75.dp, palette.stroke, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Icon(AppIcons.Bell, null, tint = palette.accent, modifier = Modifier.size(18.dp))
            Text(
                text = tr("هشدار هوشمند کلیدواژه (EPG)", "Smart Keyword Alerts (EPG)"),
                style = MaterialTheme.typography.titleSmall,
                color = palette.textPrimary,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            text = tr(
                "کلماتی مثل «دربی»، «پرسپولیس»، «اخبار» یا «Champions» اضافه کنید تا برنامه‌های آینده به‌صورت خودکار یادآوری شوند.",
                "Add terms like 'Derby', 'News', or 'Champions' to auto-remind upcoming EPG programmes.",
            ),
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(48) },
                placeholder = { Text(tr("مثلاً: فوتبال، اخبار، فیلم...", "e.g. Derby, F1, Movie...")) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    val clean = draft.trim()
                    if (clean.length >= 2) {
                        onAddKeyword(clean)
                        draft = ""
                    }
                },
                enabled = draft.trim().length >= 2,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = Color(0xFF04101B),
                ),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
            }
        }

        if (alerts.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                alerts.forEach { alert ->
                    val active = alert.enabled
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) palette.accent.copy(alpha = 0.16f) else palette.bgElevated)
                            .border(
                                0.75.dp,
                                if (active) palette.accent.copy(alpha = 0.55f) else palette.stroke,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable { onToggleKeyword(alert.id) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = alert.keyword,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) palette.accent else palette.textMuted,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = tr("حذف", "Delete"),
                            tint = palette.textMuted,
                            modifier = Modifier
                                .size(14.dp)
                                .clickable { onDeleteKeyword(alert.id) },
                        )
                    }
                }
            }
        }

        if (matches.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = tr(
                    "برنامه‌های منطبق آینده (${matches.size}):",
                    "Upcoming matches (${matches.size}):",
                ),
                style = MaterialTheme.typography.labelMedium,
                color = palette.gold,
                fontWeight = FontWeight.SemiBold,
            )
            matches.take(8).forEach { m ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.bgElevated)
                        .clickable { onScheduleMatch(m.channel, m.programme) }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChannelLogo(m.channel.cleanName, m.channel.logoUrl, size = 30.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = m.programme.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${m.channel.cleanName} · ${Formatters.formatDayClock(m.programme.startMs, lang)} · #${m.alert.keyword}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(palette.gold.copy(alpha = 0.16f))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = tr("یادآور", "Alert"),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.gold,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}
