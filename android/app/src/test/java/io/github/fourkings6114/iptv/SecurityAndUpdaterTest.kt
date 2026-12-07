package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.BuildSummaryParser
import io.github.fourkings6114.iptv.data.CatchupUrlHelper
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.KeywordAlert
import io.github.fourkings6114.iptv.data.KeywordAlertMatcher
import io.github.fourkings6114.iptv.data.ParentalLock
import io.github.fourkings6114.iptv.data.StreamSource
import io.github.fourkings6114.iptv.data.StreamUrlHelper
import io.github.fourkings6114.iptv.data.SubtitleSizePreset
import io.github.fourkings6114.iptv.data.SubtitleStylePreset
import io.github.fourkings6114.iptv.update.ApkUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests for security-critical updater logic, PBKDF2 parental PIN locking,
 * release-notes parsing, catch-up URL templating, Persian/Arabic keyword alert matching,
 * Pluto TV stream URL normalization, and subtitle presets.
 */
class SecurityAndUpdaterTest {

    private fun sampleChannel(
        key: String = "ch-1",
        tvgId: String = "IRIB3.ir",
        catchupMode: String = "",
        catchupSource: String = "",
        catchupDays: Int = 3,
    ) = Channel(
        key = key,
        packId = "full",
        name = "IRIB 3",
        cleanName = "IRIB 3",
        group = "ورزشی - فارسی",
        tvgId = tvgId,
        originalTvgId = tvgId,
        canonicalId = tvgId.lowercase(),
        logoUrl = "",
        quality = "FHD",
        language = "fa",
        country = "ir",
        number = 3,
        sources = listOf(StreamSource(url = "https://cdn.example.com/irib3/index.m3u8", label = "Primary")),
        catchupMode = catchupMode,
        catchupSource = catchupSource,
        catchupDays = catchupDays,
    )

    @Test
    fun parseReleaseUpdate_prefersOwnerReleaseOverCiApkRegardlessOfOrder() {
        val json = """
            {
              "tag_name": "v0.4.4",
              "html_url": "https://github.com/4kings6114/IPTV/releases/tag/v0.4.4",
              "published_at": "2026-12-07T20:00:00Z",
              "body": "### تازه‌ها در `v0.4.4`\n- **آپدیتر امن:** تأیید امضای دیجیتال\n- **زیرنویس:** تنظیم اندازه و رنگ\n### امکانات اصلی\n- مورد دیگر",
              "assets": [
                {
                  "name": "4kings-tv-0.4.4-arm64-v8a-ci.apk",
                  "size": 6500000,
                  "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.4.4/4kings-tv-0.4.4-arm64-v8a-ci.apk"
                },
                {
                  "name": "4kings-tv-0.4.4-arm64-v8a.apk",
                  "size": 6580000,
                  "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.4.4/4kings-tv-0.4.4-arm64-v8a.apk"
                },
                {
                  "name": "4kings-tv-0.4.4-universal-ci.apk",
                  "size": 11000000,
                  "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.4.4/4kings-tv-0.4.4-universal-ci.apk"
                },
                {
                  "name": "SHA256SUMS.txt",
                  "size": 383,
                  "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.4.4/SHA256SUMS.txt"
                }
              ]
            }
        """.trimIndent()

        val info = BuildSummaryParser.parseReleaseUpdate(json, currentVersion = "0.4.3", preferredAbi = "arm64-v8a")
        assertNotNull(info)
        assertEquals("4kings-tv-0.4.4-arm64-v8a.apk", info!!.apkFileName)
        assertFalse(BuildSummaryParser.isEphemeralCiApk(info.apkFileName))
        assertTrue(info.isNewer)
        assertNotNull(info.sha256SumsUrl)

        val reversed = """
            {
              "tag_name": "v0.4.4",
              "html_url": "https://github.com/4kings6114/IPTV/releases/tag/v0.4.4",
              "assets": [
                {
                  "name": "4kings-tv-0.4.4-arm64-v8a.apk",
                  "size": 6580000,
                  "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.4.4/4kings-tv-0.4.4-arm64-v8a.apk"
                },
                {
                  "name": "4kings-tv-0.4.4-arm64-v8a-ci.apk",
                  "size": 6500000,
                  "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.4.4/4kings-tv-0.4.4-arm64-v8a-ci.apk"
                }
              ]
            }
        """.trimIndent()
        val infoRev = BuildSummaryParser.parseReleaseUpdate(reversed, currentVersion = "0.4.3", preferredAbi = "arm64-v8a")
        assertEquals("4kings-tv-0.4.4-arm64-v8a.apk", infoRev!!.apkFileName)
    }

    @Test
    fun parseReleaseUpdate_blocksUntrustedDownloadHostsAndHttp() {
        val json = """
            {
              "tag_name": "v9.9.9",
              "html_url": "https://evil.example.com/fake",
              "assets": [
                {
                  "name": "4kings-tv-9.9.9-arm64-v8a.apk",
                  "size": 6580000,
                  "browser_download_url": "https://evil.example.com/4kings-tv-9.9.9-arm64-v8a.apk"
                },
                {
                  "name": "4kings-tv-9.9.9-universal.apk",
                  "size": 11000000,
                  "browser_download_url": "http://github.com/4kings6114/IPTV/releases/download/v9.9.9/4kings-tv-9.9.9-universal.apk"
                }
              ]
            }
        """.trimIndent()
        val info = BuildSummaryParser.parseReleaseUpdate(json, currentVersion = "0.4.4", preferredAbi = "arm64-v8a")
        assertNotNull(info)
        assertNull(info!!.apkDownloadUrl)
        assertTrue(info.htmlUrl.startsWith("https://github.com/4kings6114/IPTV"))
    }

    @Test
    fun summarizeReleaseNotes_extractsCleanWhatsNewBulletsOnly() {
        val body = """
            ## 4Kings TV v0.4.4
            - Signing mode: **`owner-release`**

            ### تازه‌ها در `v0.4.4`
            - **تأیید امضای APK:** مقایسه گواهی امضای دیجیتال
            - **تنظیم زیرنویس:** انتخاب اندازه و رنگ `CaptionStyleCompat`

            ### امکانات اصلی
            - مورد قدیمی نباید بیاید
        """.trimIndent()
        val bullets = BuildSummaryParser.summarizeReleaseNotes(body, maxLines = 5)
        assertEquals(2, bullets.size)
        assertTrue(bullets[0].startsWith("تأیید امضای APK:"))
        assertFalse(bullets[0].contains("**"))
        assertFalse(bullets[1].contains("`"))
    }

    @Test
    fun apkUpdater_sanitizeApkName_preventsPathTraversal() {
        assertEquals(
            "4kings-tv-0.4.4-arm64-v8a.apk",
            ApkUpdater.sanitizeApkName("4kings-tv-0.4.4-arm64-v8a.apk", "", "0.4.4"),
        )
        val traversed = ApkUpdater.sanitizeApkName("../../evil\\..\\app.apk", "", "0.4.4")
        assertFalse(traversed.contains("/"))
        assertFalse(traversed.contains("\\"))
        assertFalse(traversed.contains(".."))
        assertTrue(traversed.endsWith(".apk"))
        assertEquals(
            "4kings-tv-0.4.4.apk",
            ApkUpdater.sanitizeApkName("not_an_apk.txt", "", "0.4.4"),
        )
    }

    @Test
    fun apkUpdater_hasMatchingSignerDigest_handlesCaseRotationAndRejectsMismatch() {
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        val c = "c".repeat(64)
        assertTrue(ApkUpdater.hasMatchingSignerDigest(setOf(a), setOf(a.uppercase())))
        assertTrue(ApkUpdater.hasMatchingSignerDigest(setOf(a, b), setOf(b, c)))
        assertFalse(ApkUpdater.hasMatchingSignerDigest(setOf(a), setOf(c)))
        assertFalse(ApkUpdater.hasMatchingSignerDigest(emptySet(), setOf(a)))
        assertFalse(ApkUpdater.hasMatchingSignerDigest(setOf("not-a-sha256"), setOf("not-a-sha256")))
    }

    @Test
    fun parentalLock_pbkdf2AndLegacyMigrationVerification() {
        assertTrue(ParentalLock.isValidPin("0429"))
        assertFalse(ParentalLock.isValidPin("123"))
        assertFalse(ParentalLock.isValidPin("12a4"))

        val salt = ParentalLock.generateSalt()
        assertEquals(32, salt.length)
        val hash = ParentalLock.hashPin("2580", salt)
        assertTrue(hash.startsWith("pbkdf2$"))
        assertFalse(ParentalLock.needsHashUpgrade(hash))
        assertTrue(ParentalLock.verifyPin("2580", salt, hash))
        assertFalse(ParentalLock.verifyPin("2581", salt, hash))

        val legacy = ParentalLock.legacyHashPin("1357", salt)
        assertTrue(ParentalLock.needsHashUpgrade(legacy))
        assertTrue(ParentalLock.verifyPin("1357", salt, legacy))
        assertFalse(ParentalLock.verifyPin("9999", salt, legacy))
    }

    @Test
    fun catchupUrlHelper_buildsFlussonicAndShiftArchiveUrls() {
        val nowMs = 1_700_000_000_000L
        val prog = EpgProgramme(
            channelIdKey = "irib3.ir",
            startMs = nowMs - 3_600_000L,
            stopMs = nowMs - 1_800_000L,
            title = "Football Live",
        )
        val flussonic = sampleChannel(catchupMode = "flussonic", catchupDays = 3)
        assertTrue(CatchupUrlHelper.isProgrammeCatchupAvailable(flussonic, prog, nowMs))
        val url = CatchupUrlHelper.buildCatchupUrl(
            flussonic,
            "https://cdn.example.com/irib3/index.m3u8?token=abc",
            prog,
            nowMs,
        )
        assertEquals(
            "https://cdn.example.com/irib3/archive-${prog.startMs / 1000}-1800.m3u8?token=abc",
            url,
        )

        val blocked = CatchupUrlHelper.buildCatchupUrl(flussonic, "file:///etc/passwd", prog, nowMs)
        assertNull(blocked)
    }

    @Test
    fun keywordAlertMatcher_normalizesArabicYehKafAndZwnj() {
        assertEquals("فوتبال کی روش", KeywordAlertMatcher.normalizeForMatch("فوتبال كيروش".replace("كيروش", "كي\u200Cروش")))
        val ch = sampleChannel()
        val now = 1_000_000L
        val alerts = listOf(
            KeywordAlert(id = "a1", keyword = "پرسپولیس", enabled = true),
            KeywordAlert(id = "a2", keyword = "خاموش", enabled = false),
        )
        val progs = mapOf(
            "irib3.ir" to listOf(
                EpgProgramme(channelIdKey = "irib3.ir", startMs = now + 1000, stopMs = now + 90_000, title = "پخش زنده پرسپوليس تهران"),
                EpgProgramme(channelIdKey = "irib3.ir", startMs = now + 1000, stopMs = now + 90_000, title = "برنامه خاموش"),
                EpgProgramme(channelIdKey = "irib3.ir", startMs = now - 90_000, stopMs = now - 1000, title = "پخش گذشته پرسپولیس"),
            )
        )
        val hits = KeywordAlertMatcher.findMatches(alerts, listOf(ch), progs, nowMs = now)
        assertEquals(1, hits.size)
        assertEquals("a1", hits[0].alert.id)
    }

    @Test
    fun streamUrlHelper_normalizesPlutoPlaceholders() {
        val cid = "5f4d878d3d19b30007d2e782"
        val raw = "https://service-stitcher.clusters.pluto.tv/v1/stitch/embed/hls/channel/$cid/master.m3u8?deviceId=channel&channel_id=channel"
        val fixed = StreamUrlHelper.normalizeUrl(raw) { "00000000-0000-4000-8000-000000000001" }
        assertTrue(fixed.contains("deviceId=00000000-0000-4000-8000-000000000001"))
        assertTrue(fixed.contains("channel_id=$cid"))
        assertTrue(fixed.contains("sid=00000000-0000-4000-8000-000000000001"))
    }

    @Test
    fun subtitlePresets_roundTripByIdWithSafeFallback() {
        assertEquals(SubtitleSizePreset.LARGE, SubtitleSizePreset.fromId("large"))
        assertEquals(SubtitleSizePreset.NORMAL, SubtitleSizePreset.fromId("unknown"))
        assertEquals(SubtitleStylePreset.CINEMA_YELLOW, SubtitleStylePreset.fromId("yellow"))
        assertEquals(SubtitleStylePreset.DARK_BOX, SubtitleStylePreset.fromId(null))
    }
}
