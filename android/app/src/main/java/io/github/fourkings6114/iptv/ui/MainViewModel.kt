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
import io.github.fourkings6114.iptv.data.ChannelSort
import io.github.fourkings6114.iptv.data.EpgProgramme
import io.github.fourkings6114.iptv.data.FavoriteFolder
import io.github.fourkings6114.iptv.data.FfmpegMode
import io.github.fourkings6114.iptv.data.HistoryEntry
import io.github.fourkings6114.iptv.data.NowNext
import io.github.fourkings6114.iptv.data.PlaylistPack
import io.github.fourkings6114.iptv.data.ProgrammeReminder
import io.github.fourkings6114.iptv.data.RepoCatalog
import io.github.fourkings6114.iptv.data.SyncProgress
import io.github.fourkings6114.iptv.data.SyncWorker
import io.github.fourkings6114.iptv.data.UpdateDownloadState
import io.github.fourkings6114.iptv.data.UpdateInfo
import io.github.fourkings6114.iptv.data.UserSettings
import io.github.fourkings6114.iptv.data.ViewMode
import io.github.fourkings6114.iptv.reminder.ReminderScheduler
import io.github.fourkings6114.iptv.ui.player.PlaybackSession
import io.github.fourkings6114.iptv.update.ApkUpdater
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class GroupCount(val name: String, val count: Int)

data class MainUiState(
    val settings: UserSettings = UserSettings(),
    val activePack: PlaylistPack = RepoCatalog.packs.first(),
    val allChannels: List<Channel> = emptyList(),
    val filteredChannels: List<Channel> = emptyList(),
    val groups: List<GroupCount> = emptyList(),
    val allGroupNames: List<String> = emptyList(),
    val availableCountries: List<String> = emptyList(),
    val selectedGroup: String? = null,
    val selectedQuality: String? = null,
    val selectedCountry: String? = null,
    val onlyWithBackup: Boolean = false,
    val searchQuery: String = "",
    val nowNext: Map<String, NowNext> = emptyMap(),
    val nowMs: Long = System.currentTimeMillis(),
    val favorites: Set<String> = emptySet(),
    val folders: List<FavoriteFolder> = emptyList(),
    val folderChannelMap: Map<String, Set<String>> = emptyMap(),
    val pinnedKeys: List<String> = emptyList(),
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
    val bannerMessage: String? = null,
) {
    fun nowNextFor(channel: Channel): NowNext? {
        for (k in channel.epgLookupKeys()) {
            val hit = nowNext[k]
            if (hit != null) return hit
        }
        return null
    }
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
        )
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            prefs.settings.collect { next ->
                _state.update { it.copy(settings = next, activePack = RepoCatalog.byId(next.activePackId)) }
                recomputeFiltered()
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
            bootInitial()
        }
        // Keep live EPG progress bars and Now/Next fresh every 60 seconds.
        viewModelScope.launch {
            while (isActive) {
                delay(60_000L)
                val now = System.currentTimeMillis()
                val st = _state.value
                val refreshed = runCatching {
                    repo.loadNowNext(st.activePack.epgPath, st.settings.epgOffsetMinutes)
                }.getOrDefault(st.nowNext)
                PlaybackSession.updateNowNext(refreshed)
                _state.update { it.copy(nowMs = now, nowNext = refreshed) }
            }
        }
    }

    private suspend fun bootInitial() {
        val pack = RepoCatalog.byId(prefs.current.activePackId)
        val cached = repo.loadCachedChannels(pack.id)
        val favs = repo.getFavorites()
        val folders = repo.getFolders()
        val folderMap = repo.getFolderChannelMap()
        val pinned = repo.getPinnedKeys()
        val hist = repo.getHistory()
        val rems = repo.getReminders()
        val sum = repo.loadCachedSummary()
        val lastSync = repo.loadLastSyncMs(pack.id)
        val lastEpg = repo.loadLastEpgSyncMs(pack.epgPath)
        val nowNext = repo.loadNowNext(pack.epgPath, prefs.current.epgOffsetMinutes)
        PlaybackSession.updateNowNext(nowNext)

        _state.update {
            it.copy(
                activePack = pack,
                allChannels = cached,
                favorites = favs,
                folders = folders,
                folderChannelMap = folderMap,
                pinnedKeys = pinned,
                history = hist,
                reminders = rems,
                summary = sum,
                lastSyncMs = lastSync,
                lastEpgSyncMs = lastEpg,
                nowNext = nowNext,
                nowMs = System.currentTimeMillis(),
            )
        }
        recomputeFiltered()
        refreshEpgGrid()

        // Silently sync if empty or older than 2 hours.
        val stale = cached.isEmpty() || (System.currentTimeMillis() - lastSync) > 2L * 3_600_000L
        if (stale) {
            syncActivePack(forcePlaylist = cached.isEmpty(), forceEpg = lastEpg == 0L)
        }
    }

    fun selectPack(packId: String, forceSync: Boolean = false) {
        val pack = RepoCatalog.byId(packId)
        prefs.update { it.copy(activePackId = pack.id) }
        viewModelScope.launch {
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
            val res = repo.syncPack(pack, forceEpg = forceEpg, forcePlaylist = forcePlaylist)
            res.onSuccess { freshChannels ->
                val nowNext = repo.loadNowNext(pack.epgPath, prefs.current.epgOffsetMinutes)
                val sum = repo.loadCachedSummary()
                val lastSync = repo.loadLastSyncMs(pack.id)
                val lastEpg = repo.loadLastEpgSyncMs(pack.epgPath)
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
            val pinned = repo.getPinnedKeys()
            val hist = repo.getHistory()
            val rems = repo.getReminders()
            _state.update {
                it.copy(
                    favorites = favs,
                    folders = folders,
                    folderChannelMap = folderMap,
                    pinnedKeys = pinned,
                    history = hist,
                    reminders = rems,
                )
            }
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
            )
            repo.saveFolder(folder)
            _state.update {
                it.copy(
                    folders = repo.getFolders(),
                    folderChannelMap = repo.getFolderChannelMap(),
                )
            }
        }
    }

    fun deleteFolder(folderId: String) {
        viewModelScope.launch {
            repo.deleteFolder(folderId)
            _state.update {
                it.copy(
                    folders = repo.getFolders(),
                    folderChannelMap = repo.getFolderChannelMap(),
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
                )
            }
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
        }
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
        recomputeFiltered()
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
                onlyWithBackup = false,
                searchQuery = "",
            )
        }
        prefs.update { it.copy(onlyWithEpg = false) }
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
        refreshEpgGrid()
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

    fun refreshEpgGrid() {
        viewModelScope.launch {
            val st = _state.value
            val q = st.epgSearch.trim().lowercase()
            val hidden = st.settings.hiddenGroups
            val candidates = withContext(Dispatchers.Default) {
                st.allChannels.filter { ch ->
                    if (ch.group in hidden) return@filter false
                    if (st.epgGroup != null && ch.group != st.epgGroup) return@filter false
                    if (st.nowNextFor(ch) == null) return@filter false
                    if (q.isNotEmpty()) {
                        val liveTitle = st.nowNextFor(ch)?.now?.title?.lowercase().orEmpty()
                        val nextTitle = st.nowNextFor(ch)?.next?.title?.lowercase().orEmpty()
                        ch.cleanName.lowercase().contains(q) ||
                            ch.number?.toString() == q ||
                            liveTitle.contains(q) ||
                            nextTitle.contains(q)
                    } else {
                        true
                    }
                }.take(160) // Smooth 60fps virtualized 2D grid window per group/search.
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

    fun checkForUpdate() {
        viewModelScope.launch {
            _state.update { it.copy(updateChecking = true, updateError = null) }
            repo.checkForUpdate()
                .onSuccess { info ->
                    _state.update { it.copy(updateChecking = false, updateInfo = info) }
                }
                .onFailure { err ->
                    _state.update { it.copy(updateChecking = false, updateError = err.message ?: "Error") }
                }
        }
    }

    suspend fun exportFavoritesJson(): String = repo.exportFavoritesJson()

    fun importFavoritesJson(raw: String) {
        viewModelScope.launch {
            runCatching { repo.importFavoritesJson(raw) }
                .onSuccess { count ->
                    val favs = repo.getFavorites()
                    val folders = repo.getFolders()
                    val folderMap = repo.getFolderChannelMap()
                    val pinned = repo.getPinnedKeys()
                    val isFa = prefs.current.language == AppLanguage.FA
                    _state.update {
                        it.copy(
                            favorites = favs,
                            folders = folders,
                            folderChannelMap = folderMap,
                            pinnedKeys = pinned,
                            bannerMessage = if (isFa) "$count شبکه علاقه‌مندی بازیابی شد" else "Imported $count favorites",
                        )
                    }
                }
                .onFailure {
                    val isFa = prefs.current.language == AppLanguage.FA
                    _state.update {
                        it.copy(
                            bannerMessage = if (isFa) "فایل پشتیبان نامعتبر است" else "Invalid backup JSON file",
                        )
                    }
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
        SyncWorker.schedule(app, hours)
    }

    fun setEpgOffsetMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(-180, 180)
        prefs.update { it.copy(epgOffsetMinutes = clamped) }
        viewModelScope.launch {
            val pack = _state.value.activePack
            val nn = repo.loadNowNext(pack.epgPath, clamped)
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

    private fun recomputeFiltered() {
        viewModelScope.launch {
            val st = _state.value
            val computed = withContext(Dispatchers.Default) {
                val all = st.allChannels
                val hidden = st.settings.hiddenGroups
                val groupCountsAll = LinkedHashMap<String, Int>()
                val countries = LinkedHashSet<String>()
                for (ch in all) {
                    groupCountsAll[ch.group] = (groupCountsAll[ch.group] ?: 0) + 1
                    if (ch.country.isNotBlank()) countries.add(ch.country)
                }
                val visibleGroups = groupCountsAll.entries
                    .filter { it.key !in hidden }
                    .map { GroupCount(it.key, it.value) }

                val q = st.searchQuery.trim().lowercase()
                val watchCounts = if (st.settings.sort == ChannelSort.MOST_WATCHED) {
                    st.history.associate { it.channelKey to it.watchCount }
                } else {
                    emptyMap()
                }

                val filtered = all.filter { ch ->
                    if (ch.group in hidden) return@filter false
                    if (st.selectedGroup != null && ch.group != st.selectedGroup) return@filter false
                    if (st.selectedQuality != null && !ch.quality.equals(st.selectedQuality, ignoreCase = true)) {
                        return@filter false
                    }
                    if (st.selectedCountry != null && !ch.country.equals(st.selectedCountry, ignoreCase = true)) {
                        return@filter false
                    }
                    if (st.onlyWithBackup && !ch.hasBackup) return@filter false
                    if (st.settings.onlyWithEpg && st.nowNextFor(ch)?.now == null) return@filter false
                    if (q.isNotEmpty()) {
                        val nn = st.nowNextFor(ch)
                        ch.cleanName.lowercase().contains(q) ||
                            ch.name.lowercase().contains(q) ||
                            ch.group.lowercase().contains(q) ||
                            ch.country.equals(q, ignoreCase = true) ||
                            ch.number?.toString() == q ||
                            (nn?.now?.title?.lowercase()?.contains(q) == true)
                    } else {
                        true
                    }
                }

                val sorted = when (st.settings.sort) {
                    ChannelSort.DEFAULT -> filtered
                    ChannelSort.NUMBER -> filtered.sortedWith(compareBy<Channel> { it.number ?: Int.MAX_VALUE }.thenBy { it.sortOrder })
                    ChannelSort.NAME_ASC -> filtered.sortedBy { it.cleanName.lowercase() }
                    ChannelSort.MOST_WATCHED -> filtered.sortedWith(
                        compareByDescending<Channel> { watchCounts[it.key] ?: 0 }.thenBy { it.sortOrder }
                    )
                    ChannelSort.QUALITY -> filtered.sortedWith(
                        compareByDescending<Channel> { it.qualityRank }.thenBy { it.sortOrder }
                    )
                }

                Triple(sorted, visibleGroups, Pair(groupCountsAll.keys.toList(), countries.sorted()))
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
