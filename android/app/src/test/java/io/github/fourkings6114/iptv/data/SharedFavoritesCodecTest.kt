package io.github.fourkings6114.iptv.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM tests for the small cross-platform favorites file (Android <-> Windows). */
class SharedFavoritesCodecTest {
    @Test fun sharedFavoritesRoundTripKeepsOrderAndDeduplicates() {
        val json = BackupJsonCodec.buildSharedFavorites(
            listOf("id:bbcpersian.uk", "name:ir:pressa", "id:bbcpersian.uk", "  ", "id:irib1.ir"),
            appVersion = "0.6.1",
            platform = "android",
            exportedAtMs = 1735000000000L,
        )
        val obj = JSONObject(json)
        assertEquals("4kings-tv-favorites", obj.getString("format"))
        assertEquals(1, obj.getInt("schema"))
        assertEquals("android", obj.getString("platform"))
        assertEquals("4Kings TV", obj.getString("app"))
        assertEquals(1735000000000L, obj.getLong("exported_at_ms"))
        assertEquals(
            listOf("id:bbcpersian.uk", "name:ir:pressa", "id:irib1.ir"),
            BackupJsonCodec.parseSharedFavorites(json),
        )
    }

    @Test fun parserIgnoresOtherJsonAndRejectsUnsupportedSchema() {
        assertNull(BackupJsonCodec.parseSharedFavorites("not json at all"))
        assertNull(BackupJsonCodec.parseSharedFavorites("""{"schema":6,"app":"4Kings TV","favorites":["id:x"]}"""))
        assertNull(BackupJsonCodec.parseSharedFavorites("""{"format":"something-else","favorites":[]}"""))
        try {
            BackupJsonCodec.parseSharedFavorites("""{"format":"4kings-tv-favorites","schema":9,"favorites":[]}""")
            throw AssertionError("expected unsupported schema to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("schema"))
        }
    }

    @Test fun parserCleansAndCapsKeys() {
        val raw = JSONObject().apply {
            put("format", "4kings-tv-favorites")
            put("schema", 1)
            put("favorites", org.json.JSONArray(listOf(" id:a ", "", "x".repeat(300), "id:a", "id:b")))
        }.toString()
        assertEquals(listOf("id:a", "id:b"), BackupJsonCodec.parseSharedFavorites(raw))
    }

    @Test fun builderCapsAtFiveThousandKeys() {
        val keys = List(6000) { "id:chan$it" }
        val parsed = BackupJsonCodec.parseSharedFavorites(
            BackupJsonCodec.buildSharedFavorites(keys, "0.6.1", "android", 1L),
        )!!
        assertEquals(5000, parsed.size)
        assertEquals("id:chan0", parsed.first())
    }

    @Test fun builderOutputFitsInsideTheBackupSizeGuard() {
        val keys = List(5000) { "id:channel.number.$it.ir" }
        val json = BackupJsonCodec.buildSharedFavorites(keys, "0.6.1", "android", 1L)
        BackupJsonCodec.validateSize(json)
        assertTrue(json.length < BackupJsonCodec.MAX_BACKUP_BYTES)
    }
}
