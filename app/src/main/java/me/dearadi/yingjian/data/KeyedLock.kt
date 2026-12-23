package me.dearadi.yingjian.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Wait only for the same title. The next caller rechecks the cache after the
 * owner has published its result, even when the first caller was cancelled. */
internal class KeyedLock<K> {
    private class Entry(val lock: Mutex = Mutex(), var users: Int = 0)
    private val entries = mutableMapOf<K, Entry>()

    suspend fun <T> run(key: K, block: suspend () -> T): T {
        val entry = synchronized(entries) { entries.getOrPut(key) { Entry() }.also { it.users++ } }
        try {
            return entry.lock.withLock { block() }
        } finally {
            synchronized(entries) { if (--entry.users == 0) entries.remove(key) }
        }
    }
}
