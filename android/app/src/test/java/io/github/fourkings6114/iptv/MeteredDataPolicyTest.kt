package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.MaxStreamQuality
import io.github.fourkings6114.iptv.data.MeteredDataPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeteredDataPolicyTest {
    @Test
    fun mobileSaverCapsOnlyMeteredStreamsAndNeverRaisesUserQuality() {
        assertEquals(
            MaxStreamQuality.P480,
            MeteredDataPolicy.effectiveQualityCap(MaxStreamQuality.AUTO, enabled = true, isMetered = true),
        )
        assertEquals(
            MaxStreamQuality.P480,
            MeteredDataPolicy.effectiveQualityCap(MaxStreamQuality.P1080, enabled = true, isMetered = true),
        )
        assertEquals(
            MaxStreamQuality.P360,
            MeteredDataPolicy.effectiveQualityCap(MaxStreamQuality.P360, enabled = true, isMetered = true),
        )
        assertEquals(
            MaxStreamQuality.P1080,
            MeteredDataPolicy.effectiveQualityCap(MaxStreamQuality.P1080, enabled = true, isMetered = false),
        )
        assertEquals(
            MaxStreamQuality.P1080,
            MeteredDataPolicy.effectiveQualityCap(MaxStreamQuality.P1080, enabled = false, isMetered = true),
        )
        assertTrue(MeteredDataPolicy.shouldRequireUnmeteredBackgroundSync(enabled = true))
        assertEquals(false, MeteredDataPolicy.shouldRequireUnmeteredBackgroundSync(enabled = false))
    }
}
