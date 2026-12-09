package io.github.fourkings6114.iptv.data

import kotlinx.coroutines.CompletableDeferred

/** Shares in-flight equivalent refreshes; completed results are not retained. */
internal class SyncSingleFlight<T> {
    private val requests = HashMap<String, CompletableDeferred<T>>()

    suspend fun run(key: String, action: suspend () -> T): T {
        var owner = false
        val result = synchronized(requests) {
            requests[key] ?: CompletableDeferred<T>().also {
                requests[key] = it
                owner = true
            }
        }
        if (!owner) return result.await()
        try {
            return action().also { result.complete(it) }
        } catch (failure: Throwable) {
            result.completeExceptionally(failure)
            throw failure
        } finally {
            synchronized(requests) { requests.remove(key) }
        }
    }
}
