package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.PackCategory
import io.github.fourkings6114.iptv.data.RepoCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EastAsiaPackTest {
    @Test fun eastAsiaPackIsRegisteredWithRegionalCategoryAndDedicatedEpg() {
        val pack = RepoCatalog.byId("eastasia")
        assertEquals("eastasia", pack.id)
        assertEquals("eastasia/playlist.m3u", pack.path)
        assertEquals("eastasia/playlist-alternatives.m3u", pack.alternativesPath)
        assertEquals("eastasia/playlist-backup.m3u", pack.backupPath)
        assertEquals(RepoCatalog.EASTASIA_EPG_PATH, pack.epgPath)
        assertEquals("eastasia/guide.xml.gz", pack.epgPath)
        assertEquals(PackCategory.REGIONAL, pack.category)
        assertTrue(pack.titleFa.contains("شرق آسیا"))
    }

    @Test fun indianPackEpgPathMatchesThePublishedPagesLayout() {
        // Pages stages the regional guides as indian/guide.xml.gz and
        // eastasia/guide.xml.gz; the old epg/indian-guide.xml.gz path 404ed.
        assertEquals("indian/guide.xml.gz", RepoCatalog.INDIAN_EPG_PATH)
        assertEquals(
            RepoCatalog.INDIAN_EPG_PATH,
            RepoCatalog.byId("indian").epgPath,
        )
    }

    @Test fun candidateUrlsResolveEastAsiaPlaylistAgainstPagesAndRaw() {
        val urls = RepoCatalog.candidateUrls("eastasia/playlist.m3u")
        assertTrue(urls.any { it.endsWith("eastasia/playlist.m3u") && it.contains("github.io") })
    }
}
