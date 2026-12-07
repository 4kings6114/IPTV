package io.github.fourkings6114.iptv.data

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.concurrent.ConcurrentHashMap

/**
 * Bounded in-memory cookie jar for HLS/DASH stream sessions.
 * Preserves Set-Cookie tokens across 302 redirects and master -> variant -> segment requests
 * (common on Pluto TV, Samsung TV+, Rakuten, and CDN token servers) without persisting to disk.
 */
class StreamCookieJar(private val maxEntries: Int = 512) : CookieJar {
    private val store = ConcurrentHashMap<String, Cookie>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val now = System.currentTimeMillis()
        for (c in cookies) {
            val key = "${c.domain.lowercase()}|${c.path}|${c.name}"
            if (c.expiresAt <= now) {
                store.remove(key)
            } else {
                store[key] = c
            }
        }
        if (store.size > maxEntries) {
            prune(now)
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (store.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val matched = ArrayList<Cookie>(4)
        val it = store.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            val c = entry.value
            if (c.expiresAt <= now) {
                it.remove()
            } else if (c.matches(url)) {
                matched.add(c)
            }
        }
        return matched
    }

    fun clear() = store.clear()

    private fun prune(now: Long) {
        val it = store.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value.expiresAt <= now) it.remove()
        }
        while (store.size > maxEntries) {
            val first = store.keys.firstOrNull() ?: break
            store.remove(first)
        }
    }
}
