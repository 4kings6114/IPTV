package io.github.fourkings6114.iptv.data

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on Android because it exercises AndroidKeyStore and SharedPreferences migration. */
@RunWith(AndroidJUnit4::class)
class AppPrefsSecurityTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun settingsMigrationIsIdempotentAndLeavesSecretKeysBehind() {
        val legacy = context.getSharedPreferences("settings-migration-test-legacy", Context.MODE_PRIVATE)
        val target = context.getSharedPreferences("settings-migration-test-target", Context.MODE_PRIVATE)
        val secretKeys = setOf("parental_pin_hash", "webdav_pass")
        target.edit().clear().commit()
        legacy.edit().clear().putString("language", "en")
            .putBoolean("battery_saver", true)
            .putInt("subtitle_delay_ms", 250)
            .putLong("last_update_check_ms", 1234L)
            .putFloat("last_brightness", 0.4f)
            .putStringSet("hidden_groups", setOf("News", "Sports"))
            .putString("parental_pin_hash", "must-not-copy")
            .putString("webdav_pass", "must-not-copy-either")
            .commit()

        try {
            assertTrue(LegacySettingsMigrator.migrate(legacy, target, secretKeys, "migration_done"))
            assertEquals("en", target.getString("language", null))
            assertTrue(target.getBoolean("battery_saver", false))
            assertEquals(250, target.getInt("subtitle_delay_ms", 0))
            assertEquals(1234L, target.getLong("last_update_check_ms", 0L))
            assertEquals(0.4f, target.getFloat("last_brightness", 0f), 0.0001f)
            assertEquals(setOf("News", "Sports"), target.getStringSet("hidden_groups", emptySet()))
            for (key in secretKeys) assertFalse(target.contains(key))
            assertEquals("must-not-copy", legacy.getString("parental_pin_hash", null))

            legacy.edit().putString("language", "fa").commit()
            assertTrue(LegacySettingsMigrator.migrate(legacy, target, secretKeys, "migration_done"))
            assertEquals("en", target.getString("language", null))
        } finally {
            legacy.edit().clear().commit()
            target.edit().clear().commit()
            context.deleteSharedPreferences("settings-migration-test-legacy")
            context.deleteSharedPreferences("settings-migration-test-target")
        }
    }

    @Test fun legacySecretsMoveToKeystoreBackedPreferencesAndNeverToSettingsBackupFile() {
        val legacyPrefs = context.getSharedPreferences("fourkings_prefs", Context.MODE_PRIVATE)
        val backedUpPrefs = context.getSharedPreferences(AppPrefs.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val secrets = SecureCredentialStore(context)
        val legacyValues = mapOf(
            "parental_pin_hash" to "legacy-hash-sentinel",
            "parental_pin_salt" to "legacy-salt-sentinel",
            "webdav_url" to "https://dav.example.test/backup.json",
            "webdav_user" to "backup-user",
            "webdav_pass" to "backup-password-sentinel",
        )
        legacyValues.keys.forEach(secrets::removeSecret)
        legacyPrefs.edit().apply {
            legacyValues.forEach { (key, value) -> putString(key, value) }
        }.commit()

        try {
            val migrated = AppPrefs(context).current
            assertEquals(legacyValues.getValue("parental_pin_hash"), migrated.parentalPinHash)
            assertEquals(legacyValues.getValue("parental_pin_salt"), migrated.parentalPinSalt)
            assertEquals(legacyValues.getValue("webdav_url"), migrated.webdavUrl)
            assertEquals(legacyValues.getValue("webdav_user"), migrated.webdavUser)
            assertEquals(legacyValues.getValue("webdav_pass"), migrated.webdavPass)

            for ((key, expected) in legacyValues) {
                assertFalse("legacy plaintext key $key should be removed", legacyPrefs.contains(key))
                assertFalse("allowlisted settings file must not contain $key", backedUpPrefs.contains(key))
                assertEquals(expected, secrets.getSecret(key))
                val encoded = context.getSharedPreferences(SecureCredentialStore.PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(key, null)
                assertTrue("$key should have an encrypted v1 record", encoded.orEmpty().startsWith("v1:"))
                assertNotEquals(expected, encoded)
            }
        } finally {
            legacyValues.keys.forEach { key ->
                legacyPrefs.edit().remove(key).commit()
                secrets.removeSecret(key)
            }
        }
    }
}
