package io.github.fourkings6114.iptv.data

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class StreamHeaderPolicyTest {
    @Test
    fun redirectToDifferentOriginDoesNotForwardPlaylistCredentialsOrReferrer() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val firstServer = ServerSocket(0, 1, loopback)
        val secondServer = ServerSocket(0, 1, loopback)
        val firstRequest = AtomicReference<List<String>?>(null)
        val secondRequest = AtomicReference<List<String>?>(null)
        val serverFailure = AtomicReference<Throwable?>(null)
        val redirectUrl = "http://127.0.0.1:${secondServer.localPort}/redirected"

        val serverThread = thread(name = "stream-header-redirect-test", isDaemon = true) {
            try {
                firstServer.accept().use { socket ->
                    socket.soTimeout = 5_000
                    firstRequest.set(readRequestHeaders(socket))
                    respond(socket, "302 Found", "Location: $redirectUrl\r\n")
                }
                secondServer.accept().use { socket ->
                    socket.soTimeout = 5_000
                    secondRequest.set(readRequestHeaders(socket))
                    respond(socket, "200 OK")
                }
            } catch (failure: Throwable) {
                serverFailure.set(failure)
            }
        }

        try {
            val initialUrl = "http://127.0.0.1:${firstServer.localPort}/live.m3u8"
            val jarCookie = Cookie.Builder()
                .name("jar")
                .value("jar-value")
                .hostOnlyDomain("127.0.0.1")
                .path("/")
                .build()
            val client = OkHttpClient.Builder()
                .cookieJar(object : CookieJar {
                    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
                    override fun loadForRequest(url: HttpUrl): List<Cookie> = listOf(jarCookie)
                })
                .addInterceptor(StreamHeaderPolicy.scopeTagInterceptor())
                .addNetworkInterceptor(StreamHeaderPolicy.credentialScopeInterceptor())
                .build()
            val source = StreamSource(
                url = initialUrl,
                label = "Redirect test",
                userAgent = "PlaylistAgent/1.0",
                referer = "https://portal.example/watch",
                origin = "https://portal.example",
                sensitiveHeaders = mapOf(
                    "Cookie" to "session=private-cookie",
                    "Authorization" to "Bearer private-token",
                ),
            )
            val request = StreamHeaderPolicy.scopedRequestBuilder(initialUrl, source).build()

            client.newCall(request).execute().use { response -> assertEquals(200, response.code) }
            serverThread.join(5_000)
            assertFalse("The local redirect server did not finish", serverThread.isAlive)
            serverFailure.get()?.let { throw AssertionError("Local test server failed", it) }

            val firstHeaders = firstRequest.get().orEmpty().map { it.lowercase(Locale.ROOT) }
            val redirectedHeaders = secondRequest.get().orEmpty().map { it.lowercase(Locale.ROOT) }
            assertEquals(
                setOf("jar=jar-value", "session=private-cookie"),
                cookiePairs(firstHeaders),
            )
            assertTrue(firstHeaders.any { it == "authorization: bearer private-token" })
            assertTrue(firstHeaders.any { it == "referer: https://portal.example/watch" })
            assertFalse(firstHeaders.any { it.startsWith("${StreamHeaderPolicy.REQUEST_SCOPE_HEADER.lowercase(Locale.ROOT)}:") })
            assertFalse(firstHeaders.any { it.startsWith("${StreamHeaderPolicy.REQUEST_COOKIE_HEADER.lowercase(Locale.ROOT)}:") })
            assertFalse(firstHeaders.any { it.startsWith("${StreamHeaderPolicy.REQUEST_AUTHORIZATION_HEADER.lowercase(Locale.ROOT)}:") })

            assertTrue(
                headerValues(secondRequest.get().orEmpty(), "User-Agent").contains("PlaylistAgent/1.0")
            )
            assertEquals(setOf("jar=jar-value"), cookiePairs(redirectedHeaders))
            assertFalse(redirectedHeaders.any { it.startsWith("cookie:") && "private-cookie" in it })
            assertFalse(redirectedHeaders.any { it.startsWith("authorization:") })
            assertFalse(redirectedHeaders.any { it.startsWith("referer:") })
            assertFalse(redirectedHeaders.any { it.startsWith("origin:") })
            assertFalse(redirectedHeaders.any { it.startsWith("${StreamHeaderPolicy.REQUEST_SCOPE_HEADER.lowercase(Locale.ROOT)}:") })
            assertFalse(redirectedHeaders.any { it.startsWith("${StreamHeaderPolicy.REQUEST_COOKIE_HEADER.lowercase(Locale.ROOT)}:") })
            assertFalse(redirectedHeaders.any { it.startsWith("${StreamHeaderPolicy.REQUEST_AUTHORIZATION_HEADER.lowercase(Locale.ROOT)}:") })
        } finally {
            firstServer.close()
            secondServer.close()
        }
    }

    private fun headerValues(headers: List<String>, name: String): List<String> =
        headers.mapNotNull { line ->
            val separator = line.indexOf(':')
            if (separator > 0 && line.substring(0, separator).equals(name, ignoreCase = true)) {
                line.substring(separator + 1).trim()
            } else {
                null
            }
        }

    private fun cookiePairs(headers: List<String>): Set<String> =
        headers.asSequence()
            .filter { it.startsWith("cookie:") }
            .flatMap { it.substringAfter(':').split(';').asSequence() }
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSet()

    private fun readRequestHeaders(socket: Socket): List<String> {
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
        return buildList {
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                add(line)
            }
        }
    }

    private fun respond(socket: Socket, status: String, headers: String = "") {
        val response = "HTTP/1.1 $status\r\n${headers}Content-Length: 0\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(response.toByteArray(StandardCharsets.UTF_8))
            flush()
        }
    }
}
