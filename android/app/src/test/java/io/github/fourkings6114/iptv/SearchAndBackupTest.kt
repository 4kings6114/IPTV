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
