package io.github.fourkings6114.iptv.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware/OS-backed AES-256-GCM secret storage using `AndroidKeyStore` (`minSdk = 24`).
 *
 * Keeps parental PIN hash/salt and the WebDAV endpoint, username and password in a dedicated
 * `fourkings_secrets.xml` SharedPreferences file that is explicitly excluded from Android
 * cloud backups and device transfers. The same Keystore key also encrypts playlist Cookie and
 * Authorization blobs before they are written into the app-private channel database.
 */
class SecureCredentialStore(context: Context) {
    private val secretPrefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun putSecret(key: String, plaintext: String): Boolean {
        if (plaintext.isEmpty()) {
            return runCatching {
                secretPrefs.edit().remove(key).commit() && secretPrefs.getString(key, null) == null
            }.getOrDefault(false)
        }
        val encoded = runCatching { encrypt(plaintext) }.getOrNull() ?: return false
        return runCatching {
            secretPrefs.edit().putString(key, encoded).commit() && secretPrefs.getString(key, null) == encoded
        }.getOrDefault(false)
    }

    fun getSecret(key: String): String {
        val raw = secretPrefs.getString(key, null).orEmpty()
        if (raw.isEmpty()) return ""
        return runCatching { decrypt(raw) }.getOrDefault("")
    }

    fun removeSecret(key: String) {
        runCatching { secretPrefs.edit().remove(key).commit() }
    }

    /** Encrypts a value for storage in another app-private file or database column. */
    fun encryptForLocalStorage(plaintext: String): String? =
        if (plaintext.isEmpty()) "" else runCatching { encrypt(plaintext) }.getOrNull()

    /** Decrypts an app-private encrypted blob; malformed data or a missing device key returns empty. */
    fun decryptFromLocalStorage(encoded: String): String =
        if (encoded.isEmpty()) "" else runCatching { decrypt(encoded) }.getOrDefault("")

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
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

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + iv.size + ciphertext.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(ciphertext, 0, packed, 1 + iv.size, ciphertext.size)
        return VERSION_PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        if (!encoded.startsWith(VERSION_PREFIX)) return ""
        val packed = Base64.decode(encoded.removePrefix(VERSION_PREFIX), Base64.NO_WRAP)
        if (packed.size < 1 + 12 + 16) return ""
        val ivLen = packed[0].toInt() and 0xFF
        if (ivLen < 12 || ivLen > 16 || packed.size <= 1 + ivLen + 16) return ""
        val iv = packed.copyOfRange(1, 1 + ivLen)
        val ciphertext = packed.copyOfRange(1 + ivLen, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    companion object {
        const val PREFS_NAME = "fourkings_secrets"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "fourkings_tv_secrets_aes_gcm_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val VERSION_PREFIX = "v1:"
        private const val GCM_TAG_BITS = 128
    }
}
