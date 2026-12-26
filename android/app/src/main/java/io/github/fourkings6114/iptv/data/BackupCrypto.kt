package io.github.fourkings6114.iptv.data

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based encryption for backup files (feature: encrypted backup export).
 *
 * Format: `4KINGS-ENCRYPTED-BACKUP-v1` + newline + Base64 of
 * `saltLen(1) || salt(16) || ivLen(1) || iv(12) || AES-256-GCM ciphertext`.
 * The key is derived with a hand-rolled PBKDF2-HMAC-SHA256 (210k iterations) so the
 * format behaves identically on every API level (the platform PBKDF2 needs API 26+)
 * and stays unit-testable on the JVM. Base64 is also hand-rolled for the same reason
 * (java.util.Base64 needs API 26+; minSdk is 24).
 *
 * Wrong passwords and tampered payloads fail closed: GCM authentication throws and
 * [decrypt] rethrows a generic [IllegalArgumentException] without leaking details.
 */
object BackupCrypto {
    const val PREFIX = "4KINGS-ENCRYPTED-BACKUP-v1"
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BYTES = 32
    private const val ITERATIONS = 210_000
    private const val GCM_TAG_BITS = 128
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun isEncrypted(text: String): Boolean = text.trimStart().startsWith(PREFIX)

    fun encrypt(plaintext: String, password: String): String {
        require(password.isNotEmpty()) { "Backup password must not be empty" }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + salt.size + 1 + iv.size + ciphertext.size)
        var offset = 0
        packed[offset++] = salt.size.toByte()
        salt.copyInto(packed, offset); offset += salt.size
        packed[offset++] = iv.size.toByte()
        iv.copyInto(packed, offset); offset += iv.size
        ciphertext.copyInto(packed, offset)
        return PREFIX + "\n" + Base64Codec.encode(packed)
    }

    fun decrypt(payload: String, password: String): String {
        require(password.isNotEmpty()) { "Backup password must not be empty" }
        val clean = payload.trim()
        require(isEncrypted(clean)) { "Not an encrypted 4Kings backup" }
        try {
            val body = clean.removePrefix(PREFIX).trim()
            val packed = Base64Codec.decode(body) ?: throw IllegalArgumentException("bad base64")
            var offset = 0
            val saltLen = packed[offset++].toInt() and 0xFF
            require(saltLen in 8..64 && offset + saltLen < packed.size) { "bad salt" }
            val salt = packed.copyOfRange(offset, offset + saltLen); offset += saltLen
            val ivLen = packed[offset++].toInt() and 0xFF
            require(ivLen in 8..32 && offset + ivLen <= packed.size) { "bad iv" }
            val iv = packed.copyOfRange(offset, offset + ivLen); offset += ivLen
            val ciphertext = packed.copyOfRange(offset, packed.size)
            val key = deriveKey(password, salt)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (_: Exception) {
            // Wrong password or tampered data — never reveal which.
            throw IllegalArgumentException("Invalid backup password or corrupted encrypted backup")
        }
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        // PBKDF2 with a single 32-byte block (dkLen == HMAC-SHA256 output length).
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val block = ByteArray(salt.size + 4)
        salt.copyInto(block)
        block[salt.size] = 0
        block[salt.size + 1] = 0
        block[salt.size + 2] = 0
        block[salt.size + 3] = 1
        var u = mac.doFinal(block)
        val result = u.copyOf()
        repeat(ITERATIONS - 1) {
            u = mac.doFinal(u)
            for (i in result.indices) result[i] = (result[i].toInt() xor u[i].toInt()).toByte()
        }
        return SecretKeySpec(result.copyOf(KEY_BYTES), "AES")
    }
}

/** Minimal standard-alphabet Base64 (no line wrapping) that works on every API level. */
internal object Base64Codec {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val DECODE_TABLE = IntArray(128) { -1 }.apply {
        ALPHABET.forEachIndexed { index, ch -> this[ch.code] = index }
    }

    fun encode(data: ByteArray): String {
        val out = StringBuilder((data.size + 2) / 3 * 4)
        var i = 0
        while (i < data.size) {
            val remaining = data.size - i
            val b0 = data[i].toInt() and 0xFF
            val b1 = if (remaining > 1) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (remaining > 2) data[i + 2].toInt() and 0xFF else 0
            out.append(ALPHABET[b0 ushr 2])
            out.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            out.append(if (remaining > 1) ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)] else '=')
            out.append(if (remaining > 2) ALPHABET[b2 and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun decode(text: String): ByteArray? {
        val clean = text.filterNot { it == '\n' || it == '\r' || it == ' ' || it == '\t' }
        if (clean.isEmpty() || clean.length % 4 != 0) return null
        val out = ArrayList<Byte>(clean.length / 4 * 3)
        var i = 0
        while (i < clean.length) {
            val chunk = clean.substring(i, i + 4)
            val padding = chunk.count { it == '=' }
            if (padding > 2) return null
            val values = IntArray(4)
            for (j in 0 until 4) {
                val ch = chunk[j]
                values[j] = if (ch == '=') 0 else {
                    if (ch.code >= 128) return null
                    DECODE_TABLE[ch.code].also { if (it < 0) return null }
                }
            }
            val triple = (values[0] shl 18) or (values[1] shl 12) or (values[2] shl 6) or values[3]
            out.add((triple ushr 16).toByte())
            if (padding < 2) out.add((triple ushr 8).toByte())
            if (padding < 1) out.add(triple.toByte())
            i += 4
        }
        return out.toByteArray()
    }
}
