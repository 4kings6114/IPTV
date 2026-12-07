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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette

/**
 * Touch + Android TV D-Pad friendly 4-digit OLED PIN pad for Parental Control.
 */
@Composable
fun PinLockDialog(
    title: String,
    subtitle: String? = null,
    confirmMode: Boolean = false,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onSubmitPin: (String) -> Boolean,
) {
    val palette = LocalOledPalette.current
    var digits by remember { mutableStateOf("") }
    var firstPin by remember { mutableStateOf<String?>(null) }
    var localError by remember(errorMessage) { mutableStateOf(errorMessage) }

    val mismatchFa = "کد PIN دوم مطابقت ندارد"
    val mismatchEn = "PINs do not match"
    val wrongFa = "کد PIN اشتباه است"
    val wrongEn = "Incorrect PIN"
    val confirmFa = "کد ۴ رقمی را دوباره وارد کنید"
    val confirmEn = "Re-enter 4-digit PIN to confirm"
    val activeMismatch = tr(mismatchFa, mismatchEn)
    val activeWrong = tr(wrongFa, wrongEn)
    val activeConfirm = tr(confirmFa, confirmEn)

    fun appendDigit(d: String) {
        if (digits.length >= 4) return
        localError = null
        val next = digits + d
        digits = next
        if (next.length == 4) {
            if (confirmMode && firstPin == null) {
                firstPin = next
                digits = ""
            } else if (confirmMode && firstPin != next) {
                firstPin = null
                digits = ""
                localError = activeMismatch
            } else {
                val ok = onSubmitPin(next)
                if (!ok) {
                    digits = ""
                    localError = activeWrong
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.bgElevated,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(AppIcons.ShieldLock, null, tint = palette.gold, modifier = Modifier.size(22.dp))
                Text(title, color = palette.textPrimary, style = MaterialTheme.typography.titleLarge)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val hint = if (confirmMode && firstPin != null) activeConfirm else subtitle
                if (!hint.isNullOrBlank()) {
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                }

                // 4 PIN dots
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    for (i in 0 until 4) {
                        val filled = i < digits.length
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(if (filled) palette.accent else Color.Transparent)
                                .border(1.5.dp, if (filled) palette.accent else palette.strokeStrong, CircleShape),
                        )
                    }
                }

                if (!localError.isNullOrBlank()) {
                    Text(localError!!, style = MaterialTheme.typography.labelSmall, color = palette.rose)
                } else {
                    Spacer(Modifier.height(4.dp))
                }

                // Numeric keypad (3×4 grid)
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("C", "0", "⌫"),
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rows.forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { key ->
                                Box(
                                    modifier = Modifier
                                        .size(width = 72.dp, height = 46.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(palette.card)
                                        .border(0.8.dp, palette.stroke, RoundedCornerShape(12.dp))
                                        .clickable {
                                            when (key) {
                                                "C" -> {
                                                    digits = ""
                                                    localError = null
                                                }
                                                "⌫" -> {
                                                    if (digits.isNotEmpty()) digits = digits.dropLast(1)
                                                }
                                                else -> appendDigit(key)
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = key,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (key in listOf("C", "⌫")) palette.textSecondary else palette.textPrimary,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("انصراف", "Cancel"), color = palette.textMuted)
            }
        },
    )
}
