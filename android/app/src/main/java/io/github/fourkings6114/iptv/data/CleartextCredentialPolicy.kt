package io.github.fourkings6114.iptv.data

import java.net.URI

/**
 * Pure, dependency-free detector for credentials embedded in a stream/playlist URL.
 *
 * Used only to warn the user: an `http://` URL that carries a username/password/token
 * sends those credentials unencrypted across the network. The detector is deliberately
 * conservative (userinfo segment or well-known credential query keys); path-style
 * credentials (e.g. Xtream `/user/pass/`) cannot be told apart from ordinary paths, so
 * plain-HTTP URLs always keep the existing generic acknowledgement warning.
 */
object CleartextCredentialPolicy {
    private val credentialQueryKeys = setOf(
        "password", "passwd", "pwd", "pass",
        "token", "access_token", "auth_token", "id_token",
        "api_key", "apikey", "secret",
        "username", "user", "login",
    )

    fun isCleartext(url: String): Boolean =
        url.trim().startsWith("http://", ignoreCase = true)

    fun hasEmbeddedCredentials(url: String): Boolean {
        val clean = url.trim()
        if (clean.isEmpty()) return false
        val parsed = runCatching { URI(clean) }.getOrNull()
        if (parsed != null && parsed.scheme != null) {
            if (!parsed.userInfo.isNullOrBlank()) return true
            val query = parsed.rawQuery ?: return false
            return queryHasCredentialKey(query)
        }
        // Fallback for URLs java.net.URI rejects (e.g. unencoded characters):
        // look for userinfo in the authority or a credential key in the query part.
        val afterScheme = clean.substringAfter("://", missingDelimiterValue = clean)
        val authority = afterScheme.substringBefore('/', missingDelimiterValue = afterScheme)
            .substringBefore('?', missingDelimiterValue = afterScheme)
        if (authority.contains('@')) return true
        val query = clean.substringAfter('?', missingDelimiterValue = "")
        return query.isNotEmpty() && queryHasCredentialKey(query)
    }

    /** Strongest warning case: credentials that would travel over cleartext HTTP. */
    fun needsStrongCleartextWarning(url: String): Boolean =
        isCleartext(url) && hasEmbeddedCredentials(url)

    private fun queryHasCredentialKey(query: String): Boolean =
        query.split('&').any { pair ->
            val key = pair.substringBefore('=').trim().lowercase()
            key in credentialQueryKeys
        }
}
