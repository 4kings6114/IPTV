package io.github.fourkings6114.iptv.dvr

import java.net.URI

data class HlsVariant(
    val url: String,
    val bandwidth: Long,
    val resolution: String = "",
    val audioGroupId: String? = null,
    val hasExternalAudio: Boolean = false,
)

data class HlsKeyInfo(
    val method: String,
    val uri: String? = null,
    val ivHex: String? = null,
)

data class HlsSegment(
    val url: String,
    val durationSec: Double,
    val sequence: Long,
    val key: HlsKeyInfo? = null,
    val initMapUrl: String? = null,
)

data class HlsMediaPlaylist(
    val targetDurationSec: Double,
    val mediaSequence: Long,
    val endList: Boolean,
    val segments: List<HlsSegment>,
)

/**
 * Pure-JVM RFC 8216 HLS master & media playlist parser used by [StreamRecorderService].
 */
object HlsPlaylistParser {
    private val ATTR_RE = Regex("""([A-Z0-9-]+)=("([^"]*)"|([^,\s]*))""")

    fun isMasterPlaylist(text: String): Boolean =
        text.contains("#EXT-X-STREAM-INF", ignoreCase = true)

    fun parseMasterVariants(text: String, baseUrl: String): List<HlsVariant> {
        val externalAudioGroups = text.lineSequence()
            .mapNotNull { raw ->
                val line = raw.trim()
                if (!line.startsWith("#EXT-X-MEDIA:", ignoreCase = true)) return@mapNotNull null
                val attrs = parseAttrs(line.substringAfter(':'))
                attrs["GROUP-ID"]?.takeIf {
                    attrs["TYPE"].equals("AUDIO", ignoreCase = true) && !attrs["URI"].isNullOrBlank()
                }
            }
            .toSet()
        val variants = ArrayList<HlsVariant>()
        var pendingAttrs: Map<String, String>? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                pendingAttrs = parseAttrs(line.substringAfter(':'))
            } else if (!line.startsWith("#") && pendingAttrs != null) {
                val attrs = pendingAttrs!!
                val audioGroup = attrs["AUDIO"]
                variants.add(
                    HlsVariant(
                        url = resolveUrl(baseUrl, line),
                        bandwidth = attrs["AVERAGE-BANDWIDTH"]?.toLongOrNull()
                            ?: attrs["BANDWIDTH"]?.toLongOrNull()
                            ?: 0L,
                        resolution = attrs["RESOLUTION"].orEmpty(),
                        audioGroupId = audioGroup,
                        hasExternalAudio = audioGroup != null && audioGroup in externalAudioGroups,
                    )
                )
                pendingAttrs = null
            }
        }
        return variants.sortedByDescending { it.bandwidth }
    }

    /**
     * Picks a muxed-audio variant when one is available and keeps recording traffic modest while
     * the player may be fetching the same channel. If no variant fits the cap, use the lowest
     * known bitrate rather than unexpectedly choosing the most expensive rendition.
     */
    fun pickRecordingVariant(variants: List<HlsVariant>, maxPreferredBandwidth: Long = 4_500_000L): HlsVariant? {
        if (variants.isEmpty()) return null
        val muxedAudioVariants = variants.filterNot { it.hasExternalAudio }
        val candidates = (muxedAudioVariants.ifEmpty { variants })
            .filter { it.bandwidth > 0L }
            .ifEmpty { muxedAudioVariants.ifEmpty { variants } }
        return candidates
            .filter { it.bandwidth in 1..maxPreferredBandwidth }
            .maxByOrNull { it.bandwidth }
            ?: candidates.minByOrNull { it.bandwidth }
    }

    /** Returns null when the selected rendition would omit a separate HLS audio playlist. */
    fun pickMuxedAudioRecordingVariant(
        variants: List<HlsVariant>,
        maxPreferredBandwidth: Long = 4_500_000L,
    ): HlsVariant? = pickRecordingVariant(variants, maxPreferredBandwidth)?.takeUnless { it.hasExternalAudio }

    fun parseMediaPlaylist(text: String, baseUrl: String): HlsMediaPlaylist {
        var targetDuration = 4.0
        var mediaSequence = 0L
        var endList = false
        var currentKey: HlsKeyInfo? = null
        var currentMapUrl: String? = null
        var pendingDuration = -1.0
        var segIdx = 0L
        val segments = ArrayList<HlsSegment>()

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-TARGETDURATION:", ignoreCase = true) -> {
                    targetDuration = line.substringAfter(':').trim().toDoubleOrNull()?.coerceIn(1.0, 30.0) ?: targetDuration
                }
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:", ignoreCase = true) -> {
                    mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: mediaSequence
                }
                line.startsWith("#EXT-X-ENDLIST", ignoreCase = true) -> {
                    endList = true
                }
                line.startsWith("#EXT-X-KEY:", ignoreCase = true) -> {
                    val attrs = parseAttrs(line.substringAfter(':'))
                    val method = attrs["METHOD"]?.uppercase().orEmpty()
                    currentKey = if (method.isEmpty() || method == "NONE") {
                        null
                    } else {
                        HlsKeyInfo(
                            method = method,
                            uri = attrs["URI"]?.takeIf { it.isNotBlank() }?.let { resolveUrl(baseUrl, it) },
                            ivHex = attrs["IV"]?.removePrefix("0x")?.removePrefix("0X"),
                        )
                    }
                }
                line.startsWith("#EXT-X-MAP:", ignoreCase = true) -> {
                    val attrs = parseAttrs(line.substringAfter(':'))
                    currentMapUrl = attrs["URI"]?.takeIf { it.isNotBlank() }?.let { resolveUrl(baseUrl, it) }
                }
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    val num = line.substringAfter(':').substringBefore(',').trim()
                    pendingDuration = num.toDoubleOrNull() ?: targetDuration
                }
                !line.startsWith("#") -> {
                    val dur = if (pendingDuration >= 0.0) pendingDuration else targetDuration
                    segments.add(
                        HlsSegment(
                            url = resolveUrl(baseUrl, line),
                            durationSec = dur,
                            sequence = mediaSequence + segIdx,
                            key = currentKey,
                            initMapUrl = currentMapUrl,
                        )
                    )
                    segIdx++
                    pendingDuration = -1.0
                }
            }
        }
        return HlsMediaPlaylist(
            targetDurationSec = targetDuration,
            mediaSequence = mediaSequence,
            endList = endList,
            segments = segments,
        )
    }

    fun resolveUrl(baseUrl: String, relative: String): String {
        val rel = relative.trim()
        if (rel.startsWith("http://", ignoreCase = true) || rel.startsWith("https://", ignoreCase = true)) {
            return rel
        }
        return runCatching { URI(baseUrl).resolve(rel).toString() }.getOrDefault(rel)
    }

    fun parseAttrs(input: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (m in ATTR_RE.findAll(input)) {
            val k = m.groupValues[1].uppercase()
            val v = if (m.groups[3] != null) m.groupValues[3] else m.groupValues[4]
            out[k] = v
        }
        return out
    }
}
