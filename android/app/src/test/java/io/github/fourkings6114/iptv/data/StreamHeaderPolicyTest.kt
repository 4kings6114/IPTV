package io.github.fourkings6114.iptv.data

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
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
            val scope = StreamHeaderPolicy.originOf(initialUrl)!!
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
            val request = Request.Builder()
                .url(initialUrl)
                .header("User-Agent", "PlaylistAgent/1.0")
                .header("Referer", "https://portal.example/watch")
                .header("Origin", "https://portal.example")
                .header(StreamHeaderPolicy.REQUEST_COOKIE_HEADER, "session=private-cookie")
                .header(StreamHeaderPolicy.REQUEST_AUTHORIZATION_HEADER, "Bearer private-token")
                .header(StreamHeaderPolicy.REQUEST_SCOPE_HEADER, scope)
                .build()

            client.newCall(request).execute().use { response -> assertEquals(200, response.code) }
            serverThread.join(5_000)
            assertFalse("The local redirect server did not finish", serverThread.isAlive)
            serverFailure.get()?.let { throw AssertionError("Local test server failed", it) }

            val firstHeaders = firstRequest.get().orEmpty().map { it.lowercase(Locale.ROOT) }
            val redirectedHeaders = secondRequest.get().orEmpty().map { it.lowercase(Locale.ROOT) }
            assertTrue(firstHeaders.any { it == "cookie: jar=jar-value; session=private-cookie" })
            assertTrue(firstHeaders.any { it == "authorization: bearer private-token" })
            assertTrue(firstHeaders.any { it == "referer: https://portal.example/watch" })
            assertFalse(firstHeaders.any { it.startsWith("${StreamHeaderPolicy.REQUEST_SCOPE_HEADER.lowercase(Locale.ROOT)}:") })
            assertFalse(firstHeaders.any { it.startsWith("${StreamHeaderPolicy.REQUEST_COOKIE_HEADER.lowercase(Locale.ROOT)}:") })
            assertFalse(firstHeaders.any { it.startsWith("${StreamHeaderPolicy.REQUEST_AUTHORIZATION_HEADER.lowercase(Locale.ROOT)}:") })

            assertTrue(redirectedHeaders.any { it == "user-agent: PlaylistAgent/1.0" })
            assertTrue(redirectedHeaders.any { it == "cookie: jar=jar-value" })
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
