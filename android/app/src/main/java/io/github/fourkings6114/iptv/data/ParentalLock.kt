package io.github.fourkings6114.iptv.data

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-JVM salted SHA-256 4-digit PIN helper for Parental Controls.
 * Never persists plaintext PINs; constant-time comparison avoids timing leaks.
 */
object ParentalLock {
    private val PIN_REGEX = Regex("^[0-9]{4}$")
    private val KIDS_TOKENS = listOf(
        "kid", "child", "cartoon", "anim", "disney", "nick", "baby", "junior", "toon", "family",
        "کودک", "کارتون", "انیمیشن", "نوجوان", "خانواده", "پویا", "نهال",
    )

    fun isValidPin(pin: String): Boolean = PIN_REGEX.matches(pin)

    fun generateSalt(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun hashPin(pin: String, salt: String): String {
        require(isValidPin(pin)) { "PIN must be exactly 4 digits" }
        val md = MessageDigest.getInstance("SHA-256")
        var buf = "$salt:4kings_parental:$pin".toByteArray(Charsets.UTF_8)
        // Iterative stretching (2048 rounds — negligible on phone/JVM, raises offline cost)
        repeat(2048) {
            md.reset()
            buf = md.digest(buf)
        }
        return buf.joinToString("") { "%02x".format(it) }
    }

    fun verifyPin(pin: String, salt: String, storedHash: String): Boolean {
        if (!isValidPin(pin) || salt.isBlank() || storedHash.length != 64) return false
        val actual = hashPin(pin, salt)
        var diff = 0
        for (i in 0 until 64) {
            diff = diff or (actual[i].code xor storedHash[i].code)
        }
        return diff == 0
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
}
