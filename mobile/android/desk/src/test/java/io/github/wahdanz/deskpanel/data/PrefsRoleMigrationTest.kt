package io.github.wahdanz.deskpanel.data

import android.content.SharedPreferences
import io.github.wahdanz.deskpanel.security.SecretCipher
import io.github.wahdanz.deskpanel.security.SecureVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private object PlainCipher : SecretCipher {
    override fun encrypt(plaintext: String) = plaintext
    override fun decrypt(ciphertext: String) = ciphertext
}

private class MapPrefs(initial: Map<String, Any?> = emptyMap()) : SharedPreferences {
    val map = initial.toMutableMap()
    override fun getAll(): MutableMap<String, *> = map.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()
        override fun putString(k: String?, v: String?) = apply { if (k != null) pending[k] = v }
        override fun putStringSet(k: String?, v: MutableSet<String>?) = this
        override fun putInt(k: String?, v: Int) = apply { if (k != null) pending[k] = v }
        override fun putLong(k: String?, v: Long) = apply { if (k != null) pending[k] = v }
        override fun putFloat(k: String?, v: Float) = apply { if (k != null) pending[k] = v }
        override fun putBoolean(k: String?, v: Boolean) = apply { if (k != null) pending[k] = v }
        override fun remove(k: String?) = apply { if (k != null) removals.add(k) }
        override fun clear() = this
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            removals.forEach { map.remove(it) }
            map.putAll(pending)
        }
    }
}

class PrefsRoleMigrationTest {
    private fun open(sp: MapPrefs) = Prefs(sp, SecureVault(MapPrefs(), PlainCipher)).settings.value

    @Test
    fun freshInstallStartsOnTheDisplayPreset() {
        val s = open(MapPrefs())
        assertEquals("display", s.displayRole)
        assertEquals("", s.standbyPages)
        assertFalse(s.roomSafe)
    }

    @Test
    fun sharedRoomBecomesDisplayWithPrivacyAndKeepsItsPages() {
        val sp = MapPrefs(mapOf("displayRole" to "shared_room", "standbyPages" to "clock,today,deck", "premiumDisplayUi" to true))
        val s = open(sp)
        assertEquals("display", s.displayRole)
        assertTrue(s.roomSafe)
        assertEquals("clock,focus,pixel", s.standbyPages)
    }

    @Test
    fun migrationRunsOnceAndLeavesLaterChoicesAlone() {
        val sp = MapPrefs(mapOf("displayRole" to "interactive_control", "standbyPages" to "clock,today,deck", "premiumDisplayUi" to true))
        assertEquals("controller", open(sp).displayRole)
        assertEquals("", open(sp).standbyPages) // the controller preset already shows these pages
        sp.map["standbyPages"] = "clock"
        sp.map["displayRole"] = "display"
        val again = open(sp)
        assertEquals("display", again.displayRole)
        assertEquals("clock", again.standbyPages)
    }

    @Test
    fun untouchedOlderInstallKeepsTheThreeDefaultPages() {
        // An upgraded phone that never opened the role picker: hybrid, old default list, no premium UI.
        val s = open(MapPrefs(mapOf("hubUrl" to "https://mac.local:18420")))
        assertEquals("display", s.displayRole)
        assertEquals("clock,today,deck", s.standbyPages)
    }
}
