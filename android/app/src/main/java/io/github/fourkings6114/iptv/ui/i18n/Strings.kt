package io.github.fourkings6114.iptv.ui.i18n

import androidx.compose.runtime.Composable
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.ui.theme.LocalAppLanguage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Composable
fun tr(fa: String, en: String): String =
    if (LocalAppLanguage.current == AppLanguage.FA) fa else en

fun trLang(lang: AppLanguage, fa: String, en: String): String =
    if (lang == AppLanguage.FA) fa else en

object Formatters {
    private val clockFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm", Locale.US)
    }
    private val dayClockFa = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("EEE HH:mm", Locale("fa", "IR"))
    }
    private val dayClockEn = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("EEE HH:mm", Locale.US)
    }

    fun formatClock(epochMs: Long): String {
        val fmt = clockFmt.get()!!
        val tz = TimeZone.getDefault()
        if (fmt.timeZone.id != tz.id) fmt.timeZone = tz
        return fmt.format(Date(epochMs))
    }

    fun formatDayClock(epochMs: Long, lang: AppLanguage): String {
        val fmt = (if (lang == AppLanguage.FA) dayClockFa else dayClockEn).get()!!
        val tz = TimeZone.getDefault()
        if (fmt.timeZone.id != tz.id) fmt.timeZone = tz
        return fmt.format(Date(epochMs))
    }

    fun formatRelativeAge(epochMs: Long, lang: AppLanguage): String {
        if (epochMs <= 0L) return trLang(lang, "همگام‌سازی نشده", "Not synced yet")
        val diffSec = ((System.currentTimeMillis() - epochMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60 -> trLang(lang, "هم‌اکنون", "Just now")
            diffSec < 3_600 -> {
                val m = diffSec / 60
                trLang(lang, "$m دقیقه پیش", "${m}m ago")
            }
            diffSec < 86_400 -> {
                val h = diffSec / 3_600
                trLang(lang, "$h ساعت پیش", "${h}h ago")
            }
            else -> {
                val d = diffSec / 86_400
                trLang(lang, "$d روز پیش", "${d}d ago")
            }
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(Locale.US, "%.1f MB", mb)
        else String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }

    fun formatBitrate(bps: Int): String {
        if (bps <= 0) return ""
        val mbps = bps / 1_000_000.0
        return if (mbps >= 1.0) String.format(Locale.US, "%.1f Mbps", mbps)
        else "${bps / 1_000} kbps"
    }

    fun formatCount(n: Int): String = String.format(Locale.US, "%,d", n)

    fun shortIsoUtc(iso: String): String {
        if (iso.length < 16) return iso
        return iso.substring(0, 16).replace('T', ' ') + " UTC"
    }
}

/** Display-only translation; selection and persistence must keep canonical group keys. */
@Composable
fun groupTitle(group: String): String =
    io.github.fourkings6114.iptv.data.GroupNames.display(group, LocalAppLanguage.current)
