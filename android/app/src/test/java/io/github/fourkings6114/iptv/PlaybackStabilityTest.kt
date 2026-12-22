package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.BoundedTextReader
import io.github.fourkings6114.iptv.data.PlaybackProtocolSupport
import io.github.fourkings6114.iptv.ui.player.PlaybackRecoveryPolicy
import io.github.fourkings6114.iptv.ui.player.PlaybackSession
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class PlaybackStabilityTest {
    @Test fun boundedTextHandlesExactLimitAndUtf8() {
        val bytes = "سلام".toByteArray(Charsets.UTF_8)
        assertEquals("سلام", BoundedTextReader.read(ByteArrayInputStream(bytes), bytes.size))
        assertEquals("", BoundedTextReader.read(ByteArrayInputStream(byteArrayOf()), 1))
    }

    @Test(expected = IOException::class) fun oversizedTextIsRejected() {
        BoundedTextReader.read(ByteArrayInputStream(ByteArray(8193)), 8192)
    }

    @Test fun reconnectOnlyForTransientNetworkErrors() {
        assertTrue(PlaybackRecoveryPolicy.shouldReconnect(2001, null, false))
        assertTrue(PlaybackRecoveryPolicy.shouldReconnect(2002, null, false))
        for (status in listOf(408, 429, 500, 503)) {
            assertTrue(PlaybackRecoveryPolicy.shouldReconnect(2004, status, false))
        }
        for (status in listOf(400, 401, 403, 404, 410, 451)) {
            assertFalse(PlaybackRecoveryPolicy.shouldReconnect(2004, status, false))
        }
        for (code in listOf(2003, 2005, 3001, 4001, 4005, 6001)) {
            assertFalse(PlaybackRecoveryPolicy.shouldReconnect(code, null, false))
            assertFalse(PlaybackRecoveryPolicy.shouldReconnect(code, 503, false))
        }
        assertFalse(PlaybackRecoveryPolicy.shouldReconnect(2001, null, true))
    }

    @Test fun internalPlayerRejectsSchemesWithoutConfiguredMediaSources() {
        for (url in listOf("http://example.org/live.m3u8", "https://example.org/live.m3u8", "rtsp://example.org/stream")) {
            assertNull(PlaybackProtocolSupport.unsupportedInternalScheme(url))
        }
        assertEquals("rtmp", PlaybackProtocolSupport.unsupportedInternalScheme("rtmp://example.org/live"))
        assertEquals("udp", PlaybackProtocolSupport.unsupportedInternalScheme("udp://239.0.0.1:1234"))
        assertEquals("unknown", PlaybackProtocolSupport.unsupportedInternalScheme("not-a-url"))
    }

    @Test fun explicitCloseIsIdempotentAndCannotLeavePlayingFlag() {
        PlaybackSession.setPlaying(true)
        PlaybackSession.clear()
        PlaybackSession.clear()
        assertFalse(PlaybackSession.state.value.isPlaying)
        assertNull(PlaybackSession.state.value.currentChannel)
        assertEquals(-1, PlaybackSession.state.value.currentIndex)
    }
}
