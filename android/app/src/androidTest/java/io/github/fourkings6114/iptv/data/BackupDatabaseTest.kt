package io.github.fourkings6114.iptv.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real SQLite tests; must be run with connectedStandardDebugAndroidTest, not JVM stubs. */
@RunWith(AndroidJUnit4::class)
class BackupDatabaseTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun upgradingSupportedSchemasPreservesFavoritesAndMetadata() {
        for (version in 1..3) {
            val name = "migration-test-$version.db"
            context.deleteDatabase(name)
            val path = context.getDatabasePath(name)
            path.parentFile?.mkdirs()
            try {
                SQLiteDatabase.openOrCreateDatabase(path, null).use { legacy ->
                    LocalDatabaseSchema.createV1Tables(legacy)
                    if (version >= 2) LocalDatabaseSchema.createV2Tables(legacy)
                    if (version >= 3) LocalDatabaseSchema.createV3Tables(legacy)
                    legacy.execSQL("INSERT INTO favorites(channel_key,pinned_at) VALUES ('channel-a',1)")
                    legacy.execSQL("INSERT INTO sync_meta(meta_key,meta_value) VALUES ('fixture','preserved')")
                    legacy.version = version
                }
                LocalDatabase(context, name).use { migrated ->
                    assertEquals(setOf("channel-a"), migrated.getFavoriteKeys())
                    assertEquals("preserved", migrated.getMeta("fixture"))
                    assertEquals(4, migrated.readableDatabase.version)
                    assertNotNull(migrated.getFolders())
                    assertNotNull(migrated.getChannelOverridesMap())
                }
            } finally {
                context.deleteDatabase(name)
            }
        }
    }

    @Test fun failedRestoreRollsBackNestedMutationsAndBackupRoundTrips() {
        val name = "restore-test.db"
        context.deleteDatabase(name)
        try {
            LocalDatabase(context, name).use { db ->
                db.replaceFavorites(listOf("original"))
                try {
                    db.restoreTransaction {
                        db.replaceFavorites(listOf("replacement"))
                        throw IllegalArgumentException("Simulated failed restore")
                    }
                    fail("Restore should fail")
                } catch (_: IllegalArgumentException) { }
                assertEquals(setOf("original"), db.getFavoriteKeys())
                val backup = BackupJsonCodec.export(db, "test", UserSettings())
                db.replaceFavorites(emptyList())
                db.restoreTransaction { BackupJsonCodec.import(db, backup) }
                assertEquals(setOf("original"), db.getFavoriteKeys())
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
