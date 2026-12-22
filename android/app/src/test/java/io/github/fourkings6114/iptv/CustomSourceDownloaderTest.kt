package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.CustomSourceDownloader
import io.github.fourkings6114.iptv.data.CustomSourceStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.InetAddress

class CustomSourceDownloaderTest {
    private val publicAddress = InetAddress.getByName("93.184.216.34")

    @Test
    fun followsEachPublicRedirectManuallyAndConsumesFinalBody() {
        val requestedHosts = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requestedHosts += request.url.host
            if (requestedHosts.size == 1) {
                response(request, 302, location = "https://cdn.example/v2/final.m3u")
            } else {
                response(request, 200, body = "#EXTM3U")
            }
        }.build()
        val downloader = CustomSourceDownloader(client) { listOf(publicAddress) }

        val content = downloader.execute("https://playlist.example/list.m3u") { it.body!!.string() }

        assertEquals("#EXTM3U", content)
        assertEquals(listOf("playlist.example", "cdn.example"), requestedHosts)
    }

    @Test
    fun blocksRedirectToLoopbackBeforeOpeningTheSecondRequest() {
        var requestCount = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requestCount++
            response(chain.request(), 302, location = "http://127.0.0.1/admin")
        }.build()
        val downloader = CustomSourceDownloader(client) { host ->
            if (host == "127.0.0.1") listOf(InetAddress.getByName(host)) else listOf(publicAddress)
        }

        assertThrows(IOException::class.java) {
            downloader.execute("https://playlist.example/list.m3u") { it.body!!.string() }
        }
        assertEquals(1, requestCount)
    }

    @Test
    fun blocksHttpsDowngradeEvenWhenDestinationIsPublic() {
        var requestCount = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requestCount++
            response(chain.request(), 302, location = "http://cdn.example/list.m3u")
        }.build()
        val downloader = CustomSourceDownloader(client) { listOf(publicAddress) }

        assertThrows(IOException::class.java) {
            downloader.execute("https://playlist.example/list.m3u") { it.body!!.string() }
        }
        assertEquals(1, requestCount)
    }

    @Test
    fun xmltvByteLimitStopsInflatedBodyWithoutBufferingIt() {
        assertEquals(
            "1234",
            CustomSourceStore.limitedInputStream("1234".byteInputStream(), 4).bufferedReader().use { it.readText() },
        )
        assertThrows(IOException::class.java) {
            CustomSourceStore.limitedInputStream("12345".byteInputStream(), 4).readBytes()
        }
    }

    private fun response(
        request: Request,
        code: Int,
        location: String? = null,
        body: String = "",
    ): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 300..399) "Redirect" else "OK")
            .body(body.toResponseBody("text/plain".toMediaType()))
        if (location != null) builder.header("Location", location)
        return builder.build()
    }
}
