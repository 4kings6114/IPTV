package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SearchAndBackupTest {
    @Test fun persianSpeechMatchesLatinChannelNames() {
        assertTrue(ChannelSearch.matches("شبکه ام تی وی", "MTV Live HD"))
        assertTrue(ChannelSearch.matches("ام تی وی", "MTV"))
        assertTrue(ChannelSearch.matches("ایران اینترنشنال", "Iran International"))
        assertTrue(ChannelSearch.matches("شبکه اینترنشنال", "Iran International"))
        assertTrue(ChannelSearch.matches("بي بي سي", "BBC Persian"))
        assertTrue(ChannelSearch.matches("۱۲", "12"))
        assertFalse(ChannelSearch.matches("MTV", "Alborz TV"))
    }

    @Test fun backupSizeLimitIsConsistentAcrossJsonCodecAndBoundedReader() {
        assertEquals(2 * 1024 * 1024, BackupJsonCodec.MAX_BACKUP_BYTES)
        assertEquals(BackupJsonCodec.MAX_BACKUP_BYTES, WebDavSyncClient.MAX_BACKUP_BYTES)
        BackupJsonCodec.validateSize("x".repeat(BackupJsonCodec.MAX_BACKUP_BYTES))
        assertTrue(runCatching {
            BackupJsonCodec.validateSize("x".repeat(BackupJsonCodec.MAX_BACKUP_BYTES + 1))
        }.isFailure)
        assertTrue(runCatching {
            WebDavSyncClient.readBoundedBytes(
                java.io.ByteArrayInputStream(ByteArray(WebDavSyncClient.MAX_BACKUP_BYTES + 1)),
            )
        }.isFailure)
    }

    @Test fun webDavRefusesPlaintextLegacyAndForgedEnvelopeUploads() = kotlinx.coroutines.runBlocking {
        val forgedEnvelope = JSONObject()
            .put("format", "4kings-tv-encrypted-backup")
            .put("favorites", org.json.JSONArray().put("news:bbc"))
            .put("provider_credentials", org.json.JSONArray().put(org.json.JSONObject().put("password", "plaintext-secret")))
            .toString()
        assertFalse(BackupEncryption.isEncrypted(forgedEnvelope))
        for (payload in listOf("{\"schema\":6,\"favorites\":[]}", forgedEnvelope)) {
            val result = WebDavSyncClient(okhttp3.OkHttpClient()).uploadBackup(
                serverUrl = "https://cloud.example/dav/",
                username = "",
                password = "",
                jsonPayload = payload,
            )
            assertTrue(result.isFailure)
            assertEquals("Refusing to upload an unencrypted backup", result.exceptionOrNull()?.message)
        }
    }

    @Test fun encryptedBackupIsPortableAuthenticatedAndKeepsLegacyImportPath() {
        val legacy = "{\"schema\":6,\"favorites\":[\"news:bbc\"]}"
        val payload = "{\"schema\":7,\"favorites\":[\"news:bbc\"],\"provider_credentials\":[{\"username\":\"alice\",\"password\":\"portable-secret\"}]}"
        val encrypted = BackupEncryption.encrypt(payload, "correct horse battery staple")
        assertTrue(BackupEncryption.isEncrypted(encrypted))
        assertFalse(encrypted.contains("news:bbc"))
        assertFalse(encrypted.contains("portable-secret"))
        assertEquals(payload, BackupEncryption.decryptIfEncrypted(encrypted, "correct horse battery staple"))
        assertEquals(payload, decryptWithIndependentJca(encrypted, "correct horse battery staple"))
        assertEquals(legacy, BackupEncryption.decryptIfEncrypted(legacy))
        assertTrue(runCatching {
            BackupEncryption.decryptIfEncrypted(encrypted, "incorrect password")
        }.isFailure)
        val tampered = JSONObject(encrypted).apply {
            val ciphertext = getString("ciphertext")
            put("ciphertext", ciphertext.dropLast(1) + if (ciphertext.last() == 'A') 'B' else 'A')
        }.toString()
        assertTrue(runCatching {
            BackupEncryption.decryptIfEncrypted(tampered, "correct horse battery staple")
        }.isFailure)
        assertFalse(BackupEncryption.isEncrypted("x".repeat(BackupJsonCodec.MAX_BACKUP_BYTES + 1)))
        assertTrue(runCatching { BackupEncryption.encrypt(legacy, "short") }.isFailure)
    }

    private fun decryptWithIndependentJca(envelopeJson: String, password: String): String {
        val envelope = JSONObject(envelopeJson)
        val decoder = java.util.Base64.getDecoder()
        val salt = decoder.decode(envelope.getString("salt"))
        val iv = decoder.decode(envelope.getString("iv"))
        val ciphertext = decoder.decode(envelope.getString("ciphertext"))
        val spec = javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, 310_000, 256)
        val keyBytes = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        spec.clearPassword()
        return try {
            javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").run {
                init(
                    javax.crypto.Cipher.DECRYPT_MODE,
                    javax.crypto.spec.SecretKeySpec(keyBytes, "AES"),
                    javax.crypto.spec.GCMParameterSpec(128, iv),
                )
                updateAAD("4kings-tv-encrypted-backup:1".toByteArray(Charsets.UTF_8))
                doFinal(ciphertext).toString(Charsets.UTF_8)
            }
        } finally {
            keyBytes.fill(0)
        }
    }

    @Test fun settingsRoundTripAndOldBackupsPreserveSecurity() {
        val source = UserSettings(accent = AccentPreset.GOLD, bufferPreset = BufferPreset.WEAK_NETWORK,
            smartWeakNetworkMode = false, batterySaver = true, autoAudioOnlyOnUltraWeak = true,
            mobileDataSaver = true)
        val target = UserSettings(parentalEnabled = true, parentalPinHash = "local-secret",
            autoCheckUpdates = true)
        val restored = BackupSettingsCodec.decode(BackupSettingsCodec.encode(source), target)
        assertEquals(source.accent, restored.accent)
        assertEquals(source.bufferPreset, restored.bufferPreset)
        assertFalse(restored.smartWeakNetworkMode)
        assertTrue(restored.batterySaver)
        assertTrue(restored.autoAudioOnlyOnUltraWeak)
        assertTrue(restored.mobileDataSaver)
        assertEquals(target.parentalPinHash, restored.parentalPinHash)
        assertTrue(restored.parentalEnabled)
        assertTrue(restored.autoCheckUpdates)
        assertEquals(target, BackupSettingsCodec.decode(null, target))
        assertEquals(target, BackupSettingsCodec.decode(JSONObject("{\"accent\":\"unknown\",\"battery_saver\":\"false\"}"), target))
        assertFalse(BackupSettingsCodec.encode(source).has("parentalPinHash"))
    }
}
