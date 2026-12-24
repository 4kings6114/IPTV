package io.github.fourkings6114.iptv.data

import okhttp3.Interceptor
import okhttp3.Request
import java.net.URI
import java.util.Locale

/**
 * Strict allowlist and origin scoping for headers supplied by a stream's playlist entry.
 * Cookie and Authorization values are kept out of external-player handoff and are only sent
 * to the exact HTTP(S) origin that owns the stream URL.
 */
object StreamHeaderPolicy {
    /** Internal transport markers; all are removed before any request reaches the network. */
    const val REQUEST_SCOPE_HEADER = "X-4Kings-Internal-Stream-Header-Origin"
    const val REQUEST_COOKIE_HEADER = "X-4Kings-Internal-Stream-Cookie"
    const val REQUEST_AUTHORIZATION_HEADER = "X-4Kings-Internal-Stream-Authorization"

    private const val MAX_USER_AGENT_CHARS = 512
    private const val MAX_URL_HEADER_CHARS = 2_048
    private const val MAX_CREDENTIAL_HEADER_CHARS = 4_096

    private data class ScopedHeaderContext(
        val origin: String,
        val sensitiveHeaders: Map<String, String>,
    ) {
        override fun toString(): String =
            "ScopedHeaderContext(origin=$origin, headerNames=${sensitiveHeaders.keys.sorted()})"
    }

    fun canonicalHeaderName(rawName: String): String? = when (rawName.trim().lowercase(Locale.ROOT)) {
        "user-agent", "http-user-agent" -> "User-Agent"
        "referer", "referrer", "http-referer", "http-referrer" -> "Referer"
        "origin", "http-origin" -> "Origin"
        "cookie", "http-cookie" -> "Cookie"
        "authorization", "http-authorization" -> "Authorization"
        else -> null
    }

    fun parseHeader(rawName: String, rawValue: String): Pair<String, String>? {
        val name = canonicalHeaderName(rawName) ?: return null
        val value = sanitizeValue(name, rawValue) ?: return null
        return name to value
    }

    /** Keeps only validated Cookie/Authorization headers for persistence and playback. */
    fun sanitizeSensitiveHeaders(headers: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>(2)
        headers.forEach { (rawName, rawValue) ->
            val (name, value) = parseHeader(rawName, rawValue) ?: return@forEach
            if (isSensitive(name)) out[name] = value
        }
        return out.toMap()
    }

    fun isSensitive(headerName: String): Boolean =
        headerName.equals("Cookie", ignoreCase = true) ||
            headerName.equals("Authorization", ignoreCase = true)

    /** Returns a normalized HTTP(S) origin, including effective port; non-HTTP schemes return null. */
    fun originOf(rawUrl: String): String? = runCatching {
        val uri = URI(rawUrl.trim())
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.trimEnd('.')?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
        if (uri.port == 0 || uri.port > 65_535) return null
        val port = when {
            uri.port > 0 -> uri.port
            scheme == "https" -> 443
            else -> 80
        }
        if (port !in 1..65_535) return null
        "$scheme://$host:$port"
    }.getOrNull()

    /** Only User-Agent may cross origins; referrer and credentials stay on their exact origin. */
    fun headersForRequest(
        headers: Map<String, String>,
        streamOrigin: String?,
        requestUrl: String,
    ): Map<String, String> {
        val sameOrigin = !streamOrigin.isNullOrBlank() && originOf(requestUrl) == streamOrigin
        val out = LinkedHashMap<String, String>()
        headers.forEach { (rawName, rawValue) ->
            val (name, value) = parseHeader(rawName, rawValue) ?: return@forEach
            if (name == "User-Agent" || sameOrigin) out[name] = value
        }
        return out.toMap()
    }

    /** Builds a request carrying playlist headers only to the source origin, including redirects. */
    fun scopedRequestBuilder(requestUrl: String, source: StreamSource): Request.Builder {
        val streamOrigin = originOf(source.url)
        val safeHeaders = headersForRequest(source.headers(), streamOrigin, requestUrl)
        val safeSensitiveHeaders = sanitizeSensitiveHeaders(source.sensitiveHeaders)
        val builder = Request.Builder().url(requestUrl)
        safeHeaders.forEach { (name, value) -> builder.header(name, value) }

        // The application/network interceptors move these internal markers to an OkHttp tag,
        // then re-check every redirect hop before any credential is put on the wire.
        val hasScopedHeaders = source.headers().keys.any { it != "User-Agent" } ||
            safeSensitiveHeaders.isNotEmpty()
        if (!streamOrigin.isNullOrBlank() && hasScopedHeaders) {
            builder.header(REQUEST_SCOPE_HEADER, streamOrigin)
            safeSensitiveHeaders["Cookie"]?.let { builder.header(REQUEST_COOKIE_HEADER, it) }
            safeSensitiveHeaders["Authorization"]?.let {
                builder.header(REQUEST_AUTHORIZATION_HEADER, it)
            }
        }
        return builder
    }

    /** Moves internal headers to a non-wire OkHttp tag that survives redirect follow-ups. */
    fun scopeTagInterceptor(): Interceptor = Interceptor { chain ->
        val request = chain.request()
        val scope = request.header(REQUEST_SCOPE_HEADER)
        val sensitive = buildMap {
            request.header(REQUEST_COOKIE_HEADER)?.let { put("Cookie", it) }
            request.header(REQUEST_AUTHORIZATION_HEADER)?.let { put("Authorization", it) }
        }
        val builder = request.newBuilder()
            .removeHeader(REQUEST_SCOPE_HEADER)
            .removeHeader(REQUEST_COOKIE_HEADER)
            .removeHeader(REQUEST_AUTHORIZATION_HEADER)
        if (scope.isNullOrBlank()) {
            return@Interceptor chain.proceed(builder.build())
        }
        val tagged = builder
            .tag(ScopedHeaderContext::class.java, ScopedHeaderContext(scope, sensitive))
            .build()
        chain.proceed(tagged)
    }

    /**
     * Adds playlist credentials only at their exact HTTP(S) origin, and drops referrer/origin
     * on redirects or HLS subrequests to other origins. CookieJar cookies remain governed by
     * OkHttp's normal domain/path rules; playlist-provided credentials live only in the tag.
     */
    fun credentialScopeInterceptor(): Interceptor = Interceptor { chain ->
        val request = chain.request()
        val context = request.tag(ScopedHeaderContext::class.java)
        val scope = context?.origin ?: request.header(REQUEST_SCOPE_HEADER)
        val manualCookie = context?.sensitiveHeaders?.get("Cookie") ?: request.header(REQUEST_COOKIE_HEADER)
        val manualAuthorization = context?.sensitiveHeaders?.get("Authorization")
            ?: request.header(REQUEST_AUTHORIZATION_HEADER)
        val builder = request.newBuilder()
            .removeHeader(REQUEST_SCOPE_HEADER)
            .removeHeader(REQUEST_COOKIE_HEADER)
            .removeHeader(REQUEST_AUTHORIZATION_HEADER)
        if (scope.isNullOrBlank()) return@Interceptor chain.proceed(builder.build())

        val inScope = originOf(request.url.toString()) == scope && originOf(scope) == scope
        if (inScope) {
            if (!manualCookie.isNullOrBlank()) {
                val cookieJarHeader = request.header("Cookie")
                val combinedCookie = if (cookieJarHeader.isNullOrBlank()) {
                    manualCookie
                } else {
                    "$cookieJarHeader; $manualCookie"
                }
                builder.header("Cookie", combinedCookie)
            }
            if (!manualAuthorization.isNullOrBlank()) builder.header("Authorization", manualAuthorization)
        } else {
            builder.removeHeader("Referer")
            builder.removeHeader("Origin")
            builder.removeHeader("Authorization")
            if (!manualCookie.isNullOrBlank()) {
                val cookieJarOnly = cookieHeaderWithoutManualValue(request.header("Cookie"), manualCookie)
                builder.removeHeader("Cookie")
                if (!cookieJarOnly.isNullOrBlank()) builder.header("Cookie", cookieJarOnly)
            }
        }
        chain.proceed(builder.build())
    }

    /** Removes playlist Cookie names from a header that may also contain CookieJar values. */
    private fun cookieHeaderWithoutManualValue(current: String?, manual: String): String? {
        if (current.isNullOrBlank()) return current
        val manualNames = manual.split(';').mapNotNull { pair ->
            val separator = pair.indexOf('=')
            if (separator <= 0) null else pair.substring(0, separator).trim().takeIf { it.isNotEmpty() }
        }.toSet()
        if (manualNames.isEmpty()) return if (manual in current) null else current
        val retained = current.split(';').map(String::trim).filter { pair ->
            val separator = pair.indexOf('=')
            val name = if (separator <= 0) "" else pair.substring(0, separator).trim()
            name !in manualNames
        }
        return retained.joinToString("; ").ifEmpty { null }
    }

    private fun sanitizeValue(headerName: String, rawValue: String): String? {
        val value = rawValue.trim()
        if (value.isEmpty()) return null
        val maxChars = when {
            headerName.equals("User-Agent", ignoreCase = true) -> MAX_USER_AGENT_CHARS
            isSensitive(headerName) -> MAX_CREDENTIAL_HEADER_CHARS
            else -> MAX_URL_HEADER_CHARS
        }
        if (value.length > maxChars) return null
        if (value.any { ch ->
                ch == '\r' || ch == '\n' || ch == '\u0000' ||
                    (ch.code < 0x20 && ch != '\t') || ch.code == 0x7f
            }
        ) return null
        return value
    }
}
