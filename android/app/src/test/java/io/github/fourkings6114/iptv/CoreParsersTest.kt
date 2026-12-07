package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.BuildSummaryParser
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.M3uParser
import io.github.fourkings6114.iptv.data.RepoCatalog
import io.github.fourkings6114.iptv.data.StreamSource
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.data.XmltvIdCanonicalizer
import io.github.fourkings6114.iptv.data.XmltvStreamParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class CoreParsersTest {

    @Test
    fun m3uParserExtractsAttributesHeadersAndRejectsUnsafeSchemes() {
        val sample = """
            #EXTM3U url-tvg="https://4kings6114.github.io/IPTV/epg/guide.xml.gz"
            #EXTINF:-1 tvg-id="AbadanTV.ir" x-original-tvg-id="AbadanTV.ir@SD" tvg-logo="https://img.example/a.png" group-title="فارسی - تلویزیون" tvg-country="ir" tvg-language="fa" tvg-chno="101",Abadan TV (1080p)
            #EXTVLCOPT:http-user-agent=CustomUA/2.0
            #EXTVLCOPT:http-referrer=https://example.com/live
            #EXTVLCOPT:http-origin=https://example.com
            https://cdn.example/abadan/index.m3u8
            #EXTINF:-1 tvg-id="Unsafe.xx" group-title="Test",Bad Scheme
            file:///etc/passwd
            #EXTINF:-1 tvg-id="Pipe.us" group-title="News, Live",News Pipe (4K)
            https://cdn.example/pipe.m3u8|User-Agent=PipeAgent%2F1.0&Referer=https%3A%2F%2Fref.test%2F
        """.trimIndent()

        val entries = M3uParser.parseRaw(sample)
        assertEquals(2, entries.size)

        val first = entries[0]
        assertEquals("AbadanTV.ir", first.tvgId)
        assertEquals("AbadanTV.ir@SD", first.originalTvgId)
        assertEquals(101, first.number)
        assertEquals("FHD", first.quality)
        assertEquals("CustomUA/2.0", first.userAgent)
        assertEquals("https://example.com/live", first.referer)
        assertEquals("https://example.com", first.origin)

        val second = entries[1]
        assertEquals("News, Live", second.group)
        assertEquals("4K", second.quality)
        assertEquals("https://cdn.example/pipe.m3u8", second.url)
        assertEquals("PipeAgent/1.0", second.userAgent)
        assertEquals("https://ref.test/", second.referer)
    }

    @Test
    fun mirrorMergerAttachesUniqueAlternativesAndBackups() {
        val primary = M3uParser.parseRaw(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="AflakTV.ir" tvg-chno="102" tvg-quality="SD" group-title="فارسی",Aflak TV
            https://primary.example/aflak.m3u8
            """.trimIndent()
        )
        val alts = M3uParser.parseRaw(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="AflakTV.ir" tvg-chno="102" group-title="فارسی",Aflak TV
            https://primary.example/aflak.m3u8
            #EXTINF:-1 tvg-id="AflakTV.ir" tvg-chno="102" tvg-name="Aflak TV [جایگزین]" group-title="فارسی",Aflak TV [جایگزین]
            https://alt.example/aflak.m3u8
            """.trimIndent()
        )
        val backup = M3uParser.parseRaw(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="AflakTV.ir" tvg-chno="102" group-title="فارسی",Aflak TV
            https://backup.example/aflak.m3u8
            """.trimIndent()
        )

        val channels = M3uParser.buildChannelsWithMirrors("full", primary, alts, backup)
        assertEquals(1, channels.size)
        assertEquals(3, channels[0].sources.size)
        assertEquals(
            listOf(
                "https://primary.example/aflak.m3u8",
                "https://alt.example/aflak.m3u8",
                "https://backup.example/aflak.m3u8",
            ),
            channels[0].sources.map { it.url },
        )
        assertTrue(channels[0].sources[2].isBackup)
    }

    @Test
    fun xmltvCanonicalizerStripsQualityOnlyAndPreservesRegionalFeeds() {
        assertEquals("bbcnews.uk", XmltvIdCanonicalizer.stableId("BBCNews.gb@HD"))
        assertEquals("example.us@east", XmltvIdCanonicalizer.stableId("Example.us@East"))
        assertEquals("example.us@west", XmltvIdCanonicalizer.stableId("Example.us@West"))
        assertEquals("filmplus.hu", XmltvIdCanonicalizer.canonicalKey("Film+.hu@1080p"))
        assertEquals("Abadan TV", XmltvIdCanonicalizer.cleanChannelName("Abadan TV (1080p) [جایگزین]"))
    }

    @Test
    fun xmltvStreamParserHandlesGzipTimezoneAndWindowFilter() {
        val nowMs = XmltvStreamParser.parseXmltvTimeMs("20261206120000 +0000")!!
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="IranIntl.uk"><display-name>Iran International</display-name></channel>
              <programme channel="IranIntl.uk" start="20261206110000 +0000" stop="20261206130000 +0000">
                <title>خبر زنده</title>
                <desc>Live Persian news bulletin</desc>
                <category>News</category>
              </programme>
              <programme channel="IranIntl.uk" start="20261206163000 +0330" stop="20261206173000 +0330">
                <title>تحلیل روز</title>
              </programme>
              <programme channel="IranIntl.uk" start="20261201100000 +0000" stop="20261201110000 +0000">
                <title>Too Old Programme</title>
              </programme>
            </tv>
        """.trimIndent()

        val gz = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { it.write(xml.toByteArray(Charsets.UTF_8)) }
            bos.toByteArray()
        }

        val collected = ArrayList<EpgProgramme>()
        val stats = XmltvStreamParser.parseStream(ByteArrayInputStream(gz), nowMs) { batch ->
            collected.addAll(batch)
        }
        assertEquals(1, stats.channelCount)
        assertEquals(2, stats.programmeCount)
        assertEquals("خبر زنده", collected[0].title)
        assertEquals("News", collected[0].category)
        // 16:30 +03:30 equals 13:00 UTC exactly.
        assertEquals(
            XmltvStreamParser.parseXmltvTimeMs("20261206130000 +0000"),
            collected[1].startMs,
        )
    }

    @Test
    fun buildSummaryAndReleaseUpdateParsing() {
        val summaryJson = """
            {
              "generated_at": "2026-12-06T22:18:25Z",
              "channels": 4864,
              "epg": {"covered": 2183, "missing": 2681, "no_id": 217, "persian_covered": 21, "persian_total": 171},
              "changes": {
                "added_channels": [{"name": "New TV"}],
                "recovered_channels": [{"name": "Back TV"}],
                "removed_channels": [{"name": "Old TV"}]
              }
            }
        """.trimIndent()
        val covJson = """
            {
              "generated_at": "2026-12-06T21:13:59Z",
              "playlists": {
                "main": {"entries": 4858, "channels_with_id": 4631, "covered": 2227, "without_id": 217},
                "indian": {"entries": 105, "channels_with_id": 103, "covered": 69, "without_id": 2}
              }
            }
        """.trimIndent()
        val summary = BuildSummaryParser.parse(summaryJson, covJson)
        assertNotNull(summary)
        assertEquals(4864, summary!!.channels)
        assertEquals(2227, summary.pagesMainCovered)
        assertEquals(listOf("New TV"), summary.addedChannels)

        val releaseJson = """
            {
              "tag_name": "v0.2.0",
              "html_url": "https://github.com/4kings6114/IPTV/releases/tag/v0.2.0",
              "body": "Notes",
              "published_at": "2026-12-10T00:00:00Z",
              "assets": [
                {"name": "4kings-tv-0.2.0-universal.apk", "size": 30000000, "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.2.0/4kings-tv-0.2.0-universal.apk"},
                {"name": "4kings-tv-0.2.0-arm64-v8a.apk", "size": 21000000, "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.2.0/4kings-tv-0.2.0-arm64-v8a.apk"}
              ]
            }
        """.trimIndent()
        val upd = BuildSummaryParser.parseReleaseUpdate(releaseJson, "0.1.0", "arm64-v8a")!!
        assertTrue(upd.isNewer)
        assertTrue(upd.apkDownloadUrl!!.endsWith("arm64-v8a.apk"))
        assertFalse(BuildSummaryParser.isNewerVersion("0.1.0", "0.1.0"))
        assertTrue(BuildSummaryParser.isNewerVersion("1.0.0", "0.9.9"))
    }

    @Test
    fun repoCatalogHasUniqueIdsAndMatchesAllProfiles() {
        val ids = RepoCatalog.packs.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(20, ids.size)
        val required = setOf(
            "full", "indian", "fa-en", "low-bandwidth", "persian-clean", "https-hls",
            "smart-tv", "music-pack", "cinema-hd", "4k-fhd", "persian-hd", "sports-hd", "gaming-poker",
        )
        assertTrue(ids.containsAll(required))
    }

    @Test
    fun m3uParserReadsKodiPropStreamAndManifestHeaders() {
        val sample = """
            #EXTM3U
            #EXTINF:-1 tvg-id="Kodi.test" group-title="Test",Kodi Header Channel
            #KODIPROP:inputstream.adaptive.manifest_headers=User-Agent=KodiManifest%2F1.0&Referer=https%3A%2F%2Fmanifest.test%2F&Origin=https%3A%2F%2Fmanifest.test
            https://cdn.example/kodi/index.m3u8
        """.trimIndent()
        val entries = M3uParser.parseRaw(sample)
        assertEquals(1, entries.size)
        assertEquals("KodiManifest/1.0", entries[0].userAgent)
        assertEquals("https://manifest.test/", entries[0].referer)
        assertEquals("https://manifest.test", entries[0].origin)
    }

    @Test
    fun streamUrlHelperNormalizesPlutoPlaceholdersAndRecoversExpiredJwt() {
        val rawVh1 =
            "https://service-stitcher.clusters.pluto.tv/v1/stitch/embed/hls/channel/636a4173e34fd50007534542/master.m3u8" +
                "?advertisingId=channel&appName=rokuchannel&deviceId=channel&rdid=channel"
        var seq = 0
        val uuids = listOf("11111111-1111-4111-8111-111111111111", "22222222-2222-4222-8222-222222222222")
        val normalized = StreamUrlHelper.normalizeUrl(rawVh1) { uuids[seq++ % uuids.size] }
        assertEquals("636a4173e34fd50007534542", StreamUrlHelper.extractPlutoChannelId(rawVh1))
        assertTrue(normalized.contains("deviceId=11111111-1111-4111-8111-111111111111"))
        assertTrue(normalized.contains("advertisingId=11111111-1111-4111-8111-111111111111"))
        assertTrue(normalized.contains("rdid=11111111-1111-4111-8111-111111111111"))
        assertTrue(normalized.contains("sid=22222222-2222-4222-8222-222222222222"))

        val jwtSource = StreamSource(
            url = "https://cfd-v4-service-channel-stitcher-use1-1.prd.pluto.tv/v2/stitch/hls/channel/636a4173e34fd50007534542/master.m3u8?jwt=eyJhbGciOiJIUzI1NiJ9.expired",
            label = "Primary",
        )
        val attempts = StreamUrlHelper.buildAttempts(jwtSource) { "33333333-3333-4333-8333-333333333333" }
        assertTrue(attempts.isNotEmpty())
        assertEquals("https://jmp2.uk/plu-636a4173e34fd50007534542.m3u8", attempts.first().url)

        val diag403 = StreamUrlHelper.diagnose("ERROR_CODE_IO_BAD_HTTP_STATUS", 403, isPlutoOrFast = true)
        assertEquals(403, diag403.statusCode)
        assertTrue(diag403.likelyGeoBlocked)
        assertTrue(diag403.messageFa.contains("403"))
        assertTrue(diag403.messageEn.contains("403"))
    }

    @Test
    fun buildSummaryParserExtractsSha256SumsAndMatchesApk() {
        val hashA = "a".repeat(64)
        val hashB = "0123456789abcdef".repeat(4)
        val sums = """
            $hashA  4kings-tv-0.2.0-universal.apk
            $hashB *dist/4kings-tv-0.2.0-arm64-v8a.apk
            not-a-hash  broken.apk
        """.trimIndent()
        assertEquals(hashA, BuildSummaryParser.parseSha256ForFile(sums, "4kings-tv-0.2.0-universal.apk"))
        assertEquals(hashB, BuildSummaryParser.parseSha256ForFile(sums, "4kings-tv-0.2.0-arm64-v8a.apk"))
        assertNull(BuildSummaryParser.parseSha256ForFile(sums, "missing.apk"))
        assertNull(BuildSummaryParser.parseSha256ForFile(sums, "broken.apk"))

        val releaseJson = """
            {
              "tag_name": "v0.2.0",
              "html_url": "https://github.com/4kings6114/IPTV/releases/tag/v0.2.0",
              "assets": [
                {"name": "SHA256SUMS.txt", "size": 395, "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.2.0/SHA256SUMS.txt"},
                {"name": "4kings-tv-0.2.0-arm64-v8a.apk", "size": 5200000, "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.2.0/4kings-tv-0.2.0-arm64-v8a.apk"}
              ]
            }
        """.trimIndent()
        val upd = BuildSummaryParser.parseReleaseUpdate(releaseJson, "0.1.0", "arm64-v8a")!!
        assertEquals("4kings-tv-0.2.0-arm64-v8a.apk", upd.apkFileName)
        assertTrue(upd.sha256SumsUrl!!.endsWith("SHA256SUMS.txt"))
    }
}
