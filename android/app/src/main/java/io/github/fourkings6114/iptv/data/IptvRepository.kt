package io.github.fourkings6114.iptv.data

import android.os.Build
import io.github.fourkings6114.iptv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.StringReader

class IptvRepository(
    val httpClient: OkHttpClient,
    private val db: LocalDatabase,
    private val appFilesDir: File? = null,
    private val appPrefs: AppPrefs? = null,
) {
    // Same-pack writers serialize, unrelated packs do not wait for each other's metadata.
    private val syncFlights = SyncSingleFlight<Result<List<Channel>>>()
    private val packLocks = KeyedMutex()
    private val epgLocks = KeyedMutex()
    private val metadataMutex = Mutex()
    private val activeSyncs = java.util.concurrent.atomic.AtomicInteger(0)
    // Playlist-only timeout clients speed up mirror fallback without changing EPG/player requests.
    private val playlistClient = PlaylistHttpPolicy.playlistClient(httpClient)
    private val playlistManifestClient = PlaylistHttpPolicy.manifestClient(httpClient)
    private val repositoryPlaylistDownloader = PlaylistMirrorDownloader(
        playlistClient = playlistClient,
        manifestClient = playlistManifestClient,
        userAgent = APP_USER_AGENT,
        // Verified bodies are kept locally so an unchanged publication (same
        // manifest digest) is not downloaded again on the next sync.
        knownSha256 = { path -> db.getMeta(repoFileMetaKey(path)) },
        readCachedText = { path -> readRepoFileCache(path) },
        storeVerified = { path, sha256, text -> storeRepoFileCache(path, sha256, text) },
    )
    private val customPlaylistDownloader = CustomSourceDownloader(playlistClient)
    private val customSourceDownloader = CustomSourceDownloader(httpClient)
    private val metadataClient = httpClient.newBuilder()
        .connectTimeout(7, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(18, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    private suspend fun optionalEntries(path: String?): List<RawM3uEntry> {
        if (path == null) return emptyList()
        return try { fetchM3uEntriesWithFallback(path) } catch (error: IOException) { emptyList() }
    }

    /** Cache the published data-version marker locally (best-effort; never fails the sync). */
    private suspend fun refreshDataVersion() {
        try {
            val (text, _) = fetchArtifactText("playlist-version.json", allowRawFallback = true)
            if (!text.isNullOrBlank()) db.putMeta(META_DATA_VERSION_JSON, text)
        } catch (_: IOException) {
            // Offline or marker missing: keep the previously cached value.
        }
    }

    /**
     * Keep a raw copy of the playlist on local storage in addition to the parsed DB rows,
     * so the exact published file is available inside the app (offline / export / sharing).
     */
    private suspend fun persistLocalPlaylistCopy(path: String, downloadedText: String? = null) {
        val dir = appFilesDir ?: return
        try {
            // Reuse the body captured by the sync download; only fall back to a
            // separate fetch when the caller did not already download the file.
            val text = downloadedText ?: fetchTextWithFallback(path)
            if (text.isNotBlank()) {
                File(dir, "playlist.m3u").writeText(text)
            }
        } catch (_: IOException) {
            // Best-effort local mirror; ignore network/storage errors.
        }
    }

    /** Sanitized local file name for a repository-relative file such as "eastasia/playlist.m3u". */
    private fun repoFileCacheName(path: String): String =
        "repo-" + path.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun repoFileMetaKey(path: String): String = "repo_sha256_" + repoFileCacheName(path)

    private fun readRepoFileCache(path: String): String? {
        val dir = appFilesDir ?: return null
        val file = File(dir, repoFileCacheName(path))
        if (!file.isFile || file.length() > PlaylistPublicationManifestParser.MAX_PLAYLIST_BYTES) return null
        return runCatching { file.readText() }.getOrNull()
    }

    private fun storeRepoFileCache(path: String, sha256: String, text: String) {
        runCatching {
            val dir = appFilesDir
            if (dir != null) {
                val file = File(dir, repoFileCacheName(path))
                val tmp = File(dir, repoFileCacheName(path) + ".tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(file)) {
                    file.writeText(text)
                    tmp.delete()
                }
            }
            db.putMeta(repoFileMetaKey(path), sha256)
        }
    }

    /** Last published data-version marker (raw playlist-version.json text), or null before first sync. */
    val dataVersionText: String?
        get() = db.getMeta(META_DATA_VERSION_JSON)
    private val _syncProgress = MutableStateFlow(SyncProgress())
    val syncProgress: StateFlow<SyncProgress> = _syncProgress.asStateFlow()

    suspend fun loadCachedChannels(packId: String): List<Channel> = withContext(Dispatchers.IO) {
        db.getChannels(packId)
    }

    suspend fun loadCachedSummary(): BuildSummary? = withContext(Dispatchers.IO) {
        BuildSummaryParser.parse(
            summaryJson = db.getMeta(META_SUMMARY_JSON),
            coverageJson = db.getMeta(META_COVERAGE_JSON),
        )
    }

    suspend fun loadLastSyncMs(packId: String): Long = withContext(Dispatchers.IO) {
        db.getMeta("sync_pack_$packId")?.toLongOrNull() ?: 0L
    }

    suspend fun loadLastEpgSyncMs(epgPath: String): Long = withContext(Dispatchers.IO) {
        db.getMeta("sync_epg_$epgPath")?.toLongOrNull() ?: 0L
    }

    suspend fun loadNowNext(epgPath: String, offsetMinutes: Int): Map<String, NowNext> =
        withContext(Dispatchers.IO) {
            val nowMs = System.currentTimeMillis() - offsetMinutes * 60_000L
            val raw = db.getNowNextMap(epgPath, nowMs)
            if (offsetMinutes == 0) {
                raw
            } else {
                val shift = offsetMinutes * 60_000L
                raw.mapValues { (_, nn) ->
                    NowNext(
                        now = nn.now?.copy(startMs = nn.now.startMs + shift, stopMs = nn.now.stopMs + shift),
                        next = nn.next?.copy(startMs = nn.next.startMs + shift, stopMs = nn.next.stopMs + shift),
                    )
                }
            }
        }

    suspend fun loadTimelineProgrammes(
        epgPath: String,
        channels: List<Channel>,
        windowStartMs: Long,
        windowEndMs: Long,
        offsetMinutes: Int,
    ): Map<String, List<EpgProgramme>> = withContext(Dispatchers.IO) {
        val shift = offsetMinutes * 60_000L
        val allLookupKeys = HashSet<String>(channels.size * 2)
        for (ch in channels) {
            allLookupKeys.addAll(ch.epgLookupKeys())
        }
        val byId = db.getProgrammesForKeys(
            epgScope = epgPath,
            channelIdKeys = allLookupKeys,
            windowStartMs = windowStartMs - shift,
            windowEndMs = windowEndMs - shift,
        )
        val out = HashMap<String, List<EpgProgramme>>(channels.size)
        for (ch in channels) {
            val found = ch.epgLookupKeys().firstNotNullOfOrNull { byId[it] } ?: continue
            out[ch.key] = if (shift == 0L) {
                found
            } else {
                found.map { it.copy(startMs = it.startMs + shift, stopMs = it.stopMs + shift) }
            }
        }
        out
    }

    /** Loads a bounded EPG time window and remaps XMLTV aliases back to playlist channel keys. */
    suspend fun loadProgrammeWindow(
        epgPath: String,
        channels: List<Channel>,
        windowStartMs: Long,
        windowEndMs: Long,
        offsetMinutes: Int,
        limit: Int = 12_000,
    ): Map<String, List<EpgProgramme>> = withContext(Dispatchers.IO) {
        if (channels.isEmpty()) return@withContext emptyMap()
        val shift = offsetMinutes * 60_000L
        val byEpgId = db.getUpcomingProgrammesWindow(
            epgScope = epgPath,
            fromMs = windowStartMs,
            toMs = windowEndMs,
            offsetMs = shift,
            limit = limit,
        )
        val out = HashMap<String, List<EpgProgramme>>(channels.size)
        for (channel in channels) {
            val found = channel.epgLookupKeys().firstNotNullOfOrNull { byEpgId[it] }
            if (!found.isNullOrEmpty()) out[channel.key] = found
        }
        out
    }

    suspend fun loadChannelSchedule(
        epgPath: String,
        channel: Channel,
        offsetMinutes: Int,
    ): List<EpgProgramme> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val shift = offsetMinutes * 60_000L
        val byId = db.getProgrammesForKeys(
            epgScope = epgPath,
            channelIdKeys = channel.epgLookupKeys(),
            windowStartMs = now - 6L * 3_600_000L - shift,
            windowEndMs = now + 48L * 3_600_000L - shift,
        )
        val raw = channel.epgLookupKeys().firstNotNullOfOrNull { byId[it] }.orEmpty()
        if (shift == 0L) raw else raw.map { it.copy(startMs = it.startMs + shift, stopMs = it.stopMs + shift) }
    }

    suspend fun syncPack(
        pack: PlaylistPack,
        forceEpg: Boolean = false,
        forcePlaylist: Boolean = false,
        onPlaylistReady: suspend (List<Channel>) -> Unit = {},
    ): Result<List<Channel>> {
        // Force flags are part of identity: never downgrade an explicit user refresh.
        val key = "${pack.id}|${pack.path}|${pack.epgPath}|$forceEpg|$forcePlaylist"
        val result = syncFlights.run(key) {
            syncPackInternal(pack, forceEpg, forcePlaylist, onPlaylistReady)
        }
        // Followers receive the shared result too. The owner also received an early update.
        result.getOrNull()?.let { onPlaylistReady(it) }
        return result
    }

    private suspend fun syncPackInternal(
        pack: PlaylistPack,
        forceEpg: Boolean = false,
        forcePlaylist: Boolean = false,
        onPlaylistReady: suspend (List<Channel>) -> Unit = {},
    ): Result<List<Channel>> = withContext(Dispatchers.IO) {
        activeSyncs.incrementAndGet()
        try {
            packLocks.withLock(pack.id) {
                try {
                    val now = System.currentTimeMillis()
                    val existing = db.getChannels(pack.id)
                    val lastPackSync = db.getMeta("sync_pack_${pack.id}")?.toLongOrNull() ?: 0L
                    val needsPlaylist = forcePlaylist || existing.isEmpty() || (now - lastPackSync) > 1_800_000L

                    val isCustom = CustomSourceStore.isCustomPackId(pack.id)
                    val customSrc = if (isCustom) {
                        val sid = CustomSourceStore.extractSourceId(pack.id)
                        getCustomSourcesSync().firstOrNull { it.id == sid }
                            ?: throw IOException("Custom source not found")
                    } else null

                    // Raw primary body captured by the download below; reused for
                    // the local raw copy so the file is not fetched twice.
                    var downloadedPrimaryText: String? = null
                    val channels = if (needsPlaylist) {
                        _syncProgress.value = SyncProgress(
                            isSyncing = true,
                            fraction = 0.15f,
                            stageFa = "در حال دریافت لیست شبکه‌ها (${pack.titleFa})...",
                            stageEn = "Fetching playlist (${pack.titleEn})...",
                        )
                        // Independent downloads overlap; primary remains mandatory. At most 3 requests.
                        val downloaded = coroutineScope {
                            val primary = async(Dispatchers.IO) {
                                if (customSrc != null) fetchCustomM3uEntries(customSrc) to null
                                else fetchVerifiedPlaylist(pack.path).let { it.entries to it.text }
                            }
                            val alternatives = async(Dispatchers.IO) {
                                if (customSrc != null) emptyList() else optionalEntries(pack.alternativesPath)
                            }
                            val backup = async(Dispatchers.IO) {
                                if (customSrc != null) emptyList() else optionalEntries(pack.backupPath)
                            }
                            Triple(primary.await(), alternatives.await(), backup.await())
                        }
                        downloadedPrimaryText = downloaded.first.second
                        val primaryEntries = downloaded.first.first
                        val altEntries = downloaded.second
                        val backupEntries = downloaded.third
                        if (primaryEntries.isEmpty()) throw IOException("Empty playlist returned for ${pack.path}")

                        val merged = M3uParser.buildChannelsWithMirrors(
                            packId = pack.id,
                            primaryEntries = primaryEntries,
                            alternativeEntries = altEntries,
                            backupEntries = backupEntries,
                        )
                        if (
                            merged.isEmpty() || merged.size != primaryEntries.size ||
                            merged.any { it.sources.isEmpty() }
                        ) {
                            throw IOException("Playlist failed channel materialization validation")
                        }
                        db.replaceChannels(pack.id, merged)
                        db.putMeta("sync_pack_${pack.id}", now.toString())
                        if (customSrc != null) {
                            val updated = getCustomSourcesSync().map {
                                if (it.id == customSrc.id) it.copy(channelCount = merged.size, lastSyncMs = now) else it
                            }
                            db.putMeta(CustomSourceStore.META_KEY, CustomSourceStore.encodeList(updated).toString())
                        }
                        merged
                    } else {
                        existing
                    }

                    // Make new channels searchable before slower XMLTV/metadata work completes.
                    onPlaylistReady(channels)

                    // Refresh EPG if forced, never synced, or older than 4 hours.
                    val lastEpgSync = db.getMeta("sync_epg_${pack.epgPath}")?.toLongOrNull() ?: 0L
                    val needsEpg = forceEpg || lastEpgSync == 0L || (now - lastEpgSync) > 4L * 3_600_000L
                    if (needsEpg) {
                        _syncProgress.value = SyncProgress(
                            isSyncing = true,
                            fraction = 0.62f,
                            stageFa = "در حال دریافت و پردازش راهنمای پخش (EPG)...",
                            stageEn = "Downloading & indexing live TV Guide (EPG)...",
                        )
                        epgLocks.withLock(pack.epgPath) {
                            val context = currentCoroutineContext()
                            // Another pack using this guide may have completed while we waited.
                            val updated = db.getMeta("sync_epg_${pack.epgPath}")?.toLongOrNull() ?: 0L
                            if (updated <= now) {
                                try {
                                    if (customSrc != null && customSrc.xmltvUrl.isNotBlank()) {
                                        syncCustomXmltv(customSrc, now) { context.ensureActive() }
                                    } else if (!tryDailyEpgSync(pack.epgPath, now) { context.ensureActive() }) {
                                        syncEpgInternal(pack.epgPath, forceEpg, now) { context.ensureActive() }
                                    }
                                } catch (error: IOException) {
                                    // Retain the previous complete guide when offline or the new input is invalid.
                                }
                            }
                        }
                    }

                    // Refresh repo summary & live coverage metadata (non-fatal if offline/rate-limited).
                    // Optional metadata is already being fetched by another sync: do not queue behind it.
                    if (metadataMutex.tryLock()) {
                        try {
                            val lastMetaSync = db.getMeta(META_SUMMARY_TS)?.toLongOrNull() ?: 0L
                            if (forcePlaylist || forceEpg || (now - lastMetaSync) > 3_600_000L) {
                                _syncProgress.value = SyncProgress(
                                    isSyncing = true,
                                    fraction = 0.90f,
                                    stageFa = "به‌روزرسانی آمار و تغییرات اخیر...",
                                    stageEn = "Updating live stats & changelog...",
                                )
                                val metadata = coroutineScope {
                                    listOf(RepoCatalog.BUILD_SUMMARY_PATH, RepoCatalog.COVERAGE_JSON_PATH, RepoCatalog.LOGO_MANIFEST_PATH)
                                        .map { path -> async(Dispatchers.IO) {
                                            try { fetchArtifactText(path, path == RepoCatalog.BUILD_SUMMARY_PATH) }
                                            catch (error: IOException) { null to false }
                                        } }.map { it.await() }
                                }
                                metadata[0].first?.let { db.putMeta(META_SUMMARY_JSON, it) }
                                metadata[1].first?.let { db.putMeta(META_COVERAGE_JSON, it) }
                                metadata[2].first?.let { logoJson ->
                                    if (LogoUrlHelper.loadMirrorManifestJson(logoJson, RepoCatalog.pagesBaseUrl) > 0) {
                                        db.putMeta(META_LOGO_MANIFEST_JSON, logoJson)
                                    }
                                }
                                if (metadata.all { it.first != null || it.second }) {
                                    db.putMeta(META_SUMMARY_TS, now.toString())
                                }
                            }

                        } finally { metadataMutex.unlock() }
                    }
                    runCatching { refreshDataVersion() }
                    if (needsPlaylist) runCatching { persistLocalPlaylistCopy(pack.path, downloadedPrimaryText) }
                    _syncProgress.value = SyncProgress(isSyncing = activeSyncs.get() > 1, fraction = 1f)
                    Result.success(channels)
                } catch (cancelled: CancellationException) {
                    _syncProgress.value = SyncProgress(isSyncing = activeSyncs.get() > 1)
                    throw cancelled
                } catch (err: Exception) {
                    val msg = err.message?.take(120) ?: "Network error"
                    _syncProgress.value = SyncProgress(
                        isSyncing = activeSyncs.get() > 1,
                        fraction = 0f,
                        errorFa = "خطا در همگام‌سازی: $msg",
                        errorEn = "Sync failed: $msg",
                    )
                    Result.failure(err)
                }
            }
        } finally {
            activeSyncs.decrementAndGet()
            _syncProgress.update { it.copy(isSyncing = activeSyncs.get() > 0) }
        }
    }

    private fun syncEpgInternal(epgPath: String, force: Boolean, nowMs: Long, checkpoint: () -> Unit) {
        val etagKey = "etag_$epgPath"
        // A forced refresh still revalidates; unchanged guides need no download/reindex.
        val prevEtag = db.getMeta(etagKey)
        val url = RepoCatalog.pagesBaseUrl + epgPath.trimStart('/')
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", APP_USER_AGENT)
            .header("Accept", "application/gzip, application/xml, */*")
        if (!prevEtag.isNullOrBlank()) {
            reqBuilder.header("If-None-Match", prevEtag)
        }
        if (force) reqBuilder.header("Cache-Control", "no-cache")
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 304) {
                db.putMeta("sync_epg_$epgPath", System.currentTimeMillis().toString())
                return
            }
            if (!resp.isSuccessful) {
                throw IOException("EPG HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IOException("Empty EPG body")
            val newEtag = resp.header("ETag")
            val stream: InputStream = body.byteStream()
            stream.use { input ->
                EpgImportStage.prepare(input, appFilesDir, nowMs, checkpoint) { batches ->
                    db.replaceProgrammesStreaming(epgPath, batches)
                }
            }
            if (!newEtag.isNullOrBlank()) db.putMeta(etagKey, newEtag)
            db.putMeta("sync_epg_$epgPath", System.currentTimeMillis().toString())
        }
    }

    /**
     * Fetches a repository text artifact, skipping the download when the
     * publication manifest digest matches the body stored by an earlier sync.
     * Returns the text paired with an "unchanged" flag (text is null then).
     */
    private fun fetchArtifactText(path: String, allowRawFallback: Boolean): Pair<String?, Boolean> {
        val metaKey = "artifact_sha_" + path.replace('/', '_')
        val expectedSha = runCatching {
            repositoryPlaylistDownloader.manifestFor("playlist.m3u", allowRawFallback)
                ?.artifactFor(path)?.sha256
        }.getOrNull()
        if (expectedSha != null && db.getMeta(metaKey) == expectedSha) return null to true
        val text = fetchTextWithFallback(path, allowRawFallback)
        if (expectedSha != null) {
            runCatching { db.putMeta(metaKey, sha256Hex(text.toByteArray(Charsets.UTF_8))) }
        }
        return text to false
    }

    private fun sha256Hex(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

    /**
     * Imports the guide from its per-day files when the publication manifest
     * lists every day in the window. Returns false (without touching the
     * stored guide) when daily files are unavailable or fail verification,
     * so the caller falls back to the full-guide ETag flow.
     */
    private fun tryDailyEpgSync(epgPath: String, nowMs: Long, checkpoint: () -> Unit): Boolean {
        val manifest = runCatching {
            repositoryPlaylistDownloader.manifestFor("playlist.m3u")
        }.getOrNull() ?: return false
        val selected = EpgDailyPlan.select(
            epgPath, manifest.artifacts, EpgDailyPlan.utcDayStartMs(nowMs),
        ) ?: return false
        val dir = appFilesDir?.let { File(it, "epg-days") } ?: return false
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val keeperNames = mutableSetOf<String>()
        val files = mutableListOf<File>()
        try {
            for ((path, record) in selected) {
                val file = File(dir, path.replace('/', '_'))
                keeperNames += file.name
                val shaKey = "daysha_" + path.replace('/', '_')
                val cached = record.sha256 != null && db.getMeta(shaKey) == record.sha256 && file.isFile
                if (!cached) {
                    val url = RepoCatalog.pagesBaseUrl + path.trimStart('/')
                    if (!downloadGuideFile(url, file, record)) return false
                    if (record.sha256 != null) db.putMeta(shaKey, record.sha256)
                }
                files += file
            }
            dir.listFiles()?.forEach { stale -> if (stale.name !in keeperNames) stale.delete() }
            val streams = files.map { it.inputStream() }
            try {
                EpgImportStage.prepareAll(streams, appFilesDir, nowMs, checkpoint) { batches ->
                    db.replaceProgrammesStreaming(epgPath, batches)
                }
            } finally {
                streams.forEach { runCatching { it.close() } }
            }
            db.putMeta("sync_epg_$epgPath", System.currentTimeMillis().toString())
            return true
        } catch (error: IOException) {
            return false
        }
    }

    /** Downloads one guide day file to [dest], verifying size/digest when the manifest provides them. */
    private fun downloadGuideFile(url: String, dest: File, record: PlaylistManifestFile): Boolean {
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        var total = 0L
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val ok = runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", APP_USER_AGENT)
                .header("Accept", "application/gzip, application/xml, */*")
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Guide day HTTP ${resp.code}")
                val body = resp.body ?: throw IOException("Empty guide day body")
                body.byteStream().use { input ->
                    tmp.outputStream().buffered().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            digest.update(buffer, 0, read)
                            total += read
                            if (total > 32L * 1024 * 1024) throw IOException("Guide day file too large")
                            out.write(buffer, 0, read)
                        }
                    }
                }
            }
            if (record.bytes != null && record.bytes > 0L && total != record.bytes) {
                throw IOException("Guide day size mismatch")
            }
            if (record.sha256 != null && sha256Hex(digest.digest()) != record.sha256) {
                throw IOException("Guide day checksum mismatch")
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
        if (!ok) tmp.delete()
        return ok
    }

    private fun fetchM3uEntriesWithFallback(
        relativePath: String,
        allowRawFallback: Boolean = true,
    ): List<RawM3uEntry> = repositoryPlaylistDownloader.fetch(relativePath, allowRawFallback)

    /** Repository download that also captures the raw body for local reuse. */
    private fun fetchVerifiedPlaylist(
        relativePath: String,
        allowRawFallback: Boolean = true,
    ): DownloadedPlaylist = repositoryPlaylistDownloader.fetchVerified(
        relativePath, allowRawFallback, captureText = true,
    )

    private fun fetchTextWithFallback(
        relativePath: String,
        allowRawFallback: Boolean = true,
    ): String {
        var lastError: IOException? = null
        for (url in RepoCatalog.candidateUrls(relativePath, allowRawFallback)) {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", APP_USER_AGENT)
                .build()
            try {
                metadataClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val text = resp.body?.byteStream()?.use { BoundedTextReader.read(it, BoundedTextReader.METADATA_LIMIT) }.orEmpty()
                        if (text.isNotBlank()) return text
                    }
                    lastError = IOException("HTTP ${resp.code} ($relativePath)")
                }
            } catch (io: IOException) {
                lastError = io
            }
        }
        throw lastError ?: IOException("Failed to fetch $relativePath")
    }

    suspend fun checkForUpdate(): Result<UpdateInfo> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(RepoCatalog.latestReleaseApiUrl)
                .header("User-Agent", APP_USER_AGENT)
                .header("Accept", "application/vnd.github+json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("GitHub API HTTP ${resp.code}")
                }
                val body = resp.body?.byteStream()?.use { BoundedTextReader.read(it, BoundedTextReader.RELEASE_LIMIT) }.orEmpty()
                val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
                val info = BuildSummaryParser.parseReleaseUpdate(
                    jsonText = body,
                    currentVersion = BuildConfig.VERSION_NAME,
                    preferredAbi = abi,
                    preferFoss = BuildConfig.IS_FOSS,
                ) ?: throw IOException("No published release found")
                Result.success(info)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun getFavorites(): Set<String> = withContext(Dispatchers.IO) { db.getFavoriteKeys() }

    suspend fun toggleFavorite(channelKey: String, favorite: Boolean) = withContext(Dispatchers.IO) {
        db.setFavorite(channelKey, favorite)
    }

    suspend fun exportFavoritesJson(): String = withContext(Dispatchers.IO) {
        BackupJsonCodec.export(db, BuildConfig.VERSION_NAME, appPrefs?.current)
    }

    suspend fun importFavoritesJson(raw: String): Int = withContext(Dispatchers.IO) {
        BackupJsonCodec.validateSize(raw)
        val obj = org.json.JSONObject(raw)
        val count = db.restoreTransaction { BackupJsonCodec.import(db, raw) }
        appPrefs?.update { current -> BackupSettingsCodec.decode(obj.optJSONObject("settings"), current) }
        count
    }

    /** Small favorites-only JSON shared with 4Kings TV Desktop (Windows). */
    suspend fun exportSharedFavoritesJson(): String = withContext(Dispatchers.IO) {
        BackupJsonCodec.exportSharedFavorites(db, BuildConfig.VERSION_NAME)
    }

    // ---- v0.4.5: User-defined custom M3U / XMLTV sources ----

    fun getCustomSourcesSync(): List<CustomSource> =
        CustomSourceStore.decodeList(db.getMeta(CustomSourceStore.META_KEY))

    suspend fun getCustomSources(): List<CustomSource> = withContext(Dispatchers.IO) {
        getCustomSourcesSync()
    }

    fun resolvePackSync(packId: String): PlaylistPack {
        if (CustomSourceStore.isCustomPackId(packId)) {
            val sid = CustomSourceStore.extractSourceId(packId)
            getCustomSourcesSync().firstOrNull { it.id == sid }?.let { return it.toPlaylistPack() }
        }
        return RepoCatalog.byId(packId)
    }

    suspend fun addCustomUrlSource(
        name: String,
        m3uUrl: String,
        xmltvUrl: String = "",
    ): Result<CustomSource> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = name.trim().filter { it.code >= 32 }.take(48)
            require(cleanName.isNotEmpty()) { "Source name required" }
            val cleanM3u = m3uUrl.trim()
            require(CustomSourceStore.isSafeRemoteSourceUrl(cleanM3u)) { "Invalid M3U URL" }
            val cleanEpg = xmltvUrl.trim()
            require(cleanEpg.isEmpty() || CustomSourceStore.isSafeRemoteSourceUrl(cleanEpg)) {
                "Invalid XMLTV URL"
            }
            val list = getCustomSourcesSync().toMutableList()
            require(list.size < CustomSourceStore.MAX_SOURCES) { "Custom source limit reached" }
            val src = CustomSource(
                id = CustomSourceStore.newId(),
                name = cleanName,
                m3uUrl = cleanM3u,
                xmltvUrl = cleanEpg,
                isLocal = false,
                enabled = true,
                createdAt = System.currentTimeMillis(),
            )
            list.add(src)
            db.putMeta(CustomSourceStore.META_KEY, CustomSourceStore.encodeList(list).toString())
            src
        }
    }

    suspend fun addXtreamSource(
        name: String,
        server: String,
        username: String,
        password: String,
        xmltvUrl: String = "",
    ): Result<CustomSource> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = name.trim().filter { it.code >= 32 }.take(48)
            require(cleanName.isNotBlank()) { "Source name required" }
            val cleanServer = XtreamApiClient.normalizeServer(server)
                ?: throw IOException("Invalid Xtream server URL")
            val cleanUsername = username.trim().filter { it.code >= 32 }.take(128)
            require(cleanUsername.isNotBlank()) { "Xtream username required" }
            require(password.isNotBlank() && password.length <= 256) { "Xtream password required" }
            val cleanEpg = xmltvUrl.trim()
            require(cleanEpg.isEmpty() || CustomSourceStore.isSafeRemoteSourceUrl(cleanEpg)) {
                "Invalid XMLTV URL"
            }
            val prefs = appPrefs ?: throw IOException("Secure storage unavailable")
            val client = XtreamApiClient(httpClient)
            require(client.authenticate(cleanServer, cleanUsername, password)) { "Xtream login rejected" }
            val list = getCustomSourcesSync().toMutableList()
            require(list.size < CustomSourceStore.MAX_SOURCES) { "Custom source limit reached" }
            val src = CustomSource(
                id = CustomSourceStore.newId(),
                name = cleanName,
                m3uUrl = "",
                xmltvUrl = cleanEpg,
                isLocal = false,
                enabled = true,
                createdAt = System.currentTimeMillis(),
                xtreamServer = cleanServer,
                xtreamUsername = cleanUsername,
            )
            require(prefs.saveXtreamPassword(src.id, password)) { "Could not store Xtream password securely" }
            list.add(src)
            db.putMeta(CustomSourceStore.META_KEY, CustomSourceStore.encodeList(list).toString())
            src
        }
    }

    suspend fun fetchXtreamCatalog(source: CustomSource): Result<XtreamCatalog> = withContext(Dispatchers.IO) {
        runCatching {
            require(source.isXtream) { "Not an Xtream source" }
            val password = appPrefs?.loadXtreamPassword(source.id).orEmpty()
            require(password.isNotBlank()) { "Xtream credentials missing" }
            XtreamApiClient(httpClient).fetchCatalog(source.xtreamServer, source.xtreamUsername, password)
        }
    }

    suspend fun fetchXtreamEpisodes(source: CustomSource, seriesId: String): Result<List<XtreamEpisode>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(source.isXtream) { "Not an Xtream source" }
                val password = appPrefs?.loadXtreamPassword(source.id).orEmpty()
                require(password.isNotBlank()) { "Xtream credentials missing" }
                XtreamApiClient(httpClient).fetchEpisodes(
                    source.xtreamServer, source.xtreamUsername, password, seriesId,
                )
            }
        }

    suspend fun importCustomLocalSource(
        name: String,
        m3uContent: String,
        xmltvUrl: String = "",
    ): Result<CustomSource> = withContext(Dispatchers.IO) {
        runCatching {
            val baseDir = appFilesDir ?: throw IOException("Local storage unavailable")
            val cleanName = name.trim().filter { it.code >= 32 }.take(48).ifEmpty { "Local M3U" }
            val cleanEpg = xmltvUrl.trim()
            require(cleanEpg.isEmpty() || CustomSourceStore.isSafeRemoteSourceUrl(cleanEpg)) {
                "Invalid XMLTV URL"
            }
            val bytes = m3uContent.toByteArray(Charsets.UTF_8)
            require(bytes.size <= CustomSourceStore.MAX_M3U_BYTES) { "M3U file exceeds 16 MiB limit" }
            val entries = StringReader(m3uContent).buffered().use { M3uParser.parseValidated(it) }
            val list = getCustomSourcesSync().toMutableList()
            require(list.size < CustomSourceStore.MAX_SOURCES) { "Custom source limit reached" }
            val id = CustomSourceStore.newId()
            val file = CustomSourceStore.localM3uFile(baseDir, id)
            file.writeBytes(bytes)
            val now = System.currentTimeMillis()
            val src = CustomSource(
                id = id,
                name = cleanName,
                xmltvUrl = cleanEpg,
                isLocal = true,
                enabled = true,
                channelCount = entries.size,
                lastSyncMs = now,
                createdAt = now,
            )
            val merged = M3uParser.buildChannelsWithMirrors(
                packId = src.packId,
                primaryEntries = entries,
                alternativeEntries = emptyList(),
                backupEntries = emptyList(),
            )
            if (
                merged.isEmpty() || merged.size != entries.size ||
                merged.any { it.sources.isEmpty() }
            ) {
                throw IOException("Imported playlist failed channel materialization validation")
            }
            db.replaceChannels(src.packId, merged)
            db.putMeta("sync_pack_${src.packId}", now.toString())
            list.add(src.copy(channelCount = merged.size))
            db.putMeta(CustomSourceStore.META_KEY, CustomSourceStore.encodeList(list).toString())
            src.copy(channelCount = merged.size)
        }
    }

    suspend fun renameCustomSource(
        sourceId: String,
        newName: String,
        xmltvUrl: String? = null,
    ): Result<CustomSource> = withContext(Dispatchers.IO) {
        runCatching {
            val safeId = CustomSourceStore.sanitizeId(sourceId)
            val cleanName = newName.trim().filter { it.code >= 32 }.take(48)
            require(cleanName.isNotEmpty()) { "Source name required" }
            val cleanEpg = xmltvUrl?.trim()
            if (cleanEpg != null) {
                require(cleanEpg.isEmpty() || CustomSourceStore.isSafeRemoteSourceUrl(cleanEpg)) {
                    "Invalid XMLTV URL"
                }
            }
            val list = getCustomSourcesSync().toMutableList()
            val idx = list.indexOfFirst { it.id == safeId }
            require(idx >= 0) { "Source not found" }
            val old = list[idx]
            val updated = old.copy(
                name = cleanName,
                xmltvUrl = cleanEpg ?: old.xmltvUrl,
            )
            list[idx] = updated
            db.putMeta(CustomSourceStore.META_KEY, CustomSourceStore.encodeList(list).toString())
            updated
        }
    }

    suspend fun deleteCustomSource(sourceId: String) = withContext(Dispatchers.IO) {
        val safeId = CustomSourceStore.sanitizeId(sourceId)
        val list = getCustomSourcesSync().filterNot { it.id == safeId }
        db.putMeta(CustomSourceStore.META_KEY, CustomSourceStore.encodeList(list).toString())
        db.replaceChannels("${CustomSourceStore.PACK_PREFIX}$safeId", emptyList())
        db.putMeta("sync_pack_${CustomSourceStore.PACK_PREFIX}$safeId", "0")
        appPrefs?.removeXtreamPassword(safeId)
        appFilesDir?.let { dir ->
            runCatching { CustomSourceStore.localM3uFile(dir, safeId).delete() }
        }
    }

    private fun fetchCustomM3uEntries(src: CustomSource): List<RawM3uEntry> {
        if (src.isXtream) {
            val password = appPrefs?.loadXtreamPassword(src.id).orEmpty()
            if (password.isBlank()) throw IOException("Xtream credentials missing")
            return XtreamApiClient(httpClient).fetchLiveEntries(src.xtreamServer, src.xtreamUsername, password)
        }
        if (src.isLocal) {
            val baseDir = appFilesDir ?: throw IOException("Local storage unavailable")
            val file = CustomSourceStore.localM3uFile(baseDir, src.id)
            if (!file.isFile) throw IOException("Local M3U file missing")
            if (file.length() > CustomSourceStore.MAX_M3U_BYTES) throw IOException("Local M3U exceeds 16 MiB")
            return file.inputStream().use { VerifiedPlaylistParser.parse(it).entries }
        }
        if (!CustomSourceStore.isSafeRemoteSourceUrl(src.m3uUrl)) {
            throw IOException("Blocked unsafe custom M3U URL")
        }
        return customPlaylistDownloader.execute(src.m3uUrl) { resp ->
            val body = resp.body ?: throw IOException("Empty body")
            val reportedBytes = body.contentLength()
            val downloaded = body.byteStream().use { input -> VerifiedPlaylistParser.parse(input) }
            if (reportedBytes >= 0L && downloaded.bytes != reportedBytes) {
                throw IOException("Custom playlist response length is incomplete")
            }
            downloaded.entries
        }
    }

    private fun syncCustomXmltv(src: CustomSource, nowMs: Long, checkpoint: () -> Unit) {
        if (src.xmltvUrl.isBlank() || !CustomSourceStore.isSafeRemoteSourceUrl(src.xmltvUrl)) return
        val scope = src.epgScope
        customSourceDownloader.execute(
            rawUrl = src.xmltvUrl,
            accept = "application/gzip, application/xml, */*",
        ) { resp ->
            val body = resp.body ?: throw IOException("Empty XMLTV body")
            body.byteStream().use { input ->
                val boundedInput = CustomSourceStore.limitedInputStream(
                    input,
                    CustomSourceStore.MAX_XMLTV_BYTES.toLong(),
                )
                EpgImportStage.prepare(boundedInput, appFilesDir, nowMs, checkpoint) { batches ->
                    db.replaceProgrammesStreaming(scope, batches)
                }
            }
            db.putMeta("sync_epg_$scope", System.currentTimeMillis().toString())
        }
    }

    suspend fun getFolders(): List<FavoriteFolder> = withContext(Dispatchers.IO) { db.getFolders() }

    suspend fun saveFolder(folder: FavoriteFolder) = withContext(Dispatchers.IO) {
        db.upsertFolder(folder)
    }

    suspend fun deleteFolder(folderId: String) = withContext(Dispatchers.IO) {
        db.deleteFolder(folderId)
    }

    suspend fun getFolderChannelMap(): Map<String, Set<String>> = withContext(Dispatchers.IO) {
        db.getFolderChannelMap()
    }

    suspend fun getFolderChannelOrderedMap(): Map<String, List<String>> = withContext(Dispatchers.IO) {
        db.getFolderChannelMap().mapValues { it.value.toList() }
    }

    suspend fun setChannelInFolder(folderId: String, channelKey: String, member: Boolean) =
        withContext(Dispatchers.IO) {
            db.setChannelInFolder(folderId, channelKey, member)
            if (member) {
                db.setFavorite(channelKey, true)
            }
        }

    suspend fun replaceFolderMemberOrder(folderId: String, orderedKeys: List<String>) =
        withContext(Dispatchers.IO) {
            db.replaceFolderMemberOrder(folderId, orderedKeys)
        }

    suspend fun getPinnedKeys(): List<String> = withContext(Dispatchers.IO) { db.getPinnedKeys() }

    suspend fun setPinned(channelKey: String, pinned: Boolean) = withContext(Dispatchers.IO) {
        db.setPinned(channelKey, pinned)
    }

    suspend fun replacePinnedKeys(keys: List<String>) = withContext(Dispatchers.IO) {
        db.replacePinnedKeys(keys)
    }

    suspend fun getChannelHealthMap(): Map<String, ChannelHealthRecord> =
        withContext(Dispatchers.IO) { db.getChannelHealthMap() }

    suspend fun recordChannelHealth(
        channelKey: String,
        status: ProbeStatus,
        httpCode: Int? = null,
        latencyMs: Long = 0L,
    ) = withContext(Dispatchers.IO) {
        db.upsertChannelHealth(
            ChannelHealthRecord(
                channelKey = channelKey,
                status = status,
                httpCode = httpCode,
                latencyMs = latencyMs,
                checkedAtMs = System.currentTimeMillis(),
            )
        )
    }

    suspend fun clearChannelHealth() = withContext(Dispatchers.IO) { db.clearChannelHealth() }

    suspend fun getChannelOverridesMap(): Map<String, ChannelOverride> =
        withContext(Dispatchers.IO) { db.getChannelOverridesMap() }

    suspend fun getChannelOverride(channelKey: String): ChannelOverride? =
        withContext(Dispatchers.IO) { db.getChannelOverride(channelKey) }

    /** Generic sync_meta access (resume-playback positions and similar small values). */
    suspend fun getMetaValue(key: String): String? =
        withContext(Dispatchers.IO) { db.getMeta(key) }

    suspend fun putMetaValue(key: String, value: String) =
        withContext(Dispatchers.IO) { db.putMeta(key, value) }

    suspend fun updateChannelOverride(
        channelKey: String,
        transform: (ChannelOverride) -> ChannelOverride,
    ): ChannelOverride = withContext(Dispatchers.IO) {
        val cur = db.getChannelOverride(channelKey) ?: ChannelOverride(channelKey = channelKey)
        val next = transform(cur).copy(channelKey = channelKey)
        db.upsertChannelOverride(next)
        next
    }

    suspend fun getRecordings(): List<RecordingEntry> =
        withContext(Dispatchers.IO) { db.getRecordings() }

    suspend fun saveRecording(rec: RecordingEntry) =
        withContext(Dispatchers.IO) { db.upsertRecording(rec) }

    suspend fun deleteRecording(id: String) =
        withContext(Dispatchers.IO) { db.deleteRecording(id) }

    suspend fun getScheduledRecordings(): List<ScheduledRecording> =
        withContext(Dispatchers.IO) { db.getScheduledRecordings() }

    suspend fun saveScheduledRecording(sr: ScheduledRecording) =
        withContext(Dispatchers.IO) { db.upsertScheduledRecording(sr) }

    suspend fun deleteScheduledRecording(id: String) =
        withContext(Dispatchers.IO) { db.deleteScheduledRecording(id) }

    suspend fun getCatchupQueue(): List<CatchupQueueEntry> =
        withContext(Dispatchers.IO) { db.getCatchupQueue() }

    suspend fun saveCatchupQueueEntry(entry: CatchupQueueEntry) =
        withContext(Dispatchers.IO) { db.upsertCatchupQueueEntry(entry) }

    suspend fun updateCatchupQueueStatus(id: String, status: CatchupQueueStatus) =
        withContext(Dispatchers.IO) { db.updateCatchupQueueStatus(id, status) }

    suspend fun deleteCatchupQueueEntry(id: String) =
        withContext(Dispatchers.IO) { db.deleteCatchupQueueEntry(id) }

    suspend fun recordWatch(channelKey: String, mirrorIndex: Int = 0) = withContext(Dispatchers.IO) {
        db.recordWatch(channelKey, mirrorIndex)
    }

    suspend fun getHistory(): List<HistoryEntry> = withContext(Dispatchers.IO) { db.getHistory(120) }

    suspend fun clearHistory() = withContext(Dispatchers.IO) { db.clearHistory() }

    suspend fun getReminders(): List<ProgrammeReminder> = withContext(Dispatchers.IO) {
        db.getReminders(System.currentTimeMillis() - 15 * 60_000L)
    }

    suspend fun saveReminder(r: ProgrammeReminder) = withContext(Dispatchers.IO) {
        db.saveReminder(r)
    }

    suspend fun deleteReminder(id: String) = withContext(Dispatchers.IO) {
        db.deleteReminder(id)
    }

    suspend fun clearEpgCache() = withContext(Dispatchers.IO) {
        db.clearProgrammes()
        db.putMeta("sync_epg_${RepoCatalog.MAIN_EPG_PATH}", "0")
        db.putMeta("sync_epg_${RepoCatalog.INDIAN_EPG_PATH}", "0")
        db.putMeta("etag_${RepoCatalog.MAIN_EPG_PATH}", "")
        db.putMeta("etag_${RepoCatalog.INDIAN_EPG_PATH}", "")
    }

    // ---- Phase 4: Logo Mirror Manifest, Keyword Alerts, Host QoS & Multi-User Profiles ----

    fun hydrateCachedLogoManifest(): Int {
        val raw = db.getMeta(META_LOGO_MANIFEST_JSON)
        return LogoUrlHelper.loadMirrorManifestJson(raw, RepoCatalog.pagesBaseUrl)
    }

    suspend fun getKeywordAlerts(): List<KeywordAlert> =
        withContext(Dispatchers.IO) { db.getKeywordAlerts() }

    suspend fun saveKeywordAlert(alert: KeywordAlert) =
        withContext(Dispatchers.IO) { db.upsertKeywordAlert(alert) }

    suspend fun deleteKeywordAlert(id: String) =
        withContext(Dispatchers.IO) { db.deleteKeywordAlert(id) }

    suspend fun findUpcomingKeywordMatches(
        epgPath: String,
        channels: List<Channel>,
        offsetMinutes: Int,
        horizonHours: Int = 24,
    ): List<KeywordAlertMatcher.Match> = withContext(Dispatchers.IO) {
        val alerts = db.getKeywordAlerts()
        if (alerts.none { it.enabled }) return@withContext emptyList()
        val now = System.currentTimeMillis()
        val map = db.getUpcomingProgrammesWindow(
            epgScope = epgPath,
            fromMs = now,
            toMs = now + horizonHours * 3_600_000L,
            offsetMs = offsetMinutes * 60_000L,
        )
        KeywordAlertMatcher.findMatches(alerts, channels, map, now)
    }

    suspend fun recordHostQos(
        url: String,
        ok: Boolean,
        ttffMs: Long = 0L,
        httpCode: Int? = null,
    ) = withContext(Dispatchers.IO) {
        val host = runCatching { java.net.URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
        if (host.isNotEmpty()) {
            db.recordHostQos(host, ok, ttffMs, httpCode)
        }
    }

    suspend fun getTopHostQos(limit: Int = 24): List<HostQosStats> =
        withContext(Dispatchers.IO) { db.getTopHostQos(limit) }

    suspend fun clearHostQos() = withContext(Dispatchers.IO) { db.clearHostQos() }

    suspend fun getUserProfiles(isFa: Boolean): List<UserProfile> = withContext(Dispatchers.IO) {
        val list = db.getUserProfiles()
        if (list.any { it.id == UserProfile.DEFAULT_ID }) {
            list
        } else {
            val def = UserProfile.defaultProfile(isFa)
            db.upsertUserProfile(def)
            db.saveProfileSnapshot(def.id, db.getFavoriteKeys(), db.getPinnedKeys())
            listOf(def) + list
        }
    }

    suspend fun saveUserProfile(profile: UserProfile) =
        withContext(Dispatchers.IO) { db.upsertUserProfile(profile) }

    suspend fun deleteUserProfile(profileId: String) =
        withContext(Dispatchers.IO) { db.deleteUserProfile(profileId) }

    suspend fun switchUserProfile(fromProfileId: String, toProfileId: String) =
        withContext(Dispatchers.IO) {
            if (fromProfileId == toProfileId) return@withContext
            val existing = db.getUserProfiles().map { it.id }.toSet()
            if (fromProfileId !in existing) {
                db.upsertUserProfile(UserProfile.defaultProfile())
            }
            // Snapshot current favorites & pinned keys into outgoing profile
            db.saveProfileSnapshot(fromProfileId, db.getFavoriteKeys(), db.getPinnedKeys())
            // Restore incoming profile snapshot
            val snap = db.loadProfileSnapshot(toProfileId)
            if (snap != null) {
                db.replaceFavorites(snap.first)
                db.replacePinnedKeys(snap.second)
            }
        }

    fun clearSyncError() {
        _syncProgress.value = _syncProgress.value.copy(errorFa = null, errorEn = null)
    }

    companion object {
        const val APP_USER_AGENT = "FourKingsTV-Android/${BuildConfig.VERSION_NAME} (github.com/4kings6114/IPTV)"
    private const val META_SUMMARY_JSON = "build_summary_json"
    private const val META_COVERAGE_JSON = "coverage_json"
    private const val META_SUMMARY_TS = "build_summary_ts"
    private const val META_LOGO_MANIFEST_JSON = "logo_mirror_manifest_json"
    private const val META_DATA_VERSION_JSON = "data_version_json"
    }
}
