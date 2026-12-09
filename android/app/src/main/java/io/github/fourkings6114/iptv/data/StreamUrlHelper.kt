package io.github.fourkings6114.iptv.data

import java.util.UUID

/**
 * Pure-JVM stream URL normalization, Pluto TV / FAST session fallback generator,
 * alternate User-Agent list, and human-readable HTTP error diagnosis.
 */
data class PlaybackAttempt(
    val url: String,
    val userAgent: String,
    val referer: String,
    val origin: String,
    val tagFa: String,
    val tagEn: String,
)

data class HttpErrorDiagnosis(
    val statusCode: Int?,
    val codeName: String,
    val messageFa: String,
    val messageEn: String,
    val likelyGeoBlocked: Boolean = false,
    val retryWithAlternateUa: Boolean = false,
)

object StreamUrlHelper {
    const val UA_DESKTOP_CHROME =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val UA_VLC = "VLC/3.0.21 LibVLC/3.0.21"
    const val UA_MOBILE_CHROME =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val PLUTO_CHANNEL_RE = Regex(
        """^https?://[^/\s]*pluto\.tv/[^?#\s]*/channel/([0-9a-fA-F]{24})(?:/|\?|$)"""
    )
    private val PLACEHOLDER_PARAM_RE = Regex(
        """([?&])(deviceId|advertisingId|rdid)=(channel|unknown|null|)(?=&|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val HAS_SID_RE = Regex("""[?&]sid=[^&]+""", RegexOption.IGNORE_CASE)
    private val HAS_JWT_RE = Regex("""[?&]jwt=eyJ""", RegexOption.IGNORE_CASE)

    /**
     * Extract the 24-hex Pluto TV channel ID if [url] points to a pluto.tv playout/stitcher host.
     */
    fun extractPlutoChannelId(url: String): String? =
        PLUTO_CHANNEL_RE.find(url.trim())?.groupValues?.getOrNull(1)?.lowercase()

    /**
     * Replace static placeholder parameters (e.g. `deviceId=channel`) on Pluto TV stitcher URLs
     * with valid UUIDv4 values and append a fresh `sid=<uuid>` when missing.
     */
    fun normalizeUrl(rawUrl: String, uuidProvider: () -> String = { UUID.randomUUID().toString() }): String {
        val url = rawUrl.trim()
        val channelId = extractPlutoChannelId(url) ?: return url
        if (!url.contains("stitch", ignoreCase = true) || HAS_JWT_RE.containsMatchIn(url)) {
            return url
        }
        val deviceUuid = uuidProvider()
        val sidUuid = uuidProvider()
        var out = PLACEHOLDER_PARAM_RE.replace(url) { m ->
            "${m.groupValues[1]}${m.groupValues[2]}=$deviceUuid"
        }
        if (out.contains("channel_id=channel", ignoreCase = true)) {
            out = out.replace("channel_id=channel", "channel_id=$channelId", ignoreCase = true)
        }
        if (!HAS_SID_RE.containsMatchIn(out)) {
            val sep = if ('?' in out) '&' else '?'
            out = "$out${sep}sid=$sidUuid"
        }
        return out
    }

    /**
     * Build ordered playback attempts for a single [StreamSource]:
     * 1. Normalized primary URL (for expired `ipv4.pluto.tv/...jwt=...` from older profiles, prefers fresh `jmp2.uk/plu-<id>.m3u8` first).
     * 2. For Pluto TV stitcher channels: adds fresh-boot `https://jmp2.uk/plu-<id>.m3u8` and web stitcher fallback.
     * 3. For non-custom-UA sources: appends alternate `VLC` and `Mobile Chrome` User-Agent retries for HTTP 401/403 CDNs.
     */
    fun buildAttempts(
        source: StreamSource,
        uuidProvider: () -> String = { UUID.randomUUID().toString() },
    ): List<PlaybackAttempt> {
        val out = ArrayList<PlaybackAttempt>(5)
        val seen = HashSet<String>()
        fun add(url: String, ua: String, ref: String, org: String, fa: String, en: String) {
            val key = "$url|$ua|$ref|$org"
            if (seen.add(key)) {
                out.add(PlaybackAttempt(url, ua, ref, org, fa, en))
            }
        }

        val hasExplicitUa = source.userAgent.isNotBlank()
        val primaryUa = source.userAgent.ifBlank { UA_DESKTOP_CHROME }
        val plutoId = extractPlutoChannelId(source.url)
        val isExpiredPlutoJwt = plutoId != null && HAS_JWT_RE.containsMatchIn(source.url)

        if (isExpiredPlutoJwt && plutoId != null) {
            // Older profile-*.m3u entries could hold 24h IP-bound JWT URLs; try live redirector first.
            add(
                url = "https://jmp2.uk/plu-$plutoId.m3u8",
                ua = primaryUa,
                ref = "",
                org = "",
                fa = "تازه\u200cسازی سشن Pluto TV...",
                en = "Refreshing Pluto TV session...",
            )
        }

        val normalized = normalizeUrl(source.url, uuidProvider)
        add(
            url = normalized,
            ua = primaryUa,
            ref = source.referer,
            org = source.origin,
            fa = source.label,
            en = source.label,
        )

        if (plutoId != null) {
            add(
                url = "https://jmp2.uk/plu-$plutoId.m3u8",
                ua = UA_VLC,
                ref = "",
                org = "",
                fa = "تلاش با سرور جایگزین Pluto TV...",
                en = "Trying alternate Pluto TV gateway...",
            )
            val dId = uuidProvider()
            val sId = uuidProvider()
            val webStitcher =
                "https://service-stitcher.clusters.pluto.tv/stitch/hls/channel/$plutoId/master.m3u8" +
                    "?appName=web&appVersion=unknown&clientTime=0&deviceDNT=0" +
                    "&deviceId=$dId&deviceMake=Chrome&deviceModel=web&deviceType=web" +
                    "&deviceVersion=unknown&includeExtendedEvents=false&serverSideAds=false&sid=$sId"
            add(
                url = webStitcher,
                ua = UA_DESKTOP_CHROME,
                ref = "https://pluto.tv/",
                org = "https://pluto.tv",
                fa = "تلاش با سشن جدید Pluto Web...",
                en = "Trying fresh Pluto Web session...",
            )
        } else if (!hasExplicitUa) {
            // Some IPTV CDNs reject Chrome User-Agent with HTTP 403 but allow VLC/LibVLC.
            add(
                url = normalized,
                ua = UA_VLC,
                ref = source.referer,
                org = source.origin,
                fa = "تلاش مجدد با شناسه VLC...",
                en = "Retrying with VLC User-Agent...",
            )
        }
        return out
    }

    /**
     * Build a clear, RTL-safe (LRI/PDI isolated) diagnosis for an ExoPlayer error & optional HTTP code.
     */
    fun diagnose(codeName: String, httpStatusCode: Int?, isPlutoOrFast: Boolean): HttpErrorDiagnosis {
        val ltrTag = if (httpStatusCode != null) {
            "\u2066HTTP $httpStatusCode\u2069"
        } else {
            "\u2066$codeName\u2069"
        }
        return when (httpStatusCode) {
            400 -> HttpErrorDiagnosis(
                statusCode = 400,
                codeName = codeName,
                messageFa = if (isPlutoOrFast) {
                    "سرور Pluto TV درخواست را رد کرد ($ltrTag) — احتمالاً محدودیت جغرافیایی منطقه (Geo-block) یا تغییر سشن است. با VPN منطقه شبکه یا VLC تست کنید."
                } else {
                    "درخواست نامعتبر از سمت سرور ($ltrTag). می‌توانید لینک جایگزین یا VLC/MX را امتحان کنید."
                },
                messageEn = if (isPlutoOrFast) {
                    "Pluto TV rejected the request ($ltrTag) — usually geo-restricted for your current IP or expired session. Try VPN or VLC/MX."
                } else {
                    "Server rejected the stream request ($ltrTag). Try another mirror or VLC/MX."
                },
                likelyGeoBlocked = isPlutoOrFast,
            )
            401, 403 -> HttpErrorDiagnosis(
                statusCode = httpStatusCode,
                codeName = codeName,
                messageFa = "دسترسی به استریم مسدود است ($ltrTag) — احتمالاً محدودیت جغرافیایی (Geo-block / نیاز به VPN) یا توکن منقضی‌شده است.",
                messageEn = "Stream access forbidden ($ltrTag) — likely geo-blocked (try VPN) or restricted token.",
                likelyGeoBlocked = true,
                retryWithAlternateUa = true,
            )
            404, 410 -> HttpErrorDiagnosis(
                statusCode = httpStatusCode,
                codeName = codeName,
                messageFa = if (isPlutoOrFast) {
                    "استریم در دسترس نیست ($ltrTag) — شبکه در کشور فعلی شما ارائه نمی‌شود (Geo-block) یا لینک تغییر کرده است."
                } else {
                    "استریم موقتاً آفلاین یا منقضی شده است ($ltrTag). لینک جایگزین را بررسی کنید."
                },
                messageEn = if (isPlutoOrFast) {
                    "Stream unavailable ($ltrTag) — channel is either unavailable in your region or moved."
                } else {
                    "Stream temporarily offline or expired ($ltrTag). Try another mirror."
                },
                likelyGeoBlocked = isPlutoOrFast,
            )
            429 -> HttpErrorDiagnosis(
                statusCode = 429,
                codeName = codeName,
                messageFa = "محدودیت تعداد درخواست سرور ($ltrTag). چند ثانیه صبر کرده و دوباره تلاش کنید.",
                messageEn = "Rate limited by stream server ($ltrTag). Wait a moment and retry.",
            )
            451 -> HttpErrorDiagnosis(
                statusCode = 451,
                codeName = codeName,
                messageFa = "محدودیت جغرافیایی / قانونی ($ltrTag) — برای پخش این شبکه باید از VPN کشور مربوطه استفاده کنید.",
                messageEn = "Unavailable for legal/regional reasons ($ltrTag) — geo-blocked for your IP.",
                likelyGeoBlocked = true,
            )
            in 500..599 -> HttpErrorDiagnosis(
                statusCode = httpStatusCode,
                codeName = codeName,
                messageFa = "خطای موقت سرور پخش‌کننده ($ltrTag). کمی بعد دوباره تلاش کنید یا لینک جایگزین بزنید.",
                messageEn = "Temporary upstream server error ($ltrTag). Retry shortly or pick another mirror.",
            )
            else -> HttpErrorDiagnosis(
                statusCode = httpStatusCode,
                codeName = codeName,
                messageFa = "خطا در پخش استریم ($ltrTag). می‌توانید دوباره تلاش کنید، لینک جایگزین بزنید یا با VLC/MX باز کنید.",
                messageEn = "Playback error ($ltrTag). Retry, ping another mirror, or open in VLC/MX.",
            )
        }
    }

    fun isSafeExternalStreamUrl(rawUrl: String?): Boolean {
        val clean = rawUrl?.trim().orEmpty()
        if (clean.isEmpty() || clean.length > 4096 || clean.any { it == '\r' || it == '\n' || it == '\u0000' }) {
            return false
        }
        val low = clean.lowercase()
        if (!low.startsWith("https://") && !low.startsWith("http://") && !low.startsWith("rtsp://")) {
            return false
        }
        val uri = runCatching { java.net.URI(clean) }.getOrNull() ?: return false
        return !uri.host.isNullOrBlank()
    }

    fun isFastServiceUrl(url: String): Boolean {
        val low = url.lowercase()
        return "pluto.tv" in low ||
            "jmp2.uk/plu-" in low ||
            "jmp2.uk/stvp-" in low ||
            "jmp2.uk/rok-" in low ||
            "samsungcloud.tv" in low ||
            "amagi.tv" in low ||
            "plex.tv" in low ||
            "xumo" in low
    }
}
