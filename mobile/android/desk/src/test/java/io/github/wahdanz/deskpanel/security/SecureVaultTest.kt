package io.github.wahdanz.deskpanel.security

import android.content.SharedPreferences
import io.github.wahdanz.deskpanel.data.Prefs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/** Pure JVM AES-256-GCM SecretCipher matching AndroidKeystoreCipher's exact wire format. */
private class JvmAesGcmCipher : SecretCipher {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val rng = SecureRandom()

    override fun encrypt(plaintext: String): String {
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val packed = ByteBuffer.allocate(1 + iv.size + ct.size).put(iv.size.toByte()).put(iv).put(ct).array()
        return "v1:" + Base64.getEncoder().encodeToString(packed)
    }

    override fun decrypt(ciphertext: String): String {
        require(ciphertext.startsWith("v1:"))
        val raw = Base64.getDecoder().decode(ciphertext.removePrefix("v1:"))
        val ivLen = raw[0].toInt() and 0xFF
        val iv = raw.copyOfRange(1, 1 + ivLen)
        val ct = raw.copyOfRange(1 + ivLen, raw.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }
}

private class InMemoryPrefs : SharedPreferences {
    val map = mutableMapOf<String, Any?>()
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
        private var clear = false
        override fun putString(k: String?, v: String?) = apply { if (k != null) pending[k] = v }
        override fun putStringSet(k: String?, v: MutableSet<String>?) = this
        override fun putInt(k: String?, v: Int) = apply { if (k != null) pending[k] = v }
        override fun putLong(k: String?, v: Long) = apply { if (k != null) pending[k] = v }
        override fun putFloat(k: String?, v: Float) = apply { if (k != null) pending[k] = v }
        override fun putBoolean(k: String?, v: Boolean) = apply { if (k != null) pending[k] = v }
        override fun remove(k: String?) = apply { if (k != null) removals.add(k) }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            if (clear) map.clear()
            removals.forEach { map.remove(it) }
            map.putAll(pending)
        }
    }
}

class SecureVaultTest {

    @Test
    fun premiumDisplayDefaultsOnlyForFreshNextProfiles() {
        val next = InMemoryPrefs()
        val nextVault = SecureVault(InMemoryPrefs(), JvmAesGcmCipher())
        val firstLaunch = Prefs(next, nextVault, isNextFlavor = true)
        assertTrue(firstLaunch.settings.value.premiumDisplayUi)
        assertTrue(next.getBoolean("premiumDisplayUi", false))
        firstLaunch.hubUrl = "https://hub.example"
        assertTrue(Prefs(next, nextVault, isNextFlavor = true).settings.value.premiumDisplayUi)

        val prod = InMemoryPrefs()
        assertFalse(Prefs(prod, SecureVault(InMemoryPrefs(), JvmAesGcmCipher())).settings.value.premiumDisplayUi)
        assertFalse(prod.contains("premiumDisplayUi"))

        // An older profile can become empty when credential migration removes its only legacy key.
        val olderNext = InMemoryPrefs()
        olderNext.edit().putString("hubToken", "legacy-token").apply()
        val olderVault = SecureVault(InMemoryPrefs(), JvmAesGcmCipher())
        val upgraded = Prefs(olderNext, olderVault, isNextFlavor = true)
        assertFalse(upgraded.settings.value.premiumDisplayUi)
        assertEquals("legacy-token", upgraded.hubToken)
        assertFalse(olderNext.contains("hubToken"))
        assertFalse(Prefs(olderNext, olderVault, isNextFlavor = true).settings.value.premiumDisplayUi)
    }

    @Test
    fun premiumDisplayKeepsExplicitValuesAndPersistsUserChanges() {
        for (isNextFlavor in listOf(false, true)) {
            for (enabled in listOf(false, true)) {
                val stored = InMemoryPrefs()
                stored.edit().putBoolean("premiumDisplayUi", enabled).apply()
                val vault = SecureVault(InMemoryPrefs(), JvmAesGcmCipher())
                val prefs = Prefs(stored, vault, isNextFlavor = isNextFlavor)
                assertEquals(enabled, prefs.settings.value.premiumDisplayUi)
                prefs.update { it.copy(premiumDisplayUi = !enabled) }
                assertEquals(!enabled, Prefs(stored, vault, isNextFlavor = isNextFlavor).settings.value.premiumDisplayUi)
            }
        }
    }

    @Test
    fun encryptsCredentialsAndPreservesNonSensitivePreferencesDuringMigration() {
        val legacy = InMemoryPrefs()
        val secrets = InMemoryPrefs()
        legacy.edit()
            .putString("city", "Berlin")
            .putBoolean("hour12", true)
            .putString("appearance", "red_night")
            .putString("hubUrl", "http://192.168.1.10:18420")
            .putString("hubToken", "legacy-secret-token-123")
            .putString("meetingAiApiKey", "sk-secret-api-key")
            .putString(
                "savedHubs",
                JSONArray().put(
                    JSONObject().put("url", "http://192.168.1.10:18420").put("name", "MacBook").put("token", "legacy-secret-token-123"),
                ).toString(),
            )
            .apply()

        val vault = SecureVault(secrets, JvmAesGcmCipher())
        val prefs = Prefs(legacy, vault)

        // Plaintext credentials removed from legacy prefs ONLY after verified encrypted storage
        assertNull(legacy.getString("hubToken", null))
        assertNull(legacy.getString("savedHubs", null))
        assertNull(legacy.getString("meetingAiApiKey", null))

        // Stored ciphertext in secret prefs is encrypted (never raw plaintext)
        val rawEncToken = secrets.getString("hubToken", null)!!
        assertTrue(rawEncToken.startsWith("v1:"))
        assertNotEquals("legacy-secret-token-123", rawEncToken)
        assertFalse(rawEncToken.contains("legacy-secret-token-123"))

        // Decrypted values match & legacy hubs remain requireTls=false (no silent promotion)
        assertEquals("legacy-secret-token-123", prefs.hubToken)
        assertEquals("sk-secret-api-key", prefs.settings.value.meetingAiApiKey)
        val saved = prefs.savedHub("http://192.168.1.10:18420")!!
        assertEquals("legacy-secret-token-123", saved.token)
        assertFalse(saved.requireTls)
        assertNull(saved.spkiPin)

        // Non-sensitive preferences preserved untouched
        assertEquals("Berlin", prefs.settings.value.city)
        assertTrue(prefs.settings.value.hour12)
        assertEquals("red_night", prefs.settings.value.appearance)

        // Migration is idempotent on second construction
        val prefs2 = Prefs(legacy, vault)
        assertEquals("legacy-secret-token-123", prefs2.hubToken)
    }

    @Test
    fun keystoreFailurePreservesPlaintextAndSurfacesUnavailableHealth() {
        val legacy = InMemoryPrefs()
        val secrets = InMemoryPrefs()
        legacy.edit().putString("hubToken", "keep-me-safe").apply()

        val brokenCipher = object : SecretCipher {
            override fun encrypt(plaintext: String): String = throw IllegalStateException("KeyPermanentlyInvalidated")
            override fun decrypt(ciphertext: String): String = throw IllegalStateException("KeyPermanentlyInvalidated")
        }
        val vault = SecureVault(secrets, brokenCipher)
        val prefs = Prefs(legacy, vault)

        assertTrue(prefs.vaultHealth is VaultHealth.Unavailable)
        // Plaintext was NOT deleted when encryption failed
        assertEquals("keep-me-safe", legacy.getString("hubToken", null))
        assertNull(prefs.hubToken)
    }

    @Test
    fun requireTlsCannotBeSilentlyDowngradedOncePairedSecurely() {
        val prefs = Prefs(InMemoryPrefs(), SecureVault(InMemoryPrefs(), JvmAesGcmCipher()))
        prefs.saveHubToken(
            url = "https://192.168.1.10:18420",
            name = "My Mac",
            token = "tok-1",
            spkiPin = "sha256/PinA1234567890abcdef1234567890abcdef12345=",
            requireTls = true,
        )
        // Attempting to save again with requireTls=false preserves requireTls=true and spkiPin
        prefs.saveHubToken(
            url = "https://192.168.1.10:18420",
            name = "My Mac",
            token = "tok-2",
            requireTls = false,
        )
        val saved = prefs.savedHub("https://192.168.1.10:18420")!!
        assertTrue(saved.requireTls)
        assertEquals("sha256/PinA1234567890abcdef1234567890abcdef12345=", saved.spkiPin)
        assertEquals("tok-2", saved.token)

        // Certificate rotation dual-pin update
        prefs.updateHubNextSpkiPin("https://192.168.1.10:18420", "sha256/PinB1234567890abcdef1234567890abcdef12345=")
        assertEquals("sha256/PinB1234567890abcdef1234567890abcdef12345=", prefs.savedHub("https://192.168.1.10:18420")!!.nextSpkiPin)
    }

    @Test
    fun ciphertextTamperingFailsAuthenticationSafely() {
        val secrets = InMemoryPrefs()
        val vault = SecureVault(secrets, JvmAesGcmCipher())
        assertTrue(vault.putSecret("hubToken", "super-secret-token"))
        val raw = secrets.getString("hubToken", null)!!
        val bytes = Base64.getDecoder().decode(raw.removePrefix("v1:"))
        // Flip a bit in the GCM ciphertext / authentication tag
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0x01).toByte()
        secrets.edit().putString("hubToken", "v1:" + Base64.getEncoder().encodeToString(bytes)).apply()

        assertNull(vault.getSecret("hubToken"))
        assertTrue(vault.health is VaultHealth.Unavailable)
    }
}
