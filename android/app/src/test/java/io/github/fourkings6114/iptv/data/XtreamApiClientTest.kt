package io.github.fourkings6114.iptv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XtreamApiClientTest {
    @Test
    fun apiUrlCarriesCredentialsAndAction() {
        val url = XtreamApiClient.buildApiUrl(
            "http://server.example:8080/", "bob", "s3cret",
            mapOf("action" to "get_live_streams"),
        )!!
        assertEquals("http", url.scheme)
        assertEquals("server.example", url.host)
        assertEquals(8080, url.port)
        assertEquals(listOf("player_api.php"), url.pathSegments)
        assertEquals("bob", url.queryParameter("username"))
        assertEquals("s3cret", url.queryParameter("password"))
        assertEquals("get_live_streams", url.queryParameter("action"))
    }

    @Test
    fun streamUrlsFollowXtreamLayoutAndEncodeCredentials() {
        assertEquals(
            "http://server.example:8080/live/bob/s3cret/123.ts",
            XtreamApiClient.buildStreamUrl("http://server.example:8080", "live", "bob", "s3cret", 123, "ts"),
        )
        assertEquals(
            "https://cdn.example/movie/bob/s3cret/9.mkv",
            XtreamApiClient.buildStreamUrl("https://cdn.example", "movie", "bob", "s3cret", 9, ".mkv"),
        )
        // Credentials with reserved characters are percent-encoded, never injected raw.
        val encoded = XtreamApiClient.buildStreamUrl("http://h.example", "series", "us er", "p@ss/word", 7, "mp4")!!
        assertTrue(encoded.contains("us%20er"))
        assertTrue(encoded.contains("%2F")) // '/' inside credentials stays encoded, never a new segment
    }

    @Test
    fun unsafeServersAreRejected() {
        assertNull(XtreamApiClient.normalizeServer("file:///etc/passwd"))
        assertNull(XtreamApiClient.normalizeServer("http://user:pass@server.example"))
        assertNull(XtreamApiClient.normalizeServer("http://localhost:8080"))
        assertNull(XtreamApiClient.normalizeServer(""))
        assertNull(XtreamApiClient.buildStreamUrl("javascript://x", "live", "u", "p", 1, "ts"))
    }

    @Test
    fun fullApiEndpointPasteNormalizesToBase() {
        assertEquals(
            "http://server.example:8080",
            XtreamApiClient.normalizeServer("http://server.example:8080/player_api.php?username=bob&password=x"),
        )
        assertEquals(
            "http://server.example:8080",
            XtreamApiClient.normalizeServer("http://server.example:8080/player_api.php#frag"),
        )
    }

    @Test
    fun trailingSlashesNormalizeAway() {
        assertEquals("http://server.example:8080", XtreamApiClient.normalizeServer("http://server.example:8080///"))
        assertEquals(
            "http://server.example/ts", // normalized base has no trailing slash before segments
            XtreamApiClient.normalizeServer("http://server.example/")?.let { "$it/ts" },
        )
    }
}
