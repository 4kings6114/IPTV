package io.github.fourkings6114.iptv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleartextCredentialPolicyTest {
    @Test
    fun httpUrlWithUserinfoNeedsStrongWarning() {
        val url = "http://user:pass123@streams.example:8080/live.m3u8"
        assertTrue(CleartextCredentialPolicy.isCleartext(url))
        assertTrue(CleartextCredentialPolicy.hasEmbeddedCredentials(url))
        assertTrue(CleartextCredentialPolicy.needsStrongCleartextWarning(url))
    }

    @Test
    fun httpUrlWithCredentialQueryKeysNeedsStrongWarning() {
        val byPassword = "http://streams.example/get.php?username=bob&password=secret&type=m3u"
        val byToken = "http://streams.example/list.m3u8?token=abc123"
        assertTrue(CleartextCredentialPolicy.needsStrongCleartextWarning(byPassword))
        assertTrue(CleartextCredentialPolicy.needsStrongCleartextWarning(byToken))
    }

    @Test
    fun httpsCredentialsAreDetectedButNotCleartext() {
        val url = "https://user:pass@streams.example/live.m3u8"
        assertFalse(CleartextCredentialPolicy.isCleartext(url))
        assertTrue(CleartextCredentialPolicy.hasEmbeddedCredentials(url))
        assertFalse(CleartextCredentialPolicy.needsStrongCleartextWarning(url))
    }

    @Test
    fun plainUrlsHaveNoEmbeddedCredentials() {
        assertFalse(CleartextCredentialPolicy.hasEmbeddedCredentials("https://streams.example/live.m3u8"))
        assertFalse(CleartextCredentialPolicy.hasEmbeddedCredentials("http://streams.example/live.m3u8?ch=news"))
        assertFalse(CleartextCredentialPolicy.hasEmbeddedCredentials(""))
        assertFalse(CleartextCredentialPolicy.hasEmbeddedCredentials("   "))
        assertFalse(CleartextCredentialPolicy.needsStrongCleartextWarning("http://streams.example/live.m3u8"))
    }

    @Test
    fun credentialKeyMatchingIsCaseInsensitiveAndKeyScoped() {
        // Values that merely look like credentials must not trigger: only keys count.
        assertFalse(CleartextCredentialPolicy.hasEmbeddedCredentials("https://x.example/a.m3u8?note=password"))
        assertTrue(CleartextCredentialPolicy.hasEmbeddedCredentials("https://x.example/a.m3u8?PASSWORD=hunter2"))
        assertTrue(CleartextCredentialPolicy.hasEmbeddedCredentials("https://x.example/a.m3u8?ch=1&Api_Key=xyz"))
    }

    @Test
    fun malformedUrlsFallBackToAuthorityScan() {
        // Unencoded space makes java.net.URI reject the URL; the fallback still sees userinfo.
        assertTrue(CleartextCredentialPolicy.hasEmbeddedCredentials("http://user:pa ss@streams.example/live.m3u8"))
    }
}
