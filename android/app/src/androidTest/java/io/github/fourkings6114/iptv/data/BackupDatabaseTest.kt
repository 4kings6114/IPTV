package io.github.fourkings6114.iptv.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real SQLite tests; must be run with connectedStandardDebugAndroidTest, not JVM stubs. */
@RunWith(AndroidJUnit4::class)
class BackupDatabaseTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun upgradingSupportedSchemasPreservesFavoritesAndMetadata() {
        for (version in 1..4) {
            val name = "migration-test-$version.db"
            context.deleteDatabase(name)
            val path = context.getDatabasePath(name)
            path.parentFile?.mkdirs()
            try {
                SQLiteDatabase.openOrCreateDatabase(path, null).use { legacy ->
                    LocalDatabaseSchema.createV1Tables(legacy)
                    if (version >= 2) LocalDatabaseSchema.createV2Tables(legacy)
                    if (version >= 3) LocalDatabaseSchema.createV3Tables(legacy)
                    if (version >= 4) LocalDatabaseSchema.createV4Tables(legacy)
                    legacy.execSQL("INSERT INTO favorites(channel_key,pinned_at) VALUES ('channel-a',1)")
                    legacy.execSQL("INSERT INTO sync_meta(meta_key,meta_value) VALUES ('fixture','preserved')")
                    legacy.version = version
                }
                LocalDatabase(context, name).use { migrated ->
                    assertEquals(setOf("channel-a"), migrated.getFavoriteKeys())
                    assertEquals("preserved", migrated.getMeta("fixture"))
                    assertEquals(7, migrated.readableDatabase.version)
                    assertTrue(hasColumn(migrated.readableDatabase, "favorite_folders", "is_locked"))
                    assertTrue(hasColumn(migrated.readableDatabase, "folder_channels", "sort_order"))
                    assertTrue(hasColumn(migrated.readableDatabase, "channels", "catchup_mode"))
                    assertTrue(hasColumn(migrated.readableDatabase, "channels", "catchup_source"))
                    assertTrue(hasColumn(migrated.readableDatabase, "channels", "catchup_days"))
                    assertTrue(hasColumn(migrated.readableDatabase, "channel_overrides", "prefer_lib_vlc"))
                    assertTrue(hasColumn(migrated.readableDatabase, "channel_overrides", "buffer_preset"))
                    assertTrue(
                        migrated.readableDatabase.rawQuery(
                            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='catchup_queue'",
                            null,
                        ).use { it.moveToFirst() }
                    )
                    assertNotNull(migrated.getFolders())
                    assertNotNull(migrated.getChannelOverridesMap())
                }
            } finally {
                context.deleteDatabase(name)
            }
        }
    }

    @Test fun versionTwoMigrationAddsOnlyMissingColumns() {
        val name = "legacy-v2-columns-test.db"
        context.deleteDatabase(name)
        val path = context.getDatabasePath(name)
        path.parentFile?.mkdirs()
        try {
            SQLiteDatabase.openOrCreateDatabase(path, null).use { legacy ->
                LocalDatabaseSchema.createV1Tables(legacy)
                legacy.execSQL(
                    """
                    CREATE TABLE favorite_folders (
                        id TEXT PRIMARY KEY,
                        name TEXT NOT NULL,
                        color_hex INTEGER NOT NULL,
                        sort_order INTEGER NOT NULL DEFAULT 0,
                        created_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                legacy.execSQL(
                    """
                    CREATE TABLE folder_channels (
                        folder_id TEXT NOT NULL,
                        channel_key TEXT NOT NULL,
                        added_at INTEGER NOT NULL,
                        PRIMARY KEY (folder_id, channel_key)
                    )
                    """.trimIndent()
                )
                legacy.execSQL(
                    """
                    CREATE TABLE pinned_channels (
                        channel_key TEXT PRIMARY KEY,
                        sort_order INTEGER NOT NULL DEFAULT 0,
                        pinned_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                legacy.version = 2
            }

            LocalDatabase(context, name).use { migrated ->
                val db = migrated.readableDatabase
                assertEquals(7, db.version)
                assertTrue(hasColumn(db, "favorite_folders", "is_locked"))
                assertTrue(hasColumn(db, "folder_channels", "sort_order"))
                assertTrue(hasColumn(db, "channels", "catchup_mode"))
                assertTrue(hasColumn(db, "channels", "catchup_source"))
                assertTrue(hasColumn(db, "channels", "catchup_days"))
                assertTrue(hasColumn(db, "channel_overrides", "prefer_lib_vlc"))
                assertTrue(hasColumn(db, "channel_overrides", "buffer_preset"))
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean =
        db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(nameIndex))
            }.contains(column)
        }

    @Test fun legacyBackupsRemainImportableButCredentialedSourcesAreFilteredOnNextExport() {
        val name = "legacy-backup-import-test.db"
        context.deleteDatabase(name)
        try {
            LocalDatabase(context, name).use { db ->
                val legacySource = JSONObject().apply {
                    put("id", "src_oldcred1")
                    put("name", "Legacy provider")
                    put("m3u_url", "https://iptv.example/get.php?username=legacy&password=secret&type=m3u_plus")
                    put("is_local", false)
                    put("enabled", true)
                }
                val legacyBackup = JSONObject().apply {
                    put("schema", 5)
                    put("favorites", org.json.JSONArray(listOf("channel-a")))
                    put("custom_sources", org.json.JSONArray().put(legacySource))
                }.toString()

                db.restoreTransaction { BackupJsonCodec.import(db, legacyBackup) }
                val restored = CustomSourceStore.decodeList(db.getMeta(CustomSourceStore.META_KEY))
                assertEquals(1, restored.size)
                assertEquals(legacySource.getString("m3u_url"), restored.single().m3uUrl)

                val reExported = JSONObject(BackupJsonCodec.export(db, "test", UserSettings()))
                assertEquals(1, reExported.optInt("omitted_custom_source_count"))
                assertEquals(0, reExported.getJSONArray("custom_sources").length())
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun streamCredentialsAreEncryptedInChannelStorageAndNotIncludedInExternalHeaders() {
        val name = "stream-header-storage-test.db"
        context.deleteDatabase(name)
        val cookie = "session=private-cookie-value"
        val authorization = "Bearer private-access-token"
        try {
            LocalDatabase(context, name).use { db ->
                db.replaceChannels(
                    "headers",
                    listOf(
                        Channel(
                            key = "protected-channel",
                            packId = "headers",
                            number = null,
                            name = "Protected channel",
                            cleanName = "Protected channel",
                            group = "Test",
                            tvgId = "",
                            originalTvgId = "",
                            canonicalId = "",
                            logoUrl = "",
                            country = "",
                            language = "",
                            quality = "",
                            sources = listOf(
                                StreamSource(
                                    url = "https://cdn.example/live.m3u8",
                                    label = "Primary",
                                    sensitiveHeaders = mapOf(
                                        "Cookie" to cookie,
                                        "Authorization" to authorization,
                                    ),
                                ),
                            ),
                        ),
                    ),
                )

                val storedJson = db.readableDatabase.rawQuery(
                    "SELECT sources_json FROM channels WHERE pack_id = ? AND channel_key = ?",
                    arrayOf("headers", "protected-channel"),
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    cursor.getString(0)
                }
                assertFalse(storedJson.contains(cookie))
                assertFalse(storedJson.contains(authorization))
                assertFalse(storedJson.contains("Cookie"))
                assertFalse(storedJson.contains("Authorization"))

                val restored = db.getChannels("headers").single().primarySource
                assertEquals(cookie, restored.sensitiveHeaders["Cookie"])
                assertEquals(authorization, restored.sensitiveHeaders["Authorization"])
                assertFalse(restored.headers().containsKey("Cookie"))
                assertFalse(restored.headers().containsKey("Authorization"))
            }
        } finally {
            context.deleteDatabase(name)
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
                val credentialedSource = CustomSource(
                    id = "src_secret1",
                    name = "Provider",
                    m3uUrl = "https://iptv.example/get.php?username=alice&password=private&type=m3u_plus",
                )
                db.putMeta(
                    CustomSourceStore.META_KEY,
                    CustomSourceStore.encodeList(listOf(credentialedSource), includeLocal = false).toString(),
                )
                val backup = BackupJsonCodec.export(db, "test", UserSettings())
                val backupObj = org.json.JSONObject(backup)
                assertEquals(BackupJsonCodec.CURRENT_SCHEMA, backupObj.optInt("schema"))
                assertEquals(1, backupObj.optInt("omitted_custom_source_count"))
                assertEquals(0, backupObj.getJSONArray("custom_sources").length())
                db.replaceFavorites(emptyList())
                db.restoreTransaction { BackupJsonCodec.import(db, backup) }
                assertEquals(setOf("original"), db.getFavoriteKeys())
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
