package io.github.fourkings6114.iptv.data

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-JVM builder for IPTV Catch-up / Timeshift archive URLs declared via standard M3U
 * `#EXTINF` attributes (`catchup`, `catchup-source`, `catchup-days`, `tvg-rec`).
 */
object CatchupUrlHelper {
    private val ALLOWED_SCHEMES = setOf("http://", "https://")

    fun isProgrammeCatchupAvailable(
        channel: Channel,
        programme: EpgProgramme,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!channel.hasCatchup) return false
        if (programme.startMs >= nowMs - 60_000L) return false
        val days = channel.catchupDays.coerceAtLeast(1)
        val oldestMs = nowMs - days * 86_400_000L
        return programme.stopMs >= oldestMs
    }

    fun buildCatchupUrl(
        channel: Channel,
        liveUrl: String,
        programme: EpgProgramme,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        if (!channel.hasCatchup) return null
        val cleanLive = liveUrl.trim()
        if (ALLOWED_SCHEMES.none { cleanLive.startsWith(it, ignoreCase = true) }) return null

        val startSec = (programme.startMs / 1_000L).coerceAtLeast(0L)
        val endSec = (programme.stopMs / 1_000L).coerceAtLeast(startSec + 60L)
        val durationSec = (endSec - startSec).coerceAtLeast(60L)
        val nowSec = (nowMs / 1_000L).coerceAtLeast(startSec)
        val offsetSec = (nowSec - startSec).coerceAtLeast(0L)

        val mode = channel.catchupMode.trim().lowercase(Locale.US)
        val template = channel.catchupSource.trim()

        val rawResult = when {
            template.isNotEmpty() && (mode == "default" || mode.isEmpty()) -> {
                if (ALLOWED_SCHEMES.any { template.startsWith(it, ignoreCase = true) }) {
                    expandTemplate(template, startSec, endSec, durationSec, nowSec, offsetSec)
                } else {
                    appendQuery(cleanLive, expandTemplate(template, startSec, endSec, durationSec, nowSec, offsetSec))
                }
            }
            mode == "append" && template.isNotEmpty() -> {
                appendQuery(cleanLive, expandTemplate(template, startSec, endSec, durationSec, nowSec, offsetSec))
            }
            mode == "flussonic" || mode == "flussonic-hls" || mode == "fs" -> {
                buildFlussonicUrl(cleanLive, startSec, durationSec)
            }
            mode == "shift" || (mode.isEmpty() && template.isEmpty()) -> {
                appendQuery(cleanLive, "utc=$startSec&lutc=$nowSec")
            }
            template.isNotEmpty() -> {
                val expanded = expandTemplate(template, startSec, endSec, durationSec, nowSec, offsetSec)
                if (ALLOWED_SCHEMES.any { expanded.startsWith(it, ignoreCase = true) }) expanded
                else appendQuery(cleanLive, expanded)
            }
            else -> appendQuery(cleanLive, "utc=$startSec&lutc=$nowSec")
        }

        return rawResult.takeIf { url ->
            ALLOWED_SCHEMES.any { url.startsWith(it, ignoreCase = true) }
        }
    }

    private fun buildFlussonicUrl(liveUrl: String, startSec: Long, durationSec: Long): String {
        val base = liveUrl.substringBefore('?')
        val query = liveUrl.substringAfter('?', "")
        val replaced = when {
            base.endsWith("/index.m3u8", ignoreCase = true) ->
                base.dropLast("/index.m3u8".length) + "/archive-$startSec-$durationSec.m3u8"
            base.endsWith("/video.m3u8", ignoreCase = true) ->
                base.dropLast("/video.m3u8".length) + "/archive-$startSec-$durationSec.m3u8"
            base.endsWith("/mpegts", ignoreCase = true) ->
                base.dropLast("/mpegts".length) + "/timeshift_abs-$startSec.ts"
            else -> base.trimEnd('/') + "/archive-$startSec-$durationSec.m3u8"
        }
        return if (query.isNotEmpty()) "$replaced?$query" else replaced
    }

    private fun appendQuery(baseUrl: String, extra: String): String {
        val cleaned = extra.trimStart('?', '&')
        if (cleaned.isEmpty()) return baseUrl
        val sep = if ('?' in baseUrl) '&' else '?'
        return "$baseUrl$sep$cleaned"
    }

    private fun expandTemplate(
        template: String,
        startSec: Long,
        endSec: Long,
        durationSec: Long,
        nowSec: Long,
        offsetSec: Long,
    ): String {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = startSec * 1_000L
        }
        val yyyy = "%04d".format(Locale.US, cal.get(Calendar.YEAR))
        val mm = "%02d".format(Locale.US, cal.get(Calendar.MONTH) + 1)
        val dd = "%02d".format(Locale.US, cal.get(Calendar.DAY_OF_MONTH))
        val hh = "%02d".format(Locale.US, cal.get(Calendar.HOUR_OF_DAY))
        val min = "%02d".format(Locale.US, cal.get(Calendar.MINUTE))
        val ss = "%02d".format(Locale.US, cal.get(Calendar.SECOND))

        return template
            .replace("\${start}", startSec.toString())
            .replace("{start}", startSec.toString())
            .replace("\${utc}", startSec.toString())
            .replace("{utc}", startSec.toString())
            .replace("\${end}", endSec.toString())
            .replace("{end}", endSec.toString())
            .replace("\${utcend}", endSec.toString())
            .replace("{utcend}", endSec.toString())
            .replace("\${timestamp}", nowSec.toString())
            .replace("\${lutc}", nowSec.toString())
            .replace("{lutc}", nowSec.toString())
            .replace("\${duration}", durationSec.toString())
            .replace("{duration}", durationSec.toString())
            .replace("\${offset}", offsetSec.toString())
            .replace("{offset}", offsetSec.toString())
            .replace("\${Y}", yyyy)
            .replace("\${m}", mm)
            .replace("\${d}", dd)
            .replace("\${H}", hh)
            .replace("\${M}", min)
            .replace("\${S}", ss)
    }
}
