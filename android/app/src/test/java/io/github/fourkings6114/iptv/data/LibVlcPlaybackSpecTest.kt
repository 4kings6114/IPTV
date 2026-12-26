package io.github.fourkings6114.iptv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibVlcPlaybackSpecTest {
    @Test
    fun mediaOptionsKeepOnlyUserAgentAndBoundTheCache() {
        val source = StreamSource(
            url = "https://stream.example/live.m3u8",
            label = "Main",
            userAgent = "SafePlayer/1.0",
            referer = "https://portal.example/watch",
            origin = "https://portal.example",
        )

        val spec = LibVlcPlaybackSpec.from(source, "News", networkCachingMs = 99_000)!!

        assertEquals(15_000, spec.networkCachingMs)
        assertEquals("SafePlayer/1.0", spec.userAgent)
        assertEquals(
            listOf(
                ":network-caching=15000",
                ":live-caching=15000",
                ":http-user-agent=SafePlayer/1.0",
            ),
            spec.mediaOptions(),
        )
        assertTrue(spec.mediaOptions().none { option ->
            option.contains("secret-cookie") ||
                option.contains("secret-token") ||
                option.contains("portal.example") ||
                option.contains("Cookie", ignoreCase = true) ||
                option.contains("Authorization", ignoreCase = true) ||
                option.contains("Referer", ignoreCase = true) ||
                option.contains("Origin", ignoreCase = true)
        })
        assertFalse(spec.toString().contains("stream.example"))
        assertFalse(spec.toString().contains("SafePlayer"))
    }

    @Test
    fun customUserAgentWithControlCharactersIsDropped() {
        val source = StreamSource(
            url = "https://stream.example/live.m3u8",
            label = "Main",
            userAgent = "Bad\r\n:network-caching=1",
        )

        val spec = LibVlcPlaybackSpec.from(source, "News")!!

        assertEquals(StreamUrlHelper.UA_DESKTOP_CHROME, spec.userAgent)
        assertEquals(
            listOf(
                ":network-caching=1500",
                ":live-caching=1500",
                ":http-user-agent=${StreamUrlHelper.UA_DESKTOP_CHROME}",
            ),
            spec.mediaOptions(),
        )
    }

    @Test
    fun supportsKnownExternalProtocolsAndRejectsUnsafeLinks() {
        assertTrue(
            LibVlcPlaybackSpec.from(
                StreamSource("rtsp://camera.example/live", "Camera"),
                "Camera",
            ) != null,
        )
        assertTrue(
            LibVlcPlaybackSpec.from(
                StreamSource("rtmp://stream.example/live", "RTMP"),
                "RTMP",
            ) != null,
        )
        assertNull(
            LibVlcPlaybackSpec.from(
                StreamSource("file:///private/video.mp4", "Local file"),
                "Local file",
            ),
        )
        assertNull(
            LibVlcPlaybackSpec.from(
                StreamSource("https://user:password@stream.example/live.m3u8", "Inline auth"),
                "Inline auth",
            ),
        )
        assertNull(
            LibVlcPlaybackSpec.from(
                StreamSource("https://stream.example/live\n#oops", "Bad link"),
                "Bad link",
            ),
        )
    }

    @Test
    fun automaticFallbackRequiresInstalledLibraryAndUnusedAttempt() {
        val spec = LibVlcPlaybackSpec.from(
            StreamSource("https://stream.example/live.m3u8", "Main"),
            "News",
        )

        assertTrue(LibVlcAutoFallbackPolicy.shouldAttempt(true, false, spec))
        assertFalse(LibVlcAutoFallbackPolicy.shouldAttempt(false, false, spec))
        assertFalse(LibVlcAutoFallbackPolicy.shouldAttempt(true, true, spec))
        assertFalse(LibVlcAutoFallbackPolicy.shouldAttempt(true, false, null))
    }

    @Test
    fun appBufferPresetsMapToReasonableVlcNetworkCaches() {
        assertEquals(600, LibVlcPlaybackSpec.cachingFor(BufferPreset.LOW_LATENCY))
        assertEquals(1_500, LibVlcPlaybackSpec.cachingFor(BufferPreset.BALANCED))
        assertEquals(3_000, LibVlcPlaybackSpec.cachingFor(BufferPreset.HIGH_STABILITY))
        assertEquals(6_000, LibVlcPlaybackSpec.cachingFor(BufferPreset.ULTRA_STABLE))
        assertEquals(4_500, LibVlcPlaybackSpec.cachingFor(BufferPreset.WEAK_NETWORK))
    }

    @Test
    fun deinterlaceInitOptionsAreOptInOnly() {
        val source = StreamSource("https://stream.example/live.m3u8", "Main")
        val off = LibVlcPlaybackSpec.from(source, "News")!!
        assertTrue(off.libVlcOptions().isEmpty())
        assertFalse(off.deinterlace)
        val on = LibVlcPlaybackSpec.from(source, "News", deinterlace = true)!!
        assertEquals(listOf("--deinterlace=1", "--deinterlace-mode=yadif"), on.libVlcOptions())
        // Per-media options stay untouched: libvlc 3.x ignores deinterlace there.
        assertTrue(on.mediaOptions().none { it.contains("deinterlace") })
    }
}
