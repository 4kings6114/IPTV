package io.github.fourkings6114.iptv.data

import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Fire-and-forget warm-up of a stream URL (DNS + TCP + TLS + first playlist bytes) so the
 * real player request reuses an already-warm connection and time-to-first-frame drops.
 *
 * Safety rules: single-flight per tag (warming a tag again cancels its previous call),
 * only http(s) URLs are accepted, every failure is swallowed, and [cancelAll] tears
 * everything down when the player goes away. This path must never affect playback.
 */
object StreamPreWarmer {
    private val inFlight = ConcurrentHashMap<String, Call>()

    fun warm(client: OkHttpClient, tag: String, url: String, headers: Map<String, String>) {
        if (url.isBlank()) return
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return
        val request = try {
            val builder = Request.Builder().url(url).get()
            headers.forEach { (name, value) ->
                if (name.isNotBlank() && value.isNotBlank()) builder.header(name, value)
            }
            // Cap the warm-up GET at the first KiB so a live server cannot stream forever;
            // the goal is DNS/TCP/TLS + first bytes, not downloading the broadcast.
            if (headers.keys.none { it.equals("Range", ignoreCase = true) }) {
                builder.header("Range", "bytes=0-1023")
            }
            builder.build()
        } catch (_: IllegalArgumentException) {
            // Malformed URL — the player will surface its own error if the link is broken.
            return
        }
        inFlight.remove(tag)?.let { previous -> runCatching { previous.cancel() } }
        val call = client.newCall(request)
        inFlight[tag] = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                clearIfCurrent(tag, call)
            }

            override fun onResponse(call: Call, response: Response) {
                response.close()
                clearIfCurrent(tag, call)
            }
        })
    }

    fun cancelAll() {
        val calls = inFlight.values.toList()
        inFlight.clear()
        calls.forEach { call -> runCatching { call.cancel() } }
    }

    private fun clearIfCurrent(tag: String, call: Call) {
        inFlight.remove(tag, call)
    }
}
