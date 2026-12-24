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
    /** Validated stream credentials, populated only when this attempt keeps the source origin. */
    val sensitiveHeaders: Map<String, String> = emptyMap(),
    /** Authorized HTTP(S) origin; the network interceptor strips scoped headers after redirects. */
    val headerOrigin: String? = null,
) {
    fun headersForRequest(): Map<String, String> {
        val candidates = LinkedHashMap<String, String>(5).apply {
            put("User-Agent", userAgent)
            if (referer.isNotBlank()) put("Referer", referer)
            if (origin.isNotBlank()) put("Origin", origin)
            putAll(sensitiveHeaders)
        }
        return StreamHeaderPolicy.headersForRequest(candidates, headerOrigin, url)
    }

    override fun toString(): String =
        "PlaybackAttempt(headerNames=${headersForRequest().keys.sorted()}, tagEn=$tagEn)"
}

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
        val safeSourceHeaders = source.headers()
        val safeSensitiveHeaders = StreamHeaderPolicy.sanitizeSensitiveHeaders(source.sensitiveHeaders)
        val sourceOrigin = StreamHeaderPolicy.originOf(source.url)

        fun add(
            url: String,
            ua: String,
            ref: String,
            org: String,
            fa: String,
            en: String,
            trustedTargetReferrer: Boolean = false,
        ) {
            val targetOrigin = StreamHeaderPolicy.originOf(url)
            val safeHeaderCandidates = LinkedHashMap<String, String>(3).apply {
                put("User-Agent", ua)
                if (ref.isNotBlank()) put("Referer", ref)
                if (org.isNotBlank()) put("Origin", org)
            }
            val referrerScope = if (trustedTargetReferrer) targetOrigin else sourceOrigin
            val scoped = LinkedHashMap(
                StreamHeaderPolicy.headersForRequest(safeHeaderCandidates, referrerScope, url)
            )
            val scopedSensitive = if (targetOrigin != null && targetOrigin == sourceOrigin) {
                safeSensitiveHeaders
            } else {
                emptyMap()
            }
            scoped.putAll(scopedSensitive)
            val safeUa = scoped["User-Agent"] ?: UA_DESKTOP_CHROME
            val safeRef = scoped["Referer"].orEmpty()
            val safeOrg = scoped["Origin"].orEmpty()
            val headerScope = targetOrigin?.takeIf {
                scoped.keys.any { name -> name != "User-Agent" }
            }
            val secretKeyPart = scopedSensitive.entries.sortedBy { it.key }
                .joinToString(";") { "${it.key}=${it.value}" }
            val key = "$url|$safeUa|$safeRef|$safeOrg|$secretKeyPart"
            if (seen.add(key)) {
                out.add(
                    PlaybackAttempt(
                        url = url,
                        userAgent = safeUa,
                        referer = safeRef,
                        origin = safeOrg,
                        tagFa = fa,
                        tagEn = en,
                        sensitiveHeaders = scopedSensitive,
                        headerOrigin = headerScope,
                    )
                )
            }
        }

        val hasExplicitUa = safeSourceHeaders.containsKey("User-Agent")
        val primaryUa = safeSourceHeaders["User-Agent"] ?: UA_DESKTOP_CHROME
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
                trustedTargetReferrer = true,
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
     * Keep technical response details for failover and diagnostics, but show viewers a calm,
     * plain-language message rather than protocol names or raw status codes.
     */
    fun diagnose(codeName: String, httpStatusCode: Int?, isPlutoOrFast: Boolean): HttpErrorDiagnosis =
        when (httpStatusCode) {
            400 -> HttpErrorDiagnosis(
                statusCode = 400,
                codeName = codeName,
                messageFa = if (isPlutoOrFast) {
                    "این شبکه فعلاً در دسترس نیست. ممکن است لینک یا محدودهٔ پخش تغییر کرده باشد؛ لینک جایگزین را امتحان کنید."
                } else {
                    "سرور فعلاً این لینک را نپذیرفت. می‌توانید لینک جایگزین را امتحان کنید."
                },
                messageEn = if (isPlutoOrFast) {
                    "This channel is not available right now. Its link or regional availability may have changed; try another link."
                } else {
                    "The source did not accept this link. Try another link."
                },
                likelyGeoBlocked = isPlutoOrFast,
            )
            401, 403 -> HttpErrorDiagnosis(
                statusCode = httpStatusCode,
                codeName = codeName,
                messageFa = "این لینک فعلاً اجازهٔ پخش نمی‌دهد. می‌توانید لینک جایگزین را امتحان کنید.",
                messageEn = "This link is not available for playback right now. Try another link.",
                likelyGeoBlocked = true,
                retryWithAlternateUa = true,
            )
            404, 410 -> HttpErrorDiagnosis(
                statusCode = httpStatusCode,
                codeName = codeName,
                messageFa = if (isPlutoOrFast) {
                    "این شبکه فعلاً در دسترس نیست یا لینک آن تغییر کرده است. لینک جایگزین را امتحان کنید."
                } else {
                    "این لینک فعلاً در دسترس نیست یا منقضی شده است. لینک جایگزین را امتحان کنید."
                },
                messageEn = if (isPlutoOrFast) {
                    "This channel is not available right now or its link has changed. Try another link."
                } else {
                    "This link is not available right now or has expired. Try another link."
                },
                likelyGeoBlocked = isPlutoOrFast,
            )
            429 -> HttpErrorDiagnosis(
                statusCode = 429,
                codeName = codeName,
                messageFa = "سرور موقتاً مشغول است. چند لحظه بعد دوباره تلاش کنید.",
                messageEn = "The source is temporarily busy. Please try again in a moment.",
            )
            451 -> HttpErrorDiagnosis(
                statusCode = 451,
                codeName = codeName,
                messageFa = "این شبکه در منطقهٔ فعلی در دسترس نیست. می‌توانید لینک دیگری را امتحان کنید.",
                messageEn = "This channel is not available in the current region. Try another link.",
                likelyGeoBlocked = true,
            )
            in 500..599 -> HttpErrorDiagnosis(
                statusCode = httpStatusCode,
                codeName = codeName,
                messageFa = "سرور پخش موقتاً پاسخ نمی‌دهد. کمی بعد دوباره تلاش کنید یا لینک جایگزین را انتخاب کنید.",
                messageEn = "The streaming source is temporarily unavailable. Retry shortly or choose another link.",
            )
            else -> HttpErrorDiagnosis(
                statusCode = httpStatusCode,
                codeName = codeName,
                messageFa = "پخش این لینک انجام نشد. دوباره تلاش کنید یا یک لینک جایگزین انتخاب کنید.",
                messageEn = "This link could not be played. Retry or choose another link.",
            )
        }

    fun isSafeExternalStreamUrl(rawUrl: String?): Boolean {
        val clean = rawUrl?.trim().orEmpty()
        if (clean.isEmpty() || clean.length > 4096 || clean.any { it == '\r' || it == '\n' || it == '\u0000' }) {
            return false
        }
        if (!PlaybackProtocolSupport.supportsExternalPlayerHandoff(clean)) return false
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
