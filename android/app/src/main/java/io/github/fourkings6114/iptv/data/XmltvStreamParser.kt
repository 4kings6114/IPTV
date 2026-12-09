package io.github.fourkings6114.iptv.data

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Memory-bounded streaming XMLTV parser (auto-detects gzip streams, enforces expanded byte
 * cap against GZIP bombs, disables DTD/external entities, filters to active [-6h, +48h] window,
 * and flushes fixed batches to SQLite).
 */
object XmltvStreamParser {
    private const val BATCH_SIZE = 1_000
    private const val MAX_PROGRAMMES = 500_000
    private const val MAX_CHANNELS = 50_000
    const val DEFAULT_MAX_EXPANDED_BYTES = 128L * 1024L * 1024L

    private class BoundedInputStream(
        input: InputStream,
        private val maxBytes: Long,
    ) : FilterInputStream(input) {
        private var readSoFar = 0L

        override fun read(): Int {
            val b = super.read()
            if (b != -1 && ++readSoFar > maxBytes) {
                throw IOException("XMLTV stream exceeds expanded byte limit ($maxBytes bytes)")
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) {
                readSoFar += n
                if (readSoFar > maxBytes) {
                    throw IOException("XMLTV stream exceeds expanded byte limit ($maxBytes bytes)")
                }
            }
            return n
        }
    }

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
        maxExpandedBytes: Long = DEFAULT_MAX_EXPANDED_BYTES,
        onBatch: (List<EpgProgramme>) -> Unit,
    ): ParseStats {
        val buffered = BufferedInputStream(rawStream, 64 * 1024)
        buffered.mark(4)
        val b0 = buffered.read()
        val b1 = buffered.read()
        buffered.reset()

        val rawXmlStream: InputStream = if (b0 == 0x1F && b1 == 0x8B) {
            GZIPInputStream(buffered, 64 * 1024)
        } else {
            buffered
        }
        val xmlStream: InputStream = BoundedInputStream(rawXmlStream, maxExpandedBytes)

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
                            if (cid.isNotEmpty() && seenChannels.size < MAX_CHANNELS) {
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

    /**
     * Allocation-free XMLTV timestamp parser (`YYYYMMDDHHmm[ss][ +-HHMM]`).
     * Uses Howard Hinnant's civil-to-days formula instead of Regex + Calendar.getInstance(),
     * eliminating hundreds of thousands of temporary objects per EPG sync.
     */
    fun parseXmltvTimeMs(raw: String?): Long? {
        if (raw == null) return null
        val len = raw.length
        var i = 0
        while (i < len && raw[i] <= ' ') i++
        if (len - i < 12) return null

        val year = parseDigits(raw, i, 4)
        val month = parseDigits(raw, i + 4, 2)
        val day = parseDigits(raw, i + 6, 2)
        val hour = parseDigits(raw, i + 8, 2)
        val minute = parseDigits(raw, i + 10, 2)
        if (year < 0 || month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59) {
            return null
        }
        i += 12

        val second = if (i + 2 <= len && raw[i] in '0'..'9' && raw[i + 1] in '0'..'9') {
            val s = parseDigits(raw, i, 2)
            i += 2
            if (s !in 0..60) return null
            s.coerceAtMost(59)
        } else {
            0
        }

        val epochDays = daysFromCivil(year, month, day)
        var utcMs = (((epochDays * 24L + hour) * 60L + minute) * 60L + second) * 1_000L

        while (i < len && raw[i] <= ' ') i++
        if (i + 5 <= len && (raw[i] == '+' || raw[i] == '-')) {
            val sign = raw[i]
            val tzHour = parseDigits(raw, i + 1, 2)
            val tzMin = parseDigits(raw, i + 3, 2)
            if (tzHour >= 0 && tzMin >= 0) {
                val offsetMs = (tzHour * 60L + tzMin) * 60_000L
                utcMs = if (sign == '+') utcMs - offsetMs else utcMs + offsetMs
            }
        }
        return utcMs
    }

    private fun parseDigits(s: String, start: Int, count: Int): Int {
        var acc = 0
        for (k in 0 until count) {
            val d = s[start + k] - '0'
            if (d < 0 || d > 9) return -1
            acc = acc * 10 + d
        }
        return acc
    }

    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mAdj = month + if (month > 2) -3 else 9
        val doy = (153L * mAdj + 2L) / 5L + day - 1L
        val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
        return era * 146_097L + doe - 719_468L
    }
}
