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
    // Metadata must not hold the user behind several independent 45s read timeouts.
    private val customSourceDownloader = CustomSourceDownloader(httpClient)
    private val xtreamApiClient = XtreamApiClient(customSourceDownloader)
    private val stalkerPortalClient = StalkerPortalClient(customSourceDownloader)
    private val metadataClient = httpClient.newBuilder()
        .connectTimeout(7, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(18, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    private suspend fun optionalEntries(path: String?): List<RawM3uEntry> {
        if (path == null) return emptyList()
        return try { fetchM3uEntriesWithFallback(path) } catch (error: IOException) { emptyList() }
    }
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
                                if (customSrc == null) {
                                    fetchM3uEntriesWithFallback(pack.path)
                                } else {
                                    when (customSrc.type) {
                                        CustomSourceType.M3U -> fetchCustomM3uEntries(customSrc)
                                        CustomSourceType.XTREAM -> xtreamApiClient.fetchEntries(customSrc, providerCredentials(customSrc))
                                        CustomSourceType.STALKER -> stalkerPortalClient.fetchEntries(customSrc, providerCredentials(customSrc))
                                    }
                                }
                            }
                            val alternatives = async(Dispatchers.IO) {
                                if (customSrc != null) emptyList() else optionalEntries(pack.alternativesPath)
                            }
                            val backup = async(Dispatchers.IO) {
                                if (customSrc != null) emptyList() else optionalEntries(pack.backupPath)
                            }
                            Triple(primary.await(), alternatives.await(), backup.await())
                        }
                        val primaryEntries = downloaded.first
                        val altEntries = downloaded.second
                        val backupEntries = downloaded.third
                        if (primaryEntries.isEmpty()) throw IOException("Empty playlist returned for ${pack.path}")

                        val merged = M3uParser.buildChannelsWithMirrors(
                            packId = pack.id,
                            primaryEntries = primaryEntries,
                            alternativeEntries = altEntries,
                            backupEntries = backupEntries,
                        )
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
                                    when {
                                        customSrc != null && customSrc.type == CustomSourceType.XTREAM ->
                                            syncXtreamXmltv(customSrc, now) { context.ensureActive() }
                                        customSrc != null && customSrc.xmltvUrl.isNotBlank() ->
                                            syncCustomXmltv(customSrc, now) { context.ensureActive() }
                                        else -> syncEpgInternal(pack.epgPath, forceEpg, now) { context.ensureActive() }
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
                                            try { fetchTextWithFallback(path, allowRawFallback = path == RepoCatalog.BUILD_SUMMARY_PATH) }
                                            catch (error: IOException) { null }
                                        } }.map { it.await() }
                                }
                                metadata[0]?.let { db.putMeta(META_SUMMARY_JSON, it) }
                                metadata[1]?.let { db.putMeta(META_COVERAGE_JSON, it) }
                                metadata[2]?.let { logoJson ->
                                    if (LogoUrlHelper.loadMirrorManifestJson(logoJson, RepoCatalog.pagesBaseUrl) > 0) {
                                        db.putMeta(META_LOGO_MANIFEST_JSON, logoJson)
                                    }
                                }
                                if (metadata.all { it != null }) db.putMeta(META_SUMMARY_TS, now.toString())
                            }

                        } finally { metadataMutex.unlock() }
                    }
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

    private fun fetchM3uEntriesWithFallback(
        relativePath: String,
        allowRawFallback: Boolean = true,
    ): List<RawM3uEntry> {
        var lastError: IOException? = null
        for (url in RepoCatalog.candidateUrls(relativePath, allowRawFallback)) {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", APP_USER_AGENT)
                .build()
            try {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body
                        if (body != null) {
                            val entries = body.charStream().buffered(32 * 1024).use { reader ->
                                M3uParser.parseRaw(reader)
                            }
                            if (entries.isNotEmpty()) return entries
                        }
                    }
                    lastError = IOException("HTTP ${resp.code} ($relativePath)")
                }
            } catch (io: IOException) {
                lastError = io
            }
        }
        throw lastError ?: IOException("Failed to fetch $relativePath")
    }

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

    suspend fun exportFavoritesJson(passphrase: String): String = withContext(Dispatchers.IO) {
        require(passphrase.length >= 8) { "Backup password must be at least 8 characters" }
        val sources = getCustomSourcesSync()
        val credentials = sources.asSequence()
            .filter { it.type != CustomSourceType.M3U }
            .associate { it.id to (appPrefs?.getProviderCredentials(it.id) ?: ProviderCredentials()) }
        val json = BackupJsonCodec.export(
            db = db,
            appVersion = BuildConfig.VERSION_NAME,
            settings = appPrefs?.current,
            includeProviders = true,
            providerCredentials = credentials,
        )
        BackupEncryption.encrypt(json, passphrase)
    }

    suspend fun importFavoritesJson(raw: String, passphrase: String? = null): Int = withContext(Dispatchers.IO) {
        BackupJsonCodec.validateSize(raw)
        val encryptedEnvelope = BackupEncryption.isEncrypted(raw)
        val json = BackupEncryption.decryptIfEncrypted(raw, passphrase)
        BackupJsonCodec.validateSize(json)
        val obj = org.json.JSONObject(json)
        val importedCredentials = if (encryptedEnvelope) BackupJsonCodec.decodeProviderCredentials(obj) else emptyMap()
        val securePrefs = appPrefs
        if (importedCredentials.isNotEmpty() && securePrefs == null) {
            throw IOException("Secure credential storage unavailable")
        }
        val sourceIds = importedCredentials.keys
        val oldCredentials = sourceIds.associateWith { securePrefs?.getProviderCredentials(it) ?: ProviderCredentials() }
        val appliedIds = ArrayList<String>()
        for ((sourceId, credentials) in importedCredentials) {
            val store = securePrefs ?: throw IOException("Secure credential storage unavailable")
            if (!store.putProviderCredentials(sourceId, credentials)) {
                (appliedIds + sourceId).asReversed().forEach { id ->
                    val previous = oldCredentials[id] ?: ProviderCredentials()
                    store.putProviderCredentials(id, previous)
                }
                throw IOException("Could not securely restore provider credentials")
            }
            appliedIds += sourceId
        }
        val previousSources = getCustomSourcesSync()
        val count = try {
            db.restoreTransaction { BackupJsonCodec.import(db, json, allowProviderSources = encryptedEnvelope) }
        } catch (error: Throwable) {
            appliedIds.asReversed().forEach { id ->
                securePrefs?.putProviderCredentials(id, oldCredentials[id] ?: ProviderCredentials())
            }
            throw error
        }
        val restoredProviderIds = getCustomSourcesSync()
            .filter { it.type != CustomSourceType.M3U }
            .map { it.id }
            .toSet()
        val managedCredentialIds = sourceIds + previousSources
            .filter { it.type != CustomSourceType.M3U }
            .map { it.id }
        (managedCredentialIds - restoredProviderIds).forEach { appPrefs?.clearProviderCredentials(it) }
        appPrefs?.update { current -> BackupSettingsCodec.decode(obj.optJSONObject("settings"), current) }
        count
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
        serverUrl: String,
        username: String,
        password: String,
    ): Result<CustomSource> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = name.trim().filter { it.code >= 32 }.take(48)
            require(cleanName.isNotEmpty()) { "Source name required" }
            val endpoint = serverUrl.trim().trimEnd('/')
            require(CustomSourceStore.isSafeProviderEndpoint(endpoint)) { "Invalid Xtream server URL" }
            val credentials = ProviderCredentials(username.trim(), password, "")
            require(credentials.username.isNotBlank() && credentials.password.isNotBlank()) { "Xtream username and password are required" }
            require(credentials.username.length <= 512 && credentials.password.length <= 512) { "Xtream credentials are too long" }
            val list = getCustomSourcesSync().toMutableList()
            require(list.size < CustomSourceStore.MAX_SOURCES) { "Custom source limit reached" }
            val src = CustomSource(
                id = CustomSourceStore.newId(),
                name = cleanName,
                type = CustomSourceType.XTREAM,
                serverUrl = endpoint,
                createdAt = System.currentTimeMillis(),
            )
            val securePrefs = appPrefs ?: throw IOException("Secure credential storage unavailable")
            if (!securePrefs.putProviderCredentials(src.id, credentials)) throw IOException("Could not securely store Xtream credentials")
            try {
                list.add(src)
                db.putMeta(CustomSourceStore.META_KEY, CustomSourceStore.encodeList(list).toString())
            } catch (error: Throwable) {
                securePrefs.clearProviderCredentials(src.id)
                throw error
            }
            src
        }
    }

    suspend fun addStalkerSource(
        name: String,
        serverUrl: String,
        macAddress: String,
    ): Result<CustomSource> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = name.trim().filter { it.code >= 32 }.take(48)
            require(cleanName.isNotEmpty()) { "Source name required" }
            val endpoint = serverUrl.trim().trimEnd('/')
            require(CustomSourceStore.isSafeProviderEndpoint(endpoint)) { "Invalid Stalker portal URL" }
            val mac = macAddress.trim().uppercase()
            require(mac.matches(Regex("^(?:[0-9A-F]{2}:){5}[0-9A-F]{2}$"))) { "Invalid Stalker MAC address" }
            val list = getCustomSourcesSync().toMutableList()
            require(list.size < CustomSourceStore.MAX_SOURCES) { "Custom source limit reached" }
            val src = CustomSource(
                id = CustomSourceStore.newId(),
                name = cleanName,
                type = CustomSourceType.STALKER,
                serverUrl = endpoint,
                createdAt = System.currentTimeMillis(),
            )
            val securePrefs = appPrefs ?: throw IOException("Secure credential storage unavailable")
            if (!securePrefs.putProviderCredentials(src.id, ProviderCredentials(macAddress = mac))) {
                throw IOException("Could not securely store Stalker MAC address")
            }
            try {
                list.add(src)
                db.putMeta(CustomSourceStore.META_KEY, CustomSourceStore.encodeList(list).toString())
            } catch (error: Throwable) {
                securePrefs.clearProviderCredentials(src.id)
                throw error
            }
            src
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
            val entries = StringReader(m3uContent).buffered().use { M3uParser.parseRaw(it) }
            require(entries.isNotEmpty()) { "No valid stream entries found in M3U file" }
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
        appPrefs?.clearProviderCredentials(safeId)
        appFilesDir?.let { dir ->
            runCatching { CustomSourceStore.localM3uFile(dir, safeId).delete() }
        }
    }

    suspend fun prepareProviderPlayback(channel: Channel, queue: List<Channel>): Pair<Channel, List<Channel>> =
        withContext(Dispatchers.IO) {
            val reference = ProviderStreamReference.parse(channel.primarySource.url)
                ?: return@withContext channel to queue
            when (reference.kind) {
                ProviderStreamReference.Kind.XTREAM_STREAM -> {
                    val source = getCustomSourcesSync().firstOrNull {
                        it.id == reference.sourceId && it.type == CustomSourceType.XTREAM
                    } ?: throw IOException("Xtream source is no longer available")
                    val credentials = providerCredentials(source)
                    val resolvedSources = channel.sources.mapNotNull { stream ->
                        val itemRef = ProviderStreamReference.parse(stream.url)
                        when {
                            itemRef == null -> stream
                            itemRef.kind != ProviderStreamReference.Kind.XTREAM_STREAM -> null
                            itemRef.sourceId != source.id -> null
                            else -> stream.copy(url = xtreamApiClient.streamUrl(source, credentials, itemRef))
                        }
                    }
                    if (resolvedSources.isEmpty()) throw IOException("Could not resolve Xtream stream")
                    val resolvedChannel = channel.copy(sources = resolvedSources)
                    // Do not expand credentials into every channel URL in PlaybackSession. Keep only
                    // the selected provider stream resolved; ordinary playlist channels remain zappable.
                    val resolvedQueue = (queue + channel).distinctBy { it.key }
                        .filter { candidate ->
                            candidate.key == channel.key || candidate.sources.none {
                                ProviderStreamReference.parse(it.url) != null
                            }
                        }
                        .map { candidate -> if (candidate.key == channel.key) resolvedChannel else candidate }
                        .ifEmpty { listOf(resolvedChannel) }
                    resolvedChannel to resolvedQueue
                }
                ProviderStreamReference.Kind.STALKER_CHANNEL -> {
                    val src = getCustomSourcesSync().firstOrNull { it.id == reference.sourceId && it.type == CustomSourceType.STALKER }
                        ?: throw IOException("Stalker source is no longer available")
                    val url = stalkerPortalClient.resolveChannel(src, providerCredentials(src), reference.mediaId)
                    val resolved = channel.copy(sources = listOf(channel.primarySource.copy(url = url)))
                    resolved to listOf(resolved)
                }
                ProviderStreamReference.Kind.XTREAM_SERIES ->
                    throw IOException("Choose an episode before playback")
            }
        }

    suspend fun loadXtreamSeriesEpisodes(sourceId: String, seriesId: String): List<XtreamEpisode> =
        withContext(Dispatchers.IO) {
            val source = getCustomSourcesSync().firstOrNull { it.id == sourceId && it.type == CustomSourceType.XTREAM }
                ?: throw IOException("Xtream source is no longer available")
            xtreamApiClient.fetchEpisodes(source, providerCredentials(source), seriesId)
        }

    private fun providerCredentials(source: CustomSource): ProviderCredentials {
        val credentials = appPrefs?.getProviderCredentials(source.id)
            ?: throw IOException("Secure credential storage unavailable")
        return when (source.type) {
            CustomSourceType.XTREAM -> credentials.takeIf { it.username.isNotBlank() && it.password.isNotBlank() }
                ?: throw IOException("Xtream credentials are missing; re-add this source")
            CustomSourceType.STALKER -> credentials.takeIf { it.macAddress.isNotBlank() }
                ?: throw IOException("Stalker MAC address is missing; re-add this source")
            CustomSourceType.M3U -> credentials
        }
    }

    private fun fetchCustomM3uEntries(src: CustomSource): List<RawM3uEntry> {
        if (src.isLocal) {
            val baseDir = appFilesDir ?: throw IOException("Local storage unavailable")
            val file = CustomSourceStore.localM3uFile(baseDir, src.id)
            if (!file.isFile) throw IOException("Local M3U file missing")
            if (file.length() > CustomSourceStore.MAX_M3U_BYTES) throw IOException("Local M3U exceeds 16 MiB")
            return file.bufferedReader(Charsets.UTF_8).use { M3uParser.parseRaw(it) }
        }
        if (!CustomSourceStore.isSafeRemoteSourceUrl(src.m3uUrl)) {
            throw IOException("Blocked unsafe custom M3U URL")
        }
        return customSourceDownloader.execute(src.m3uUrl) { resp ->
            val body = resp.body ?: throw IOException("Empty body")
            val text = body.byteStream().use { ins ->
                CustomSourceStore.readBoundedUtf8(ins, CustomSourceStore.MAX_M3U_BYTES)
            }
            StringReader(text).buffered().use { M3uParser.parseRaw(it) }
        }
    }

    private fun syncXtreamXmltv(src: CustomSource, nowMs: Long, checkpoint: () -> Unit) {
        val scope = src.epgScope
        xtreamApiClient.withXmltv(src, providerCredentials(src)) { resp ->
            val body = resp.body ?: throw IOException("Empty Xtream XMLTV body")
            body.byteStream().use { input ->
                val boundedInput = CustomSourceStore.limitedInputStream(input, CustomSourceStore.MAX_XMLTV_BYTES.toLong())
                EpgImportStage.prepare(boundedInput, appFilesDir, nowMs, checkpoint) { batches ->
                    db.replaceProgrammesStreaming(scope, batches)
                }
            }
            db.putMeta("sync_epg_$scope", System.currentTimeMillis().toString())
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
    }
}
