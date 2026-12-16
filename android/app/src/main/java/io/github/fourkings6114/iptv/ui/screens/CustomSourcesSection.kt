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
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
 * Settings card for M3U/XMLTV, Xtream Codes and Stalker/MAG sources.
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
    onAddXtreamSource: (name: String, serverUrl: String, username: String, password: String) -> Unit = { _, _, _, _ -> },
    onAddStalkerSource: (name: String, serverUrl: String, macAddress: String) -> Unit = { _, _, _ -> },
) {
    val palette = LocalOledPalette.current
    var showAddDialog by remember { mutableStateOf(false) }
    var showXtreamDialog by remember { mutableStateOf(false) }
    var showStalkerDialog by remember { mutableStateOf(false) }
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
                "تا ${CustomSourceStore.MAX_SOURCES} منبع M3U، Xtream یا Stalker اضافه کنید. نام کاربری، رمز و MAC در Android Keystore رمزگذاری می‌شوند. بکاپ‌های جدید رمزگذاری‌شده‌اند؛ فایل M3U محلی منتقل نمی‌شود. برای اطلاعات ورود، HTTPS را ترجیح دهید.",
                "Add up to ${CustomSourceStore.MAX_SOURCES} M3U, Xtream or Stalker sources. Provider credentials and MAC addresses are encrypted with Android Keystore. New backups are encrypted; local M3U files are not included. Prefer HTTPS for provider access.",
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
        Spacer(Modifier.height(7.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { showXtreamDialog = true },
                enabled = sources.size < CustomSourceStore.MAX_SOURCES,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) { Text("Xtream Codes", color = palette.textPrimary) }
            OutlinedButton(
                onClick = { showStalkerDialog = true },
                enabled = sources.size < CustomSourceStore.MAX_SOURCES,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) { Text("Stalker / MAG", color = palette.textPrimary) }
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
                                append(
                                    when {
                                        src.isLocal -> tr("فایل محلی", "Local file")
                                        src.type == io.github.fourkings6114.iptv.data.CustomSourceType.XTREAM -> "Xtream Codes"
                                        src.type == io.github.fourkings6114.iptv.data.CustomSourceType.STALKER -> "Stalker / MAG"
                                        else -> "M3U URL"
                                    }
                                )
                                if (src.channelCount > 0) append(" · ${src.channelCount} ${tr("مورد", "items")}")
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
        var xmltvUrl by remember { mutableStateOf("") }
        var acknowledgedHttpFingerprint by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        val httpUrlFingerprint = listOf(m3uUrl.trim(), xmltvUrl.trim())
            .filter { it.startsWith("http://", ignoreCase = true) }
            .joinToString("|")
        val hasHttpUrl = httpUrlFingerprint.isNotBlank()
        val httpAcknowledged = !hasHttpUrl || acknowledgedHttpFingerprint == httpUrlFingerprint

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
                        label = { Text(tr("آدرس M3U / M3U8 (http:// یا https://...)", "M3U / M3U8 URL (http:// or https://...)")) },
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
                            !CustomSourceStore.isSafeRemoteSourceUrl(cleanM3u) ->
                                error = "آدرس فهرست پخش معتبر نیست / Enter a valid playlist URL"
                            cleanEpg.isNotEmpty() && !CustomSourceStore.isSafeRemoteSourceUrl(cleanEpg) ->
                                error = "آدرس XMLTV معتبر نیست / Enter a valid XMLTV URL"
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

    if (showXtreamDialog) {
        var name by remember { mutableStateOf("") }
        var serverUrl by remember { mutableStateOf("") }
        var username by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var acknowledgedHttpUrl by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        val cleanUrl = serverUrl.trim().trimEnd('/')
        val isHttp = cleanUrl.startsWith("http://", ignoreCase = true)
        val httpAcknowledged = !isHttp || acknowledgedHttpUrl == cleanUrl
        val nameRequiredMessage = tr("نام منبع را وارد کنید", "Enter a source name")
        val invalidServerUrlMessage = tr("آدرس پایهٔ سرور معتبر نیست", "Enter a valid server base URL")
        val credentialsRequiredMessage = tr("نام کاربری و رمز لازم است", "Username and password are required")
        AlertDialog(
            onDismissRequest = { showXtreamDialog = false },
            containerColor = palette.card,
            title = { Text(tr("افزودن Xtream Codes", "Add Xtream Codes"), color = palette.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr(
                            "اتصال مستقیم به API برای Live، فیلم، سریال و XMLTV. نام کاربری و رمز در Android Keystore ذخیره می‌شوند.",
                            "Connect to the API for live TV, movies, series and XMLTV. Username and password are stored in Android Keystore.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    OutlinedTextField(name, { name = it.take(48); error = null }, label = { Text(tr("نام منبع", "Source name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(serverUrl, { serverUrl = it.take(2_048); error = null }, label = { Text(tr("آدرس پایهٔ سرور", "Server base URL")) }, placeholder = { Text("https://provider.example:8080") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(username, { username = it.take(512); error = null }, label = { Text(tr("نام کاربری", "Username")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(password, { password = it.take(512); error = null }, label = { Text(tr("رمز عبور", "Password")) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    if (isHttp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = httpAcknowledged, onCheckedChange = { acknowledgedHttpUrl = if (it) cleanUrl else null })
                            Text(tr("HTTP رمزنگاری ندارد و اطلاعات ورود آشکار می‌شوند.", "HTTP is unencrypted and exposes your login credentials."), style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                        }
                    }
                    error?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = palette.rose) }
                }
            },
            confirmButton = {
                Button(
                    enabled = httpAcknowledged,
                    onClick = {
                        when {
                            name.trim().isEmpty() -> error = nameRequiredMessage
                            !CustomSourceStore.isSafeProviderEndpoint(cleanUrl) -> error = invalidServerUrlMessage
                            username.isBlank() || password.isBlank() -> error = credentialsRequiredMessage
                            else -> {
                                onAddXtreamSource(name.trim(), cleanUrl, username.trim(), password)
                                showXtreamDialog = false
                            }
                        }
                    },
                ) { Text(tr("ذخیره و دریافت فهرست", "Save & Fetch Library")) }
            },
            dismissButton = { TextButton(onClick = { showXtreamDialog = false }) { Text(tr("انصراف", "Cancel")) } },
        )
    }

    if (showStalkerDialog) {
        var name by remember { mutableStateOf("") }
        var serverUrl by remember { mutableStateOf("") }
        var macAddress by remember { mutableStateOf("") }
        var acknowledgedHttpUrl by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        val cleanUrl = serverUrl.trim().trimEnd('/')
        val isHttp = cleanUrl.startsWith("http://", ignoreCase = true)
        val httpAcknowledged = !isHttp || acknowledgedHttpUrl == cleanUrl
        val nameRequiredMessage = tr("نام منبع را وارد کنید", "Enter a source name")
        val invalidPortalUrlMessage = tr("آدرس پورتال معتبر نیست", "Enter a valid portal URL")
        val invalidMacAddressMessage = tr("قالب MAC معتبر نیست", "Enter a valid MAC address")
        AlertDialog(
            onDismissRequest = { showStalkerDialog = false },
            containerColor = palette.card,
            title = { Text(tr("افزودن پورتال Stalker / MAG", "Add Stalker / MAG Portal"), color = palette.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr(
                            "آدرس پورتال یا مسیر load.php را وارد کنید. MAC به‌صورت امن روی دستگاه ذخیره می‌شود.",
                            "Enter the portal base URL or its load.php path. The MAC address is stored securely on this device.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                    )
                    OutlinedTextField(name, { name = it.take(48); error = null }, label = { Text(tr("نام منبع", "Source name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(serverUrl, { serverUrl = it.take(2_048); error = null }, label = { Text(tr("آدرس پورتال", "Portal URL")) }, placeholder = { Text("https://portal.example/stalker_portal") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(macAddress, { macAddress = it.take(32).uppercase(); error = null }, label = { Text("MAC (00:1A:79:XX:XX:XX)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (isHttp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = httpAcknowledged, onCheckedChange = { acknowledgedHttpUrl = if (it) cleanUrl else null })
                            Text(tr("HTTP رمزنگاری ندارد؛ از HTTPS در صورت امکان استفاده کنید.", "HTTP is unencrypted; use HTTPS where possible."), style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                        }
                    }
                    error?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = palette.rose) }
                }
            },
            confirmButton = {
                Button(
                    enabled = httpAcknowledged,
                    onClick = {
                        when {
                            name.trim().isEmpty() -> error = nameRequiredMessage
                            !CustomSourceStore.isSafeProviderEndpoint(cleanUrl) -> error = invalidPortalUrlMessage
                            !macAddress.trim().matches(Regex("^(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")) -> error = invalidMacAddressMessage
                            else -> {
                                onAddStalkerSource(name.trim(), cleanUrl, macAddress.trim())
                                showStalkerDialog = false
                            }
                        }
                    },
                ) { Text(tr("ذخیره و اتصال", "Save & Connect")) }
            },
            dismissButton = { TextButton(onClick = { showStalkerDialog = false }) { Text(tr("انصراف", "Cancel")) } },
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

        AlertDialog(
            onDismissRequest = { editingSource = null },
            containerColor = palette.card,
            title = {
                Text(
                    tr("تغییر نام منبع", "Rename Source"),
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
                    if (src.type == io.github.fourkings6114.iptv.data.CustomSourceType.M3U) {
                        OutlinedTextField(
                            value = xmltvUrl,
                            onValueChange = { xmltvUrl = it.take(2_048); error = null },
                            label = { Text(tr("آدرس XMLTV اختیاری (.xml / .xml.gz)", "Optional XMLTV URL (.xml / .xml.gz)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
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
