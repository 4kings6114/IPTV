package io.github.fourkings6114.windows

import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.GZIPInputStream
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants

internal data class EpgProgram(
    val channelId: String,
    val start: Instant,
    val stop: Instant,
    val title: String,
    val description: String = "",
)

internal data class EpgNowNext(val current: EpgProgram?, val next: EpgProgram?)

internal class EpgGuide(
    val channelNames: Map<String, List<String>>,
    val programs: List<EpgProgram>,
) {
    private val programsByChannel = programs.groupBy(EpgProgram::channelId)
    private val channelIdsByName = channelNames.entries.flatMap { (id, names) ->
        names.map { normalizeEpgName(it) to id }
    }.filter { it.first.isNotEmpty() }.groupBy({ it.first }, { it.second })

    fun nowNext(channelId: String?, channelName: String, now: Instant = Instant.now()): EpgNowNext? {
        val explicitId = channelId?.trim()?.takeIf { it.isNotEmpty() && (it in channelNames || it in programsByChannel) }
        val ids = explicitId?.let(::listOf) ?: channelIdsByName[normalizeEpgName(channelName)].orEmpty()
        if (ids.isEmpty()) return null

        val matching = ids.asSequence().flatMap { programsByChannel[it].orEmpty().asSequence() }
            .distinctBy(EpgProgram::start)
            .sortedBy(EpgProgram::start)
            .toList()
        val current = matching.firstOrNull { !now.isBefore(it.start) && now.isBefore(it.stop) }
        val next = matching.firstOrNull { !it.start.isBefore(now) && it !== current }
        return if (current == null && next == null) null else EpgNowNext(current, next)
    }
}

internal object XmltvParser {
    private const val MAX_XML_BYTES = 64 * 1024 * 1024
    private const val MAX_PROGRAMS = 150_000
    private const val MAX_CHANNELS = 20_000
    private val xmltvDate = DateTimeFormatter.ofPattern("uuuuMMddHHmmss", Locale.ROOT)
    private val dateRegex = Regex("""^(\d{14})(?:\s+([+-])(\d{2})(\d{2}))?.*$""")

    fun parse(input: InputStream, gzip: Boolean = false): EpgGuide {
        val decoded = if (gzip) GZIPInputStream(BufferedInputStream(input)) else BufferedInputStream(input)
        val bytes = decoded.use(::readBounded)
        val factory = XMLInputFactory.newFactory().apply {
            setSafely(XMLInputFactory.SUPPORT_DTD, false)
            setSafely("javax.xml.stream.isSupportingExternalEntities", false)
            setSafely(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false)
        }
        val reader = factory.createXMLStreamReader(ByteArrayInputStream(bytes))
        val names = LinkedHashMap<String, MutableList<String>>()
        val programs = ArrayList<EpgProgram>()

        try {
            while (reader.hasNext()) {
                if (reader.next() != XMLStreamConstants.START_ELEMENT) continue
                when (reader.localName) {
                    "channel" -> readChannel(reader, names)
                    "programme" -> readProgram(reader)?.let { program ->
                        require(programs.size < MAX_PROGRAMS) { "تعداد برنامه‌های EPG از سقف مجاز بیشتر است." }
                        programs += program
                    }
                }
            }
        } finally {
            reader.close()
        }

        require(programs.isNotEmpty()) { "در فایل XMLTV برنامهٔ قابل‌استفاده‌ای پیدا نشد." }
        return EpgGuide(names.mapValues { it.value.toList() }, programs)
    }

    private fun readChannel(reader: javax.xml.stream.XMLStreamReader, channels: MutableMap<String, MutableList<String>>) {
        val id = reader.getAttributeValue(null, "id")?.trim().orEmpty()
        val channelNames = ArrayList<String>()
        while (reader.hasNext()) {
            when (reader.next()) {
                XMLStreamConstants.START_ELEMENT -> if (reader.localName == "display-name") {
                    reader.getElementText().trim().takeIf(String::isNotEmpty)?.let(channelNames::add)
                }
                XMLStreamConstants.END_ELEMENT -> if (reader.localName == "channel") break
            }
        }
        if (id.isNotEmpty() && channelNames.isNotEmpty()) {
            require(channels.size < MAX_CHANNELS || id in channels) { "تعداد کانال‌های XMLTV از سقف مجاز بیشتر است." }
            channels.getOrPut(id) { ArrayList() }.addAll(channelNames)
        }
    }

    private fun readProgram(reader: javax.xml.stream.XMLStreamReader): EpgProgram? {
        val channel = reader.getAttributeValue(null, "channel")?.trim().orEmpty()
        val start = parseXmltvTime(reader.getAttributeValue(null, "start"))
        val stop = parseXmltvTime(reader.getAttributeValue(null, "stop"))
        var title = ""
        var description = ""

        while (reader.hasNext()) {
            when (reader.next()) {
                XMLStreamConstants.START_ELEMENT -> when (reader.localName) {
                    "title" -> {
                        val value = reader.getElementText().trim()
                        if (title.isEmpty() || isPersian(value)) title = value
                    }
                    "desc" -> {
                        val value = reader.getElementText().trim()
                        if (description.isEmpty() || isPersian(value)) description = value
                    }
                }
                XMLStreamConstants.END_ELEMENT -> if (reader.localName == "programme") break
            }
        }

        if (channel.isEmpty() || title.isEmpty() || start == null || stop == null || stop <= start) return null
        return EpgProgram(channel, start, stop, title, description)
    }

    private fun parseXmltvTime(raw: String?): Instant? {
        val match = raw?.trim()?.let(dateRegex::matchEntire) ?: return null
        return runCatching {
            val local = LocalDateTime.parse(match.groupValues[1], xmltvDate)
            val sign = match.groupValues[2]
            if (sign.isEmpty()) local.toInstant(ZoneOffset.UTC)
            else {
                val hour = match.groupValues[3].toInt()
                val minute = match.groupValues[4].toInt()
                require(hour <= 18 && minute < 60)
                val offset = ZoneOffset.of("$sign${match.groupValues[3]}:${match.groupValues[4]}")
                local.toInstant(offset)
            }
        }.getOrNull()
    }

    private fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= MAX_XML_BYTES) { "حجم XMLTV بازشده از سقف ۶۴ مگابایت بیشتر است." }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun XMLInputFactory.setSafely(property: String, value: Any) {
        runCatching { setProperty(property, value) }
    }

    private fun isPersian(value: String): Boolean = value.any { it in '\u0600'..'\u06FF' }
}

internal fun downloadXmltvGuide(address: String): EpgGuide {
    val uri = URI(address)
    require(uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) { "فقط URLهای HTTP و HTTPS برای XMLTV پشتیبانی می‌شوند." }
    val connection = uri.toURL().openConnection() as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 30_000
    connection.instanceFollowRedirects = true
    return try {
        val code = connection.responseCode
        require(code in 200..299) { "پاسخ سرور XMLTV: HTTP $code" }
        val contentLength = connection.contentLengthLong
        require(contentLength < 0 || contentLength <= 64L * 1024 * 1024) { "فایل XMLTV بزرگ‌تر از ۶۴ مگابایت است." }
        val looksGzipped = uri.path.orEmpty().endsWith(".gz", ignoreCase = true) ||
            connection.contentEncoding?.contains("gzip", ignoreCase = true) == true
        XmltvParser.parse(connection.inputStream, gzip = looksGzipped)
    } finally {
        connection.disconnect()
    }
}

internal fun formatEpgTime(instant: Instant): String =
    DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(java.time.ZoneId.systemDefault()).format(instant)

internal fun normalizeEpgName(value: String): String = value
    .lowercase(Locale.ROOT)
    .replace('ي', 'ی')
    .replace('ك', 'ک')
    .replace("\u200c", "")
    .replace("\u200f", "")
    .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
    .replace(Regex("\\s+"), " ")
    .trim()
