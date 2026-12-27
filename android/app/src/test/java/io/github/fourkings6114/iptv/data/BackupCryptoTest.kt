package io.github.fourkings6114.iptv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupCryptoTest {
    @Test
    fun encryptedBackupUsesPrefixedFormat() {
        val payload = BackupCrypto.encrypt("{\"schema\":6}", "correct horse battery staple")
        assertTrue(BackupCrypto.isEncrypted(payload))
        assertTrue(payload.startsWith(BackupCrypto.PREFIX))
        assertFalse(payload.contains("correct horse"))
    }

    @Test
    fun roundTripPreservesUnicodeAndStructure() {
        val plaintext = "{\"backup\":\"متن فارسی با ایموجی 🎬 و خط جدید\\nدوم\"}"
        val payload = BackupCrypto.encrypt(plaintext, "s3cret-päss")
        assertEquals(plaintext, BackupCrypto.decrypt(payload, "s3cret-päss"))
    }

    @Test
    fun identicalPlaintextsProduceDifferentCiphertexts() {
        val a = BackupCrypto.encrypt("same", "pw123456")
        val b = BackupCrypto.encrypt("same", "pw123456")
        assertFalse(a == b)
        assertEquals("same", BackupCrypto.decrypt(a, "pw123456"))
        assertEquals("same", BackupCrypto.decrypt(b, "pw123456"))
    }

    @Test
    fun wrongPasswordFailsClosed() {
        val payload = BackupCrypto.encrypt("secret-data", "right-password")
        try {
            BackupCrypto.decrypt(payload, "wrong-password")
            fail("decrypt with a wrong password must throw")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun tamperedPayloadFailsClosed() {
        val payload = BackupCrypto.encrypt("secret-data", "pw123456")
        val newline = payload.indexOf('\n')
        val body = payload.substring(newline + 1)
        val flipped = buildString {
            append(payload.substring(0, newline + 1))
            append(if (body.first() == 'A') 'B' else 'A')
            append(body.substring(1))
        }
        try {
            BackupCrypto.decrypt(flipped, "pw123456")
            fail("decrypt of a tampered payload must throw")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun plainJsonIsNotDetectedAsEncryptedAndEmptyPasswordIsRejected() {
        assertFalse(BackupCrypto.isEncrypted("{\"schema\":6,\"settings\":{}}"))
        try {
            BackupCrypto.encrypt("x", "")
            fail("empty password must be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            BackupCrypto.decrypt("{\"schema\":6}", "pw")
            fail("decrypting a plain payload must be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
