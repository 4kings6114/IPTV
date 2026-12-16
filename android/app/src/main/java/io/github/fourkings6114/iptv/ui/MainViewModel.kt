package io.github.fourkings6114.iptv.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.fourkings6114.iptv.FourKingsApp
import io.github.fourkings6114.iptv.data.AccentPreset
import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.AspectMode
import io.github.fourkings6114.iptv.data.BufferPreset
import io.github.fourkings6114.iptv.data.BuildSummary
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.ChannelHealthRecord
import io.github.fourkings6114.iptv.data.ChannelOverride
import io.github.fourkings6114.iptv.data.ChannelSort
import io.github.fourkings6114.iptv.data.CustomSource
import io.github.fourkings6114.iptv.data.CustomSourceStore
import io.github.fourkings6114.iptv.data.DvrStorageFolder
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.FavoriteFolder
import io.github.fourkings6114.iptv.data.FfmpegMode
import io.github.fourkings6114.iptv.data.HistoryEntry
import io.github.fourkings6114.iptv.data.HostQosStats
import io.github.fourkings6114.iptv.data.KeywordAlert
import io.github.fourkings6114.iptv.data.KeywordAlertMatcher
import io.github.fourkings6114.iptv.data.LiveNowFilter
import io.github.fourkings6114.iptv.data.LiveTopic
import io.github.fourkings6114.iptv.data.LogoUrlHelper
import io.github.fourkings6114.iptv.data.MirrorProbeResult
import io.github.fourkings6114.iptv.data.NetworkDiagnosticReport
import io.github.fourkings6114.iptv.data.NetworkDiagnostics
import io.github.fourkings6114.iptv.data.NowNext
import io.github.fourkings6114.iptv.data.ParentalLock
import io.github.fourkings6114.iptv.data.PlaylistPack
import io.github.fourkings6114.iptv.data.TimeshiftMode
import io.github.fourkings6114.iptv.data.UserProfile
import io.github.fourkings6114.iptv.tv.TvHomeChannelPublisher
import io.github.fourkings6114.iptv.data.ProbeStatus
import io.github.fourkings6114.iptv.data.ProgrammeReminder
import io.github.fourkings6114.iptv.data.RecordingEntry
import io.github.fourkings6114.iptv.data.RecordingUiState
import io.github.fourkings6114.iptv.data.RepoCatalog
import io.github.fourkings6114.iptv.data.ScheduledRecording
import io.github.fourkings6114.iptv.data.SyncProgress
import io.github.fourkings6114.iptv.data.SyncWorker
import io.github.fourkings6114.iptv.data.UpdateDownloadState
import io.github.fourkings6114.iptv.data.UpdateInfo
import io.github.fourkings6114.iptv.data.UserSettings
import io.github.fourkings6114.iptv.data.XtreamEpisode
import io.github.fourkings6114.iptv.data.ViewMode
import io.github.fourkings6114.iptv.dvr.RecordingScheduler
import io.github.fourkings6114.iptv.dvr.StreamRecorderService
import io.github.fourkings6114.iptv.reminder.ReminderScheduler
import io.github.fourkings6114.iptv.ui.player.PlaybackSession
import io.github.fourkings6114.iptv.update.ApkUpdater
import io.github.fourkings6114.iptv.widget.PinnedChannelsWidgetProvider
import androidx.core.net.toUri
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class GroupCount(val name: String, val count: Int)

data class MainUiState(
    val settings: UserSettings = UserSettings(),
    val activePack: PlaylistPack = RepoCatalog.packs.first(),
    val dataLoaded: Boolean = false,
    val allChannels: List<Channel> = emptyList(),
    val filteredChannels: List<Channel> = emptyList(),
    val groups: List<GroupCount> = emptyList(),
    val allGroupNames: List<String> = emptyList(),
    val availableCountries: List<String> = emptyList(),
    val selectedGroup: String? = null,
    val selectedQuality: String? = null,
    val selectedCountry: String? = null,
    val selectedLiveTopic: LiveTopic? = null,
    val onlyWithBackup: Boolean = false,
    val searchQuery: String = "",
    val nowNext: Map<String, NowNext> = emptyMap(),
    val nowMs: Long = System.currentTimeMillis(),
    val favorites: Set<String> = emptySet(),
    val folders: List<FavoriteFolder> = emptyList(),
    val folderChannelMap: Map<String, Set<String>> = emptyMap(),
    val folderOrderedMap: Map<String, List<String>> = emptyMap(),
    val pinnedKeys: List<String> = emptyList(),
    val channelHealth: Map<String, ChannelHealthRecord> = emptyMap(),
    val channelOverrides: Map<String, ChannelOverride> = emptyMap(),
    val recordings: List<RecordingEntry> = emptyList(),
    val scheduledRecordings: List<ScheduledRecording> = emptyList(),
    val exactAlarmAccessGranted: Boolean = false,
    val recordingUi: RecordingUiState = RecordingUiState(),
    val parentalUnlocked: Boolean = false,
    val history: List<HistoryEntry> = emptyList(),
    val reminders: List<ProgrammeReminder> = emptyList(),
    val summary: BuildSummary? = null,
    val lastSyncMs: Long = 0L,
    val lastEpgSyncMs: Long = 0L,
    val sync: SyncProgress = SyncProgress(),
    val epgWindowStartMs: Long = alignedHour(System.currentTimeMillis() - 3_600_000L),
    val epgWindowHours: Int = 12,
    val epgGroup: String? = null,
    val epgSearch: String = "",
    val epgChannels: List<Channel> = emptyList(),
    val epgProgrammes: Map<String, List<EpgProgramme>> = emptyMap(),
    val epgLoading: Boolean = false,
    val updateChecking: Boolean = false,
    val updateInfo: UpdateInfo? = null,
    val updateError: String? = null,
    val updateDownload: UpdateDownloadState = UpdateDownloadState(),
    // Phase 4 state
    val keywordAlerts: List<KeywordAlert> = emptyList(),
    val keywordMatches: List<KeywordAlertMatcher.Match> = emptyList(),
    val hostQos: List<HostQosStats> = emptyList(),
    val diagnosticReport: NetworkDiagnosticReport? = null,
    val diagnosticsRunning: Boolean = false,
    val customSources: List<CustomSource> = emptyList(),
    val profiles: List<UserProfile> = emptyList(),
    val webdavBusy: Boolean = false,
    val logoMirrorCount: Int = 0,
    val bannerMessage: String? = null,
) {
    fun nowNextFor(channel: Channel): NowNext? {
        for (k in channel.epgLookupKeys()) {
            val hit = nowNext[k]
            if (hit != null) return hit
        }
        return null
    }

    fun displayNameFor(channel: Channel): String =
        channelOverrides[channel.key]?.customName?.takeIf { it.isNotBlank() } ?: channel.cleanName

    fun healthFor(channel: Channel): ChannelHealthRecord? = channelHealth[channel.key]

    fun isChannelLocked(channel: Channel): Boolean =
        !parentalUnlocked && ParentalLock.isChannelLocked(
            channel = channel,
            settings = settings,
            override = channelOverrides[channel.key],
            folders = folders,
            folderChannelMap = folderChannelMap,
        )

    fun isFolderLocked(folder: FavoriteFolder): Boolean =
        settings.hasParentalPin && folder.isLocked && !parentalUnlocked

    val hasUpdateBadge: Boolean
        get() = (updateInfo?.isNewer == true) ||
            (settings.availableUpdateTag.isNotBlank() &&
                settings.availableUpdateTag.removePrefix("v") != io.github.fourkings6114.iptv.BuildConfig.VERSION_NAME)
}

private fun alignedHour(epochMs: Long): Long = (epochMs / 3_600_000L) * 3_600_000L

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as FourKingsApp
    private val repo = app.repository
    private val prefs = app.prefs

    private val _state = MutableStateFlow(
        MainUiState(
            settings = prefs.current,
            activePack = RepoCatalog.byId(prefs.current.activePackId),
            exactAlarmAccessGranted = RecordingScheduler.canScheduleExactAlarms(app),
        )
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    private val catalogFilter = CatalogFilterEngine()
    private var filterJob: Job? = null
    private var epgGridJob: Job? = null
    private val appInForeground = MutableStateFlow(true)
    @Volatile private var lastEpgRefreshTickMs: Long = System.currentTimeMillis()

    init {
        viewModelScope.launch {
            prefs.settings.collectLatest { next ->
                val languageChanged = _state.value.settings.language != next.language
                val pack = withContext(Dispatchers.IO) { repo.resolvePackSync(next.activePackId) }
                if (languageChanged) {
                    PinnedChannelsWidgetProvider.requestUpdate(app)
                    TvHomeChannelPublisher.publishAsync(app)
                }
                _state.update { it.copy(settings = next, activePack = pack) }
                recomputeFiltered()
                refreshEpgGrid()
            }
        }
        viewModelScope.launch {
            repo.syncProgress.collect { sp ->
                _state.update { it.copy(sync = sp) }
            }
        }
        viewModelScope.launch {
            app.apkUpdater.state.collect { dl ->
                _state.update { it.copy(updateDownload = dl) }
            }
        }
        viewModelScope.launch {
            StreamRecorderService.state.collect { rec ->
                val wasRec = _state.value.recordingUi.isRecording
                _state.update { it.copy(recordingUi = rec) }
                if (wasRec && !rec.isRecording) {
                    _state.update { it.copy(recordings = repo.getRecordings()) }
                }
            }
        }
        viewModelScope.launch {
            PlaybackSession.parentalUnlocked.collect { unlocked ->
                _state.update { it.copy(parentalUnlocked = unlocked) }
                recomputeFiltered()
                refreshEpgGrid()
            }
        }
        viewModelScope.launch {
            bootInitial()
        }
        // Lightweight throttled foreground update check so OEM battery savers delaying WorkManager
        // never prevent a heads-up update notification when a new GitHub release drops.
        viewModelScope.launch {
            delay(4_500L)
            val s = prefs.current
            if (s.autoCheckUpdates &&
                (System.currentTimeMillis() - s.lastUpdateCheckMs) >= SyncWorker.UPDATE_CHECK_INTERVAL_MS
            ) {
                checkForUpdate(notifyIfNew = true)
            }
        }
        // Keep live EPG progress bars and Now/Next fresh ONLY while the app is in foreground
        // (avoids waking SQLite/CPU every minute when screen is off or app is backgrounded).
        viewModelScope.launch {
            while (isActive) {
                appInForeground.first { it }
                val intervalMs = if (app.isEffectiveBatterySaver()) 120_000L else 60_000L
                val elapsed = System.currentTimeMillis() - lastEpgRefreshTickMs
                val waitMs = (intervalMs - elapsed).coerceAtLeast(1_000L)
                delay(waitMs)
                if (!appInForeground.value) continue
                refreshNowNextTick()
            }
        }
    }

    fun setAppForeground(foreground: Boolean) {
        val wasForeground = appInForeground.value
        appInForeground.value = foreground
        if (foreground && !wasForeground) {
            val minGap = if (app.isEffectiveBatterySaver()) 120_000L else 60_000L
            if (System.currentTimeMillis() - lastEpgRefreshTickMs >= minGap) {
                viewModelScope.launch { refreshNowNextTick() }
            }
        }
    }

    private suspend fun refreshNowNextTick() {
        val now = System.currentTimeMillis()
        lastEpgRefreshTickMs = now
        val st = _state.value
        val refreshed = try {
            repo.loadNowNext(st.activePack.epgPath, st.settings.epgOffsetMinutes)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            st.nowNext
        }
        // A pack/offset may change while SQLite is running on IO.
        val current = _state.value
        if (current.activePack.id != st.activePack.id ||
            current.settings.epgOffsetMinutes != st.settings.epgOffsetMinutes) return
        PlaybackSession.updateNowNext(refreshed)
        _state.update { it.copy(nowMs = now, nowNext = refreshed) }
        if (current.settings.onlyWithEpg || current.selectedLiveTopic != null || current.searchQuery.isNotBlank()) {
            recomputeFiltered()
        }
    }

    private suspend fun bootInitial() {
        val customSources = repo.getCustomSources()
        val pack = withContext(Dispatchers.IO) { repo.resolvePackSync(prefs.current.activePackId) }
        val cached = repo.loadCachedChannels(pack.id)
        val favs = repo.getFavorites()
        val folders = repo.getFolders()
        val folderMap = repo.getFolderChannelMap()
        val folderOrdered = repo.getFolderChannelOrderedMap()
        val pinned = repo.getPinnedKeys()
        val health = repo.getChannelHealthMap()
        val overrides = repo.getChannelOverridesMap()
        val recordings = repo.getRecordings()
        val scheduled = repo.getScheduledRecordings()
        val exactAlarmsAllowed = RecordingScheduler.canScheduleExactAlarms(app)
        val nowForAlarms = System.currentTimeMillis()
        scheduled.filter { it.stopMs > nowForAlarms }.forEach { RecordingScheduler.schedule(app, it) }
        val hist = repo.getHistory()
        val rems = repo.getReminders()
        val isFa = prefs.current.language == AppLanguage.FA
        val kwAlerts = repo.getKeywordAlerts()
        val profiles = repo.getUserProfiles(isFa)
        val qos = repo.getTopHostQos()
        val mirrorCount = LogoUrlHelper.mirrorCount().let { if (it > 0) it else repo.hydrateCachedLogoManifest() }
        val sum = repo.loadCachedSummary()
        val lastSync = repo.loadLastSyncMs(pack.id)
        val lastEpg = repo.loadLastEpgSyncMs(pack.epgPath)
        val nowNext = repo.loadNowNext(pack.epgPath, prefs.current.epgOffsetMinutes)
        PlaybackSession.updateNowNext(nowNext)
        val kwMatches = if (kwAlerts.any { it.enabled }) {
            repo.findUpcomingKeywordMatches(pack.epgPath, cached, prefs.current.epgOffsetMinutes)
        } else emptyList()

        _state.update {
            it.copy(
                activePack = pack,
                dataLoaded = true,
                allChannels = cached,
                favorites = favs,
                folders = folders,
                folderChannelMap = folderMap,
                folderOrderedMap = folderOrdered,
                pinnedKeys = pinned,
                channelHealth = health,
                channelOverrides = overrides,
                recordings = recordings,
                scheduledRecordings = scheduled,
                exactAlarmAccessGranted = exactAlarmsAllowed,
                history = hist,
                reminders = rems,
                keywordAlerts = kwAlerts,
                keywordMatches = kwMatches,
                hostQos = qos,
                profiles = profiles,
                customSources = customSources,
                logoMirrorCount = mirrorCount,
                summary = sum,
                lastSyncMs = lastSync,
                lastEpgSyncMs = lastEpg,
                nowNext = nowNext,
                nowMs = System.currentTimeMillis(),
            )
        }
        recomputeFiltered()
        refreshEpgGrid()
        TvHomeChannelPublisher.publishAsync(app)

        // Silently sync if empty or older than 2 hours.
        val stale = cached.isEmpty() || (System.currentTimeMillis() - lastSync) > 2L * 3_600_000L
        if (stale) {
            syncActivePack(forcePlaylist = cached.isEmpty(), forceEpg = lastEpg == 0L)
        }
    }

    private var selectPackJob: Job? = null

    fun selectPack(packId: String, forceSync: Boolean = false) {
        selectPackJob?.cancel()
        selectPackJob = viewModelScope.launch {
            val pack = withContext(Dispatchers.IO) { repo.resolvePackSync(packId) }
            prefs.update { it.copy(activePackId = pack.id) }
            val cached = repo.loadCachedChannels(pack.id)
            val nowNext = repo.loadNowNext(pack.epgPath, prefs.current.epgOffsetMinutes)
            val lastSync = repo.loadLastSyncMs(pack.id)
            val lastEpg = repo.loadLastEpgSyncMs(pack.epgPath)
            PlaybackSession.updateNowNext(nowNext)
            _state.update {
                it.copy(
                    activePack = pack,
                    allChannels = cached,
                    selectedGroup = null,
                    selectedQuality = null,
                    selectedCountry = null,
                    epgGroup = null,
                    nowNext = nowNext,
                    lastSyncMs = lastSync,
                    lastEpgSyncMs = lastEpg,
                    nowMs = System.currentTimeMillis(),
                )
            }
            recomputeFiltered()
            refreshEpgGrid()
            if (forceSync || cached.isEmpty() || (System.currentTimeMillis() - lastSync) > 2L * 3_600_000L) {
                syncActivePack(forcePlaylist = forceSync || cached.isEmpty(), forceEpg = lastEpg == 0L)
            }
        }
    }

    fun syncActivePack(forcePlaylist: Boolean = true, forceEpg: Boolean = true) {
        val pack = _state.value.activePack
        viewModelScope.launch {
            val res = repo.syncPack(pack, forceEpg = forceEpg, forcePlaylist = forcePlaylist,
                onPlaylistReady = { channels ->
                    withContext(Dispatchers.Main) {
                        if (_state.value.activePack.id == pack.id) {
                            _state.update { it.copy(allChannels = channels) }
                            recomputeFiltered()
                        }
                    }
                })
            res.onSuccess { freshChannels ->
                if (_state.value.activePack.id != pack.id) return@onSuccess
                val nowNext = repo.loadNowNext(pack.epgPath, prefs.current.epgOffsetMinutes)
                val sum = repo.loadCachedSummary()
                val lastSync = repo.loadLastSyncMs(pack.id)
                val lastEpg = repo.loadLastEpgSyncMs(pack.epgPath)
                if (_state.value.activePack.id != pack.id) return@onSuccess
                PlaybackSession.updateNowNext(nowNext)
                _state.update {
                    it.copy(
                        allChannels = freshChannels,
                        nowNext = nowNext,
                        summary = sum,
                        lastSyncMs = lastSync,
                        lastEpgSyncMs = lastEpg,
                        nowMs = System.currentTimeMillis(),
                    )
                }
                recomputeFiltered()
                refreshEpgGrid()
            }
        }
    }

    fun refreshUserData() {
        viewModelScope.launch {
            val favs = repo.getFavorites()
            val folders = repo.getFolders()
            val folderMap = repo.getFolderChannelMap()
            val folderOrdered = repo.getFolderChannelOrderedMap()
            val pinned = repo.getPinnedKeys()
            val health = repo.getChannelHealthMap()
            val overrides = repo.getChannelOverridesMap()
            val recordings = repo.getRecordings()
            val scheduled = repo.getScheduledRecordings()
            val exactAlarmsAllowed = RecordingScheduler.canScheduleExactAlarms(app)
            if (exactAlarmsAllowed != _state.value.exactAlarmAccessGranted) {
                val now = System.currentTimeMillis()
                scheduled.filter { it.stopMs > now }.forEach { RecordingScheduler.schedule(app, it) }
            }
            val hist = repo.getHistory()
            val rems = repo.getReminders()
            val qos = repo.getTopHostQos()
            val kwAlerts = repo.getKeywordAlerts()
            val profiles = repo.getUserProfiles(prefs.current.language == AppLanguage.FA)
            _state.update {
                it.copy(
                    favorites = favs,
                    folders = folders,
                    folderChannelMap = folderMap,
                    folderOrderedMap = folderOrdered,
                    pinnedKeys = pinned,
                    channelHealth = health,
                    channelOverrides = overrides,
                    recordings = recordings,
                    scheduledRecordings = scheduled,
                    exactAlarmAccessGranted = exactAlarmsAllowed,
                    history = hist,
                    reminders = rems,
                    hostQos = qos,
                    keywordAlerts = kwAlerts,
                    profiles = profiles,
                    logoMirrorCount = LogoUrlHelper.mirrorCount(),
                )
            }
            recomputeFiltered()
        }
    }

    fun saveFolder(id: String? = null, name: String, colorHex: Long) {
        val clean = name.trim().take(48)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val existing = id?.let { target -> _state.value.folders.firstOrNull { it.id == target } }
            val folder = FavoriteFolder(
                id = existing?.id ?: UUID.randomUUID().toString().take(12),
                name = clean,
                colorHex = colorHex,
                sortOrder = existing?.sortOrder ?: _state.value.folders.size,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                isLocked = existing?.isLocked ?: false,
            )
            repo.saveFolder(folder)
            _state.update {
                it.copy(
                    folders = repo.getFolders(),
                    folderChannelMap = repo.getFolderChannelMap(),
                    folderOrderedMap = repo.getFolderChannelOrderedMap(),
                )
            }
        }
    }

    fun toggleFolderLocked(folderId: String) {
        viewModelScope.launch {
            val f = _state.value.folders.firstOrNull { it.id == folderId } ?: return@launch
            repo.saveFolder(f.copy(isLocked = !f.isLocked))
            _state.update { it.copy(folders = repo.getFolders()) }
        }
    }

    fun deleteFolder(folderId: String) {
        viewModelScope.launch {
            repo.deleteFolder(folderId)
            _state.update {
                it.copy(
                    folders = repo.getFolders(),
                    folderChannelMap = repo.getFolderChannelMap(),
                    folderOrderedMap = repo.getFolderChannelOrderedMap(),
                )
            }
        }
    }

    fun setChannelInFolder(folderId: String, channelKey: String, member: Boolean) {
        viewModelScope.launch {
            repo.setChannelInFolder(folderId, channelKey, member)
            _state.update {
                it.copy(
                    favorites = repo.getFavorites(),
                    folderChannelMap = repo.getFolderChannelMap(),
                    folderOrderedMap = repo.getFolderChannelOrderedMap(),
                )
            }
        }
    }

    fun moveFolderChannel(folderId: String, channelKey: String, delta: Int) {
        viewModelScope.launch {
            val current = _state.value.folderOrderedMap[folderId]?.toMutableList() ?: return@launch
            val idx = current.indexOf(channelKey)
            val target = (idx + delta).coerceIn(0, current.lastIndex)
            if (idx < 0 || idx == target) return@launch
            val moved = current.removeAt(idx)
            current.add(target, moved)
            repo.replaceFolderMemberOrder(folderId, current)
            _state.update {
                it.copy(folderOrderedMap = repo.getFolderChannelOrderedMap())
            }
        }
    }

    fun movePinned(channelKey: String, delta: Int) {
        viewModelScope.launch {
            val current = _state.value.pinnedKeys.toMutableList()
            val idx = current.indexOf(channelKey)
            val target = (idx + delta).coerceIn(0, current.lastIndex)
            if (idx < 0 || idx == target) return@launch
            val moved = current.removeAt(idx)
            current.add(target, moved)
            repo.replacePinnedKeys(current)
            _state.update { it.copy(pinnedKeys = repo.getPinnedKeys()) }
            PinnedChannelsWidgetProvider.requestUpdate(app)
        }
    }

    fun togglePinned(channelKey: String) {
        viewModelScope.launch {
            val nowPinned = channelKey !in _state.value.pinnedKeys
            repo.setPinned(channelKey, nowPinned)
            val isFa = prefs.current.language == AppLanguage.FA
            _state.update {
                it.copy(
                    pinnedKeys = repo.getPinnedKeys(),
                    bannerMessage = if (nowPinned) {
                        if (isFa) "در صفحه خانه پین شد" else "Pinned to Home"
                    } else {
                        if (isFa) "پین شبکه برداشته شد" else "Unpinned from Home"
                    },
                )
            }
            PinnedChannelsWidgetProvider.requestUpdate(app)
        }
    }

    // ---- Phase 3: Health memory, Per-channel overrides, Live EPG topics, DVR, Parental Lock ----

    fun setLiveTopic(topic: LiveTopic?) {
        _state.update { it.copy(selectedLiveTopic = if (it.selectedLiveTopic == topic) null else topic) }
        recomputeFiltered()
    }

    fun setHideGeoBlocked(hide: Boolean) = prefs.update { it.copy(hideGeoBlocked = hide) }

    fun recordProbeResults(channelKey: String, results: Map<Int, MirrorProbeResult>) {
        val values = results.values
        if (values.isEmpty()) return
        val best = values.firstOrNull { it.status == ProbeStatus.OK }
            ?: values.firstOrNull { it.status == ProbeStatus.GEO_BLOCKED }
            ?: values.firstOrNull { it.status == ProbeStatus.SERVER_ERROR }
            ?: values.firstOrNull { it.status == ProbeStatus.OFFLINE }
            ?: values.first()
        viewModelScope.launch {
            repo.recordChannelHealth(
                channelKey = channelKey,
                status = best.status,
                httpCode = best.httpCode,
                latencyMs = best.latencyMs,
            )
            _state.update { it.copy(channelHealth = repo.getChannelHealthMap()) }
            if (prefs.current.hideGeoBlocked) recomputeFiltered()
        }
    }

    fun renameChannel(channelKey: String, customName: String) {
        viewModelScope.launch {
            repo.updateChannelOverride(channelKey) { it.copy(customName = customName.trim().take(64)) }
            _state.update { it.copy(channelOverrides = repo.getChannelOverridesMap()) }
            recomputeFiltered()
            PinnedChannelsWidgetProvider.requestUpdate(app)
        }
    }

    fun toggleHideChannel(channelKey: String) {
        viewModelScope.launch {
            val nextHidden = !(_state.value.channelOverrides[channelKey]?.hidden ?: false)
            repo.updateChannelOverride(channelKey) { it.copy(hidden = nextHidden) }
            val isFa = prefs.current.language == AppLanguage.FA
            _state.update {
                it.copy(
                    channelOverrides = repo.getChannelOverridesMap(),
                    bannerMessage = if (nextHidden) {
                        if (isFa) "شبکه مخفی شد (قابل بازگشت از تنظیمات)" else "Channel hidden (restore from Settings)"
                    } else {
                        if (isFa) "شبکه دوباره نمایش داده می‌شود" else "Channel restored"
                    },
                )
            }
            recomputeFiltered()
        }
    }

    fun unhideAllChannels() {
        viewModelScope.launch {
            val hiddenKeys = _state.value.channelOverrides.values.filter { it.hidden }.map { it.channelKey }
            for (k in hiddenKeys) {
                repo.updateChannelOverride(k) { it.copy(hidden = false) }
            }
            _state.update { it.copy(channelOverrides = repo.getChannelOverridesMap()) }
            recomputeFiltered()
        }
    }

    fun toggleLockChannel(channelKey: String) {
        viewModelScope.launch {
            val next = !(_state.value.channelOverrides[channelKey]?.locked ?: false)
            repo.updateChannelOverride(channelKey) { it.copy(locked = next) }
            _state.update { it.copy(channelOverrides = repo.getChannelOverridesMap()) }
        }
    }

    fun startLiveRecording(channel: Channel, mirrorIdx: Int = 0) {
        val src = channel.sources.getOrElse(mirrorIdx) { channel.primarySource }
        val title = _state.value.nowNextFor(channel)?.now?.title ?: _state.value.displayNameFor(channel)
        StreamRecorderService.start(app, channel, src, title)
        val isFa = prefs.current.language == AppLanguage.FA
        _state.update {
            it.copy(bannerMessage = if (isFa) "ضبط زنده شروع شد: ${channel.cleanName}" else "Recording started: ${channel.cleanName}")
        }
    }

    fun stopLiveRecording() {
        StreamRecorderService.stop(app)
    }

    fun toggleScheduledRecording(channel: Channel, programme: EpgProgramme) {
        viewModelScope.launch {
            val id = "rec_${channel.key}@${programme.startMs}"
            val exists = _state.value.scheduledRecordings.any { it.id == id }
            val isFa = prefs.current.language == AppLanguage.FA
            if (exists) {
                RecordingScheduler.cancel(app, id)
                repo.deleteScheduledRecording(id)
                _state.update {
                    it.copy(
                        scheduledRecordings = repo.getScheduledRecordings(),
                        bannerMessage = if (isFa) "ضبط زمان‌بندی‌شده لغو شد" else "Scheduled recording canceled",
                    )
                }
            } else {
                val sr = ScheduledRecording(
                    id = id,
                    channelKey = channel.key,
                    channelName = _state.value.displayNameFor(channel),
                    channelLogo = channel.logoUrl,
                    packId = _state.value.activePack.id,
                    title = programme.title,
                    startMs = programme.startMs,
                    stopMs = programme.stopMs,
                )
                repo.saveScheduledRecording(sr)
                val precision = RecordingScheduler.schedule(app, sr)
                if (precision == io.github.fourkings6114.iptv.dvr.RecordingAlarmPolicy.Precision.FAILED) {
                    repo.deleteScheduledRecording(sr.id)
                }
                val message = when (precision) {
                    io.github.fourkings6114.iptv.dvr.RecordingAlarmPolicy.Precision.EXACT ->
                        if (isFa) "ضبط با آلارم دقیق زمان‌بندی شد" else "Recording scheduled with an exact alarm"
                    io.github.fourkings6114.iptv.dvr.RecordingAlarmPolicy.Precision.BEST_EFFORT ->
                        if (isFa) "زمان‌بندی ثبت شد؛ اندروید ممکن است شروع را عقب بیندازد. برای دقت بیشتر دسترسی آلارم دقیق را فعال کنید."
                        else "Scheduled best-effort; Android may delay the start. Grant exact-alarm access for better timing."
                    io.github.fourkings6114.iptv.dvr.RecordingAlarmPolicy.Precision.FAILED ->
                        if (isFa) "ثبت آلارم ضبط ناموفق بود؛ تنظیمات آلارم را بررسی و دوباره تلاش کنید."
                        else "Could not register the recording alarm. Check alarm access and try again."
                }
                _state.update {
                    it.copy(
                        scheduledRecordings = repo.getScheduledRecordings(),
                        bannerMessage = message,
                    )
                }
            }
        }
    }

    fun cancelScheduledRecording(id: String) {
        viewModelScope.launch {
            RecordingScheduler.cancel(app, id)
            repo.deleteScheduledRecording(id)
            _state.update { it.copy(scheduledRecordings = repo.getScheduledRecordings()) }
        }
    }

    fun deleteRecording(entry: RecordingEntry) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val target = entry.contentUri.ifBlank { entry.filePath }
                    val uri = target.toUri()
                    if (uri.scheme == "content") {
                        app.contentResolver.delete(uri, null, null)
                    }
                    if (entry.filePath.isNotBlank()) {
                        val f = File(entry.filePath)
                        if (f.exists()) f.delete()
                    }
                }
            }
            repo.deleteRecording(entry.id)
            _state.update { it.copy(recordings = repo.getRecordings()) }
        }
    }

    fun setParentalPin(pin4: String) {
        if (!ParentalLock.isValidPin(pin4)) return
        val salt = ParentalLock.generateSalt()
        val hash = ParentalLock.hashPin(pin4, salt)
        if (!prefs.updateSecure { it.copy(parentalEnabled = true, parentalPinSalt = salt, parentalPinHash = hash) }) {
            val isFa = prefs.current.language == AppLanguage.FA
            _state.update {
                it.copy(
                    bannerMessage = if (isFa) "ذخیرهٔ امن PIN ناموفق بود؛ دوباره تلاش کنید" else "Could not securely save PIN; please try again",
                )
            }
            return
        }
        PlaybackSession.setParentalUnlocked(true)
        PinnedChannelsWidgetProvider.requestUpdate(app)
        io.github.fourkings6114.iptv.tv.TvHomeChannelPublisher.publishAsync(app)
    }

    fun clearParentalPin() {
        if (!prefs.updateSecure {
                it.copy(
                    parentalEnabled = false,
                    parentalPinSalt = "",
                    parentalPinHash = "",
                    kidsMode = false,
                    lockedGroups = emptySet(),
                )
            }
        ) {
            val isFa = prefs.current.language == AppLanguage.FA
            _state.update {
                it.copy(
                    bannerMessage = if (isFa) "حذف امن PIN ناموفق بود؛ دوباره تلاش کنید" else "Could not securely remove PIN; please try again",
                )
            }
            return
        }
        PlaybackSession.setParentalUnlocked(false)
        PinnedChannelsWidgetProvider.requestUpdate(app)
        io.github.fourkings6114.iptv.tv.TvHomeChannelPublisher.publishAsync(app)
    }

    fun verifyParentalPin(pin4: String): Boolean {
        val s = prefs.current
        val ok = ParentalLock.verifyPin(pin4, s.parentalPinSalt, s.parentalPinHash)
        if (ok) {
            // Transparently migrate legacy SHA-256 PIN hashes to PBKDF2-HMAC-SHA256.
            if (ParentalLock.needsHashUpgrade(s.parentalPinHash)) {
                val upgraded = ParentalLock.hashPin(pin4, s.parentalPinSalt)
                prefs.updateSecure { it.copy(parentalPinHash = upgraded) }
            }
            PlaybackSession.setParentalUnlocked(true)
        }
        return ok
    }

    fun lockParentalNow() {
        PlaybackSession.setParentalUnlocked(false)
        PinnedChannelsWidgetProvider.requestUpdate(app)
        io.github.fourkings6114.iptv.tv.TvHomeChannelPublisher.publishAsync(app)
    }
    fun setKidsMode(enabled: Boolean) {
        prefs.update { it.copy(kidsMode = enabled) }
        PinnedChannelsWidgetProvider.requestUpdate(app)
        io.github.fourkings6114.iptv.tv.TvHomeChannelPublisher.publishAsync(app)
    }
    fun setRecordingMaxMinutes(minutes: Int) =
        prefs.update { it.copy(dvrMaxMinutes = minutes.coerceIn(10, io.github.fourkings6114.iptv.data.AppPrefs.MAX_DVR_MINUTES)) }
    fun setRecordingMaxMb(mb: Int) = prefs.update { it.copy(dvrMaxSizeMb = mb.coerceIn(128, 16_384)) }
    fun setBackgroundUpdateCheck(enabled: Boolean) = prefs.update { it.copy(autoCheckUpdates = enabled) }

    fun toggleLockedGroup(group: String) {
        prefs.update { s ->
            val next = if (group in s.lockedGroups) s.lockedGroups - group else s.lockedGroups + group
            s.copy(lockedGroups = next)
        }
        PinnedChannelsWidgetProvider.requestUpdate(app)
        io.github.fourkings6114.iptv.tv.TvHomeChannelPublisher.publishAsync(app)
    }

    fun startApkDownload(info: UpdateInfo, onReady: (File) -> Unit) {
        app.apkUpdater.startDownloadAndVerify(info, onReady)
    }

    fun cancelApkDownload() = app.apkUpdater.cancel()

    fun installReadyApk(): Boolean {
        val path = _state.value.updateDownload.apkFilePath ?: return false
        val f = File(path)
        if (!f.isFile) return false
        if (!ApkUpdater.canInstallPackages(app)) {
            ApkUpdater.openInstallPermissionSettings(app)
            return false
        }
        return ApkUpdater.launchInstaller(app, f)
    }

    fun setSearchQuery(q: String) {
        _state.update { it.copy(searchQuery = q) }
        recomputeFiltered(debounceMs = if (q.isEmpty()) 0L else 90L)
    }

    fun setSelectedGroup(group: String?) {
        _state.update { it.copy(selectedGroup = group) }
        recomputeFiltered()
    }

    fun setSelectedQuality(quality: String?) {
        _state.update { it.copy(selectedQuality = quality) }
        recomputeFiltered()
    }

    fun setSelectedCountry(country: String?) {
        _state.update { it.copy(selectedCountry = country) }
        recomputeFiltered()
    }

    fun setOnlyWithBackup(enabled: Boolean) {
        _state.update { it.copy(onlyWithBackup = enabled) }
        recomputeFiltered()
    }

    fun setOnlyWithEpg(enabled: Boolean) {
        prefs.update { it.copy(onlyWithEpg = enabled) }
    }

    fun clearAllFilters() {
        _state.update {
            it.copy(
                selectedGroup = null,
                selectedQuality = null,
                selectedCountry = null,
                selectedLiveTopic = null,
                onlyWithBackup = false,
                searchQuery = "",
            )
        }
        prefs.update { it.copy(onlyWithEpg = false, hideGeoBlocked = false) }
        recomputeFiltered()
    }

    fun toggleFavorite(channelKey: String) {
        viewModelScope.launch {
            val currentlyFav = channelKey in _state.value.favorites
            repo.toggleFavorite(channelKey, !currentlyFav)
            val updated = if (currentlyFav) _state.value.favorites - channelKey
            else _state.value.favorites + channelKey
            _state.update { it.copy(favorites = updated) }
        }
    }

    fun recordChannelOpened(channel: Channel, mirrorIdx: Int = 0) {
        viewModelScope.launch {
            repo.recordWatch(channel.key, mirrorIdx)
            val hist = repo.getHistory()
            _state.update { it.copy(history = hist) }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repo.clearHistory()
            _state.update { it.copy(history = emptyList()) }
        }
    }

    fun setEpgGroup(group: String?) {
        _state.update { it.copy(epgGroup = group) }
        refreshEpgGrid()
    }

    fun setEpgSearch(query: String) {
        _state.update { it.copy(epgSearch = query) }
        refreshEpgGrid(debounceMs = if (query.isEmpty()) 0L else 140L)
    }

    fun shiftEpgWindow(deltaHours: Int) {
        val next = _state.value.epgWindowStartMs + deltaHours * 3_600_000L
        _state.update { it.copy(epgWindowStartMs = alignedHour(next)) }
        refreshEpgGrid()
    }

    fun jumpEpgToNow() {
        val now = System.currentTimeMillis()
        _state.update { it.copy(epgWindowStartMs = alignedHour(now - 1_800_000L), nowMs = now) }
        refreshEpgGrid()
    }

    fun refreshEpgGrid(debounceMs: Long = 0L) {
        epgGridJob?.cancel()
        epgGridJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            val st = _state.value
            val q = st.epgSearch.trim()
            val search = io.github.fourkings6114.iptv.data.ChannelSearch.prepare(q)
            val hidden = st.settings.hiddenGroups
            val candidates = withContext(Dispatchers.Default) {
                // Stop at the display limit rather than materializing every matching channel.
                st.allChannels.asSequence().filter { ch ->
                    coroutineContext.ensureActive()
                    if (ch.group in hidden) return@filter false
                    val channelOverride = st.channelOverrides[ch.key]
                    if (channelOverride?.hidden == true) return@filter false
                    if (st.settings.kidsMode && !st.parentalUnlocked && !ParentalLock.isChannelKidsFriendly(ch)) {
                        return@filter false
                    }
                    if (st.epgGroup != null && ch.group != st.epgGroup) return@filter false
                    val nn = st.nowNextFor(ch) ?: return@filter false
                    search.matches(ch.cleanName, ch.name, channelOverride?.customName.orEmpty(),
                        ch.number?.toString().orEmpty(), nn.now?.title.orEmpty(), nn.next?.title.orEmpty())
                }.take(160).toList()
            }
            _state.update { it.copy(epgLoading = true, epgChannels = candidates) }
            val start = st.epgWindowStartMs
            val end = start + st.epgWindowHours * 3_600_000L
            val programmes = repo.loadTimelineProgrammes(
                epgPath = st.activePack.epgPath,
                channels = candidates,
                windowStartMs = start,
                windowEndMs = end,
                offsetMinutes = st.settings.epgOffsetMinutes,
            )
            _state.update { it.copy(epgProgrammes = programmes, epgLoading = false) }
        }
    }

    fun toggleReminder(channel: Channel, programme: EpgProgramme) {
        viewModelScope.launch {
            val id = "${channel.key}@${programme.startMs}"
            val exists = _state.value.reminders.any { it.id == id }
            if (exists) {
                ReminderScheduler.cancel(app, id)
                repo.deleteReminder(id)
            } else {
                val r = ProgrammeReminder(
                    id = id,
                    channelKey = channel.key,
                    channelName = channel.cleanName,
                    channelLogo = channel.logoUrl,
                    packId = _state.value.activePack.id,
                    title = programme.title,
                    startMs = programme.startMs,
                    stopMs = programme.stopMs,
                )
                repo.saveReminder(r)
                ReminderScheduler.schedule(app, r)
            }
            _state.update { it.copy(reminders = repo.getReminders()) }
        }
    }

    fun deleteReminder(id: String) {
        viewModelScope.launch {
            ReminderScheduler.cancel(app, id)
            repo.deleteReminder(id)
            _state.update { it.copy(reminders = repo.getReminders()) }
        }
    }

    fun checkForUpdate(notifyIfNew: Boolean = true) {
        viewModelScope.launch {
            _state.update { it.copy(updateChecking = true, updateError = null) }
            repo.checkForUpdate()
                .onSuccess { info ->
                    val prev = prefs.current
                    prefs.update {
                        it.copy(
                            availableUpdateTag = if (info.isNewer) info.tagName else "",
                            lastUpdateCheckMs = System.currentTimeMillis(),
                        )
                    }
                    if (notifyIfNew && info.isNewer && info.tagName != prev.lastNotifiedUpdateTag) {
                        val posted = SyncWorker.notifyUpdateAvailable(
                            context = app,
                            tagName = info.tagName,
                            isFa = prev.language == AppLanguage.FA,
                            releaseNotes = info.releaseNotes,
                        )
                        if (posted) {
                            prefs.update { it.copy(lastNotifiedUpdateTag = info.tagName) }
                        }
                    }
                    _state.update { it.copy(updateChecking = false, updateInfo = info) }
                }
                .onFailure { err ->
                    _state.update { it.copy(updateChecking = false, updateError = err.message ?: "Error") }
                }
        }
    }

    suspend fun exportFavoritesJson(passphrase: String): String = repo.exportFavoritesJson(passphrase)

    fun importFavoritesJson(raw: String, passphrase: String? = null) {
        viewModelScope.launch {
            runCatching { repo.importFavoritesJson(raw, passphrase) }
                .onSuccess { count ->
                    val favs = repo.getFavorites()
                    val folders = repo.getFolders()
                    val folderMap = repo.getFolderChannelMap()
                    val folderOrdered = repo.getFolderChannelOrderedMap()
                    val pinned = repo.getPinnedKeys()
                    val overrides = repo.getChannelOverridesMap()
                    val customSources = repo.getCustomSources()
                    val isFa = prefs.current.language == AppLanguage.FA
                    _state.update {
                        it.copy(
                            favorites = favs,
                            folders = folders,
                            folderChannelMap = folderMap,
                            folderOrderedMap = folderOrdered,
                            pinnedKeys = pinned,
                            channelOverrides = overrides,
                            customSources = customSources,
                            bannerMessage = if (isFa) "$count شبکه علاقه‌مندی بازیابی شد" else "Imported $count favorites",
                        )
                    }
                    recomputeFiltered()
                    refreshUserData()
                    refreshKeywordAlerts()
                    PinnedChannelsWidgetProvider.requestUpdate(app)
                    io.github.fourkings6114.iptv.tv.TvHomeChannelPublisher.publishAsync(app)
                }
                .onFailure { error ->
                    val isFa = prefs.current.language == AppLanguage.FA
                    val passwordIssue = error.message.orEmpty().contains("password", ignoreCase = true) ||
                        error.message.orEmpty().contains("گذرواژه", ignoreCase = true)
                    _state.update {
                        it.copy(
                            bannerMessage = when {
                                isFa && passwordIssue -> "گذرواژه نادرست است یا فایل آسیب دیده است"
                                !isFa && passwordIssue -> "Wrong password or damaged backup"
                                isFa -> "فایل پشتیبان نامعتبر است"
                                else -> "Invalid backup JSON file"
                            },
                        )
                    }
                }
        }
    }

    fun clearLogoCache() {
        app.clearLogoCache()
        val isFa = prefs.current.language == AppLanguage.FA
        _state.update {
            it.copy(
                bannerMessage = if (isFa) {
                    "کش لوگوها پاک شد — آیکون‌ها دوباره بارگذاری می‌شوند"
                } else {
                    "Logo cache cleared — icons will reload fresh"
                },
            )
        }
    }

    // ---- Phase 4: Disk Timeshift, DVR folder, Smart Keyword Alerts, Diagnostics/QoS, Profiles, WebDAV, TV TIF ----

    fun setTimeshiftMode(mode: TimeshiftMode) = prefs.update { it.copy(timeshiftMode = mode) }
    fun setTimeshiftMaxMb(mb: Int) = prefs.update { it.copy(timeshiftMaxMb = mb.coerceIn(128, 2048)) }
    fun setDvrFolder(folder: DvrStorageFolder) = prefs.update { it.copy(dvrFolder = folder) }

    // ---- v0.4.1: Streaming & Network Optimizations ----
    fun setDscpVideoPriority(enabled: Boolean) = prefs.update { it.copy(dscpVideoPriority = enabled) }
    fun setSmartWeakNetworkMode(enabled: Boolean) = prefs.update { it.copy(smartWeakNetworkMode = enabled) }
    fun setMobileDataSaver(enabled: Boolean) {
        prefs.update { it.copy(mobileDataSaver = enabled) }
        SyncWorker.schedule(
            app,
            prefs.current.autoRefreshHours,
            unmeteredOnly = enabled,
        )
    }
    fun setAutoAudioOnlyOnUltraWeak(enabled: Boolean) = prefs.update { it.copy(autoAudioOnlyOnUltraWeak = enabled) }
    fun setWifiPerfLock(enabled: Boolean) {
        prefs.update { it.copy(wifiPerfLock = enabled) }
        app.trafficGuard.refreshSettings(
            enabled && !app.isEffectiveBatterySaver(),
            prefs.current.pauseBgDuringPlayback,
        )
    }
    fun setPauseBgDuringPlayback(enabled: Boolean) {
        prefs.update { it.copy(pauseBgDuringPlayback = enabled) }
        app.trafficGuard.refreshSettings(
            prefs.current.wifiPerfLock && !app.isEffectiveBatterySaver(),
            enabled,
        )
    }
    fun setAppFontScale(scale: io.github.fourkings6114.iptv.data.AppFontScale) =
        prefs.update { it.copy(appFontScale = scale) }
    fun setInlinePlayerEnabled(enabled: Boolean) =
        prefs.update { it.copy(inlinePlayerEnabled = enabled) }
    fun setBatterySaver(enabled: Boolean) {
        prefs.update { it.copy(batterySaver = enabled) }
        app.trafficGuard.refreshSettings(
            prefs.current.wifiPerfLock && !app.isEffectiveBatterySaver(),
            prefs.current.pauseBgDuringPlayback,
        )
    }
    fun setPreferIpv4(enabled: Boolean) = prefs.update { it.copy(preferIpv4 = enabled) }
    fun setMaxStreamQuality(q: io.github.fourkings6114.iptv.data.MaxStreamQuality) =
        prefs.update { it.copy(maxStreamQuality = q) }
    fun setSmartMirrorQos(enabled: Boolean) = prefs.update { it.copy(smartMirrorQos = enabled) }
    fun setSubtitleSize(size: io.github.fourkings6114.iptv.data.SubtitleSizePreset) =
        prefs.update { it.copy(subtitleSize = size) }
    fun setSubtitleStyle(style: io.github.fourkings6114.iptv.data.SubtitleStylePreset) =
        prefs.update { it.copy(subtitleStyle = style) }
    fun setAutoFrameRate(enabled: Boolean) = prefs.update { it.copy(autoFrameRate = enabled) }
    fun setPreferredAudioLang(code: String) =
        prefs.update { it.copy(preferredAudioLang = code.trim().lowercase().take(12)) }
    fun setPreferredSubtitleLang(code: String) =
        prefs.update { it.copy(preferredSubtitleLang = code.trim().lowercase().take(12)) }
    fun setSubtitleDelayMs(delayMs: Int) =
        prefs.update { it.copy(subtitleDelayMs = delayMs.coerceIn(0, 5_000)) }

    fun addCustomUrlSource(name: String, m3uUrl: String, xmltvUrl: String = "") {
        viewModelScope.launch {
            val isFa = prefs.current.language == AppLanguage.FA
            repo.addCustomUrlSource(name, m3uUrl, xmltvUrl)
                .onSuccess { src ->
                    val updated = repo.getCustomSources()
                    _state.update {
                        it.copy(
                            customSources = updated,
                            bannerMessage = if (isFa) "منبع «${src.name}» اضافه شد" else "Added source '${src.name}'",
                        )
                    }
                    selectPack(src.packId, forceSync = true)
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            bannerMessage = if (isFa) {
                                "افزودن منبع ناموفق: ${err.message ?: "خطا"}"
                            } else {
                                "Failed to add source: ${err.message ?: "Error"}"
                            },
                        )
                    }
                }
        }
    }

    fun addXtreamSource(name: String, serverUrl: String, username: String, password: String) {
        viewModelScope.launch {
            val isFa = prefs.current.language == AppLanguage.FA
            repo.addXtreamSource(name, serverUrl, username, password)
                .onSuccess { source ->
                    val updated = repo.getCustomSources()
                    _state.update {
                        it.copy(
                            customSources = updated,
                            bannerMessage = if (isFa) "حساب Xtream «${source.name}» اضافه شد" else "Added Xtream account '${source.name}'",
                        )
                    }
                    selectPack(source.packId, forceSync = true)
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(bannerMessage = if (isFa) "افزودن Xtream ناموفق بود: ${error.message ?: "خطا"}" else "Could not add Xtream source: ${error.message ?: "Error"}")
                    }
                }
        }
    }

    fun addStalkerSource(name: String, serverUrl: String, macAddress: String) {
        viewModelScope.launch {
            val isFa = prefs.current.language == AppLanguage.FA
            repo.addStalkerSource(name, serverUrl, macAddress)
                .onSuccess { source ->
                    val updated = repo.getCustomSources()
                    _state.update {
                        it.copy(
                            customSources = updated,
                            bannerMessage = if (isFa) "پورتال «${source.name}» اضافه شد" else "Added Stalker portal '${source.name}'",
                        )
                    }
                    selectPack(source.packId, forceSync = true)
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(bannerMessage = if (isFa) "افزودن Stalker ناموفق بود: ${error.message ?: "خطا"}" else "Could not add Stalker portal: ${error.message ?: "Error"}")
                    }
                }
        }
    }

    fun prepareProviderPlayback(
        channel: Channel,
        queue: List<Channel>,
        onResult: (Result<Pair<Channel, List<Channel>>>) -> Unit,
    ) {
        viewModelScope.launch {
            onResult(runCatching { repo.prepareProviderPlayback(channel, queue) })
        }
    }

    fun loadXtreamSeriesEpisodes(
        sourceId: String,
        seriesId: String,
        onResult: (Result<List<XtreamEpisode>>) -> Unit,
    ) {
        viewModelScope.launch {
            onResult(runCatching { repo.loadXtreamSeriesEpisodes(sourceId, seriesId) })
        }
    }

    fun importCustomLocalSource(name: String, m3uContent: String, xmltvUrl: String = "") {
        viewModelScope.launch {
            val isFa = prefs.current.language == AppLanguage.FA
            repo.importCustomLocalSource(name, m3uContent, xmltvUrl)
                .onSuccess { src ->
                    val updated = repo.getCustomSources()
                    _state.update {
                        it.copy(
                            customSources = updated,
                            bannerMessage = if (isFa) {
                                "فایل «${src.name}» با ${src.channelCount} شبکه وارد شد"
                            } else {
                                "Imported '${src.name}' (${src.channelCount} channels)"
                            },
                        )
                    }
                    selectPack(src.packId, forceSync = src.xmltvUrl.isNotBlank())
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            bannerMessage = if (isFa) {
                                "واردسازی M3U ناموفق: ${err.message ?: "خطا"}"
                            } else {
                                "M3U import failed: ${err.message ?: "Error"}"
                            },
                        )
                    }
                }
        }
    }

    fun renameCustomSource(sourceId: String, newName: String, xmltvUrl: String? = null) {
        viewModelScope.launch {
            val isFa = prefs.current.language == AppLanguage.FA
            repo.renameCustomSource(sourceId, newName, xmltvUrl)
                .onSuccess { src ->
                    val updated = repo.getCustomSources()
                    _state.update { st ->
                        st.copy(
                            customSources = updated,
                            activePack = if (st.activePack.id == src.packId) src.toPlaylistPack() else st.activePack,
                            bannerMessage = if (isFa) {
                                "نام منبع به «${src.name}» تغییر یافت"
                            } else {
                                "Renamed source to '${src.name}'"
                            },
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            bannerMessage = if (isFa) {
                                "تغییر نام ناموفق بود: ${err.message.orEmpty()}"
                            } else {
                                "Failed to rename source: ${err.message.orEmpty()}"
                            },
                        )
                    }
                }
        }
    }

    fun deleteCustomSource(sourceId: String) {
        viewModelScope.launch {
            val wasActive = prefs.current.activePackId == "${CustomSourceStore.PACK_PREFIX}$sourceId"
            repo.deleteCustomSource(sourceId)
            val updated = repo.getCustomSources()
            _state.update { it.copy(customSources = updated) }
            if (wasActive) {
                selectPack("full", forceSync = false)
            }
        }
    }

    fun addKeywordAlert(keyword: String, autoRemind: Boolean = true) {
        val clean = keyword.trim().take(64)
        if (clean.length < 2) return
        viewModelScope.launch {
            val alert = KeywordAlert(
                id = "kw_${UUID.randomUUID().toString().take(8)}",
                keyword = clean,
                autoRemind = autoRemind,
                enabled = true,
                createdAt = System.currentTimeMillis(),
            )
            repo.saveKeywordAlert(alert)
            refreshKeywordAlerts()
        }
    }

    fun toggleKeywordAlert(id: String) {
        viewModelScope.launch {
            val cur = _state.value.keywordAlerts.firstOrNull { it.id == id } ?: return@launch
            repo.saveKeywordAlert(cur.copy(enabled = !cur.enabled))
            refreshKeywordAlerts()
        }
    }

    fun deleteKeywordAlert(id: String) {
        viewModelScope.launch {
            repo.deleteKeywordAlert(id)
            refreshKeywordAlerts()
        }
    }

    fun refreshKeywordAlerts() {
        viewModelScope.launch {
            val st = _state.value
            val alerts = repo.getKeywordAlerts()
            val matches = if (alerts.any { it.enabled }) {
                repo.findUpcomingKeywordMatches(
                    epgPath = st.activePack.epgPath,
                    channels = st.allChannels,
                    offsetMinutes = st.settings.epgOffsetMinutes,
                )
            } else emptyList()
            _state.update { it.copy(keywordAlerts = alerts, keywordMatches = matches) }
        }
    }

    fun runNetworkDiagnostics() {
        if (_state.value.diagnosticsRunning) return
        viewModelScope.launch {
            _state.update { it.copy(diagnosticsRunning = true) }
            val report = NetworkDiagnostics.run(app, app.okHttpClient)
            val qos = repo.getTopHostQos()
            _state.update {
                it.copy(
                    diagnosticReport = report,
                    hostQos = qos,
                    logoMirrorCount = LogoUrlHelper.mirrorCount(),
                    diagnosticsRunning = false,
                )
            }
        }
    }

    fun clearHostQos() {
        viewModelScope.launch {
            repo.clearHostQos()
            _state.update { it.copy(hostQos = emptyList()) }
        }
    }

    fun createProfile(name: String, colorHex: Long, isKids: Boolean, defaultPackId: String) {
        val clean = name.trim().take(36)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val p = UserProfile(
                id = "prof_${UUID.randomUUID().toString().take(8)}",
                name = clean,
                colorHex = colorHex,
                isKids = isKids,
                defaultPackId = defaultPackId.ifBlank { "full" },
                createdAt = System.currentTimeMillis(),
            )
            repo.saveUserProfile(p)
            val list = repo.getUserProfiles(prefs.current.language == AppLanguage.FA)
            _state.update { it.copy(profiles = list) }
        }
    }

    fun deleteProfile(profileId: String) {
        if (profileId == UserProfile.DEFAULT_ID || profileId == prefs.current.activeProfileId) return
        viewModelScope.launch {
            repo.deleteUserProfile(profileId)
            val list = repo.getUserProfiles(prefs.current.language == AppLanguage.FA)
            _state.update { it.copy(profiles = list) }
        }
    }

    fun switchProfile(profile: UserProfile) {
        val fromId = prefs.current.activeProfileId
        if (fromId == profile.id) return
        viewModelScope.launch {
            repo.switchUserProfile(fromId, profile.id)
            prefs.update {
                it.copy(
                    activeProfileId = profile.id,
                    kidsMode = profile.isKids,
                )
            }
            if (profile.defaultPackId != prefs.current.activePackId) {
                selectPack(profile.defaultPackId)
            }
            val favs = repo.getFavorites()
            val pinned = repo.getPinnedKeys()
            val isFa = prefs.current.language == AppLanguage.FA
            _state.update {
                it.copy(
                    favorites = favs,
                    pinnedKeys = pinned,
                    parentalUnlocked = if (profile.isKids) false else it.parentalUnlocked,
                    bannerMessage = if (isFa) "پروفایل «${profile.name}» فعال شد" else "Switched to profile '${profile.name}'",
                )
            }
            recomputeFiltered()
            PinnedChannelsWidgetProvider.requestUpdate(app)
            TvHomeChannelPublisher.publishAsync(app)
        }
    }

    fun saveWebDavSettings(url: String, user: String, pass: String) {
        if (!prefs.updateSecure {
                it.copy(webdavUrl = url.trim(), webdavUser = user.trim(), webdavPass = pass)
            }
        ) {
            val isFa = prefs.current.language == AppLanguage.FA
            _state.update {
                it.copy(
                    bannerMessage = if (isFa) "ذخیرهٔ امن اطلاعات WebDAV ناموفق بود" else "Could not securely save WebDAV settings",
                )
            }
        }
    }

    fun clearWebDavSettings() {
        if (!prefs.updateSecure {
                it.copy(webdavUrl = "", webdavUser = "", webdavPass = "", webdavLastSyncMs = 0L)
            }
        ) {
            val isFa = prefs.current.language == AppLanguage.FA
            _state.update {
                it.copy(
                    bannerMessage = if (isFa) "حذف امن اطلاعات WebDAV ناموفق بود" else "Could not securely remove WebDAV credentials",
                )
            }
        }
    }

    fun uploadBackupToWebDav(url: String, user: String, pass: String, backupPassphrase: String) {
        viewModelScope.launch {
            _state.update { it.copy(webdavBusy = true) }
            val isFa = prefs.current.language == AppLanguage.FA
            val json = runCatching { repo.exportFavoritesJson(backupPassphrase) }.getOrElse {
                _state.update {
                    it.copy(
                        webdavBusy = false,
                        bannerMessage = if (isFa) "آماده‌سازی بکاپ ناموفق بود؛ حجم یا اطلاعات را بررسی کنید." else "Could not prepare backup; check its size and data.",
                    )
                }
                return@launch
            }
            app.webDavSync.uploadBackup(url, user, pass, json)
                .onSuccess {
                    prefs.update { it.copy(webdavLastSyncMs = System.currentTimeMillis()) }
                    _state.update {
                        it.copy(
                            webdavBusy = false,
                            bannerMessage = if (isFa) "پشتیبان با موفقیت در WebDAV آپلود شد" else "Backup uploaded to WebDAV",
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            webdavBusy = false,
                            bannerMessage = if (isFa) "خطای آپلود WebDAV: ${err.message}" else "WebDAV upload failed: ${err.message}",
                        )
                    }
                }
        }
    }

    fun downloadBackupFromWebDav(url: String, user: String, pass: String, backupPassphrase: String = "") {
        viewModelScope.launch {
            _state.update { it.copy(webdavBusy = true) }
            val isFa = prefs.current.language == AppLanguage.FA
            app.webDavSync.downloadBackup(url, user, pass)
                .onSuccess { json ->
                    runCatching { repo.importFavoritesJson(json, backupPassphrase.takeIf { it.isNotEmpty() }) }
                        .onSuccess { count ->
                            prefs.update { it.copy(webdavLastSyncMs = System.currentTimeMillis()) }
                            refreshUserData()
                            refreshKeywordAlerts()
                            PinnedChannelsWidgetProvider.requestUpdate(app)
                            _state.update {
                                it.copy(
                                    webdavBusy = false,
                                    bannerMessage = if (isFa) "بکاپ WebDAV بازیابی شد ($count علاقه‌مندی)" else "Restored from WebDAV ($count favorites)",
                                )
                            }
                        }
                        .onFailure {
                            _state.update {
                                it.copy(
                                    webdavBusy = false,
                                    bannerMessage = if (isFa) "فایل بکاپ WebDAV نامعتبر است" else "Invalid WebDAV backup JSON",
                                )
                            }
                        }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            webdavBusy = false,
                            bannerMessage = if (isFa) "خطای دریافت WebDAV: ${err.message}" else "WebDAV download failed: ${err.message}",
                        )
                    }
                }
        }
    }

    fun syncAndroidTvChannels() {
        viewModelScope.launch {
            val isFa = prefs.current.language == AppLanguage.FA
            val homeCount = runCatching { TvHomeChannelPublisher.publishHomePreviewRow(app) }.getOrDefault(0)
            val tifCount = runCatching { TvHomeChannelPublisher.syncLiveChannelsTif(app) }.getOrDefault(0)
            _state.update {
                it.copy(
                    bannerMessage = if (isFa) {
                        "همگام‌سازی Android TV انجام شد (خانه: $homeCount · Live Channels: $tifCount)"
                    } else {
                        "Android TV synced (Home row: $homeCount · Live Channels: $tifCount)"
                    },
                )
            }
        }
    }

    fun clearEpgCacheAndResync() {
        viewModelScope.launch {
            repo.clearEpgCache()
            syncActivePack(forcePlaylist = false, forceEpg = true)
        }
    }

    fun clearBanner() {
        _state.update { it.copy(bannerMessage = null) }
        repo.clearSyncError()
    }

    // Settings updates
    fun setLanguage(lang: AppLanguage) = prefs.update { it.copy(language = lang) }
    fun setAccent(accent: AccentPreset) = prefs.update { it.copy(accent = accent) }
    fun setViewMode(mode: ViewMode) = prefs.update { it.copy(viewMode = mode) }
    fun setSort(sort: ChannelSort) = prefs.update { it.copy(sort = sort) }
    fun setAutoFailover(enabled: Boolean) = prefs.update { it.copy(autoFailover = enabled) }
    fun setFfmpegMode(mode: FfmpegMode) = prefs.update { it.copy(ffmpegMode = mode) }
    fun setBufferPreset(preset: BufferPreset) = prefs.update { it.copy(bufferPreset = preset) }
    fun setDefaultAspect(aspect: AspectMode) = prefs.update { it.copy(defaultAspect = aspect) }
    fun setBackgroundAudio(enabled: Boolean) = prefs.update { it.copy(backgroundAudio = enabled) }
    fun setShowChannelNumbers(enabled: Boolean) = prefs.update { it.copy(showChannelNumbers = enabled) }
    fun setShowCodecHud(enabled: Boolean) = prefs.update { it.copy(showCodecHud = enabled) }

    fun setAutoRefreshHours(hours: Int) {
        prefs.update { it.copy(autoRefreshHours = hours) }
        SyncWorker.schedule(app, hours, unmeteredOnly = prefs.current.mobileDataSaver)
    }

    fun setEpgOffsetMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(-180, 180)
        prefs.update { it.copy(epgOffsetMinutes = clamped) }
        viewModelScope.launch {
            val pack = _state.value.activePack
            val nn = repo.loadNowNext(pack.epgPath, clamped)
            if (_state.value.activePack.id != pack.id || prefs.current.epgOffsetMinutes != clamped) return@launch
            PlaybackSession.updateNowNext(nn)
            _state.update { it.copy(nowNext = nn) }
            refreshEpgGrid()
        }
    }

    fun toggleHiddenGroup(group: String) {
        prefs.update { s ->
            val next = if (group in s.hiddenGroups) s.hiddenGroups - group else s.hiddenGroups + group
            s.copy(hiddenGroups = next)
        }
        if (_state.value.selectedGroup in prefs.current.hiddenGroups) {
            _state.update { it.copy(selectedGroup = null) }
        }
        refreshEpgGrid()
    }

    fun resetHiddenGroups() {
        prefs.update { it.copy(hiddenGroups = emptySet()) }
        refreshEpgGrid()
    }

    private fun recomputeFiltered(debounceMs: Long = 0L) {
        filterJob?.cancel()
        filterJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            val st = _state.value
            val computed = withContext(Dispatchers.Default) {
                val context = coroutineContext
                catalogFilter.compute(st) { context.ensureActive() }
            }

            _state.update {
                it.copy(
                    filteredChannels = computed.first,
                    groups = computed.second,
                    allGroupNames = computed.third.first,
                    availableCountries = computed.third.second,
                )
            }
        }
    }
}
