package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.ChannelFilterPreset
import io.github.fourkings6114.iptv.data.ChannelFilterPresetCodec
import io.github.fourkings6114.iptv.data.BackupSettingsCodec
import io.github.fourkings6114.iptv.data.ChannelSort
import io.github.fourkings6114.iptv.data.LiveTopic
import io.github.fourkings6114.iptv.data.UserSettings
import io.github.fourkings6114.iptv.data.ViewMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelFilterPresetCodecTest {
    @Test fun savedFilterPresetsRoundTripAllCriteria() {
        val preset = ChannelFilterPreset(
            id = "preset-1",
            name = "HD Sports",
            searchQuery = "champions",
            selectedGroup = "Sports",
            selectedQuality = "HD",
            selectedCountry = "de",
            selectedLiveTopic = LiveTopic.SPORTS,
            onlyWithBackup = true,
            onlyWithEpg = true,
            onlyWithCatchup = true,
            hideGeoBlocked = true,
            sort = ChannelSort.QUALITY,
            viewMode = ViewMode.COMPACT,
        )

        assertEquals(listOf(preset), ChannelFilterPresetCodec.decode(ChannelFilterPresetCodec.encode(listOf(preset))))
    }

    @Test fun malformedPresetPayloadFailsClosed() {
        assertTrue(ChannelFilterPresetCodec.decode("not-json").isEmpty())
    }

    @Test fun settingsBackupRetainsSavedFilterPresets() {
        val settings = UserSettings(savedChannelFilterPresets = listOf(
            ChannelFilterPreset(id = "sports", name = "Sports", selectedLiveTopic = LiveTopic.SPORTS),
        ))
        val restored = BackupSettingsCodec.decode(BackupSettingsCodec.encode(settings), UserSettings())
        assertEquals(settings.savedChannelFilterPresets, restored.savedChannelFilterPresets)
    }
}
