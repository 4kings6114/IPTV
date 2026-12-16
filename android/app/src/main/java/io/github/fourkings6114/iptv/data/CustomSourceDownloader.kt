package io.github.fourkings6114.iptv.data

import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException

/**
 * Downloads user-supplied playlist/EPG sources with redirects disabled at the HTTP layer.
 * Every redirect is parsed, resolved, policy-checked, and pinned to the checked DNS answer before
 * the next request; this prevents both redirect-based SSRF and DNS rebinding between validation
 * and connection. No cookies or application credentials are carried between hops.
 */
internal class CustomSourceDownloader(
    private val baseClient: OkHttpClient,
    private val dnsLookup: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
) {
    fun <T> execute(
        rawUrl: String,
        accept: String = "*/*",
        requestHeaders: Map<String, String> = emptyMap(),
        sameOriginRedirectsOnly: Boolean = false,
        consumeBody: (Response) -> T,
    ): T {
        if (!CustomSourceStore.isSafeRemoteSourceUrl(rawUrl)) {
            throw IOException("Blocked unsafe custom source URL")
        }
        var current = rawUrl.trim().toHttpUrlOrNull()
            ?: throw IOException("Invalid custom source URL")
        val policy = CustomSourceNetworkPolicy.policyForInitialUrl(current.toString())

        for (redirects in 0..MAX_REDIRECTS) {
            val addresses = resolveAndValidate(current, policy)
            val pinnedHost = current.host
            val pinnedDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (!hostname.equals(pinnedHost, ignoreCase = true)) {
                        throw UnknownHostException("Unexpected DNS lookup for custom source host")
                    }
                    return addresses
                }
            }
            val client = baseClient.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .cookieJar(CookieJar.NO_COOKIES)
                .cache(null)
                .proxy(Proxy.NO_PROXY)
                .dns(pinnedDns)
                .build()
            val requestBuilder = Request.Builder()
                .url(current)
                .header("User-Agent", IptvRepository.APP_USER_AGENT)
                .header("Accept", accept)
            requestHeaders.forEach { (name, value) ->
                require(name.matches(Regex("[A-Za-z0-9-]{1,64}"))) { "Invalid custom-source header" }
                require(value.length <= 4_096 && value.none { it == '\r' || it == '\n' || it == '\u0000' }) {
                    "Invalid custom-source header value"
                }
                require(name.lowercase() !in setOf("host", "content-length", "transfer-encoding", "connection")) {
                    "Disallowed custom-source header"
                }
                requestBuilder.header(name, value)
            }
            val request = requestBuilder.get().build()
            val response = client.newCall(request).execute()

            if (response.code in REDIRECT_CODES) {
                val location = response.header("Location")
                val next = location?.let(current::resolve)
                val status = response.code
                response.close()
                if (next == null) throw IOException("Custom source redirect omitted a valid Location header (HTTP $status)")
                if (redirects == MAX_REDIRECTS) throw IOException("Too many custom source redirects")
                if (current.scheme == "https" && next.scheme != "https") {
                    throw IOException("Blocked HTTPS-to-HTTP custom source redirect")
                }
                if (sameOriginRedirectsOnly && !sameOrigin(current, next)) {
                    throw IOException("Blocked cross-origin provider redirect")
                }
                // The next loop validates scheme, user-info, DNS answers, and private/reserved ranges.
                current = next
                continue
            }

            return response.use { resp ->
                if (!resp.isSuccessful) throw IOException("Custom source HTTP ${resp.code}")
                consumeBody(resp)
            }
        }
        throw IOException("Too many custom source redirects")
    }

    private fun sameOrigin(first: HttpUrl, second: HttpUrl): Boolean =
        first.scheme == second.scheme && first.host.equals(second.host, ignoreCase = true) && first.port == second.port

    private fun resolveAndValidate(
        url: HttpUrl,
        policy: CustomSourceNetworkPolicy.SourceRequestPolicy,
    ): List<InetAddress> {
        if (url.scheme != "http" && url.scheme != "https") {
            throw IOException("Blocked non-HTTP custom source URL")
        }
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw IOException("Blocked credentials in custom source URL")
        }
        val addresses = try {
            dnsLookup(url.host).distinctBy { it.hostAddress }
        } catch (error: Exception) {
            throw IOException("Custom source DNS lookup failed", error)
        }
        if (addresses.isEmpty()) throw IOException("Custom source hostname has no DNS addresses")
        if (addresses.any { !CustomSourceNetworkPolicy.isSafeHop(url, it, policy) }) {
            throw IOException("Blocked unsafe custom source network destination")
        }
        return addresses
    }

    companion object {
        const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(300, 301, 302, 303, 307, 308)
    }
}
