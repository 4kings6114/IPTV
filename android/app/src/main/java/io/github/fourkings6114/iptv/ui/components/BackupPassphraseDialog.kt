package io.github.fourkings6114.iptv.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

@Composable
fun BackupPassphraseDialog(
    confirmPassphrase: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalOledPalette.current
    var passphrase by remember(confirmPassphrase) { mutableStateOf("") }
    var confirmation by remember(confirmPassphrase) { mutableStateOf("") }
    val valid = passphrase.length >= 8 && (!confirmPassphrase || passphrase == confirmation)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        title = {
            Text(
                if (confirmPassphrase) tr("رمزگذاری نسخهٔ پشتیبان", "Encrypt backup")
                else tr("رمز نسخهٔ پشتیبان", "Backup password"),
                color = palette.textPrimary,
            )
        },
        text = {
            Column {
                Text(
                    if (confirmPassphrase) {
                        tr(
                            "این گذرواژه را در مکانی امن نگه دارید؛ برای بازیابی روی هر دستگاه لازم است و قابل بازیابی نیست.",
                            "Keep this password somewhere safe. It is required to restore this backup on any device and cannot be recovered.",
                        )
                    } else {
                        tr("گذرواژهٔ استفاده‌شده هنگام ساخت نسخهٔ پشتیبان را وارد کنید.", "Enter the password used when this backup was created.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it.take(256) },
                    label = { Text(tr("گذرواژه (حداقل ۸ نویسه)", "Password (8+ characters)")) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (confirmPassphrase) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = confirmation,
                        onValueChange = { confirmation = it.take(256) },
                        label = { Text(tr("تکرار گذرواژه", "Confirm password")) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (passphrase.isNotEmpty() && passphrase.length < 8) {
                    Spacer(Modifier.height(6.dp))
                    Text(tr("گذرواژه باید دست‌کم ۸ نویسه باشد.", "Use at least 8 characters."), color = palette.rose, style = MaterialTheme.typography.bodySmall)
                } else if (confirmPassphrase && confirmation.isNotEmpty() && passphrase != confirmation) {
                    Spacer(Modifier.height(6.dp))
                    Text(tr("گذرواژه‌ها یکسان نیستند.", "Passwords do not match."), color = palette.rose, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onConfirm(passphrase) }) {
                Text(tr("ادامه", "Continue"), color = if (valid) palette.accent else palette.textMuted)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("انصراف", "Cancel"), color = palette.textMuted) }
        },
    )
}
