package io.github.wahdanz.deskpanel.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Platform cryptographic abstraction so Android Keystore AES-256-GCM is used on devices
 * and deterministic JCA AES-256-GCM can be injected in pure JVM unit tests.
 */
interface SecretCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String
}

/**
 * Standard Android Keystore AES-256-GCM cipher (no custom cryptography).
 * Uses a hardware/TEE-backed key when supported by the device.
 */
class AndroidKeystoreCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : SecretCipher {

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    override fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val packed = ByteBuffer.allocate(1 + iv.size + ct.size)
            .put(iv.size.toByte())
            .put(iv)
            .put(ct)
            .array()
        return PREFIX_V1 + Base64.getEncoder().encodeToString(packed)
    }

    override fun decrypt(ciphertext: String): String {
        require(ciphertext.startsWith(PREFIX_V1)) { "Unsupported ciphertext format" }
        val raw = Base64.getDecoder().decode(ciphertext.removePrefix(PREFIX_V1))
        require(raw.size > 13) { "Truncated ciphertext" }
        val ivLen = raw[0].toInt() and 0xFF
        require(ivLen in 12..16 && raw.size > 1 + ivLen) { "Invalid GCM IV length" }
        val iv = raw.copyOfRange(1, 1 + ivLen)
        val ct = raw.copyOfRange(1 + ivLen, raw.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS = "loy_desk_vault_aes256_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val PREFIX_V1 = "v1:"
    }
}

sealed interface VaultHealth {
    data object Ready : VaultHealth
    data class Unavailable(val reason: String) : VaultHealth
}

/**
 * Keystore-backed encrypted credential store backed by `desk_panel_secrets.xml`
 * (explicitly excluded from Android cloud backup & device transfer).
 *
 * Never silently falls back to plaintext storage when the Keystore is unavailable or invalidated.
 */
class SecureVault(
    private val secretPrefs: SharedPreferences,
    private val cipher: SecretCipher,
) {
    @Volatile
    var health: VaultHealth = VaultHealth.Ready
        private set

    fun putSecret(key: String, value: String?): Boolean {
        if (value == null) {
            secretPrefs.edit().remove(key).apply()
            return true
        }
        return try {
            val enc = cipher.encrypt(value)
            // Verify round-trip decrypt before committing to storage
            val check = cipher.decrypt(enc)
            if (check != value) {
                health = VaultHealth.Unavailable("Encryption verification failed")
                return false
            }
            secretPrefs.edit().putString(key, enc).apply()
            health = VaultHealth.Ready
            true
        } catch (t: Throwable) {
            health = VaultHealth.Unavailable(t.message ?: "Keystore encryption unavailable")
            false
        }
    }

    fun getSecret(key: String): String? {
        val raw = secretPrefs.getString(key, null) ?: return null
        return try {
            val plain = cipher.decrypt(raw)
            health = VaultHealth.Ready
            plain
        } catch (t: Throwable) {
            health = VaultHealth.Unavailable(t.message ?: "Stored credentials could not be decrypted; re-pair required")
            null
        }
    }

    fun removeSecret(key: String) {
        secretPrefs.edit().remove(key).apply()
    }

    /**
     * Safely and idempotently migrate a sensitive key from legacy plaintext SharedPreferences
     * into the encrypted vault. Plaintext is deleted ONLY after encrypted write + decrypt verification.
     */
    fun migratePlaintextKey(legacyPrefs: SharedPreferences, key: String): Boolean {
        val legacyValue = legacyPrefs.getString(key, null) ?: return true
        if (legacyValue.isEmpty()) {
            legacyPrefs.edit().remove(key).apply()
            return true
        }
        // If already present and readable in vault, only remove legacy copy
        val existing = getSecret(key)
        if (existing != null) {
            legacyPrefs.edit().remove(key).apply()
            return true
        }
        if (!putSecret(key, legacyValue)) {
            return false // Keep legacy key intact so nothing is lost; caller surfaces MigrationRequired
        }
        // Double-check persisted value can be read back before deleting plaintext
        val verified = getSecret(key)
        if (verified != legacyValue) {
            return false
        }
        legacyPrefs.edit().remove(key).apply()
        return true
    }

    companion object {
        const val PREFS_NAME = "desk_panel_secrets"
        const val NEXT_PREFS_NAME = "desk_panel_secrets_next"
        const val NEXT_KEY_ALIAS = "loy_next_vault_aes256_v1"

        fun create(context: Context): SecureVault {
            val isNext = io.github.wahdanz.deskpanel.data.AppChannel.isDev(context.packageName)
            val prefsName = if (isNext) NEXT_PREFS_NAME else PREFS_NAME
            val alias = if (isNext) NEXT_KEY_ALIAS else AndroidKeystoreCipher.DEFAULT_KEY_ALIAS
            val sp = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            return SecureVault(sp, AndroidKeystoreCipher(keyAlias = alias))
        }
    }
}
