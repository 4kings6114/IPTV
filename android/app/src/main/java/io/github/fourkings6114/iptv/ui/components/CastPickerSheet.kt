package io.github.fourkings6114.iptv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.cast.CastController
import io.github.fourkings6114.iptv.cast.CastProtocol
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.StreamSource
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CastPickerSheet(
    castController: CastController,
    channel: Channel,
    source: StreamSource,
    liveTitle: String?,
    onDismiss: () -> Unit,
) {
    val palette = LocalOledPalette.current
    val lang = LocalAppLanguage.current
    val context = LocalContext.current
    val castState by castController.state.collectAsState()

    DisposableEffect(Unit) {
        castController.startDiscovery()
        onDispose { castController.stopDiscovery() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.bgElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(AppIcons.Cast, null, tint = palette.accent, modifier = Modifier.size(22.dp))
                    Column {
                        Text(
                            text = tr("ارسال به تلویزیون (Cast)", "Cast to TV"),
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.textPrimary,
                        )
                        Text(
                            text = "Chromecast · Google TV · DLNA / Smart TV",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                        )
                    }
                }
                IconButton(
                    onClick = { castController.startDiscovery() },
                    enabled = !castState.scanning,
                ) {
                    if (castState.scanning) {
                        CircularProgressIndicator(strokeWidth = 2.dp, color = palette.accent, modifier = Modifier.size(18.dp))
                    } else {
                        Icon(Icons.Filled.Refresh, null, tint = palette.accent)
                    }
                }
            }

            // Target channel badge
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.card)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChannelLogo(channel.cleanName, channel.logoUrl, size = 34.dp, cornerRadius = 8.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = channel.cleanName,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = liveTitle?.takeIf { it.isNotBlank() } ?: source.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Active Cast Remote Bar
            castState.connectedDevice?.let { active ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.accent.copy(alpha = 0.14f))
                        .border(1.dp, palette.accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = active.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.accent,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = castState.activeTitle ?: active.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconButton(
                                onClick = { castController.togglePlayPause() },
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(palette.accent),
                            ) {
                                Icon(
                                    imageVector = if (castState.isPlaying) AppIcons.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = null,
                                    tint = Color(0xFF04101B),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            OutlinedButton(
                                onClick = { castController.disconnect() },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text(tr("قطع", "Stop"), color = palette.rose)
                            }
                        }
                    }
                }
            }

            val statusMsg = if (lang == AppLanguage.FA) castState.statusFa else castState.statusEn
            if (!statusMsg.isNullOrBlank()) {
                Text(statusMsg, style = MaterialTheme.typography.labelMedium, color = palette.emerald)
            }

            // Discovered Devices
            if (castState.devices.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.card)
                        .border(0.7.dp, palette.stroke, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (castState.scanning) {
                                tr("در حال جست‌وجوی تلویزیون‌ها در شبکه Wi-Fi...", "Scanning Wi-Fi for Chromecast & Smart TVs...")
                            } else {
                                tr("دستگاهی روی Wi-Fi پیدا نشد", "No Chromecast or DLNA TV found on Wi-Fi")
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                        )
                        Text(
                            text = tr(
                                "مطمئن شوید گوشی و تلویزیون به یک Wi-Fi متصل‌اند (VPN خاموش). همچنین می‌توانید از دکمه پایین برای ارسال با VLC / Web Video Caster / BubbleUPnP استفاده کنید.",
                                "Make sure phone & TV share the same Wi-Fi network. You can also hand off below to Web Video Caster / BubbleUPnP / VLC.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    castState.devices.forEach { dev ->
                        val connected = castState.connectedDevice?.id == dev.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(13.dp))
                                .background(if (connected) palette.accent.copy(alpha = 0.16f) else palette.card)
                                .border(
                                    if (connected) 1.dp else 0.6.dp,
                                    if (connected) palette.accent else palette.stroke,
                                    RoundedCornerShape(13.dp),
                                )
                                .clickable {
                                    castController.castToDevice(dev, channel, source, liveTitle)
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (dev.protocol == CastProtocol.CHROMECAST) AppIcons.Cast else AppIcons.Tv,
                                contentDescription = null,
                                tint = if (connected) palette.accent else palette.textSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(dev.name, style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                                Text(dev.subtitle, style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                            }
                            Text(
                                text = if (dev.protocol == CastProtocol.CHROMECAST) "CAST" else "DLNA",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accent,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }

            if (source.headers().isNotEmpty() || source.sensitiveHeaders.isNotEmpty()) {
                val sensitiveHeadersStayLocal = source.sensitiveHeaders.isNotEmpty()
                Text(
                    text = if (sensitiveHeadersStayLocal) {
                        tr(
                            "برای حفظ امنیت، Cookie و Authorization فقط در پلیر داخلی و برای همان سرور استفاده می‌شوند و به اپ‌های بیرونی فرستاده نمی‌شوند.",
                            "For safety, Cookie and Authorization are used only by the built-in player for that server and are never sent to external apps.",
                        )
                    } else {
                        tr(
                            "توجه: برخی شبکه‌های دارای هدر اختصاصی (#EXTVLCOPT) روی Chromecast معمولی نیاز به Web Video Caster یا VLC دارند.",
                            "Note: Some streams with extra playback settings may work better via Web Video Caster or VLC.",
                        )
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.gold,
                )
            }

            Button(
                onClick = {
                    castController.openInExternalCastApp(context, channel, source)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.cardHighlight,
                    contentColor = palette.textPrimary,
                ),
            ) {
                Icon(AppIcons.External, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(tr("ارسال با اپ بیرونی (VLC / Web Video Caster / BubbleUPnP)", "Open in External Cast App (VLC / WVC)"))
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
