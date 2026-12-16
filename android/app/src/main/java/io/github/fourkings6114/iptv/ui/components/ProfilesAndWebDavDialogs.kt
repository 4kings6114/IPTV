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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.data.UserProfile
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

private val PROFILE_COLORS = listOf(
    0xFF38BDF8L,
    0xFF10B981L,
    0xFFF59E0BL,
    0xFFF43F5EL,
    0xFFA855F7L,
    0xFF6366F1L,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilePickerDialog(
    profiles: List<UserProfile>,
    activeProfileId: String,
    onSelect: (UserProfile) -> Unit,
    onCreate: (name: String, colorHex: Long, isKids: Boolean, defaultPackId: String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalOledPalette.current
    var showNew by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newColor by remember { mutableLongStateOf(PROFILE_COLORS[1]) }
    var newKids by remember { mutableStateOf(false) }
    var newPack by remember { mutableStateOf("full") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.bgElevated,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(AppIcons.User, null, tint = palette.accent, modifier = Modifier.size(20.dp))
                Text(tr("پروفایل‌های کاربری", "User Profiles"), color = palette.textPrimary)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr(
                        "هر پروفایل علاقه‌مندی‌ها، شبکه‌های پین‌شده، بستهٔ پیش‌فرض و حالت کودک مستقل دارد.",
                        "Each profile keeps its own favorites, pinned channels, default pack & Kids Mode.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                )
                profiles.forEach { p ->
                    val isActive = p.id == activeProfileId
                    val pColor = Color(p.colorHex)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isActive) pColor.copy(alpha = 0.16f) else palette.card)
                            .border(
                                if (isActive) 1.dp else 0.6.dp,
                                if (isActive) pColor else palette.stroke,
                                RoundedCornerShape(12.dp),
                            )
                            .clickable { onSelect(p); onDismiss() }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(pColor.copy(alpha = 0.25f))
                                .border(1.dp, pColor, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                p.name.take(1).uppercase(),
                                color = pColor,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.name, color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
                            Text(
                                buildString {
                                    append(p.defaultPackId)
                                    if (p.isKids) append(" · Kids")
                                    if (isActive) append(" · ✓")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                            )
                        }
                        if (p.id != UserProfile.DEFAULT_ID && !isActive) {
                            IconButton(onClick = { onDelete(p.id) }, modifier = Modifier.size(28.dp)) {
                                Icon(AppIcons.Trash, null, tint = palette.rose, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                if (showNew) {
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(32) },
                        label = { Text(tr("نام پروفایل (مثلاً کودک / ورزش)", "Profile name (e.g. Kids / Sports)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PROFILE_COLORS.forEach { hex ->
                            val c = Color(hex)
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .border(
                                        if (newColor == hex) 2.5.dp else 0.dp,
                                        Color.White,
                                        CircleShape,
                                    )
                                    .clickable { newColor = hex }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("حالت کودک (Kids Mode)", "Kids Mode"), color = palette.textPrimary)
                        Switch(checked = newKids, onCheckedChange = { newKids = it })
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("full" to "ALL", "persian-hd" to "FA·HD", "fa-en" to "FA+EN", "sports-hd" to "Sport").forEach { (id, lbl) ->
                            FilterChip(
                                selected = newPack == id,
                                onClick = { newPack = id },
                                label = { Text(lbl) },
                            )
                        }
                    }
                    Button(
                        onClick = {
                            if (newName.trim().isNotEmpty()) {
                                onCreate(newName.trim(), newColor, newKids, newPack)
                                newName = ""
                                newKids = false
                                showNew = false
                            }
                        },
                        enabled = newName.trim().isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color(0xFF04101B)),
                    ) {
                        Text(tr("ذخیره پروفایل", "Create Profile"), fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedButton(
                        onClick = { showNew = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(tr("+ ساخت پروفایل جدید", "+ New Profile"), color = palette.accent)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("بستن", "Close"), color = palette.textPrimary)
            }
        },
    )
}

@Composable
fun WebDavSyncDialog(
    initialUrl: String,
    initialUser: String,
    initialPass: String,
    isBusy: Boolean,
    onSave: (url: String, user: String, pass: String) -> Unit,
    onUpload: (url: String, user: String, pass: String, backupPassphrase: String) -> Unit,
    onDownload: (url: String, user: String, pass: String, backupPassphrase: String) -> Unit,
    onClearCredentials: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalOledPalette.current
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var user by remember(initialUser) { mutableStateOf(initialUser) }
    var pass by remember(initialPass) { mutableStateOf(initialPass) }
    var backupPassphrase by remember { mutableStateOf("") }
    var backupPassphraseConfirmation by remember { mutableStateOf("") }
    val validHttps = url.trim().startsWith("https://", ignoreCase = true)
    val backupPassphraseConfirmed = backupPassphrase == backupPassphraseConfirmation

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.bgElevated,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(AppIcons.CloudSync, null, tint = palette.accent, modifier = Modifier.size(20.dp))
                Text(tr("همگام‌سازی بکاپ WebDAV", "WebDAV Backup Sync"), color = palette.textPrimary)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr(
                        "همگام‌سازی فقط با HTTPS. دادهٔ بکاپ پیش از آپلود با AES-256-GCM رمزگذاری می‌شود؛ گذرواژه را جداگانه وارد کنید و برای بازیابی روی دستگاه دیگر به خاطر بسپارید.",
                        "HTTPS-only sync. Backups are encrypted with AES-256-GCM before upload. Enter a separate backup password and keep it for restores on other devices.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("https://cloud.example/remote.php/dav/files/me/") },
                    singleLine = true,
                    isError = url.isNotBlank() && !validHttps,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = { Text(tr("نام کاربری", "Username")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text(tr("رمز اپلیکیشن (App Password)", "App Password")) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = backupPassphrase,
                    onValueChange = { backupPassphrase = it.take(256) },
                    label = { Text(tr("گذرواژهٔ رمزگذاری بکاپ (حداقل ۸ نویسه)", "Backup encryption password (8+ characters)")) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = backupPassphraseConfirmation,
                    onValueChange = { backupPassphraseConfirmation = it.take(256) },
                    label = { Text(tr("تکرار گذرواژهٔ بکاپ", "Confirm backup password")) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (backupPassphrase.isNotEmpty() && !backupPassphraseConfirmed) {
                    Text(tr("گذرواژه‌های بکاپ یکسان نیستند.", "Backup passwords do not match."), color = palette.rose, style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onSave(url.trim(), user.trim(), pass); onUpload(url.trim(), user.trim(), pass, backupPassphrase) },
                        enabled = validHttps && !isBusy && backupPassphrase.length >= 8 && backupPassphraseConfirmed,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color(0xFF04101B)),
                    ) {
                        Text(tr("آپلود بکاپ", "Upload"), fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onSave(url.trim(), user.trim(), pass); onDownload(url.trim(), user.trim(), pass, backupPassphrase) },
                        enabled = validHttps && !isBusy &&
                            (backupPassphrase.isEmpty() || (backupPassphrase.length >= 8 && backupPassphraseConfirmed)),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(tr("بازیابی", "Restore"), color = palette.textPrimary)
                    }
                }
                if (initialUrl.isNotBlank() || initialPass.isNotBlank()) {
                    TextButton(onClick = {
                        url = ""; user = ""; pass = ""
                        onClearCredentials()
                    }) {
                        Text(tr("حذف اطلاعات ذخیره‌شده", "Clear saved credentials"), color = palette.rose)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (validHttps || url.isBlank()) onSave(url.trim(), user.trim(), pass)
                onDismiss()
            }) {
                Text(tr("ذخیره و بستن", "Save & Close"), color = palette.textPrimary)
            }
        },
    )
}
