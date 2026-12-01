package com.pockethome

import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes de Restaurar padrão, limpeza de apps desinstalados e migração das correções antigas.
 * Usa um SharedPreferences em memória (o do Android não existe nos testes de unidade).
 */
class PrefsTest {

    private class MemoryPrefs : SharedPreferences {
        val map = HashMap<String, Any?>()
        override fun getAll(): Map<String, *> = HashMap(map)
        override fun getString(k: String, d: String?) = map[k] as String? ?: d
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(k: String, d: Set<String>?) = (map[k] as Set<String>?) ?: d
        override fun getInt(k: String, d: Int) = map[k] as Int? ?: d
        override fun getLong(k: String, d: Long) = map[k] as Long? ?: d
        override fun getFloat(k: String, d: Float) = map[k] as Float? ?: d
        override fun getBoolean(k: String, d: Boolean) = map[k] as Boolean? ?: d
        override fun contains(k: String) = k in map
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            val changes = HashMap<String, Any?>()
            val removed = HashSet<String>()
            var clear = false
            override fun putString(k: String, v: String?): SharedPreferences.Editor { changes[k] = v; return this }
            override fun putStringSet(k: String, v: Set<String>?): SharedPreferences.Editor { changes[k] = v?.toSet(); return this }
            override fun putInt(k: String, v: Int): SharedPreferences.Editor { changes[k] = v; return this }
            override fun putLong(k: String, v: Long): SharedPreferences.Editor { changes[k] = v; return this }
            override fun putFloat(k: String, v: Float): SharedPreferences.Editor { changes[k] = v; return this }
            override fun putBoolean(k: String, v: Boolean): SharedPreferences.Editor { changes[k] = v; return this }
            override fun remove(k: String): SharedPreferences.Editor { removed += k; return this }
            override fun clear(): SharedPreferences.Editor { clear = true; return this }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clear) map.clear()
                removed.forEach { map.remove(it) }
                changes.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
        }
    }

    private val store = MemoryPrefs()
    private val prefs = Prefs(object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = store
    })

    private fun personalize() {
        prefs.accent = Prefs.Accent.PINK
        prefs.background = Prefs.Background.WINE
        prefs.waves = false
        prefs.waves60 = true
        prefs.columnsLandscape = 10
        prefs.iconShape = Prefs.IconShape.CIRCLE
        prefs.pinned = listOf("com.a/.Main", "com.b/.Main")
        prefs.hidden = setOf("com.c/.Main")
        store.map["label:com.a/.Main"] = "Meu app"
        store.map["cat:com.b/.Main"] = Category.GAMES.name
    }

    @Test fun resetAppearanceKeepsAppsData() {
        personalize()
        prefs.resetAppearance()
        assertEquals(Prefs.Accent.BLUE, prefs.accent)
        assertTrue(prefs.waves)
        assertFalse(prefs.waves60)
        assertEquals(0, prefs.columnsLandscape)
        assertEquals(Prefs.IconShape.entries.first(), prefs.iconShape)
        // Fixados, ocultos, nomes e categorias continuam.
        assertEquals(listOf("com.a/.Main", "com.b/.Main"), prefs.pinned)
        assertEquals(setOf("com.c/.Main"), prefs.hidden)
        assertEquals("Meu app", store.map["label:com.a/.Main"])
        assertEquals(Category.GAMES.name, store.map["cat:com.b/.Main"])
    }

    @Test fun resetAllClearsEverything() {
        personalize()
        prefs.resetAll()
        assertTrue(store.map.isEmpty())
        assertTrue(prefs.pinned.isEmpty())
    }

    @Test fun uninstalledPackageIsForgotten() {
        personalize()
        store.map["count:com.a/.Main"] = 3
        prefs.forgetPackage("com.a")
        assertEquals(listOf("com.b/.Main"), prefs.pinned)
        assertNull(store.map["label:com.a/.Main"])
        assertNull(store.map["count:com.a/.Main"])
        assertEquals(Category.GAMES.name, store.map["cat:com.b/.Main"])
    }

    @Test fun legacyCorrectionsBecomeCategories() {
        store.map["forced_games"] = setOf("com.x/.Main")
        store.map["forced_apps"] = setOf("com.y/.Main")
        store.map["cat:com.z/.Main"] = Category.MUSIC.name
        prefs.finishLegacyMigration(mapOf(
            "com.x/.Main" to Category.GAMES,
            "com.y/.Main" to Category.OTHER,
            "com.z/.Main" to Category.GAMES, // escolha nova não é sobrescrita
        ))
        assertEquals(Category.GAMES.name, store.map["cat:com.x/.Main"])
        assertEquals(Category.OTHER.name, store.map["cat:com.y/.Main"])
        assertEquals(Category.MUSIC.name, store.map["cat:com.z/.Main"])
        assertTrue(prefs.legacyForcedGames.isEmpty() && prefs.legacyForcedApps.isEmpty())
    }
}
