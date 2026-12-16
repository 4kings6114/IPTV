package io.github.fourkings6114.windows

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class M3uParserTest {
    @Test
    fun parsesVlcAndKodiPlaybackHeadersPerChannel() {
        val channels = parseM3u(
            """
            #EXTM3U
            #EXTINF:-1,First channel
            #EXTVLCOPT:http-user-agent=TestPlayer/1.0
            #EXTVLCOPT:http-referrer=https://ref.example/live
            #EXTVLCOPT:http-origin=https://origin.example
            https://cdn.example/first.m3u8
            #EXTINF:-1,Second channel
            #KODIPROP:inputstream.adaptive.stream_headers=User-Agent=KodiPlayer%2F1.0&Referer=https%3A%2F%2Fkodi.example%2F
            https://cdn.example/second.m3u8
            #EXTINF:-1,Third channel
            https://cdn.example/third.m3u8|User-Agent=PipePlayer%2F1.0&Referer=https%3A%2F%2Fpipe.example%2F
            """.trimIndent(),
        )

        assertEquals(3, channels.size)
        assertEquals("TestPlayer/1.0", channels[0].userAgent)
        assertEquals("https://ref.example/live", channels[0].referer)
        assertEquals("https://origin.example", channels[0].origin)
        assertEquals("KodiPlayer/1.0", channels[1].userAgent)
        assertEquals("https://kodi.example/", channels[1].referer)
        assertEquals("PipePlayer/1.0", channels[2].userAgent)
        assertEquals("https://pipe.example/", channels[2].referer)
    }

    @Test
    fun retriesCycleThroughKnownBrowserAndPlayerUserAgents() {
        val chrome = playbackUserAgent("", 0)
        assertEquals("Mozilla/5.0 (Windows NT 10.0; Win64; x64) 4KingsTV/0.2.3", chrome)
        assertTrue(playbackUserAgent("", 1).contains("Chrome/"))
        assertEquals("VLC/3.0.21 LibVLC/3.0.21", playbackUserAgent("", 2))
        assertTrue(playbackUserAgent("", 3).contains("Android"))
        assertEquals("CustomPlayer/1", playbackUserAgent("CustomPlayer/1", 3))
    }
}
