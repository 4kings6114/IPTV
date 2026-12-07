package io.github.fourkings6114.iptv.data

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.GZIPInputStream

/**
 * Memory-bounded streaming XMLTV parser (auto-detects gzip streams, disables DTD/external
 * entities, filters to active [-6h, +48h] window, flushes fixed batches to SQLite).
 */
object XmltvStreamParser {
    private const val BATCH_SIZE = 1_000
    private const val MAX_PROGRAMMES = 500_000
    private val xmltvTimeRegex = Regex(
        """^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})?(?:\s*([+-])(\d{2})(\d{2}))?.*$"""
    )

    data class ParseStats(
        val channelCount: Int,
        val programmeCount: Int,
    )

    fun parseStream(
        rawStream: InputStream,
        nowMs: Long,
        windowPastMs: Long = 6L * 3_600_000L,
        windowFutureMs: Long = 48L * 3_600_000L,
        wantedKeys: Set<String>? = null,
        onBatch: (List<EpgProgramme>) -> Unit,
    ): ParseStats {
        val buffered = BufferedInputStream(rawStream, 64 * 1024)
        buffered.mark(4)
        val b0 = buffered.read()
        val b1 = buffered.read()
        buffered.reset()

        val xmlStream: InputStream = if (b0 == 0x1F && b1 == 0x8B) {
            GZIPInputStream(buffered, 64 * 1024)
        } else {
            buffered
        }

        val parser = runCatching {
            val factory = XmlPullParserFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            factory.newPullParser()
        }.getOrElse {
            (Class.forName("org.kxml2.io.KXmlParser").getDeclaredConstructor().newInstance() as XmlPullParser).apply {
                runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false) }
                runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
            }
        }
        parser.setInput(xmlStream, "UTF-8")

        val minStop = nowMs - windowPastMs
        val maxStart = nowMs + windowFutureMs
        val batch = ArrayList<EpgProgramme>(BATCH_SIZE)
        val seenChannels = HashSet<String>(2_048)
        var totalProgrammes = 0

        var inProgramme = false
        var progChannelKey = ""
        var progStartMs = 0L
        var progStopMs = 0L
        var progTitle = ""
        var progDesc = ""
        var progCategory = ""
        var activeSubTag: String? = null
        var skipProgramme = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "channel" -> {
                            val cid = parser.getAttributeValue(null, "id")?.trim().orEmpty()
                            if (cid.isNotEmpty()) {
                                seenChannels.add(cid.lowercase())
                            }
                        }
                        "programme" -> {
                            val rawChannel = parser.getAttributeValue(null, "channel")?.trim().orEmpty()
                            val start = parseXmltvTimeMs(parser.getAttributeValue(null, "start"))
                            val stop = parseXmltvTimeMs(parser.getAttributeValue(null, "stop"))
                            val lowerKey = rawChannel.lowercase()
                            val stableKey = XmltvIdCanonicalizer.stableId(rawChannel)
                            val keyWanted = wantedKeys == null ||
                                lowerKey in wantedKeys ||
                                stableKey in wantedKeys
                            if (
                                rawChannel.isNotEmpty() &&
                                start != null &&
                                stop != null &&
                                stop > start &&
                                stop >= minStop &&
                                start <= maxStart &&
                                keyWanted &&
                                totalProgrammes < MAX_PROGRAMMES
                            ) {
                                inProgramme = true
                                skipProgramme = false
                                progChannelKey = lowerKey
                                progStartMs = start
                                progStopMs = stop
                                progTitle = ""
                                progDesc = ""
                                progCategory = ""
                                activeSubTag = null
                            } else {
                                inProgramme = true
                                skipProgramme = true
                            }
                        }
                        "title", "desc", "category" -> {
                            if (inProgramme && !skipProgramme) {
                                activeSubTag = parser.name
                            }
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inProgramme && !skipProgramme && activeSubTag != null) {
                        val txt = parser.text?.trim().orEmpty()
                        if (txt.isNotEmpty()) {
                            when (activeSubTag) {
                                "title" -> if (progTitle.isEmpty()) progTitle = txt.take(240)
                                "desc" -> if (progDesc.isEmpty()) progDesc = txt.take(1_000)
                                "category" -> if (progCategory.isEmpty()) progCategory = txt.take(80)
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "title", "desc", "category" -> activeSubTag = null
                        "programme" -> {
                            if (inProgramme && !skipProgramme && progTitle.isNotEmpty()) {
                                batch.add(
                                    EpgProgramme(
                                        channelIdKey = progChannelKey,
                                        startMs = progStartMs,
                                        stopMs = progStopMs,
                                        title = progTitle,
                                        description = progDesc,
                                        category = progCategory,
                                    )
                                )
                                totalProgrammes++
                                if (batch.size >= BATCH_SIZE) {
                                    onBatch(batch.toList())
                                    batch.clear()
                                }
                            }
                            inProgramme = false
                            skipProgramme = false
                            activeSubTag = null
                        }
                    }
                }
            }
            event = parser.next()
        }
        if (batch.isNotEmpty()) {
            onBatch(batch.toList())
            batch.clear()
        }
        return ParseStats(channelCount = seenChannels.size, programmeCount = totalProgrammes)
    }

    fun parseXmltvTimeMs(raw: String?): Long? {
        val text = raw?.trim() ?: return null
        val match = xmltvTimeRegex.matchEntire(text) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        val hour = match.groupValues[4].toIntOrNull() ?: return null
        val minute = match.groupValues[5].toIntOrNull() ?: return null
        val second = match.groupValues[6].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..60) {
            return null
        }

        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day, hour, minute, second.coerceAtMost(59))
        }
        var utcMs = cal.timeInMillis
        val sign = match.groupValues[7]
        if (sign.isNotEmpty()) {
            val tzHour = match.groupValues[8].toIntOrNull() ?: 0
            val tzMin = match.groupValues[9].toIntOrNull() ?: 0
            val offsetMs = (tzHour * 60L + tzMin) * 60_000L
            utcMs = if (sign == "+") utcMs - offsetMs else utcMs + offsetMs
        }
        return utcMs
    }
}
