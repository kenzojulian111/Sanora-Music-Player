package com.sonora.data

/** Publishes completed metadata without waiting for a whole source. Never removes rows. */
internal class ScanWriteBatch<T>(
    initial: Map<String, T>, private val key: (T) -> String,
    private val clock: () -> Long, private val write: suspend (List<T>) -> Unit,
) {
    private val saved = initial.toMutableMap()
    private val pending = linkedMapOf<String, T>()
    private var lastFlush = clock()
    suspend fun add(row: T) {
        val id = key(row)
        if (saved[id] != row) pending[id] = row else pending.remove(id)
        if (pending.size >= 100 || clock()-lastFlush >= 1000) flush()
    }
    suspend fun flush() {
        if (pending.isNotEmpty()) {
            write(pending.values.toList())
            saved.putAll(pending)
            pending.clear()
        }
        lastFlush = clock()
    }
}
