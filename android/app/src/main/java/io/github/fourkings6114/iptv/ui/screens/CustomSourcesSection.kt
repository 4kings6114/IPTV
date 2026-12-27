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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.CleartextCredentialPolicy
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
    onRenameSource: (sourceId: String, newName: String, xmltvUrl: String) -> Unit = { _, _, _ -> },
    onAddXtreamSource: (name: String, server: String, username: String, password: String, xmltvUrl: String) -> Unit =
        { _, _, _, _, _ -> },
    onOpenVodSource: (CustomSource) -> Unit = {},
) {
    val palette = LocalOledPalette.current
    var showAddDialog by remember { mutableStateOf(false) }
    var editingSource by remember { mutableStateOf<CustomSource?>(null) }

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
                "تا ${CustomSourceStore.MAX_SOURCES} منبع M3U اضافه کنید. بکاپ JSON متن ساده است؛ URLهای دارای الگوهای شناخته‌شدهٔ credential حذف می‌شوند، اما این فیلتر کامل نیست. HTTP رمزگذاری ندارد و فایل‌های M3U محلی در بکاپ منتقل نمی‌شوند.",
                "Add up to ${CustomSourceStore.MAX_SOURCES} M3U sources. JSON backups are plaintext; recognizable credential patterns are omitted, but the filter is not exhaustive. HTTP is unencrypted and local M3U files are not included.",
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
                                append(if (src.isLocal) tr("فایل محلی", "Local file") else if (src.isXtream) "Xtream" else "URL")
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
                    if (src.isXtream) {
                        TextButton(onClick = { onOpenVodSource(src) }) {
                            Text(tr("فیلم و سریال", "Movies & Series"), color = palette.accent)
                        }
                    }
                    IconButton(onClick = { editingSource = src }) {
                        Icon(
                            Icons.Filled.Edit,
                            contentDescription = tr("تغییر نام منبع", "Rename source"),
                            tint = palette.accent,
                            modifier = Modifier.size(18.dp),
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
        var xtreamMode by remember { mutableStateOf(false) }
        var xtreamServer by remember { mutableStateOf("") }
        var xtreamUsername by remember { mutableStateOf("") }
        var xtreamPassword by remember { mutableStateOf("") }
        var xmltvUrl by remember { mutableStateOf("") }
        var acknowledgedHttpFingerprint by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        val httpUrlFingerprint = (if (xtreamMode) listOf(xtreamServer.trim(), xmltvUrl.trim()) else listOf(m3uUrl.trim(), xmltvUrl.trim()))
            .filter { it.startsWith("http://", ignoreCase = true) }
            .joinToString("|")
        val hasHttpUrl = httpUrlFingerprint.isNotBlank()
        val httpAcknowledged = !hasHttpUrl || acknowledgedHttpFingerprint == httpUrlFingerprint
        val dialogUrls = if (xtreamMode) {
            listOf(xtreamServer.trim(), xmltvUrl.trim())
        } else {
            listOf(m3uUrl.trim(), xmltvUrl.trim())
        }
        val strongCredentialWarning = dialogUrls.any { CleartextCredentialPolicy.needsStrongCleartextWarning(it) }
        val httpsCredentialInfo = dialogUrls.any {
            !CleartextCredentialPolicy.isCleartext(it) && CleartextCredentialPolicy.hasEmbeddedCredentials(it)
        }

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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { xtreamMode = false; error = null },
                            enabled = xtreamMode,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(tr("لیست M3U", "M3U Playlist"))
                        }
                        OutlinedButton(
                            onClick = { xtreamMode = true; error = null },
                            enabled = !xtreamMode,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(tr("ورود Xtream", "Xtream Login"))
                        }
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(48); error = null },
                        label = { Text(tr("نام دلخواه (مثلاً خانگی)", "Display Name")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (xtreamMode) {
                        OutlinedTextField(
                            value = xtreamServer,
                            onValueChange = { xtreamServer = it.take(2_048); error = null },
                            label = { Text(tr("آدرس سرور Xtream (http:// یا https://...)", "Xtream server URL (http:// or https://...)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = xtreamUsername,
                            onValueChange = { xtreamUsername = it.take(128); error = null },
                            label = { Text(tr("نام کاربری Xtream", "Xtream username")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = xtreamPassword,
                            onValueChange = { xtreamPassword = it.take(256); error = null },
                            label = { Text(tr("پسورد Xtream (فقط روی دستگاه ذخیره می‌شود)", "Xtream password (stored only on this device)")) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        OutlinedTextField(
                            value = m3uUrl,
                            onValueChange = { m3uUrl = it.take(2_048); error = null },
                            label = { Text(tr("آدرس M3U / M3U8 (http:// یا https://...)", "M3U / M3U8 URL (http:// or https://...)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        value = xmltvUrl,
                        onValueChange = { xmltvUrl = it.take(2_048); error = null },
                        label = { Text(tr("آدرس XMLTV اختیاری (.xml یا .xml.gz)", "Optional XMLTV URL (.xml / .xml.gz)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (hasHttpUrl) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = httpAcknowledged,
                                onCheckedChange = { checked ->
                                    acknowledgedHttpFingerprint = if (checked) httpUrlFingerprint else null
                                },
                            )
                            Text(
                                tr(
                                    "HTTP رمزگذاری ندارد؛ شبکه می‌تواند فهرست و اطلاعات ورود را ببیند. با این منبع مشخص ادامه می‌دهم.",
                                    "HTTP is unencrypted; the network can see the playlist and credentials. I accept this specific source.",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                            )
                        }
                    }
                    if (strongCredentialWarning) {
                        Text(
                            tr(
                                "⚠️ این آدرس HTTP شامل اطلاعات ورود (نام کاربری/رمز/توکن) است و روی شبکه به‌صورت متن ساده ارسال می‌شود؛ هر کسی روی مسیر شبکه می‌تواند آن را بخواند.",
                                "⚠️ This HTTP URL embeds credentials (username/password/token) sent in plain text; anyone on the network path can read them.",
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.rose,
                        )
                    }
                    if (httpsCredentialInfo) {
                        Text(
                            tr(
                                "این آدرس HTTPS شامل اطلاعات ورود است؛ روی شبکه رمزگذاری می‌شود اما در خودِ آدرس باقی می‌ماند — از اشتراک‌گذاری آن خودداری کنید.",
                                "This HTTPS URL embeds credentials; encrypted in transit but still present in the URL itself — avoid sharing it.",
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.gold,
                        )
                    }
                    error?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = palette.rose)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = httpAcknowledged,
                    onClick = {
                        val cleanName = name.trim()
                        val cleanM3u = m3uUrl.trim()
                        val cleanEpg = xmltvUrl.trim()
                        when {
                            cleanName.isEmpty() -> error = "نام منبع را وارد کنید / Enter a name"
                            !xtreamMode && !CustomSourceStore.isSafeRemoteSourceUrl(cleanM3u) ->
                                error = "آدرس فهرست پخش معتبر نیست / Enter a valid playlist URL"
                            xtreamMode && !CustomSourceStore.isSafeRemoteSourceUrl(xtreamServer.trim()) ->
                                error = "آدرس سرور Xtream معتبر نیست / Enter a valid Xtream server URL"
                            xtreamMode && xtreamUsername.trim().isEmpty() ->
                                error = "نام کاربری Xtream را وارد کنید / Enter the Xtream username"
                            xtreamMode && xtreamPassword.isBlank() ->
                                error = "پسورد Xtream را وارد کنید / Enter the Xtream password"
                            cleanEpg.isNotEmpty() && !CustomSourceStore.isSafeRemoteSourceUrl(cleanEpg) ->
                                error = "آدرس XMLTV معتبر نیست / Enter a valid XMLTV URL"
                            else -> {
                                if (xtreamMode) {
                                    onAddXtreamSource(
                                        cleanName, xtreamServer.trim(), xtreamUsername.trim(), xtreamPassword, cleanEpg,
                                    )
                                } else {
                                    onAddUrlSource(cleanName, cleanM3u, cleanEpg)
                                }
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

    editingSource?.let { src ->
        var name by remember(src.id) { mutableStateOf(src.name) }
        var xmltvUrl by remember(src.id) { mutableStateOf(src.xmltvUrl) }
        var acknowledgedHttpFingerprint by remember(src.id) { mutableStateOf<String?>(null) }
        var error by remember(src.id) { mutableStateOf<String?>(null) }
        val httpUrlFingerprint = listOf(src.m3uUrl.trim(), xmltvUrl.trim())
            .filter { it.startsWith("http://", ignoreCase = true) }
            .joinToString("|")
        val hasHttpUrl = httpUrlFingerprint.isNotBlank()
        val httpAcknowledged = !hasHttpUrl || acknowledgedHttpFingerprint == httpUrlFingerprint
        val dialogUrls = listOf(src.m3uUrl.trim(), xmltvUrl.trim())
        val strongCredentialWarning = dialogUrls.any { CleartextCredentialPolicy.needsStrongCleartextWarning(it) }
        val httpsCredentialInfo = dialogUrls.any {
            !CleartextCredentialPolicy.isCleartext(it) && CleartextCredentialPolicy.hasEmbeddedCredentials(it)
        }

        AlertDialog(
            onDismissRequest = { editingSource = null },
            containerColor = palette.card,
            title = {
                Text(
                    tr("تغییر نام پلی‌لیست", "Rename Playlist"),
                    color = palette.textPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(48); error = null },
                        label = { Text(tr("نام دلخواه پلی‌لیست", "Custom Playlist Name")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = xmltvUrl,
                        onValueChange = { xmltvUrl = it.take(2_048); error = null },
                        label = { Text(tr("آدرس XMLTV اختیاری (.xml / .xml.gz)", "Optional XMLTV URL (.xml / .xml.gz)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (hasHttpUrl) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = httpAcknowledged,
                                onCheckedChange = { checked ->
                                    acknowledgedHttpFingerprint = if (checked) httpUrlFingerprint else null
                                },
                            )
                            Text(
                                tr(
                                    "HTTP رمزگذاری ندارد؛ شبکه می‌تواند فهرست و اطلاعات ورود را ببیند. با این منبع مشخص ادامه می‌دهم.",
                                    "HTTP is unencrypted; the network can see the playlist and credentials. I accept this specific source.",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                            )
                        }
                    }
                    if (strongCredentialWarning) {
                        Text(
                            tr(
                                "⚠️ این آدرس HTTP شامل اطلاعات ورود (نام کاربری/رمز/توکن) است و روی شبکه به‌صورت متن ساده ارسال می‌شود؛ هر کسی روی مسیر شبکه می‌تواند آن را بخواند.",
                                "⚠️ This HTTP URL embeds credentials (username/password/token) sent in plain text; anyone on the network path can read them.",
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.rose,
                        )
                    }
                    if (httpsCredentialInfo) {
                        Text(
                            tr(
                                "این آدرس HTTPS شامل اطلاعات ورود است؛ روی شبکه رمزگذاری می‌شود اما در خودِ آدرس باقی می‌ماند — از اشتراک‌گذاری آن خودداری کنید.",
                                "This HTTPS URL embeds credentials; encrypted in transit but still present in the URL itself — avoid sharing it.",
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.gold,
                        )
                    }
                    error?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = palette.rose)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = httpAcknowledged,
                    onClick = {
                        val cleanName = name.trim()
                        val cleanEpg = xmltvUrl.trim()
                        when {
                            cleanName.isEmpty() -> error = "نام پلی‌لیست را وارد کنید / Enter a playlist name"
                            cleanEpg.isNotEmpty() && !CustomSourceStore.isSafeRemoteSourceUrl(cleanEpg) ->
                                error = "آدرس XMLTV معتبر نیست / Enter a valid XMLTV URL"
                            else -> {
                                onRenameSource(src.id, cleanName, cleanEpg)
                                editingSource = null
                            }
                        }
                    },
                ) {
                    Text(tr("ذخیره", "Save"))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingSource = null }) {
                    Text(tr("انصراف", "Cancel"))
                }
            },
        )
    }
}

/**
 * Dialog shown right after the user picks a local `.m3u` / `.m3u8` file so they can enter
 * a custom display name (instead of being forced to keep the raw filename) and an optional XMLTV URL.
 */
@Composable
fun LocalM3uNameDialog(
    fileName: String,
    suggestedName: String,
    channelCountHint: Int,
    onDismiss: () -> Unit,
    onConfirm: (customName: String, xmltvUrl: String) -> Unit,
) {
    val palette = LocalOledPalette.current
    var name by remember(fileName, suggestedName) { mutableStateOf(suggestedName.take(48)) }
    var xmltvUrl by remember(fileName) { mutableStateOf("") }
    var acknowledgedHttpFingerprint by remember(fileName) { mutableStateOf<String?>(null) }
    var error by remember(fileName) { mutableStateOf<String?>(null) }
    val httpUrlFingerprint = xmltvUrl.trim().takeIf { it.startsWith("http://", ignoreCase = true) }.orEmpty()
    val hasHttpUrl = httpUrlFingerprint.isNotBlank()
    val httpAcknowledged = !hasHttpUrl || acknowledgedHttpFingerprint == httpUrlFingerprint

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        title = {
            Text(
                text = tr("نام‌گذاری فایل محلی M3U", "Name Local M3U File"),
                color = palette.textPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.emerald.copy(alpha = 0.12f))
                        .border(0.7.dp, palette.emerald.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (channelCountHint > 0) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "$channelCountHint ${tr("شبکه", "ch")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.emerald,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(48); error = null },
                    label = { Text(tr("نام دلخواه پلی‌لیست *", "Custom Playlist Name *")) },
                    placeholder = { Text(tr("مثلاً: فوتبال و فیلم خانه", "e.g. Home Sports")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = xmltvUrl,
                    onValueChange = { xmltvUrl = it.take(2_048); error = null },
                    label = { Text(tr("لینک XMLTV اختیاری (.xml / .xml.gz)", "Optional XMLTV URL (.xml / .xml.gz)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hasHttpUrl) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = httpAcknowledged,
                            onCheckedChange = { checked ->
                                acknowledgedHttpFingerprint = if (checked) httpUrlFingerprint else null
                            },
                        )
                        Text(
                            tr(
                                "HTTP رمزگذاری ندارد؛ ادامه می‌دهم.",
                                "HTTP is unencrypted; continue anyway.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                    }
                }
                error?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = palette.rose)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = httpAcknowledged,
                onClick = {
                    val cleanName = name.trim()
                    val cleanEpg = xmltvUrl.trim()
                    when {
                        cleanName.isEmpty() -> error = "لطفاً یک نام وارد کنید / Please enter a name"
                        cleanEpg.isNotEmpty() && !CustomSourceStore.isSafeRemoteSourceUrl(cleanEpg) ->
                            error = "آدرس XMLTV معتبر نیست / Enter a valid XMLTV URL"
                        else -> onConfirm(cleanName, cleanEpg)
                    }
                },
            ) {
                Text(tr("ذخیره منبع", "Save Source"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("انصراف", "Cancel"))
            }
        },
    )
}
