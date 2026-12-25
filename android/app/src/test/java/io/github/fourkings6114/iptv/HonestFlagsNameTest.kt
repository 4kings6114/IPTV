package io.github.fourkings6114.iptv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mirrors the honest-flag name markers rendered in ChannelListRow. */
class HonestFlagsNameTest {
    private val geo = Regex("\\[\\s*geo[- ]?blocked\\s*\\]", RegexOption.IGNORE_CASE)
    private val not24 = Regex("\\[\\s*not\\s*24\\s*/?\\s*7\\s*\\]", RegexOption.IGNORE_CASE)

    @Test fun geoBlockedMarkerIsDetectedInChannelNames() {
        assertTrue(geo.containsMatchIn("Some Channel [Geo-blocked]"))
        assertTrue(geo.containsMatchIn("Other [geo blocked] (720p)"))
        assertFalse(geo.containsMatchIn("Normal Channel (1080p)"))
        assertFalse(geo.containsMatchIn("Georgian TV"))
    }

    @Test fun not24x7MarkerIsDetectedInChannelNames() {
        assertTrue(not24.containsMatchIn("Local TV [Not 24/7]"))
        assertTrue(not24.containsMatchIn("Local TV [not 24 / 7]"))
        assertFalse(not24.containsMatchIn("24/7 News"))
        assertFalse(not24.containsMatchIn("Normal Channel"))
    }
}
