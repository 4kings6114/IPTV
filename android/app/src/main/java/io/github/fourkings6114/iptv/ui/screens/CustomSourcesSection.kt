package io.github.fourkings6114.iptv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.CustomSource
import io.github.fourkings6114.iptv.data.CustomSourceStore
import io.github.fourkings6114.iptv.ui.components.AppIcons
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

/**
 * Modular settings card + dialog allowing users to register their own M3U playlists
 * (remote HTTPS/HTTP URL or local `.m3u` / `.m3u8` file) with optional XMLTV EPG URL.
 */
@Composable
fun CustomSourcesSection(
    sources: List<CustomSource>,
    activePackId: String,
    onAddUrlSource: (name: String, m3uUrl: String, xmltvUrl: String) -> Unit,
    onImportLocalFile: () -> Unit,
    onOpenSource: (CustomSource) -> Unit,
    onDeleteSource: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOledPalette.current
    var showAddDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(palette.card)
            .border(0.8.dp, palette.stroke, RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        Text(
            text = tr("منابع دلخواه M3U / XMLTV (کاربر)", "Custom M3U / XMLTV Sources"),
            style = MaterialTheme.typography.titleMedium,
            color = palette.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = tr(
                "لینک پلی‌لیست M3U دلخواه خود (تا ${CustomSourceStore.MAX_SOURCES} منبع) یا فایل محلی .m3u/.m3u8 اضافه کنید. منابع لینکی در بکاپ JSON (نسخه ۵) هم ذخیره می‌شوند.",
                "Add up to ${CustomSourceStore.MAX_SOURCES} personal M3U playlists (URL or local .m3u/.m3u8 file) with optional XMLTV guide. Remote URLs are included in JSON backups (v5).",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = palette.textMuted,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { showAddDialog = true },
                enabled = sources.size < CustomSourceStore.MAX_SOURCES,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.bg,
                ),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(AppIcons.FolderPlus, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr("افزودن لینک", "Add URL"))
            }
            OutlinedButton(
                onClick = onImportLocalFile,
                enabled = sources.size < CustomSourceStore.MAX_SOURCES,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(AppIcons.Download, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr("فایل محلی M3U", "Local M3U"), color = palette.textPrimary)
            }
        }
        if (sources.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            sources.forEach { src ->
                val isActive = activePackId == src.packId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isActive) palette.accent.copy(alpha = 0.14f) else palette.cardHighlight)
                        .border(
                            0.8.dp,
                            if (isActive) palette.accent else palette.stroke,
                            RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = src.name,
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                append(if (src.isLocal) tr("فایل محلی", "Local file") else "URL")
                                if (src.channelCount > 0) append(" · ${src.channelCount} ${tr("شبکه", "ch")}")
                                if (src.xmltvUrl.isNotBlank()) append(" · XMLTV")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                    TextButton(onClick = { onOpenSource(src) }) {
                        Text(
                            if (isActive) tr("فعال", "Active") else tr("باز کردن", "Open"),
                            color = if (isActive) palette.emerald else palette.accent,
                        )
                    }
                    IconButton(onClick = { onDeleteSource(src.id) }) {
                        Icon(
                            AppIcons.Trash,
                            contentDescription = tr("حذف منبع", "Delete source"),
                            tint = palette.textMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var m3uUrl by remember { mutableStateOf("") }
        var xmltvUrl by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = palette.card,
            title = {
                Text(
                    tr("افزودن منبع M3U / XMLTV", "Add Custom M3U / XMLTV"),
                    color = palette.textPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(48); error = null },
                        label = { Text(tr("نام دلخواه (مثلاً خانگی)", "Display Name")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = m3uUrl,
                        onValueChange = { m3uUrl = it.take(2_048); error = null },
                        label = { Text(tr("آدرس M3U / M3U8 (https://...)", "M3U / M3U8 URL (https://...)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = xmltvUrl,
                        onValueChange = { xmltvUrl = it.take(2_048); error = null },
                        label = { Text(tr("آدرس XMLTV اختیاری (.xml یا .xml.gz)", "Optional XMLTV URL (.xml / .xml.gz)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    error?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = palette.rose)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanName = name.trim()
                        val cleanM3u = m3uUrl.trim()
                        val cleanEpg = xmltvUrl.trim()
                        when {
                            cleanName.isEmpty() -> error = "نام منبع را وارد کنید / Enter a name"
                            !CustomSourceStore.isSafeRemoteSourceUrl(cleanM3u) ->
                                error = "آدرس M3U باید http/https عمومی معتبر باشد / Invalid http(s) M3U URL"
                            cleanEpg.isNotEmpty() && !CustomSourceStore.isSafeRemoteSourceUrl(cleanEpg) ->
                                error = "آدرس XMLTV معتبر نیست / Invalid http(s) XMLTV URL"
                            else -> {
                                onAddUrlSource(cleanName, cleanM3u, cleanEpg)
                                showAddDialog = false
                            }
                        }
                    },
                ) {
                    Text(tr("ذخیره و همگام‌سازی", "Save & Sync"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text(tr("انصراف", "Cancel"))
                }
            },
        )
    }
}
