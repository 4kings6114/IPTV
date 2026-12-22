package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.PredictiveBandwidthAdvisor
import io.github.fourkings6114.iptv.data.WeakNetLevel
import io.github.fourkings6114.iptv.data.WeakNetworkAdvisor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PredictiveBandwidthAdvisorTest {
    @Test fun sustainedLowHeadroomDowngradesBeforeAnyStall() {
        val predictor = PredictiveBandwidthAdvisor(confirmationSamples = 2)
        val first = predictor.observe(availableBps = 2_000_000L, selectedStreamBps = 4_000_000L, nowMs = 1_000L)
        val second = predictor.observe(availableBps = 1_900_000L, selectedStreamBps = 4_000_000L, nowMs = 2_000L)

        assertNull(first)
        assertEquals(WeakNetLevel.CONSERVATIVE, second)
        val advisor = WeakNetworkAdvisor()
        assertEquals(WeakNetLevel.CONSERVATIVE, advisor.applyPrediction(second!!, nowMs = 2_000L))
    }

    @Test fun oneNoisySampleIsIgnoredAndHealthyBandwidthClearsRisk() {
        val predictor = PredictiveBandwidthAdvisor(confirmationSamples = 2)
        assertNull(predictor.observe(3_000_000L, 5_000_000L, 1_000L))
        assertNull(predictor.observe(8_000_000L, 5_000_000L, 2_000L))
        assertNull(predictor.observe(3_000_000L, 5_000_000L, 3_000L))
        assertEquals(WeakNetLevel.CONSERVATIVE, predictor.observe(3_000_000L, 5_000_000L, 4_000L))
    }

    @Test fun severeLinkDropCanReactImmediatelyAndAdvisorNeverCountsItAsAStall() {
        val predictor = PredictiveBandwidthAdvisor()
        val predicted = predictor.observe(availableBps = 350_000L, selectedStreamBps = 2_000_000L, nowMs = 50_000L)
        val advisor = WeakNetworkAdvisor()

        assertEquals(WeakNetLevel.ULTRA_EMERGENCY, predicted)
        assertEquals(WeakNetLevel.ULTRA_EMERGENCY, advisor.applyPrediction(predicted!!, nowMs = 50_000L))
        // A later smooth interval can recover one step at a time, proving no stall was recorded.
        assertEquals(WeakNetLevel.SURVIVAL, advisor.evaluateSmooth(nowMs = 130_000L, estimatedBitrateBps = 700_000L))
    }
}
