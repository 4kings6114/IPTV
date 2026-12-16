package io.github.fourkings6114.iptv.data

import java.io.ByteArrayOutputStream
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Portable authenticated encryption for local and WebDAV backup JSON files. */
object BackupEncryption {
    private const val FORMAT = "4kings-tv-encrypted-backup"
    private const val VERSION = 1
    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 310_000
    private const val MIN_ITERATIONS = 100_000
    private const val MAX_ITERATIONS = 1_000_000
    private const val MIN_PASSWORD_CHARS = 8
    private const val BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val base64DecodeTable = IntArray(128) { -1 }.apply {
        BASE64_ALPHABET.forEachIndexed { index, char -> this[char.code] = index }
    }
    private val aad = "$FORMAT:$VERSION".toByteArray(Charsets.UTF_8)
    private val random = SecureRandom()

    fun isEncrypted(payload: String): Boolean {
        if (payload.length > BackupJsonCodec.MAX_BACKUP_BYTES) return false
        if (runCatching { payload.toByteArray(Charsets.UTF_8).size > BackupJsonCodec.MAX_BACKUP_BYTES }.getOrDefault(true)) {
            return false
        }
        return runCatching {
            val envelope = JSONObject(payload)
            val keys = mutableSetOf<String>()
            val iterator = envelope.keys()
            while (iterator.hasNext()) keys += iterator.next()
            val expectedKeys = setOf("format", "version", "kdf", "iterations", "cipher", "salt", "iv", "ciphertext")
            val iterations = envelope.optInt("iterations", -1)
            envelope.optString("format") == FORMAT &&
                envelope.optInt("version", -1) == VERSION &&
                envelope.optString("kdf") == KDF &&
                envelope.optString("cipher") == "AES-256-GCM" &&
                iterations in MIN_ITERATIONS..MAX_ITERATIONS &&
                keys == expectedKeys &&
                decodeBase64(envelope.getString("salt")).size == SALT_BYTES &&
                decodeBase64(envelope.getString("iv")).size == IV_BYTES &&
                decodeBase64(envelope.getString("ciphertext")).size in (TAG_BITS / 8)..BackupJsonCodec.MAX_BACKUP_BYTES
        }.getOrDefault(false)
    }

    fun encrypt(plainJson: String, password: String): String {
        require(password.length >= MIN_PASSWORD_CHARS) { "Backup password must be at least 8 characters" }
        BackupJsonCodec.validateSize(plainJson)
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val key = deriveKey(password, salt, ITERATIONS)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val envelope = JSONObject().apply {
            put("format", FORMAT)
            put("version", VERSION)
            put("kdf", KDF)
            put("iterations", ITERATIONS)
            put("cipher", "AES-256-GCM")
            put("salt", encodeBase64(salt))
            put("iv", encodeBase64(iv))
            put("ciphertext", encodeBase64(ciphertext))
        }.toString()
        BackupJsonCodec.validateSize(envelope)
        return envelope
    }

    /** Returns legacy plaintext backups unchanged; encrypted files require their passphrase. */
    fun decryptIfEncrypted(payload: String, password: String? = null): String {
        BackupJsonCodec.validateSize(payload)
        if (!isEncrypted(payload)) return payload
        require(!password.isNullOrEmpty()) { "This backup is encrypted; enter its password" }
        val envelope = JSONObject(payload)
        require(envelope.optInt("version", -1) == VERSION) { "Unsupported encrypted backup version" }
        require(envelope.optString("kdf") == KDF) { "Unsupported backup key derivation" }
        require(envelope.optString("cipher") == "AES-256-GCM") { "Unsupported backup encryption" }
        val iterations = envelope.optInt("iterations", -1)
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Invalid backup encryption parameters" }
        val salt = decodeField(envelope, "salt", SALT_BYTES)
        val iv = decodeField(envelope, "iv", IV_BYTES)
        val ciphertext = runCatching { decodeBase64(envelope.getString("ciphertext")) }
            .getOrElse { throw IllegalArgumentException("Invalid encrypted backup", it) }
        require(ciphertext.size in (TAG_BITS / 8)..BackupJsonCodec.MAX_BACKUP_BYTES) {
            "Invalid encrypted backup size"
        }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad)
        val plain = try {
            cipher.doFinal(ciphertext)
        } catch (error: AEADBadTagException) {
            throw IllegalArgumentException("Wrong password or damaged backup", error)
        }
        require(plain.size <= BackupJsonCodec.MAX_BACKUP_BYTES) { "Backup exceeds 2 MiB safety limit" }
        return plain.toString(Charsets.UTF_8).also(BackupJsonCodec::validateSize)
    }

    private fun decodeField(envelope: JSONObject, name: String, expectedBytes: Int): ByteArray {
        val value = runCatching { decodeBase64(envelope.getString(name)) }
            .getOrElse { throw IllegalArgumentException("Invalid encrypted backup", it) }
        require(value.size == expectedBytes) { "Invalid encrypted backup parameters" }
        return value
    }

    private fun encodeBase64(bytes: ByteArray): String {
        val alphabet = BASE64_ALPHABET
        val output = StringBuilder((bytes.size * 4 + 2) / 3)
        var index = 0
        while (index < bytes.size) {
            val first = bytes[index++].toInt() and 0xff
            val hasSecond = index < bytes.size
            val second = if (hasSecond) bytes[index++].toInt() and 0xff else 0
            val hasThird = index < bytes.size
            val third = if (hasThird) bytes[index++].toInt() and 0xff else 0
            output.append(alphabet[first ushr 2])
            output.append(alphabet[((first and 0x03) shl 4) or (second ushr 4)])
            if (hasSecond) output.append(alphabet[((second and 0x0f) shl 2) or (third ushr 6)])
            if (hasThird) output.append(alphabet[third and 0x3f])
        }
        return output.toString()
    }

    private fun decodeBase64(value: String): ByteArray {
        require(value.length <= BackupJsonCodec.MAX_BACKUP_BYTES * 2 && value.none { it.isWhitespace() }) {
            "Invalid encrypted backup"
        }
        val paddingIndex = value.indexOf('=')
        val clean = if (paddingIndex >= 0) {
            val padding = value.length - paddingIndex
            require(value.substring(paddingIndex).all { it == '=' } && padding in 1..2 && value.length % 4 == 0) {
                "Invalid encrypted backup"
            }
            require((padding == 1 && paddingIndex % 4 == 3) || (padding == 2 && paddingIndex % 4 == 2)) {
                "Invalid encrypted backup"
            }
            value.substring(0, paddingIndex)
        } else value
        require(clean.length % 4 != 1) { "Invalid encrypted backup" }
        val output = ByteArrayOutputStream((clean.length * 3) / 4)
        var accumulator = 0
        var bits = 0
        for (char in clean) {
            val code = char.code
            val digit = if (code in base64DecodeTable.indices) base64DecodeTable[code] else -1
            require(digit >= 0) { "Invalid encrypted backup" }
            accumulator = (accumulator shl 6) or digit
            bits += 6
            if (bits >= 8) {
                bits -= 8
                output.write((accumulator ushr bits) and 0xff)
                accumulator = accumulator and ((1 shl bits) - 1)
            }
        }
        require(accumulator == 0) { "Invalid encrypted backup" }
        return output.toByteArray()
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val passwordChars = password.toCharArray()
        val spec = PBEKeySpec(passwordChars, salt, iterations, KEY_BITS)
        passwordChars.fill('\u0000')
        return try {
            val keyBytes = SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
            try {
                SecretKeySpec(keyBytes, "AES")
            } finally {
                keyBytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    internal fun minPasswordCharsForTests(): Int = MIN_PASSWORD_CHARS
}
