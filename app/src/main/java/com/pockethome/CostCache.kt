package com.pockethome

/** Cache LRU limitado pelo custo real de cada entrada. Não descarta referências de quem já as usa. */
internal class CostCache<K, V>(private val limit: Long, private val cost: (V) -> Long) {
    private val entries = LinkedHashMap<K, Pair<V, Long>>(16, 0.75f, true)
    private var used = 0L

    init { require(limit > 0) }

    @Synchronized operator fun get(key: K): V? = entries[key]?.first

    @Synchronized operator fun set(key: K, value: V) {
        val weight = cost(value).coerceAtLeast(1)
        entries.remove(key)?.let { used -= it.second }
        if (weight > limit) return
        val iterator = entries.entries.iterator()
        while (used > limit - weight && iterator.hasNext()) {
            used -= iterator.next().value.second
            iterator.remove()
        }
        entries[key] = value to weight
        used += weight
    }

    @Synchronized fun removeMatching(matches: (K) -> Boolean) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (matches(entry.key)) {
                used -= entry.value.second
                iterator.remove()
            }
        }
    }

    @Synchronized fun clear() { entries.clear(); used = 0L }
}
