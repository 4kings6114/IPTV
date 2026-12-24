package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.BuildSummaryParser
import io.github.fourkings6114.iptv.data.BufferPreset
import io.github.fourkings6114.iptv.data.CatchupUrlHelper
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.ChannelOverride
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.FavoriteFolder
import io.github.fourkings6114.iptv.data.HostQosStats
import io.github.fourkings6114.iptv.data.KeywordAlert
import io.github.fourkings6114.iptv.data.KeywordAlertMatcher
import io.github.fourkings6114.iptv.data.LiveNowFilter
import io.github.fourkings6114.iptv.data.LiveTopic
import io.github.fourkings6114.iptv.data.LogoUrlHelper
import io.github.fourkings6114.iptv.data.M3uParser
import io.github.fourkings6114.iptv.data.MaxStreamQuality
import io.github.fourkings6114.iptv.data.MirrorQosRanker
import io.github.fourkings6114.iptv.data.NowNext
import io.github.fourkings6114.iptv.data.ParentalLock
import io.github.fourkings6114.iptv.data.PlaybackProtocolSupport
import io.github.fourkings6114.iptv.data.RepoCatalog
import io.github.fourkings6114.iptv.data.SmartIpv4FirstDns
import io.github.fourkings6114.iptv.data.StreamHeaderPolicy
import io.github.fourkings6114.iptv.data.StreamSource
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.data.UserSettings
import io.github.fourkings6114.iptv.data.VideoPrioritySocketFactory
import io.github.fourkings6114.iptv.data.WebDavSyncClient
import io.github.fourkings6114.iptv.data.XmltvIdCanonicalizer
import io.github.fourkings6114.iptv.data.XmltvStreamParser
import io.github.fourkings6114.iptv.dvr.HlsPlaylistParser
import io.github.fourkings6114.iptv.dvr.TimeshiftBufferEngine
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
    fun m3uParserKeepsSensitiveHeadersInternalAndScopesThemToTheStreamOrigin() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="Header.test",Header protected channel
            #EXTVLCOPT:http-user-agent=HeaderAgent/1.0
            #EXTVLCOPT:http-referrer=https://portal.example/watch
            #EXTVLCOPT:http-origin=https://portal.example
            #EXTVLCOPT:http-cookie=session=vlc-secret
            #EXTVLCOPT:http-authorization=Bearer vlc-token
            https://cdn.example/live.m3u8
            #EXTINF:-1 tvg-id="Pipe.test",Header pipe channel
            https://pipe.example/live.m3u8|Cookie=session%3Dpipe-secret&Authorization=Bearer+pipe-token&Origin=https%3A%2F%2Fportal.example
            #EXTINF:-1 tvg-id="Kodi.test",Kodi header channel
            #KODIPROP:inputstream.adaptive.stream_headers=User-Agent=KodiAgent%2F1.0&Cookie=kodi%3Dsecret&Authorization=Bearer%20kodi-token
            https://kodi.example/live.m3u8
        """.trimIndent()

        val entries = M3uParser.parseRaw(playlist)
        assertEquals(3, entries.size)
        assertEquals(
            mapOf("Cookie" to "session=vlc-secret", "Authorization" to "Bearer vlc-token"),
            entries[0].sensitiveHeaders,
        )
        assertEquals(
            mapOf("Cookie" to "session=pipe-secret", "Authorization" to "Bearer+pipe-token"),
            entries[1].sensitiveHeaders,
        )
        assertEquals(
            mapOf("Cookie" to "kodi=secret", "Authorization" to "Bearer kodi-token"),
            entries[2].sensitiveHeaders,
        )
        assertEquals("KodiAgent/1.0", entries[2].userAgent)

        val source = M3uParser.buildChannelsWithMirrors("headers", entries.take(1))
            .single().primarySource
        assertFalse(source.headers().containsKey("Cookie"))
        assertFalse(source.headers().containsKey("Authorization"))
        assertFalse(source.toString().contains("vlc-secret"))
        assertFalse(entries[0].toString().contains("vlc-token"))

        val attempt = StreamUrlHelper.buildAttempts(source).first()
        assertEquals("session=vlc-secret", attempt.headersForRequest()["Cookie"])
        assertEquals("Bearer vlc-token", attempt.headersForRequest()["Authorization"])
        assertEquals("https://portal.example/watch", attempt.headersForRequest()["Referer"])
        assertEquals("https://cdn.example:443", attempt.headerOrigin)

        val crossOrigin = StreamHeaderPolicy.headersForRequest(
            mapOf(
                "User-Agent" to "SafeAgent/1.0",
                "Referer" to "https://portal.example/watch",
                "Origin" to "https://portal.example",
                "Cookie" to "session=do-not-leak",
                "Authorization" to "Bearer do-not-leak",
            ),
            streamOrigin = "https://cdn.example:443",
            requestUrl = "https://media.other.example/segment.ts",
        )
        assertEquals(mapOf("User-Agent" to "SafeAgent/1.0"), crossOrigin)
        assertNull(StreamHeaderPolicy.originOf("file:///private/stream.m3u8"))
        assertNull(StreamHeaderPolicy.parseHeader("X-Unapproved-Header", "value"))
        assertNull(StreamHeaderPolicy.parseHeader("Cookie", "bad\r\nAuthorization: injected"))
    }

    @Test
    fun m3uParserKeepsReachableHttpStreamsPlayableWithoutSchemeUpgrade() {
        val url = "http://cdn.example/live.m3u8"
        val entries = M3uParser.parseRaw(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="Legacy.test" group-title="Test",Legacy HTTP Channel
            $url
            """.trimIndent(),
        )

        assertEquals(1, entries.size)
        assertEquals(url, entries.single().url)
        assertTrue(StreamUrlHelper.isSafeExternalStreamUrl(entries.single().url))
        assertTrue(
            io.github.fourkings6114.iptv.data.CustomSourceStore.isSafeRemoteSourceUrl(
                "http://playlist.example/live.m3u",
            ),
        )

        val attempts = StreamUrlHelper.buildAttempts(StreamSource(url = entries.single().url, label = "Primary"))
        assertEquals(url, attempts.first().url)
    }

    @Test
    fun m3uParserPreservesExternalPlayerProtocolsWithoutEnablingInternalPlayback() {
        val entries = M3uParser.parseRaw(
            """
            #EXTM3U
            #EXTINF:-1,HTTP stream
            http://cdn.example/live.ts
            #EXTINF:-1,HTTPS HLS stream
            https://cdn.example/live.m3u8
            #EXTINF:-1,RTSP camera
            rtsp://camera.example/live
            #EXTINF:-1,RTMP stream for an external player
            rtmp://cdn.example/live
            #EXTINF:-1,UDP multicast for an external player
            udp://239.0.0.1:1234
            #EXTINF:-1,Unsafe local file
            file:///etc/passwd
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                "http://cdn.example/live.ts",
                "https://cdn.example/live.m3u8",
                "rtsp://camera.example/live",
                "rtmp://cdn.example/live",
                "udp://239.0.0.1:1234",
            ),
            entries.map { it.url },
        )
        for (url in entries.takeLast(2).map { it.url }) {
            assertTrue(PlaybackProtocolSupport.supportsPlaylistEntry(url))
            assertTrue(StreamUrlHelper.isSafeExternalStreamUrl(url))
            assertFalse(PlaybackProtocolSupport.supportsInternalPlayback(url))
        }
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
        assertEquals(22, ids.size)
        val required = setOf(
            "full", "stable", "indian", "eastasia", "fa-en", "low-bandwidth", "persian-clean", "https-hls",
            "smart-tv", "music-pack", "cinema-hd", "4k-fhd", "persian-hd", "sports-hd", "gaming-poker",
        )
        assertTrue(ids.containsAll(required))
        assertEquals("playlist-stable.m3u", RepoCatalog.byId("stable").path)
        assertEquals("guide.html", RepoCatalog.userGuidePagePath)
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
        assertFalse(diag403.messageFa.contains("HTTP", ignoreCase = true))
        assertFalse(diag403.messageEn.contains("HTTP", ignoreCase = true))
        assertFalse(diag403.messageFa.contains("403"))
        assertFalse(diag403.messageEn.contains("403"))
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

    private fun testChannel(
        key: String,
        name: String,
        group: String,
        tvgId: String = key,
    ): Channel = Channel(
        key = key,
        packId = "full",
        number = 1,
        name = name,
        cleanName = name,
        group = group,
        tvgId = tvgId,
        originalTvgId = tvgId,
        canonicalId = tvgId.lowercase(),
        logoUrl = "",
        country = "US",
        language = "en",
        quality = "1080p",
        sources = listOf(StreamSource(url = "https://cdn.example/$key.m3u8", label = "Primary")),
    )

    @Test
    fun parentalLockHashesPinAndEvaluatesGroupFolderChannelAndKidsMode() {
        assertTrue(ParentalLock.isValidPin("2580"))
        assertFalse(ParentalLock.isValidPin("123"))
        assertFalse(ParentalLock.isValidPin("12ab"))

        val salt = ParentalLock.generateSalt()
        val hash = ParentalLock.hashPin("4321", salt)
        assertTrue(ParentalLock.verifyPin("4321", salt, hash))
        assertFalse(ParentalLock.verifyPin("9999", salt, hash))

        val newsCh = testChannel("cnn", "CNN International", "News")
        val kidsCh = testChannel("nick", "Nick Jr Cartoon", "Kids")
        val lockedFolder = FavoriteFolder(id = "f1", name = "Private", colorHex = 0xFF38BDF8L, isLocked = true)
        val settings = UserSettings(
            parentalEnabled = true,
            parentalPinSalt = salt,
            parentalPinHash = hash,
            lockedGroups = setOf("Movies"),
            kidsMode = false,
        )
        assertTrue(settings.hasParentalPin)
        assertFalse(ParentalLock.isChannelLocked(newsCh, settings, null, emptyList(), emptyMap()))
        assertTrue(
            ParentalLock.isChannelLocked(
                newsCh,
                settings,
                ChannelOverride(channelKey = "cnn", locked = true),
                emptyList(),
                emptyMap(),
            )
        )
        assertTrue(
            ParentalLock.isChannelLocked(
                newsCh,
                settings,
                null,
                listOf(lockedFolder),
                mapOf("f1" to setOf("cnn")),
            )
        )
        val kidsSettings = settings.copy(kidsMode = true)
        assertTrue(ParentalLock.isChannelLocked(newsCh, kidsSettings, null, emptyList(), emptyMap()))
        assertFalse(ParentalLock.isChannelLocked(kidsCh, kidsSettings, null, emptyList(), emptyMap()))
    }

    @Test
    fun hlsPlaylistParserHandlesMasterAndEncryptedMediaPlaylists() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=854x480
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5500000,RESOLUTION=1920x1080
            hd/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=18000000,RESOLUTION=3840x2160
            uhd/index.m3u8
        """.trimIndent()
        val base = "https://cdn.example/live/master.m3u8"
        assertTrue(HlsPlaylistParser.isMasterPlaylist(master))
        val variants = HlsPlaylistParser.parseMasterVariants(master, base)
        assertEquals(3, variants.size)
        val picked = HlsPlaylistParser.pickRecordingVariant(variants, maxPreferredBandwidth = 10_000_000L)
        assertNotNull(picked)
        assertEquals("https://cdn.example/live/hd/index.m3u8", picked!!.url)
        // The DVR chooses a lower-bandwidth rendition by default so a second download is less
        // likely to compete with the stream currently playing.
        assertEquals(1_200_000L, HlsPlaylistParser.pickRecordingVariant(variants)?.bandwidth)

        val media = """
            #EXTM3U
            #EXT-X-VERSION:6
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:42
            #EXT-X-MAP:URI="init.mp4"
            #EXT-X-KEY:METHOD=AES-128,URI="../keys/k1.key",IV=0x0000000000000000000000000000002a
            #EXTINF:6.0,
            seg_042.ts
            #EXTINF:5.5,
            seg_043.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val pl = HlsPlaylistParser.parseMediaPlaylist(media, "https://cdn.example/live/hd/index.m3u8")
        assertEquals(6.0, pl.targetDurationSec, 0.01)
        assertEquals(42L, pl.mediaSequence)
        assertTrue(pl.endList)
        assertEquals(2, pl.segments.size)
        assertEquals("https://cdn.example/live/hd/seg_042.ts", pl.segments[0].url)
        assertEquals(43L, pl.segments[1].sequence)
        assertEquals("AES-128", pl.segments[0].key?.method)
        assertEquals("https://cdn.example/live/keys/k1.key", pl.segments[0].key?.uri)
        assertEquals("https://cdn.example/live/hd/init.mp4", pl.segments[0].initMapUrl)
    }

    @Test
    fun hlsRecorderPrefersMuxedAudioAndFlagsExternalAudioRenditions() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="separate",NAME="Persian",DEFAULT=YES,AUTOSELECT=YES,URI="audio/fa.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1800000,RESOLUTION=1280x720,AUDIO="separate",CODECS="avc1.4d401f,mp4a.40.2"
            video-only/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3200000,RESOLUTION=960x540,CODECS="avc1.4d401f,mp4a.40.2"
            muxed/index.m3u8
        """.trimIndent()

        val variants = HlsPlaylistParser.parseMasterVariants(master, "https://cdn.example/live/master.m3u8")
        assertEquals(2, variants.size)
        assertTrue(variants.first { it.url.endsWith("video-only/index.m3u8") }.hasExternalAudio)
        assertEquals("separate", variants.first { it.url.endsWith("video-only/index.m3u8") }.audioGroupId)
        assertFalse(variants.first { it.url.endsWith("muxed/index.m3u8") }.hasExternalAudio)
        assertEquals("https://cdn.example/live/muxed/index.m3u8", HlsPlaylistParser.pickRecordingVariant(variants)?.url)

        val onlyExternal = variants.filter { it.hasExternalAudio }
        assertTrue(HlsPlaylistParser.pickRecordingVariant(onlyExternal)?.hasExternalAudio == true)
        assertNull(HlsPlaylistParser.pickMuxedAudioRecordingVariant(onlyExternal))
        assertEquals(
            "https://cdn.example/live/muxed/index.m3u8",
            HlsPlaylistParser.pickMuxedAudioRecordingVariant(variants)?.url,
        )
    }

    @Test
    fun liveNowFilterMatchesLiveEpgProgrammesAcrossTopics() {
        val chSports = testChannel("s1", "Channel One", "General", tvgId = "ch1.tv")
        val chMovie = testChannel("m1", "CineMax", "Entertainment", tvgId = "cine.tv")
        val chMusic = testChannel("mu1", "VH1 Rock", "Music", tvgId = "vh1.tv")
        val now = 1_700_000_000_000L
        val nowNext = mapOf(
            "ch1.tv" to NowNext(
                now = EpgProgramme("ch1.tv", now - 1000, now + 60_000, "Champions League Football Live", category = "Sports"),
            ),
            "cine.tv" to NowNext(
                now = EpgProgramme("cine.tv", now - 1000, now + 60_000, "Inception", category = "Movie"),
            ),
        )
        val sports = LiveNowFilter.filterChannels(listOf(chSports, chMovie, chMusic), nowNext, LiveTopic.SPORTS)
        assertEquals(1, sports.size)
        assertEquals("s1", sports.first().first.key)

        val music = LiveNowFilter.filterChannels(listOf(chSports, chMovie, chMusic), nowNext, LiveTopic.MUSIC)
        assertEquals(1, music.size)
        assertEquals("mu1", music.first().first.key)
    }

    @Test
    fun logoUrlHelperNormalizesWikimediaImgurFragmentsAndCooldown() {
        // Non-standard Wikimedia thumbnail width (60px / 512px -> HTTP 400) snaps to 250px
        val wiki60 = "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Logo.svg/60px-Logo.svg.png"
        assertEquals(
            "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Logo.svg/250px-Logo.svg.png",
            LogoUrlHelper.normalizeLogoUrl(wiki60, preferredWidthPx = 96),
        )
        val wiki512 = "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Logo.svg/512px-Logo.svg.png"
        assertEquals(
            "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Logo.svg/250px-Logo.svg.png",
            LogoUrlHelper.normalizeLogoUrl(wiki512, preferredWidthPx = 144),
        )
        // Oversized 1920px Wikimedia thumbnail shrinks to 250px (keeps standard widths <= snapped untouched)
        val wiki1920 = "https://upload.wikimedia.org/wikipedia/commons/thumb/1/11/Ch.png/1920px-Ch.png"
        assertEquals(
            "https://upload.wikimedia.org/wikipedia/commons/thumb/1/11/Ch.png/250px-Ch.png",
            LogoUrlHelper.normalizeLogoUrl(wiki1920, preferredWidthPx = 160),
        )
        // Fragment stripping (`logo-rtvi-us.png#676x536`)
        assertEquals(
            "https://cdn.example/logo-rtvi-us.png",
            LogoUrlHelper.normalizeLogoUrl("https://cdn.example/logo-rtvi-us.png#676x536"),
        )
        // Imgur page link & HTTP upgrade
        assertEquals(
            "https://i.imgur.com/AbCd123.png",
            LogoUrlHelper.normalizeLogoUrl("http://imgur.com/AbCd123"),
        )
        assertEquals(
            "https://i.imgur.com/AbCd123.png",
            LogoUrlHelper.normalizeLogoUrl("http://i.imgur.com/AbCd123.png"),
        )
        // Fallback URL for Imgur medium thumbnail & Wikimedia original
        assertEquals(
            "https://i.imgur.com/AbCd123m.png",
            LogoUrlHelper.fallbackUrl("https://i.imgur.com/AbCd123.png", "https://i.imgur.com/AbCd123.png"),
        )
        assertEquals(
            wiki1920,
            LogoUrlHelper.fallbackUrl(
                "https://upload.wikimedia.org/wikipedia/commons/thumb/1/11/Ch.png/250px-Ch.png",
                wiki1920,
            ),
        )
        // Host-aware User-Agent policy
        assertTrue(LogoUrlHelper.userAgentForHost("upload.wikimedia.org").startsWith("FourKingsTV/"))
        assertTrue(LogoUrlHelper.userAgentForHost("i.imgur.com").contains("Chrome/"))

        // Failure cooldown TTL + reset increments cache epoch
        LogoUrlHelper.clearFailureCooldowns()
        val epochBefore = LogoUrlHelper.cacheEpoch()
        val bad = "https://i.imgur.com/dead999.png"
        assertFalse(LogoUrlHelper.isInFailureCooldown(bad, nowMs = 1_000L))
        LogoUrlHelper.markFailed(bad, ttlMs = 60_000L, nowMs = 1_000L)
        assertTrue(LogoUrlHelper.isInFailureCooldown(bad, nowMs = 30_000L))
        assertFalse(LogoUrlHelper.isInFailureCooldown(bad, nowMs = 62_000L))
        LogoUrlHelper.markFailed(bad, ttlMs = 60_000L, nowMs = 1_000L)
        LogoUrlHelper.clearFailureCooldowns()
        assertFalse(LogoUrlHelper.isInFailureCooldown(bad, nowMs = 10_000L))
        assertEquals(epochBefore + 1, LogoUrlHelper.cacheEpoch())
    }

    @Test
    fun xmltvFastTimeParserMatchesUtcCalendarAcrossEdgeCases() {
        val samples = listOf(
            "19700101000000 +0000" to 0L,
            "20240229235959 +0000" to 1_709_251_199_000L, // leap year
            "20261207120000 +0330" to (1_796_644_800_000L - 12_600_000L), // Iran +03:30
            "20261207120000 -0500" to (1_796_644_800_000L + 18_000_000L), // EST -05:00
            "202612071200" to 1_796_644_800_000L, // omitted seconds & offset
        )
        for ((raw, expected) in samples) {
            assertEquals("Mismatch for $raw", expected, XmltvStreamParser.parseXmltvTimeMs(raw))
        }
        assertNull(XmltvStreamParser.parseXmltvTimeMs(null))
        assertNull(XmltvStreamParser.parseXmltvTimeMs("short"))
        assertNull(XmltvStreamParser.parseXmltvTimeMs("20261301000000 +0000")) // invalid month
        assertNull(XmltvStreamParser.parseXmltvTimeMs("20261201250000 +0000")) // invalid hour
    }

    @Test
    fun logoMirrorManifestResolvesAndFallsBackCleanly() {
        LogoUrlHelper.clearMirrorManifest()
        LogoUrlHelper.clearFailureCooldowns()
        val raw = "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Test.png/512px-Test.png"
        val normalized = LogoUrlHelper.normalizeLogoUrl(raw)
        val key = LogoUrlHelper.mirrorKey(normalized)
        assertEquals(16, key.length)

        val manifest = """{"version":1,"base":"logos/","count":2,"entries":{"$key":"$key.webp","bad":"../evil.png"}}"""
        val loaded = LogoUrlHelper.loadMirrorManifestJson(manifest)
        assertEquals(1, loaded)
        assertEquals(1, LogoUrlHelper.mirrorCount())

        val mirrored = "https://4kings6114.github.io/IPTV/logos/$key.webp"
        assertEquals(mirrored, LogoUrlHelper.resolvePreferredLogoUrl(raw))
        // Fallback from mirror resolves directly to the normalized upstream URL
        assertEquals(normalized, LogoUrlHelper.fallbackUrl(mirrored, raw))

        LogoUrlHelper.clearMirrorManifest()
        LogoUrlHelper.clearFailureCooldowns()
    }

    @Test
    fun catchupUrlHelperBuildsAppendDefaultAndFlussonicUrls() {
        val nowMs = 1_796_650_000_000L
        val prog = EpgProgramme(
            channelIdKey = "irib1.ir",
            startMs = nowMs - 7_200_000L,
            stopMs = nowMs - 3_600_000L,
            title = "News 21",
        )
        val tooOld = prog.copy(startMs = nowMs - 10 * 86_400_000L, stopMs = nowMs - 10 * 86_400_000L + 3_600_000L)

        val chAppend = testChannel("irib1", "IRIB 1", "News").copy(
            catchupMode = "append",
            catchupSource = "?utc={utc}&lutc={lutc}&dur={duration}",
            catchupDays = 3,
        )
        assertTrue(CatchupUrlHelper.isProgrammeCatchupAvailable(chAppend, prog, nowMs))
        assertFalse(CatchupUrlHelper.isProgrammeCatchupAvailable(chAppend, tooOld, nowMs))
        val appendUrl = CatchupUrlHelper.buildCatchupUrl(chAppend, "https://cdn.example/live.m3u8", prog, nowMs)
        assertNotNull(appendUrl)
        assertTrue(appendUrl!!.contains("utc=${prog.startMs / 1000L}"))
        assertTrue(appendUrl.contains("dur=3600"))

        val chFlussonic = testChannel("irib3", "IRIB 3", "Sports").copy(
            catchupMode = "flussonic",
            catchupDays = 7,
        )
        val flusUrl = CatchupUrlHelper.buildCatchupUrl(chFlussonic, "https://cdn.example/irib3/index.m3u8", prog, nowMs)
        assertNotNull(flusUrl)
        assertTrue(flusUrl!!.contains("archive-${prog.startMs / 1000L}-3600.m3u8"))
    }

    @Test
    fun keywordAlertMatcherNormalizesPersianArabicAndEnglish() {
        val nowMs = 1_000_000L
        val ch = testChannel("varzesh", "IRIB Varzesh", "Sports", tvgId = "IRIBVarzesh.ir")
        val alerts = listOf(
            KeywordAlert(id = "a1", keyword = "دربی تهران", enabled = true),
            KeywordAlert(id = "a2", keyword = "champions", enabled = true),
            KeywordAlert(id = "a3", keyword = "اخبار", enabled = false),
        )
        val progs = mapOf(
            "iribvarzesh.ir" to listOf(
                EpgProgramme("iribvarzesh.ir", nowMs + 60_000L, nowMs + 7_200_000L, "فوتبال: دربي\u200cتهران زنده"),
                EpgProgramme("iribvarzesh.ir", nowMs + 3_600_000L, nowMs + 10_800_000L, "UEFA Champions League Final"),
                EpgProgramme("iribvarzesh.ir", nowMs + 120_000L, nowMs + 600_000L, "اخبار ورزشی"),
            ),
        )
        val matches = KeywordAlertMatcher.findMatches(alerts, listOf(ch), progs, nowMs)
        assertEquals(2, matches.size)
        assertEquals("a1", matches[0].alert.id)
        assertEquals("a2", matches[1].alert.id)
    }

    @Test
    fun m3uParserExtractsCatchupAttributesAndWebDavResolvesHttps() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="IRIB1.ir" group-title="Persian" catchup="append" catchup-source="?utc={utc}&dur={duration}" catchup-days="5",IRIB 1
            https://cdn.example/irib1.m3u8
            #EXTINF:-1 tvg-id="IRIB2.ir" group-title="Persian" catchup="flussonic" tvg-rec="3",IRIB 2
            https://cdn.example/irib2/index.m3u8
        """.trimIndent()
        val parsed = M3uParser.parseRaw(m3u)
        val channels = M3uParser.buildChannelsWithMirrors("persian", parsed)
        assertEquals(2, channels.size)
        assertEquals("append", channels[0].catchupMode)
        assertEquals("?utc={utc}&dur={duration}", channels[0].catchupSource)
        assertEquals(5, channels[0].catchupDays)
        assertEquals("flussonic", channels[1].catchupMode)
        assertEquals(3, channels[1].catchupDays)

        val dav = WebDavSyncClient(okhttp3.OkHttpClient())
        assertEquals(
            "https://cloud.example/remote.php/dav/files/u/${WebDavSyncClient.DEFAULT_FILE_NAME}",
            dav.resolveTargetUrl("https://cloud.example/remote.php/dav/files/u/"),
        )
        val rejected = runCatching { dav.resolveTargetUrl("http://insecure.example/dav/") }.isFailure
        assertTrue(rejected)
    }

    @Test
    fun smartIpv4FirstDnsOrdersIpv4AheadOfIpv6WithFallback() {
        val v6a = java.net.InetAddress.getByAddress("cdn.example", ByteArray(16).apply { this[0] = 0x26; this[15] = 1 })
        val v4a = java.net.InetAddress.getByAddress("cdn.example", byteArrayOf(1, 2, 3, 4))
        val v6b = java.net.InetAddress.getByAddress("cdn.example", ByteArray(16).apply { this[0] = 0x26; this[15] = 2 })
        val v4b = java.net.InetAddress.getByAddress("cdn.example", byteArrayOf(5, 6, 7, 8))

        val input = listOf(v6a, v4a, v6b, v4b)
        // Disabled -> preserves original system order
        assertEquals(input, SmartIpv4FirstDns.orderAddresses(input, preferIpv4 = false))
        // Enabled -> IPv4 first, IPv6 retained as fallback
        assertEquals(listOf(v4a, v4b, v6a, v6b), SmartIpv4FirstDns.orderAddresses(input, preferIpv4 = true))
        // IPv6-only -> preserved untouched
        val v6Only = listOf(v6a, v6b)
        assertEquals(v6Only, SmartIpv4FirstDns.orderAddresses(v6Only, preferIpv4 = true))
        assertEquals(0x88, VideoPrioritySocketFactory.DSCP_AF41_VIDEO)
    }

    @Test
    fun mirrorQosRankerPrefersFastReliableHostAndIgnoresStaleStats() {
        val now = 1_800_000_000_000L
        val sources = listOf(
            StreamSource(url = "https://slow.example/live.m3u8", label = "Primary"),
            StreamSource(url = "https://fast.example/live.m3u8", label = "Backup 1"),
            StreamSource(url = "https://dead.example/live.m3u8", label = "Backup 2"),
        )
        // Without stats -> keeps original playlist order
        assertEquals(listOf(0, 1, 2), MirrorQosRanker.rankMirrorIndices(sources, emptyMap(), now))

        val qos = mapOf(
            "slow.example" to HostQosStats("slow.example", okCount = 4, errorCount = 4, avgTtffMs = 4_800L, lastHttpCode = 502, updatedAt = now - 60_000L),
            "fast.example" to HostQosStats("fast.example", okCount = 10, errorCount = 0, avgTtffMs = 350L, lastHttpCode = 200, updatedAt = now - 60_000L),
            "dead.example" to HostQosStats("dead.example", okCount = 0, errorCount = 5, avgTtffMs = 0L, lastHttpCode = 403, updatedAt = now - 60_000L),
        )
        assertEquals(listOf(1, 0, 2), MirrorQosRanker.rankMirrorIndices(sources, qos, now))
        assertEquals(1, MirrorQosRanker.bestInitialMirrorIndex(sources, qos, now))

        // Stale stats (>7 days old) reset to neutral -> original order restored
        val stale = qos.mapValues { (_, v) -> v.copy(updatedAt = now - 10L * 86_400_000L) }
        assertEquals(listOf(0, 1, 2), MirrorQosRanker.rankMirrorIndices(sources, stale, now))
    }

    @Test
    fun timeshiftTeeDetectsMpegTsAndSkipsManifestsAndCiphertext() {
        val validTs = ByteArray(376)
        validTs[0] = 0x47
        validTs[188] = 0x47
        assertTrue(TimeshiftBufferEngine.isLikelyMpegTs(validTs))

        val validM2ts = ByteArray(200)
        validM2ts[4] = 0x47
        validM2ts[196] = 0x47
        assertTrue(TimeshiftBufferEngine.isLikelyMpegTs(validM2ts))

        // Simulated AES-128 encrypted segment (missing 0x47 sync bytes)
        val encrypted = ByteArray(376) { i -> ((i * 37 + 13) and 0xFF).toByte() }
        encrypted[0] = 0x12
        assertFalse(TimeshiftBufferEngine.isLikelyMpegTs(encrypted))
        assertFalse(TimeshiftBufferEngine.isLikelyMpegTs(ByteArray(100)))

        assertTrue(TimeshiftBufferEngine.shouldSkipUri("https://cdn.example/live/index.m3u8?token=abc"))
        assertTrue(TimeshiftBufferEngine.shouldSkipUri("https://cdn.example/live/enc.key"))
        assertTrue(TimeshiftBufferEngine.shouldSkipUri("https://cdn.example/live/chunk", "application/vnd.apple.mpegurl"))
        assertTrue(TimeshiftBufferEngine.shouldSkipUri("file:///data/cache/timeshift/ts_0.ts"))
        assertFalse(TimeshiftBufferEngine.shouldSkipUri("https://cdn.example/live/seg001.ts", "video/mp2t"))

        assertEquals(BufferPreset.ULTRA_STABLE, BufferPreset.fromId("ultra"))
        assertEquals(MaxStreamQuality.P720, MaxStreamQuality.fromId("720"))
        assertEquals(MaxStreamQuality.AUTO, MaxStreamQuality.fromId("unknown"))
    }

    @Test
    fun parentalLockUsesPbkdf2UpgradesLegacyHashAndEnforcesLockout() {
        val salt = ParentalLock.generateSalt()
        val modern = ParentalLock.hashPin("2468", salt)
        assertTrue(modern.startsWith("pbkdf2\$120000\$"))
        assertFalse(ParentalLock.needsHashUpgrade(modern))
        assertTrue(ParentalLock.verifyPin("2468", salt, modern))
        assertFalse(ParentalLock.verifyPin("1357", salt, modern))

        // Legacy v0.3/v0.4.1 SHA-256 hash remains verifiable and flagged for automatic upgrade
        val legacy = ParentalLock.legacyHashPin("9012", salt)
        assertEquals(64, legacy.length)
        assertTrue(ParentalLock.needsHashUpgrade(legacy))
        assertTrue(ParentalLock.verifyPin("9012", salt, legacy))
        assertFalse(ParentalLock.verifyPin("0000", salt, legacy))

        // Progressive brute-force cooldown triggers on 5th consecutive failure
        ParentalLock.resetAttempts()
        val t0 = 1_000_000L
        repeat(4) { assertEquals(0, ParentalLock.recordFailedAttempt(t0)) }
        val wait5 = ParentalLock.recordFailedAttempt(t0)
        assertEquals(15, wait5)
        assertTrue(ParentalLock.remainingLockoutSec(t0 + 1_000L) in 14..15)
        assertEquals(0, ParentalLock.remainingLockoutSec(t0 + 20_000L))
        ParentalLock.resetAttempts()
        assertEquals(0, ParentalLock.remainingLockoutSec(t0))
    }

    @Test
    fun releaseUpdateAllowlistsOfficialGitHubUrlsAndRejectsUntrustedHosts() {
        assertTrue(
            BuildSummaryParser.isTrustedReleaseAssetUrl(
                "https://github.com/4kings6114/IPTV/releases/download/v0.4.2/4kings-tv-0.4.2-arm64-v8a.apk"
            )
        )
        assertTrue(
            BuildSummaryParser.isTrustedReleaseAssetUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/foo.apk"
            )
        )
        assertFalse(
            BuildSummaryParser.isTrustedReleaseAssetUrl(
                "https://github.com/evil/repo/releases/download/v1.0.0/malware.apk"
            )
        )
        assertFalse(BuildSummaryParser.isTrustedReleaseAssetUrl("https://evil.example/app.apk"))
        assertFalse(
            BuildSummaryParser.isTrustedReleaseAssetUrl(
                "http://github.com/4kings6114/IPTV/releases/download/v0.4.2/app.apk"
            )
        )
        assertFalse(
            BuildSummaryParser.isTrustedReleaseAssetUrl(
                "https://user:pass@github.com/4kings6114/IPTV/releases/download/v0.4.2/app.apk"
            )
        )
        val evilJson = """
            {
              "tag_name": "v9.9.9",
              "html_url": "https://phishing.example/release",
              "assets": [
                {"name": "SHA256SUMS.txt", "size": 100, "browser_download_url": "https://evil.example/SHA256SUMS.txt"},
                {"name": "4kings-tv-9.9.9-arm64-v8a.apk", "size": 5000000, "browser_download_url": "https://evil.example/evil.apk"}
              ]
            }
        """.trimIndent()
        val parsed = BuildSummaryParser.parseReleaseUpdate(evilJson, "0.4.2", "arm64-v8a")!!
        assertNull(parsed.apkDownloadUrl)
        assertNull(parsed.sha256SumsUrl)
        assertEquals(RepoCatalog.repoWebUrl, parsed.htmlUrl)
        assertEquals(
            "4kings-tv-0.4.2.apk",
            io.github.fourkings6114.iptv.update.ApkUpdater.sanitizeApkName("../../evil", "https://github.com/x", "0.4.2"),
        )
    }

    @Test
    fun dlnaAndExternalUrlValidatorsBlockSsrfLoopbackAndUnsafeSchemes() {
        assertTrue(io.github.fourkings6114.iptv.cast.DlnaCastEngine.isPrivateLanHttp("http://192.168.1.50:9197/dmr"))
        assertTrue(io.github.fourkings6114.iptv.cast.DlnaCastEngine.isPrivateLanHttp("http://10.0.0.12:8060/"))
        assertFalse(io.github.fourkings6114.iptv.cast.DlnaCastEngine.isPrivateLanHttp("http://127.0.0.1:8080/ctrl"))
        assertFalse(io.github.fourkings6114.iptv.cast.DlnaCastEngine.isPrivateLanHttp("http://localhost:8080/ctrl"))
        assertFalse(io.github.fourkings6114.iptv.cast.DlnaCastEngine.isPrivateLanHttp("http://[::1]:8080/ctrl"))
        assertFalse(io.github.fourkings6114.iptv.cast.DlnaCastEngine.isPrivateLanHttp("http://169.254.169.254/latest/meta-data/"))
        assertFalse(io.github.fourkings6114.iptv.cast.DlnaCastEngine.isPrivateLanHttp("https://8.8.8.8/ctrl"))
        assertFalse(io.github.fourkings6114.iptv.cast.DlnaCastEngine.isPrivateLanHttp("file:///etc/passwd"))
        assertFalse(io.github.fourkings6114.iptv.cast.DlnaCastEngine.isPrivateLanHttp("http://user:pw@192.168.1.2/dmr"))

        assertTrue(StreamUrlHelper.isSafeExternalStreamUrl("https://cdn.example/live.m3u8"))
        assertTrue(StreamUrlHelper.isSafeExternalStreamUrl("http://192.168.1.20/stream.ts"))
        assertTrue(StreamUrlHelper.isSafeExternalStreamUrl("rtsp://cam.example:554/live"))
        assertTrue(StreamUrlHelper.isSafeExternalStreamUrl("rtmp://cdn.example/live"))
        assertTrue(StreamUrlHelper.isSafeExternalStreamUrl("udp://239.0.0.1:1234"))
        assertFalse(StreamUrlHelper.isSafeExternalStreamUrl("file:///data/local/tmp/a.mp4"))
        assertFalse(StreamUrlHelper.isSafeExternalStreamUrl("content://io.github.fourkings6114.iptv.fileprovider/x"))
        assertFalse(StreamUrlHelper.isSafeExternalStreamUrl("javascript:alert(1)"))
        assertFalse(StreamUrlHelper.isSafeExternalStreamUrl("https://cdn.example/a\r\nX-Bad: 1"))
    }

    @Test
    fun xmltvAndWebDavEnforceBoundedStreamLimits() {
        val oversized = ("<tv>" + " ".repeat(4096) + "</tv>").toByteArray(Charsets.UTF_8)
        val gzipOut = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(gzipOut).use { it.write(oversized) }
        val bombed = runCatching {
            XmltvStreamParser.parseStream(
                rawStream = java.io.ByteArrayInputStream(gzipOut.toByteArray()),
                nowMs = 1_800_000_000_000L,
                maxExpandedBytes = 1024L,
                onBatch = {},
            )
        }.isFailure
        assertTrue(bombed)

        val small = "hello".toByteArray(Charsets.UTF_8)
        assertEquals(
            "hello",
            WebDavSyncClient.readBoundedBytes(java.io.ByteArrayInputStream(small), maxBytes = 16).toString(Charsets.UTF_8),
        )
        val tooBig = runCatching {
            WebDavSyncClient.readBoundedBytes(java.io.ByteArrayInputStream(ByteArray(32)), maxBytes = 16)
        }.isFailure
        assertTrue(tooBig)
    }
}
