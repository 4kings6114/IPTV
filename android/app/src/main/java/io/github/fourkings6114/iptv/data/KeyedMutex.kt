package io.github.fourkings6114.iptv.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Bounded by active/waiting calls, not by every source the user has ever visited. */
internal class KeyedMutex {
    private class Entry(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val entries = HashMap<String, Entry>()

    suspend fun <T> withLock(key: String, action: suspend () -> T): T {
        val entry = synchronized(entries) {
            entries.getOrPut(key) { Entry() }.also { it.users++ }
        }
        try {
            return entry.mutex.withLock { action() }
        } finally {
            synchronized(entries) {
                entry.users--
                if (entry.users == 0) entries.remove(key)
            }
        }
    }
}
