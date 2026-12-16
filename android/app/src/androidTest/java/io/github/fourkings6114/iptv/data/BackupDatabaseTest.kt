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

    @Test fun schemasV1ThroughV6RemainImportable() {
        val name = "legacy-schema-range-test.db"
        context.deleteDatabase(name)
        try {
            LocalDatabase(context, name).use { db ->
                for (schema in 1..6) {
                    val backup = JSONObject()
                        .put("schema", schema)
                        .put("favorites", org.json.JSONArray().put("legacy-channel-$schema"))
                        .toString()
                    db.restoreTransaction { BackupJsonCodec.import(db, backup) }
                    assertEquals(setOf("legacy-channel-$schema"), db.getFavoriteKeys())
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun providerCredentialsAreOnlyIncludedWhenEncryptedBackupIsRequested() {
        val name = "encrypted-provider-export-test.db"
        context.deleteDatabase(name)
        try {
            LocalDatabase(context, name).use { db ->
                val source = CustomSource(
                    id = "src_xtream01",
                    name = "Xtream test",
                    type = CustomSourceType.XTREAM,
                    serverUrl = "https://provider.example:8080",
                )
                db.putMeta(CustomSourceStore.META_KEY, CustomSourceStore.encodeList(listOf(source)).toString())
                val credentials = mapOf(source.id to ProviderCredentials("alice", "portable-secret"))
                val plaintext = BackupJsonCodec.export(db, "test", UserSettings())
                assertFalse(JSONObject(plaintext).getJSONArray("custom_sources").toString().contains(source.id))
                assertFalse(plaintext.contains("portable-secret"))

                val providerJson = BackupJsonCodec.export(
                    db = db,
                    appVersion = "test",
                    settings = UserSettings(),
                    includeProviders = true,
                    providerCredentials = credentials,
                )
                assertTrue(providerJson.contains("portable-secret"))
                val encrypted = BackupEncryption.encrypt(providerJson, "correct horse battery staple")
                assertFalse(encrypted.contains("portable-secret"))
                assertEquals(providerJson, BackupEncryption.decryptIfEncrypted(encrypted, "correct horse battery staple"))
            }
        } finally {
            context.deleteDatabase(name)
        }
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
