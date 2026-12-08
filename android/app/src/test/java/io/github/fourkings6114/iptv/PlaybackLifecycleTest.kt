package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.ui.player.PlaybackLifecyclePolicy
import io.github.fourkings6114.iptv.ui.player.PlaybackSession
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.StreamSource
import org.junit.Assert.*
import org.junit.Test

class PlaybackLifecycleTest {
    @Test fun stopDecisionMatrixPreservesHandoffAndManualPause() {
        val flags = listOf(false, true)
        for (finishing in flags) for (rotation in flags) for (floating in flags)
            for (background in flags) for (wanted in flags) {
                val result = PlaybackLifecyclePolicy.onStop(finishing, rotation, floating, background, wanted)
                if (floating || rotation) assertFalse(result.clearSession)
                if (finishing && !rotation && !floating) assertTrue(result.clearSession)
                if (!wanted || finishing || floating || rotation) assertFalse(result.resumeOnStart)
                if (!rotation && (finishing || !background)) assertTrue(result.pause)
                if (rotation || (!finishing && background)) assertFalse(result.pause)
            }
    }

    @Test fun queuedRecoveryCannotReviveStoppedDestroyedOrTransferredPlayer() {
        val flags = listOf(false, true)
        for (started in flags) for (background in flags) for (finishing in flags)
            for (destroyed in flags) for (floating in flags) {
                assertEquals((started || background) && !finishing && !destroyed && !floating,
                    PlaybackLifecyclePolicy.canRecover(started, background, finishing, destroyed, floating))
            }
    }

    @Test fun closeClearsRealChannelButPausePreservesResumeTarget() {
        val channel = Channel("test", "full", 1, "Test", "Test", "Test", "test", "test", "test",
            "", "", "en", "", listOf(StreamSource("https://example.com/live.m3u8", "Main")))
        try {
            PlaybackSession.open("full", "guide.xml", listOf(channel), channel, emptyMap())
            PlaybackSession.setPlaying(false)
            assertEquals(channel, PlaybackSession.state.value.currentChannel)
            PlaybackSession.clear()
            assertNull(PlaybackSession.state.value.currentChannel)
            assertFalse(PlaybackSession.state.value.isPlaying)
        } finally {
            PlaybackSession.clear()
        }
    }
}
