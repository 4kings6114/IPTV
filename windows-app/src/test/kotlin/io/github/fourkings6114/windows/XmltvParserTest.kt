package io.github.fourkings6114.windows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.GZIPOutputStream

class XmltvParserTest {
    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <tv>
          <channel id="news.fa"><display-name lang="fa">شبکه‌ی خبر</display-name><display-name>News</display-name></channel>
          <programme start="20261215100000 +0000" stop="20261215110000 +0000" channel="news.fa">
            <title lang="en">Morning News</title><title lang="fa">خبر صبحگاهی</title><desc lang="fa">شرح برنامه</desc>
          </programme>
          <programme start="20261215110000 +0000" stop="20261215120000 +0000" channel="news.fa">
            <title lang="fa">خبر ظهر</title>
          </programme>
        </tv>
    """.trimIndent()

    @Test
    fun parsesChannelNamesPersianTitleAndOffsetTimes() {
        val guide = XmltvParser.parse(ByteArrayInputStream(xml.toByteArray()))
        val slot = guide.nowNext("news.fa", "irrelevant", Instant.parse("2026-12-15T10:30:00Z"))

        assertEquals(listOf("شبکه‌ی خبر", "News"), guide.channelNames["news.fa"])
        assertNotNull(slot)
        assertEquals("خبر صبحگاهی", slot?.current?.title)
        assertEquals("شرح برنامه", slot?.current?.description)
        assertEquals("خبر ظهر", slot?.next?.title)
    }

    @Test
    fun matchesChannelByNormalizedNameWhenM3uHasNoTvgId() {
        val guide = XmltvParser.parse(ByteArrayInputStream(xml.toByteArray()))
        val slot = guide.nowNext(null, "شبکه‌ی خبر", Instant.parse("2026-12-15T10:30:00Z"))

        assertEquals("خبر صبحگاهی", slot?.current?.title)
    }

    @Test
    fun supportsGzipXmltv() {
        val compressed = ByteArrayOutputStream().also { output ->
            GZIPOutputStream(output).use { it.write(xml.toByteArray()) }
        }.toByteArray()

        val guide = XmltvParser.parse(ByteArrayInputStream(compressed), gzip = true)
        assertEquals(2, guide.programs.size)
    }

    @Test
    fun returnsNextProgramWhenThereIsNoCurrentProgram() {
        val guide = XmltvParser.parse(ByteArrayInputStream(xml.toByteArray()))
        val slot = guide.nowNext("news.fa", "News", Instant.parse("2026-12-15T09:00:00Z"))

        assertNull(slot?.current)
        assertEquals("خبر صبحگاهی", slot?.next?.title)
    }
}
