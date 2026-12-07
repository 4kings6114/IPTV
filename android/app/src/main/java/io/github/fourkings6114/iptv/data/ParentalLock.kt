package io.github.fourkings6114.iptv.data

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Pure-JVM salted PBKDF2-HMAC-SHA256 4-digit PIN helper for Parental Controls.
 *
 * - Newly created PINs use PBKDF2-HMAC-SHA256 (120,000 iterations, 256-bit key).
 * - Legacy 64-hex 2,048-round SHA-256 hashes remain verifiable for seamless upgrade.
 * - Constant-time comparison (`MessageDigest.isEqual`) avoids timing leaks.
 * - Progressive in-memory lockout slows interactive brute-force across dialog re-opens.
 */
object ParentalLock {
    private const val PBKDF2_PREFIX = "pbkdf2$"
    private const val PBKDF2_ALGO = "PBKDF2WithHmacSHA256"
    private const val PBKDF2_ITERATIONS = 120_000
    private const val PBKDF2_KEY_BITS = 256
    private const val LEGACY_SHA256_ROUNDS = 2048
    private const val FREE_ATTEMPTS = 5
    private const val MAX_LOCKOUT_MS = 300_000L

    private val PIN_REGEX = Regex("^[0-9]{4}$")
    private val KIDS_TOKENS = listOf(
        "kid", "child", "cartoon", "anim", "disney", "nick", "baby", "junior", "toon", "family",
        "کودک", "کارتون", "انیمیشن", "نوجوان", "خانواده", "پویا", "نهال",
    )

    private val attemptLock = Any()
    private var failedAttempts = 0
    private var lockoutUntilMs = 0L

    fun isValidPin(pin: String): Boolean = PIN_REGEX.matches(pin)

    fun generateSalt(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun hashPin(pin: String, salt: String): String {
        require(isValidPin(pin)) { "PIN must be exactly 4 digits" }
        val derived = pbkdf2(pin, salt, PBKDF2_ITERATIONS)
        return "pbkdf2\$" + PBKDF2_ITERATIONS + "\$" + derived.toHex()
    }

    /** Computes the v0.3/v0.4.1 legacy hash format strictly for migration & compatibility tests. */
    internal fun legacyHashPin(pin: String, salt: String): String {
        require(isValidPin(pin)) { "PIN must be exactly 4 digits" }
        val md = MessageDigest.getInstance("SHA-256")
        var buf = "$salt:4kings_parental:$pin".toByteArray(Charsets.UTF_8)
        repeat(LEGACY_SHA256_ROUNDS) {
            md.reset()
            buf = md.digest(buf)
        }
        return buf.toHex()
    }

    fun needsHashUpgrade(storedHash: String): Boolean =
        storedHash.length == 64 && !storedHash.startsWith(PBKDF2_PREFIX)

    fun verifyPin(pin: String, salt: String, storedHash: String): Boolean {
        if (!isValidPin(pin) || salt.isBlank() || storedHash.isBlank()) return false
        if (storedHash.startsWith(PBKDF2_PREFIX)) {
            val parts = storedHash.split('$')
            if (parts.size != 3) return false
            val iters = parts[1].toIntOrNull() ?: return false
            val expectedHex = parts[2]
            if (iters !in 10_000..500_000 || expectedHex.length != 64) return false
            val actualHex = pbkdf2(pin, salt, iters).toHex()
            return MessageDigest.isEqual(
                actualHex.toByteArray(Charsets.US_ASCII),
                expectedHex.lowercase().toByteArray(Charsets.US_ASCII),
            )
        }
        if (storedHash.length != 64) return false
        val actual = legacyHashPin(pin, salt)
        return MessageDigest.isEqual(
            actual.toByteArray(Charsets.US_ASCII),
            storedHash.lowercase().toByteArray(Charsets.US_ASCII),
        )
    }

    /** Records an incorrect PIN entry and returns lockout seconds to enforce (0 if under threshold). */
    fun recordFailedAttempt(nowMs: Long = System.currentTimeMillis()): Int = synchronized(attemptLock) {
        failedAttempts++
        if (failedAttempts < FREE_ATTEMPTS) return 0
        val step = (failedAttempts - FREE_ATTEMPTS).coerceAtMost(5)
        val cooldownMs = (15_000L shl step).coerceAtMost(MAX_LOCKOUT_MS)
        lockoutUntilMs = maxOf(lockoutUntilMs, nowMs + cooldownMs)
        ((lockoutUntilMs - nowMs + 999L) / 1000L).toInt().coerceAtLeast(1)
    }

    fun resetAttempts() = synchronized(attemptLock) {
        failedAttempts = 0
        lockoutUntilMs = 0L
    }

    fun remainingLockoutSec(nowMs: Long = System.currentTimeMillis()): Int = synchronized(attemptLock) {
        val rem = lockoutUntilMs - nowMs
        if (rem <= 0L) 0 else ((rem + 999L) / 1000L).toInt()
    }

    fun isChannelKidsFriendly(channel: Channel): Boolean {
        val hay = "${channel.group} ${channel.cleanName}".lowercase()
        return KIDS_TOKENS.any { it in hay }
    }

    fun isChannelLocked(
        channel: Channel,
        settings: UserSettings,
        override: ChannelOverride?,
        folders: List<FavoriteFolder>,
        folderChannelMap: Map<String, Set<String>>,
    ): Boolean {
        if (!settings.parentalEnabled || settings.parentalPinHash.isBlank()) return false
        if (override?.locked == true) return true
        if (channel.group in settings.lockedGroups) return true
        for (f in folders) {
            if (f.isLocked && folderChannelMap[f.id]?.contains(channel.key) == true) return true
        }
        if (settings.kidsMode && !isChannelKidsFriendly(channel)) return true
        return false
    }

    private fun pbkdf2(pin: String, salt: String, iterations: Int): ByteArray {
        val saltBytes = "$salt:4kings_parental_v2".toByteArray(Charsets.UTF_8)
        val spec = PBEKeySpec(pin.toCharArray(), saltBytes, iterations, PBKDF2_KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGO).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
