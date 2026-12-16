package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.CustomSource
import io.github.fourkings6114.iptv.data.CustomSourceStore
import io.github.fourkings6114.iptv.data.CustomSourceType
import io.github.fourkings6114.iptv.data.M3uParser
import io.github.fourkings6114.iptv.data.PlaybackProtocolSupport
import io.github.fourkings6114.iptv.data.ProviderStreamReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderProtocolTest {
    @Test fun providerEndpointValidationRejectsInlineCredentialsAndQuerySecrets() {
        assertTrue(CustomSourceStore.isSafeProviderEndpoint("https://provider.example:8080/stalker_portal"))
        assertTrue(CustomSourceStore.isSafeProviderEndpoint("http://192.168.1.20:8080/c"))
        assertFalse(CustomSourceStore.isSafeProviderEndpoint("https://alice:secret@provider.example"))
        assertFalse(CustomSourceStore.isSafeProviderEndpoint("https://provider.example/player_api.php?username=alice"))
        assertFalse(CustomSourceStore.isSafeProviderEndpoint("https://provider.example/live/alice/secret/123.ts"))
        assertFalse(CustomSourceStore.isSafeProviderEndpoint("http://127.0.0.1:8080/portal"))
    }

    @Test fun providerCatalogNeverStoresAccountSecretsInSourceMetadataOrPlainBackup() {
        val source = CustomSource(
            id = "src_xtream01",
            name = "Account",
            type = CustomSourceType.XTREAM,
            serverUrl = "https://provider.example:8080",
        )
        val stored = CustomSourceStore.encodeList(listOf(source)).toString()
        assertTrue(stored.contains("provider.example"))
        assertFalse(stored.contains("alice"))
        assertFalse(stored.contains("secret"))
        assertEquals(0, CustomSourceStore.encodeBackupList(listOf(source)).sources.length())
        val encryptedBackupEligible = CustomSourceStore.encodeBackupList(
            listOf(source),
            includeProviders = true,
            providerCredentialSourceIds = setOf(source.id),
        )
        assertEquals(1, encryptedBackupEligible.sources.length())
        val decoded = CustomSourceStore.decodeArray(encryptedBackupEligible.sources, allowLocal = false).single()
        assertEquals(CustomSourceType.XTREAM, decoded.type)
        assertEquals(source.serverUrl, decoded.serverUrl)
        assertEquals("custom_epg:${source.id}", decoded.epgScope)
    }

    @Test fun providerCredentialsDecodeOnlyForMatchingRemoteProviderSources() {
        val sources = org.json.JSONArray()
            .put(org.json.JSONObject()
                .put("id", "src_xtream01")
                .put("name", "Xtream")
                .put("type", "xtream")
                .put("server_url", "https://provider.example:8080"))
            .put(org.json.JSONObject()
                .put("id", "src_stalker1")
                .put("name", "MAG")
                .put("type", "stalker")
                .put("server_url", "https://mag.example/stalker_portal"))
            .put(org.json.JSONObject()
                .put("id", "src_m3u0001")
                .put("name", "Playlist")
                .put("type", "m3u")
                .put("m3u_url", "https://playlist.example/live.m3u"))
        val credentials = org.json.JSONArray()
            .put(org.json.JSONObject()
                .put("source_id", "src_xtream01")
                .put("username", "alice")
                .put("password", "secret"))
            .put(org.json.JSONObject()
                .put("source_id", "src_stalker1")
                .put("mac_address", "00:1A:79:12:34:56"))
            .put(org.json.JSONObject()
                .put("source_id", "src_m3u0001")
                .put("username", "ignored")
                .put("password", "ignored"))
            .put(org.json.JSONObject()
                .put("source_id", "src_unknown1")
                .put("username", "ignored")
                .put("password", "ignored"))
        val decoded = io.github.fourkings6114.iptv.data.BackupJsonCodec.decodeProviderCredentials(
            org.json.JSONObject()
                .put("custom_sources", sources)
                .put("provider_credentials", credentials),
        )
        assertEquals(setOf("src_xtream01", "src_stalker1"), decoded.keys)
        assertEquals("alice", decoded.getValue("src_xtream01").username)
        assertEquals("secret", decoded.getValue("src_xtream01").password)
        assertEquals("00:1A:79:12:34:56", decoded.getValue("src_stalker1").macAddress)
    }

    @Test fun providerReferencesRoundTripWithoutCredentials() {
        val references = listOf(
            ProviderStreamReference(
                ProviderStreamReference.Kind.XTREAM_STREAM,
                "src_xtream01",
                "live",
                "7812",
                "ts",
            ),
            ProviderStreamReference(
                ProviderStreamReference.Kind.XTREAM_SERIES,
                "src_xtream01",
                "",
                "420",
            ),
            ProviderStreamReference(
                ProviderStreamReference.Kind.STALKER_CHANNEL,
                "src_stalker1",
                "",
                "ch_23",
            ),
        )
        references.forEach { ref ->
            val url = ref.toUrl()
            assertFalse(url.contains("password", ignoreCase = true))
            assertEquals(ref, ProviderStreamReference.parse(url))
            assertTrue(PlaybackProtocolSupport.supportsPlaylistEntry(url))
            assertFalse(PlaybackProtocolSupport.supportsExternalPlayerHandoff(url))
            assertTrue(PlaybackProtocolSupport.unsupportedInternalScheme(url) != null)
        }
        assertNull(ProviderStreamReference.parse("xtream-stream://src_xtream01/live/not%20an%20id.ts"))
    }

    @Test fun xtreamStreamResolutionBuildsStandardPathWithoutPersistingSecrets() {
        val source = CustomSource(
            id = "src_xtream01",
            name = "Account",
            type = CustomSourceType.XTREAM,
            serverUrl = "https://provider.example:8080/portal",
        )
        val credentials = io.github.fourkings6114.iptv.data.ProviderCredentials("alice", "secret")
        val reference = ProviderStreamReference(
            kind = ProviderStreamReference.Kind.XTREAM_STREAM,
            sourceId = source.id,
            mediaType = "live",
            mediaId = "7812",
            extension = "ts",
        )
        val resolved = io.github.fourkings6114.iptv.data.XtreamApiClient(
            io.github.fourkings6114.iptv.data.CustomSourceDownloader(okhttp3.OkHttpClient()),
        ).streamUrl(source, credentials, reference)
        assertTrue(resolved.endsWith("/portal/live/alice/secret/7812.ts"))
        assertFalse(CustomSourceStore.encodeList(listOf(source)).toString().contains("secret"))
        assertFalse(reference.toUrl().contains("alice"))
    }

    @Test fun rtmpAndUdpM3uEntriesAreAcceptedForBuiltInPlayback() {
        val entries = M3uParser.parseRaw(
            """#EXTM3U
                |#EXTINF:-1 group-title="Radio",RTMP station
                |rtmp://stream.example/live/channel
                |#EXTINF:-1 group-title="Multicast",UDP channel
                |udp://239.10.20.30:1234
            """.trimMargin(),
        )
        assertEquals(listOf("rtmp", "udp"), entries.map { PlaybackProtocolSupport.schemeOf(it.url) })
        assertTrue(entries.all { PlaybackProtocolSupport.supportsInternalPlayback(it.url) })
    }
}
