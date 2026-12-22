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

    @Test
    fun parseReleaseUpdate_strictlySeparatesStandardAndFossFlavors() {
        val json = """
            {
              "tag_name": "v0.4.5",
              "html_url": "https://github.com/4kings6114/IPTV/releases/tag/v0.4.5",
              "body": "### تازه‌ها در `v0.4.5`\n- Dual flavor",
              "published_at": "2026-12-07T22:00:00Z",
              "assets": [
                {
                  "name": "4kings-tv-0.4.5-foss-arm64-v8a.apk",
                  "size": 5800000,
                  "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.4.5/4kings-tv-0.4.5-foss-arm64-v8a.apk"
                },
                {
                  "name": "4kings-tv-0.4.5-arm64-v8a.apk",
                  "size": 6150000,
                  "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.4.5/4kings-tv-0.4.5-arm64-v8a.apk"
                },
                {
                  "name": "SHA256SUMS.txt",
                  "size": 700,
                  "browser_download_url": "https://github.com/4kings6114/IPTV/releases/download/v0.4.5/SHA256SUMS.txt"
                }
              ]
            }
        """.trimIndent()
        val std = BuildSummaryParser.parseReleaseUpdate(json, "0.4.4", "arm64-v8a", preferFoss = false)!!
        assertEquals("4kings-tv-0.4.5-arm64-v8a.apk", std.apkFileName)
        assertFalse(BuildSummaryParser.isFossApk(std.apkFileName))
        val foss = BuildSummaryParser.parseReleaseUpdate(json, "0.4.4", "arm64-v8a", preferFoss = true)!!
        assertEquals("4kings-tv-0.4.5-foss-arm64-v8a.apk", foss.apkFileName)
        assertTrue(BuildSummaryParser.isFossApk(foss.apkFileName))
        assertTrue(foss.isNewer)
    }

    @Test
    fun customSourceStore_validatesUrls_andExcludesLocalFromBackup() {
        assertTrue(io.github.fourkings6114.iptv.data.CustomSourceStore.isSafeRemoteSourceUrl("https://example.org/list.m3u8"))
        assertTrue(io.github.fourkings6114.iptv.data.CustomSourceStore.isSafeRemoteSourceUrl("http://iptv.example.com:8080/tv.m3u"))
        assertFalse(io.github.fourkings6114.iptv.data.CustomSourceStore.isSafeRemoteSourceUrl("file:///etc/passwd"))
        assertFalse(io.github.fourkings6114.iptv.data.CustomSourceStore.isSafeRemoteSourceUrl("javascript:alert(1)"))
        assertFalse(io.github.fourkings6114.iptv.data.CustomSourceStore.isSafeRemoteSourceUrl("https://user:pass@example.org/list.m3u"))
        assertFalse(io.github.fourkings6114.iptv.data.CustomSourceStore.isSafeRemoteSourceUrl("http://169.254.169.254/latest/meta-data/"))
        assertFalse(io.github.fourkings6114.iptv.data.CustomSourceStore.isSafeRemoteSourceUrl("http://127.0.0.1:8080/local.m3u"))

        val remote = io.github.fourkings6114.iptv.data.CustomSource(
            id = "src_remote1",
            name = "My IPTV",
            m3uUrl = "https://example.org/tv.m3u",
            xmltvUrl = "https://example.org/epg.xml.gz",
            isLocal = false,
            channelCount = 12,
        )
        val local = io.github.fourkings6114.iptv.data.CustomSource(
            id = "src_local1",
            name = "USB File",
            isLocal = true,
            channelCount = 5,
        )
        val backupArr = io.github.fourkings6114.iptv.data.CustomSourceStore.encodeList(
            listOf(remote, local),
            includeLocal = false,
        )
        assertEquals(1, backupArr.length())
        val decoded = io.github.fourkings6114.iptv.data.CustomSourceStore.decodeArray(backupArr, allowLocal = false)
        assertEquals(1, decoded.size)
        assertEquals("src_remote1", decoded[0].id)
        assertEquals("custom:src_remote1", decoded[0].toPlaylistPack().id)
        assertEquals("custom_epg:src_remote1", decoded[0].toPlaylistPack().epgPath)
        assertEquals("epg/guide.xml.gz", local.toPlaylistPack().epgPath)

        val safeQuery = io.github.fourkings6114.iptv.data.CustomSource(
            id = "src_safeq1",
            name = "Public regional list",
            m3uUrl = "https://example.org/list.m3u?lang=fa&format=m3u",
        )
        val credentialQuery = io.github.fourkings6114.iptv.data.CustomSource(
            id = "src_secret1",
            name = "Account playlist",
            m3uUrl = "https://iptv.example/get.php?username=alice&password=private&type=m3u_plus",
        )
        val signedUrl = io.github.fourkings6114.iptv.data.CustomSource(
            id = "src_signed1",
            name = "Signed playlist",
            m3uUrl = "https://cdn.example/guide.m3u8?X-Amz-Signature=secret&X-Amz-Credential=account",
        )
        val credentialPath = io.github.fourkings6114.iptv.data.CustomSource(
            id = "src_pathsec",
            name = "Provider stream path",
            m3uUrl = "https://iptv.example/live/alice/private-pass/1234.ts",
        )
        val encodedCredentialPath = io.github.fourkings6114.iptv.data.CustomSource(
            id = "src_encpath1",
            name = "Encoded provider path",
            m3uUrl = "https://iptv.example/live%2Falice%2Fprivate-pass%2F1234.ts",
        )
        val credentialedEpg = io.github.fourkings6114.iptv.data.CustomSource(
            id = "src_epgsec1",
            name = "Guide with token",
            m3uUrl = "https://example.org/list.m3u",
            xmltvUrl = "https://guide.example/guide.xml?access-key-id=private",
        )
        assertTrue(io.github.fourkings6114.iptv.data.CustomSourceStore.isBackupSafeRemoteSourceUrl(safeQuery.m3uUrl))
        assertFalse(io.github.fourkings6114.iptv.data.CustomSourceStore.isBackupSafeRemoteSourceUrl(credentialQuery.m3uUrl))
        assertFalse(io.github.fourkings6114.iptv.data.CustomSourceStore.isBackupSafeRemoteSourceUrl(signedUrl.m3uUrl))
        assertFalse(io.github.fourkings6114.iptv.data.CustomSourceStore.isBackupSafeRemoteSourceUrl(credentialPath.m3uUrl))
        assertFalse(io.github.fourkings6114.iptv.data.CustomSourceStore.isBackupSafeRemoteSourceUrl(encodedCredentialPath.m3uUrl))
        assertFalse(io.github.fourkings6114.iptv.data.CustomSourceStore.isBackupSafeRemoteSourceUrl(credentialedEpg.xmltvUrl))
        val backupEncoding = io.github.fourkings6114.iptv.data.CustomSourceStore.encodeBackupList(
            listOf(remote, safeQuery, credentialQuery, signedUrl, credentialPath, encodedCredentialPath, credentialedEpg, local),
        )
        assertEquals(2, backupEncoding.sources.length())
        assertEquals(5, backupEncoding.omittedCredentialedSources)
        val backupSourcesJson = backupEncoding.sources.toString()
        for (secret in listOf("alice", "private", "private-pass", "access-key-id")) {
            assertFalse(backupSourcesJson.contains(secret, ignoreCase = true))
        }

        // Bounded UTF-8 reader enforces safety limit
        val okText = io.github.fourkings6114.iptv.data.CustomSourceStore.readBoundedUtf8(
            "#EXTM3U\n".byteInputStream(),
            maxBytes = 32,
        )
        assertEquals("#EXTM3U\n", okText)
        var threw = false
        try {
            io.github.fourkings6114.iptv.data.CustomSourceStore.readBoundedUtf8(
                ByteArray(64).inputStream(),
                maxBytes = 32,
            )
        } catch (_: java.io.IOException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun appFontScale_andBatteryFriendlyDefaults_v050() {
        assertEquals(io.github.fourkings6114.iptv.data.AppFontScale.SMALL, io.github.fourkings6114.iptv.data.AppFontScale.fromId("small"))
        assertEquals(io.github.fourkings6114.iptv.data.AppFontScale.NORMAL, io.github.fourkings6114.iptv.data.AppFontScale.fromId("normal"))
        assertEquals(io.github.fourkings6114.iptv.data.AppFontScale.LARGE, io.github.fourkings6114.iptv.data.AppFontScale.fromId("large"))
        assertEquals(io.github.fourkings6114.iptv.data.AppFontScale.XLARGE, io.github.fourkings6114.iptv.data.AppFontScale.fromId("xlarge"))
        assertEquals(io.github.fourkings6114.iptv.data.AppFontScale.HUGE, io.github.fourkings6114.iptv.data.AppFontScale.fromId("huge"))
        assertEquals(io.github.fourkings6114.iptv.data.AppFontScale.MAXIMUM, io.github.fourkings6114.iptv.data.AppFontScale.fromId("max"))
        assertEquals(6, io.github.fourkings6114.iptv.data.AppFontScale.entries.size)
        assertEquals(io.github.fourkings6114.iptv.data.AppFontScale.NORMAL, io.github.fourkings6114.iptv.data.AppFontScale.fromId("unknown"))
        assertEquals(io.github.fourkings6114.iptv.data.AppFontScale.NORMAL, io.github.fourkings6114.iptv.data.AppFontScale.fromId(null))

        val accents = io.github.fourkings6114.iptv.data.AccentPreset.entries
        assertEquals(16, accents.size)
        assertEquals(16, accents.map { it.id }.toSet().size)
        assertEquals(io.github.fourkings6114.iptv.data.AccentPreset.CORAL, io.github.fourkings6114.iptv.data.AccentPreset.fromId("coral"))
        assertEquals(io.github.fourkings6114.iptv.data.AccentPreset.SILVER, io.github.fourkings6114.iptv.data.AccentPreset.fromId("silver"))
        assertEquals(io.github.fourkings6114.iptv.data.AccentPreset.SAPPHIRE, io.github.fourkings6114.iptv.data.AccentPreset.fromId("unknown"))

        val defaults = io.github.fourkings6114.iptv.data.UserSettings()
        assertEquals(true, defaults.smartWeakNetworkMode)
        assertEquals(
            io.github.fourkings6114.iptv.data.BufferPreset.WEAK_NETWORK,
            io.github.fourkings6114.iptv.data.BufferPreset.fromId("weak_net"),
        )
        assertEquals("app_updates_headsup_v2", io.github.fourkings6114.iptv.data.SyncWorker.UPDATE_CHANNEL_ID)

        // Verify WeakNetworkAdvisor progressive anti-stall ladder & smooth step-up recovery
        val advisor = io.github.fourkings6114.iptv.data.WeakNetworkAdvisor(windowMs = 60_000L, recoveryQuietMs = 75_000L)
        assertEquals(io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL, advisor.level())
        advisor.recordStall(nowMs = 1_000L)
        assertEquals(io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL, advisor.level())
        assertEquals(io.github.fourkings6114.iptv.data.WeakNetLevel.CONSERVATIVE, advisor.recordStall(nowMs = 5_000L))
        advisor.recordStall(nowMs = 9_000L)
        assertEquals(io.github.fourkings6114.iptv.data.WeakNetLevel.SURVIVAL, advisor.recordStall(nowMs = 13_000L))
        advisor.recordStall(nowMs = 17_000L)
        val emergency = advisor.recordStall(nowMs = 21_000L)
        assertEquals(io.github.fourkings6114.iptv.data.WeakNetLevel.ULTRA_EMERGENCY, emergency)
        assertEquals(true, emergency.suggestAudioOnly)

        // Optional audio-only fallback is automatic only at the emergency level, restores video
        // after recovery, and respects a manual override while the link remains weak.
        val audioPolicy = io.github.fourkings6114.iptv.data.WeakNetworkAudioOnlyPolicy()
        assertNull(audioPolicy.sync(enabled = true, level = io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL, currentAudioOnly = false))
        assertEquals(true, audioPolicy.sync(enabled = true, level = emergency, currentAudioOnly = false))
        assertNull(audioPolicy.sync(enabled = true, level = emergency, currentAudioOnly = true))
        assertEquals(false, audioPolicy.sync(enabled = true, level = io.github.fourkings6114.iptv.data.WeakNetLevel.SURVIVAL, currentAudioOnly = true))
        assertEquals(true, audioPolicy.sync(enabled = true, level = emergency, currentAudioOnly = false))
        audioPolicy.onUserToggle(emergency)
        assertNull(audioPolicy.sync(enabled = true, level = emergency, currentAudioOnly = false))
        assertNull(audioPolicy.sync(enabled = true, level = io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL, currentAudioOnly = false))

        // Smooth playback after recovery window steps back up one level at a time
        assertEquals(
            io.github.fourkings6114.iptv.data.WeakNetLevel.SURVIVAL,
            advisor.evaluateSmooth(nowMs = 100_000L, estimatedBitrateBps = 5_000_000L),
        )
        assertEquals(2_500L, io.github.fourkings6114.iptv.data.WeakNetworkAdvisor.reconnectDelayMs(1))
        assertEquals(24_000L, io.github.fourkings6114.iptv.data.WeakNetworkAdvisor.reconnectDelayMs(8))
        assertFalse(defaults.wifiPerfLock)
        assertTrue(defaults.inlinePlayerEnabled)
        assertFalse(defaults.batterySaver)
        assertEquals(io.github.fourkings6114.iptv.data.AppFontScale.NORMAL, defaults.appFontScale)
    }

    @Test
    fun seededWeakLinkRecoversGraduallyAfterGoodBandwidthReturns() {
        val advisor = io.github.fourkings6114.iptv.data.WeakNetworkAdvisor(recoveryQuietMs = 75_000L)
        assertEquals(
            io.github.fourkings6114.iptv.data.WeakNetLevel.ULTRA_EMERGENCY,
            advisor.seedFromLinkKbps(downstreamKbps = 300, isMeteredCellular = true, nowMs = 1_000L),
        )
        assertEquals(
            io.github.fourkings6114.iptv.data.WeakNetLevel.ULTRA_EMERGENCY,
            advisor.evaluateSmooth(nowMs = 70_000L, estimatedBitrateBps = 5_000_000L),
        )
        assertEquals(
            io.github.fourkings6114.iptv.data.WeakNetLevel.SURVIVAL,
            advisor.evaluateSmooth(nowMs = 76_001L, estimatedBitrateBps = 5_000_000L),
        )
        assertEquals(
            io.github.fourkings6114.iptv.data.WeakNetLevel.CONSERVATIVE,
            advisor.evaluateSmooth(nowMs = 151_002L, estimatedBitrateBps = 5_000_000L),
        )
        assertEquals(
            io.github.fourkings6114.iptv.data.WeakNetLevel.NORMAL,
            advisor.evaluateSmooth(nowMs = 226_003L, estimatedBitrateBps = 5_000_000L),
        )

        val linkOnlyAdvisor = io.github.fourkings6114.iptv.data.WeakNetworkAdvisor(recoveryQuietMs = 75_000L)
        linkOnlyAdvisor.seedFromLinkKbps(downstreamKbps = 300, isMeteredCellular = true, nowMs = 1_000L)
        assertEquals(
            io.github.fourkings6114.iptv.data.WeakNetLevel.ULTRA_EMERGENCY,
            linkOnlyAdvisor.evaluateSmooth(nowMs = 200_000L, estimatedBitrateBps = -1L),
        )
        linkOnlyAdvisor.seedFromLinkKbps(downstreamKbps = 4_000, isMeteredCellular = false, nowMs = 201_000L)
        assertEquals(
            io.github.fourkings6114.iptv.data.WeakNetLevel.ULTRA_EMERGENCY,
            linkOnlyAdvisor.evaluateSmooth(nowMs = 275_999L, estimatedBitrateBps = -1L),
        )
        assertEquals(
            io.github.fourkings6114.iptv.data.WeakNetLevel.SURVIVAL,
            linkOnlyAdvisor.evaluateSmooth(nowMs = 276_001L, estimatedBitrateBps = -1L),
        )
    }
}
