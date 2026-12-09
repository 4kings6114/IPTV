package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.ChannelSearch
import org.junit.Assert.*
import org.junit.Test

class PreparedChannelSearchTest {
    @Test fun recognitionLanguageIsIndependentOfUiLocale() {
        val previous = java.util.Locale.getDefault()
        try {
            for (locale in listOf(java.util.Locale("fa", "IR"), java.util.Locale.US)) {
                java.util.Locale.setDefault(locale)
                assertEquals("en-US", io.github.fourkings6114.iptv.data.VoiceSearchConfig.LANGUAGE)
            }
        } finally { java.util.Locale.setDefault(previous) }
    }

    @Test fun preparedMatchingPreservesAliasesAndTokens() {
        val prepared = ChannelSearch.prepare("شبکه ام تی وی")
        assertTrue(prepared.matches("MTV Live HD"))
        assertFalse(prepared.matches("Alborz TV"))
        assertTrue(ChannelSearch.prepare("Iran International").matches("Iran", "International"))
        assertTrue(ChannelSearch.prepare("بی بی سی").matches("BBC Persian"))
        assertTrue(ChannelSearch.prepare("۱۲").matches("12"))
        assertTrue(ChannelSearch.prepare("").matches("anything"))
    }

    @Test fun warmNormalizationPreservesResults() {
        val samples = listOf("ام تی وی", "ايران اينترنشنال", "MTV Live", "۱۲", "Music - Rock")
        val expected = samples.map { ChannelSearch.normalize(it) }
        repeat(20) { assertEquals(expected, samples.map { ChannelSearch.normalize(it) }) }
        assertEquals("mtv", ChannelSearch.query("شبکه ام تی وی"))
        assertEquals("iran international", ChannelSearch.query("ایران اینترنشنال"))
    }
}
