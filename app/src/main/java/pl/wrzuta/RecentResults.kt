package pl.wrzuta

internal class RecentResults<K, V>(
    private val maxEntries: Int,
    private val ttlMillis: Long,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    private data class Entry<V>(val value: V, val expiresAt: Long)
    private val entries = LinkedHashMap<K, Entry<V>>(maxEntries, .75f, true)

    @Synchronized
    fun get(key: K): V? {
        val entry = entries[key] ?: return null
        if (entry.expiresAt > nowMillis()) return entry.value
        entries.remove(key)
        return null
    }

    @Synchronized
    fun put(key: K, value: V) {
        entries[key] = Entry(value, nowMillis() + ttlMillis)
        if (entries.size > maxEntries) entries.remove(entries.keys.first())
    }

    @Synchronized
    fun clear() = entries.clear()
}
