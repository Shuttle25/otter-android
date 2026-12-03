package app.ottermsg.core.signal

import app.ottermsg.proto.v1.PreKeyBundle
import com.google.protobuf.ByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** D163: a session started from a bundle published before a rotation works while the retired keys are kept (30 days). */
class RotationSessionTest {
    private val day = 24 * 3_600_000L
    private val t0 = 1_800_000_000_000L

    private class Party(name: Byte) {
        val userId = ByteArray(16) { name }
        val identity = IdentityKeys.fromSeed(ByteArray(32) { name })
        val store = OtterProtocolStore(identity, 1000 + name, InMemorySignalKeyValue())
        val sessions = SignalSessions(store, userId)
    }

    private fun bundle(p: Party, id: Int, nowMs: Long): PreKeyBundle {
        val signed = PreKeyFactory.signed(p.store, id, nowMs)
        val kyber = PreKeyFactory.kyberLastResort(p.store, id, nowMs)
        return PreKeyBundle.newBuilder().setUserId(ByteString.copyFrom(p.userId)).setDeviceId(1)
            .setRegistrationId(p.store.localRegistrationId).setIdentityPub(ByteString.copyFrom(p.identity.publicKey.serialize()))
            .setSignedPrekey(signed).setKyberPrekey(kyber).build() // last-resort only: no one-time key
    }

    /** Bob publishes id 1, Alice keeps that old bundle; Bob rotates to id 2 (id 1 retired at t0) and prunes at [ageMs]. */
    private fun messageFromOldBundleAfter(ageMs: Long): Pair<Party, () -> ByteArray> {
        val alice = Party(1); val bob = Party(2)
        val old = bundle(bob, 1, t0 - 8 * day)
        bundle(bob, 2, t0) // rotation: id 2 is current, id 1 retired at t0
        val retired = mapOf(1 to t0)
        val left = PreKeyRetention.prune(bob.store, retired, retired, current = 2, pending = null, nowMs = t0 + ageMs)
        if (ageMs < PreKeyRetention.KEEP_MS) assertEquals(retired, left.first) else assertTrue(left.first.isEmpty())

        alice.sessions.processBundle(old, bob.identity.publicKey.serialize())
        val m = alice.sessions.encrypt(alice.sessions.address(bob.userId), "старый ключ".toByteArray())
        return bob to { bob.sessions.decrypt(bob.sessions.address(alice.userId), m.first, m.second) }
    }

    @Test fun oldBundleWithin30DaysDecrypts() {
        val (bob, decrypt) = messageFromOldBundleAfter(29 * day)
        assertArrayEquals("старый ключ".toByteArray(), decrypt())
        assertTrue(bob.store.containsSignedPreKey(1) && bob.store.containsKyberPreKey(1))
    }

    @Test fun after30DaysFails() {
        val (bob, decrypt) = messageFromOldBundleAfter(31 * day)
        assertFalse(bob.store.containsSignedPreKey(1) || bob.store.containsKyberPreKey(1))
        assertTrue(bob.store.containsSignedPreKey(2) && bob.store.containsKyberPreKey(2)) // the current one is kept
        val e = runCatching { decrypt() }.exceptionOrNull()
        assertTrue("decrypt must fail without the retired key, got $e", e != null)
    }

    @Test fun currentAndPendingAreNeverPruned() {
        val bob = Party(3)
        bundle(bob, 5, t0); bundle(bob, 6, t0)
        val retired = mapOf(5 to 0L, 6 to 0L)
        val left = PreKeyRetention.prune(bob.store, retired, retired, current = 5, pending = 6, nowMs = t0)
        assertTrue(bob.store.containsSignedPreKey(5) && bob.store.containsKyberPreKey(5))
        assertTrue(bob.store.containsSignedPreKey(6) && bob.store.containsKyberPreKey(6))
        assertTrue(left.first.isEmpty() && left.second.isEmpty()) // not retired any more: they are in use
    }

    @Test fun idsWrapToTwoAndSkipStoredOnes() {
        val bob = Party(4)
        assertEquals(2, PreKeyRetention.next(0xFFFFFF))
        assertEquals(8, PreKeyRetention.next(7))
        bundle(bob, 1, t0); bundle(bob, 2, t0)
        assertEquals(3, PreKeyRetention.freeId(bob.store, 0xFFFFFF + 1)) // out of range -> 2, taken -> 3
        assertEquals(0xFFFFFF, PreKeyRetention.freeId(bob.store, 0xFFFFFF))
    }
}
