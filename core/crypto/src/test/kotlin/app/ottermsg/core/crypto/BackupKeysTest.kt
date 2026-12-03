package app.ottermsg.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class BackupKeysTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun argon2idMatchesRfc9106() {
        // RFC 9106 §5.3: Argon2id, m=32 KiB, t=3, p=4, password 32×01, salt 16×02, secret 8×03, ad 12×04
        val tag = BackupKeys.argon2id(ByteArray(32) { 1 }, ByteArray(16) { 2 }, mKib = 32, t = 3, p = 4, outLen = 32,
            secret = ByteArray(8) { 3 }, ad = ByteArray(12) { 4 })
        assertArrayEquals(hex("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659"), tag)
    }

    @Test fun derivesSeparateKeysAndVerifier() {
        val salt = ByteArray(16) { 7 }
        val k = BackupKeys.derive("корова-лодка-зима-7", salt, mKib = 1024, t = 1, p = 1) // small params: fast test
        assertEquals(32, k.backupKey.size); assertEquals(32, k.authSecret.size)
        assertFalse(k.backupKey.contentEquals(k.authSecret))
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(k.authSecret), k.verifier)
        val again = BackupKeys.derive("корова-лодка-зима-7", salt, mKib = 1024, t = 1, p = 1)
        assertArrayEquals(k.backupKey, again.backupKey)
        val other = BackupKeys.derive("корова-лодка-зима-8", salt, mKib = 1024, t = 1, p = 1)
        assertFalse(k.backupKey.contentEquals(other.backupKey))
        assertEquals(16, BackupKeys.newSalt().size)
    }

    @Test fun onlyKnownProfilesMatch() {
        assertEquals(BackupKeys.Profile.P1, BackupKeys.Profile.match(65536, 3, 1, 16))
        assertNull(BackupKeys.Profile.match(8, 1, 1, 16))          // cheap: offline guessing
        assertNull(BackupKeys.Profile.match(4_194_304, 3, 1, 16))  // huge: out of memory
        assertNull(BackupKeys.Profile.match(65536, 1, 1, 16))
        assertNull(BackupKeys.Profile.match(65536, 3, 4, 16))
        assertNull(BackupKeys.Profile.match(65536, 3, 1, 8))
        assertThrows(IllegalArgumentException::class.java) { BackupKeys.derive("x", ByteArray(15), BackupKeys.Profile.P1) }
    }

    /** D168: profile 2 (128 MiB, t 4, p 1) is in the fixed table and is what new passwords use; near misses are refused. */
    @Test fun p2Matches() {
        val p2 = BackupKeys.Profile.match(131072, 4, 1, 16)
        assertEquals("P2", p2?.name)
        assertEquals(listOf(131072, 4, 1), listOf(p2!!.mKib, p2.t, p2.p))
        assertEquals(BackupKeys.Profile.P1, BackupKeys.Profile.match(65536, 3, 1, 16)) // old backups still restore
        assertEquals(p2, BackupKeys.Profile.CURRENT)
        assertNull(BackupKeys.Profile.match(131072, 3, 1, 16))
        assertNull(BackupKeys.Profile.match(131072, 4, 2, 16))
        assertNull(BackupKeys.Profile.match(65536, 4, 1, 16))
        assertNull(BackupKeys.Profile.match(131072, 4, 1, 15))
        assertThrows(IllegalArgumentException::class.java) { BackupKeys.derive("x", ByteArray(8), p2) }
    }

    /** D168: one INFO line per profile derivation, tag "otter-kdf": time and heap, never the password or salt. */
    @Test fun derivationLogsTimeAndHeapOnly() {
        val records = mutableListOf<java.util.logging.LogRecord>()
        val logger = java.util.logging.Logger.getLogger("otter-kdf")
        val handler = object : java.util.logging.Handler() {
            override fun publish(r: java.util.logging.LogRecord) { records += r }
            override fun flush() {}
            override fun close() {}
        }
        val oldLevel = logger.level
        logger.level = null; logger.addHandler(handler) // inherited default level (INFO), as on a phone
        try {
            val salt = ByteArray(16) { 0x5a }
            BackupKeys.derive("секретный-пароль", salt, BackupKeys.Profile.P1)
            assertEquals(1, records.size)
            val msg = records.single().message
            assertEquals(java.util.logging.Level.INFO, records.single().level) // INFO: reaches logcat on release builds
            assertTrue(msg, msg.startsWith("otter-kdf profile=P1 ms=") && "heapUsedMiB=" in msg)
            assertFalse("секретный" in msg); assertFalse("5a5a" in msg.lowercase())
        } finally { logger.removeHandler(handler); logger.level = oldLevel }
    }
}
