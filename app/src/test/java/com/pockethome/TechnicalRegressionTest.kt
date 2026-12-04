package com.pockethome

import org.junit.Assert.*
import org.junit.Test

class TechnicalRegressionTest {
    @Test fun evictsLeastRecentlyUsedByBytes() {
        val cache = CostCache<String, String>(5) { it.length.toLong() }
        cache["a"] = "aa"
        cache["b"] = "bb"
        assertEquals("aa", cache["a"])
        cache["c"] = "ccc"
        assertNull(cache["b"])
        assertEquals("aa", cache["a"])
        assertEquals("ccc", cache["c"])
    }

    @Test fun replacementRemovalAndOversizedItemsKeepAccounting() {
        val cache = CostCache<String, String>(4) { it.length.toLong() }
        cache["a/normal"] = "aa"
        cache["a/shadow"] = "b"
        cache["x"] = "x"
        cache.removeMatching { it.startsWith("a/") }
        cache["x"] = "xxxx"
        assertEquals("xxxx", cache["x"])
        cache["x"] = "extra"
        assertNull(cache["x"])
        cache["new"] = "abcd"
        cache.clear()
        assertNull(cache["new"])
    }

    @Test fun backRestoresMostRecentFocusAndCloseDiscardsHistory() {
        val history = MenuHistory<Pair<String, Int>>()
        history.push("principal" to 3)
        history.push("personalizar" to 2)
        assertEquals("personalizar" to 2, history.pop())
        assertEquals("principal" to 3, history.pop())
        assertFalse(history.hasPrevious)
        history.push("principal" to 4)
        history.clear()
        assertNull(history.pop())
    }

    @Test fun headerRespectsDirectionAndKeepsFocusAtEdges() {
        assertEquals(1, nextHeaderIndex(0, 2, toRight = true, rtl = false))
        assertEquals(0, nextHeaderIndex(1, 2, toRight = false, rtl = false))
        assertEquals(1, nextHeaderIndex(0, 2, toRight = false, rtl = true))
        assertEquals(0, nextHeaderIndex(1, 2, toRight = true, rtl = true))
        assertNull(nextHeaderIndex(0, 2, toRight = false, rtl = false))
        assertNull(nextHeaderIndex(0, 1, toRight = true, rtl = false))
    }
}
