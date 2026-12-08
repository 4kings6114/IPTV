package io.github.fourkings6114.iptv.ui.player

import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.NowNext
import io.github.fourkings6114.iptv.data.RepoCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-process handoff keeping the full zappable channel queue out of Intent Binder payloads
 * (avoiding TransactionTooLargeException on ~5,000-channel playlists).
 */
object PlaybackSession {
    data class Snapshot(
        val packId: String = "full",
        val epgPath: String = RepoCatalog.MAIN_EPG_PATH,
        val queue: List<Channel> = emptyList(),
        val currentIndex: Int = -1,
        val nowNext: Map<String, NowNext> = emptyMap(),
        val preferredMirrorIndex: Int = 0,
        val isPlaying: Boolean = false,
    ) {
        val currentChannel: Channel? get() = queue.getOrNull(currentIndex)
    }

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    fun open(
        packId: String,
        epgPath: String,
        queue: List<Channel>,
        channel: Channel,
        nowNext: Map<String, NowNext>,
        mirrorIndex: Int = 0,
    ) {
        val list = if (queue.any { it.key == channel.key }) queue else listOf(channel) + queue
        val idx = list.indexOfFirst { it.key == channel.key }.coerceAtLeast(0)
        _state.value = Snapshot(
            packId = packId,
            epgPath = epgPath,
            queue = list,
            currentIndex = idx,
            nowNext = nowNext,
            preferredMirrorIndex = mirrorIndex.coerceIn(0, (channel.sources.size - 1).coerceAtLeast(0)),
            isPlaying = true,
        )
    }

    fun selectIndex(index: Int, mirrorIndex: Int = 0): Channel? {
        val cur = _state.value
        if (cur.queue.isEmpty()) return null
        val wrapped = ((index % cur.queue.size) + cur.queue.size) % cur.queue.size
        val ch = cur.queue[wrapped]
        _state.value = cur.copy(
            currentIndex = wrapped,
            preferredMirrorIndex = mirrorIndex.coerceIn(0, (ch.sources.size - 1).coerceAtLeast(0)),
        )
        return ch
    }

    fun selectChannel(channel: Channel, mirrorIndex: Int = 0): Channel {
        val cur = _state.value
        val idx = cur.queue.indexOfFirst { it.key == channel.key }
        if (idx >= 0) {
            _state.value = cur.copy(
                currentIndex = idx,
                preferredMirrorIndex = mirrorIndex.coerceIn(0, (channel.sources.size - 1).coerceAtLeast(0)),
            )
        } else {
            val nextQueue = listOf(channel) + cur.queue
            _state.value = cur.copy(
                queue = nextQueue,
                currentIndex = 0,
                preferredMirrorIndex = mirrorIndex.coerceIn(0, (channel.sources.size - 1).coerceAtLeast(0)),
            )
        }
        return channel
    }

    fun updateNowNext(map: Map<String, NowNext>) {
        _state.value = _state.value.copy(nowNext = map)
    }

    fun setPlaying(playing: Boolean) {
        _state.value = _state.value.copy(isPlaying = playing)
    }

    /** Clears the active channel when the user explicitly closes playback so MiniPlayer disappears. */
    fun clear() {
        _state.value = _state.value.copy(
            currentIndex = -1,
            isPlaying = false,
        )
    }

    // In-memory parental PIN session unlock (clears when app exits or user taps Re-lock).
    private val _parentalUnlocked = MutableStateFlow(false)
    val parentalUnlocked: StateFlow<Boolean> = _parentalUnlocked.asStateFlow()

    fun setParentalUnlocked(unlocked: Boolean) {
        _parentalUnlocked.value = unlocked
    }
}
