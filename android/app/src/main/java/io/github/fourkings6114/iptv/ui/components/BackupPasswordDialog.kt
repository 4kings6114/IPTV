package io.github.fourkings6114.iptv.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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

/**
 * Password prompt for encrypted backup export/import. When [allowEmpty] is true the
 * confirm button also accepts a blank password (export without encryption).
 */
@Composable
fun BackupPasswordDialog(
    title: String,
    subtitle: String,
    confirmLabel: String,
    allowEmpty: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val palette = LocalOledPalette.current
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.bgElevated,
        title = { Text(title, color = palette.textPrimary, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                Text(subtitle, color = palette.textSecondary, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it.take(128) },
                    label = {
                        Text(
                            if (allowEmpty) {
                                tr("پسورد بکاپ (خالی = بدون رمزنگاری)", "Backup password (empty = no encryption)")
                            } else {
                                tr("پسورد بکاپ", "Backup password")
                            },
                        )
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = allowEmpty || password.isNotBlank(),
                onClick = { onConfirm(password.trim()) },
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("انصراف", "Cancel"), color = palette.textMuted)
            }
        },
    )
}
