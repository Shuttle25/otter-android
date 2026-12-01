package app.ottermsg.core.data

import app.ottermsg.core.data.signal.SignedPrekeyRotation
import app.ottermsg.core.network.NodeApi
import app.ottermsg.proto.v1.PreKeys
import app.ottermsg.proto.v1.Record
import app.ottermsg.proto.v1.RecordBody
import app.ottermsg.proto.v1.RecordType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

/** D163: signed EC + Kyber last-resort prekeys rotate every 7 days; replaced ones are kept 30 days. */
@RunWith(RobolectricTestRunner::class)
class SignedPrekeyRotationTest {
    private val day = 24 * 3_600_000L
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock)

    @After fun tearDown() = a.close()

    /** Records every PREKEYS upload; fails them while [failing]. */
    private inner class Recording(private val api: NodeApi) : NodeApi by api {
        val uploads = mutableListOf<Record>()
        @Volatile var failing = false
        override suspend fun uploadPrekeys(record: Record) {
            if (failing) throw IOException("connection lost")
            api.uploadPrekeys(record); uploads += record
        }
    }

    private suspend fun registered(): Recording {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        a.online()
        return Recording(a.session!!)
    }

    private fun body(r: Record) = RecordBody.parseFrom(r.body)
    private fun payload(r: Record) = PreKeys.parseFrom(body(r).payload)

    /** The signed / Kyber prekey another member gets for us. */
    private suspend fun served(): Pair<Int, Int> {
        val other = node.connect()
        other.login(a.me.userId, a.me.accountKey, 0, app.ottermsg.proto.v1.ClientKind.PHONE)
        return other.fetchPrekeys(a.me.userId, 1).let { it.signedPrekey.id to it.kyberPrekey.id }.also { other.close() }
    }

    private suspend fun has(id: Int) = a.signal.withSessions { s, _ -> s.containsSignedPreKey(id) to s.containsKyberPreKey(id) }

    @Test fun notDueSendsNothing() = runBlocking {
        val api = registered()
        val registeredAt = a.settings.signedPrekeyRotatedMs()
        assertTrue("registration sets rotated_ms", registeredAt > 0)
        assertEquals(2, a.settings.signedPrekeyNextId())
        clock.advance(7 * day - 60_000)
        a.rotation.rotateIfDue(api)
        assertTrue(api.uploads.isEmpty())
        assertEquals(registeredAt, a.settings.signedPrekeyRotatedMs())
        assertEquals(1 to 1, served())
    }

    @Test fun dueRotatesOnceAndPublishesBoth() = runBlocking {
        val api = registered()
        clock.advance(7 * day + 1)
        val before = clock.now()
        a.rotation.rotateIfDue(api)
        val after = clock.now()
        assertEquals(1, api.uploads.size)
        val r = api.uploads.single()
        assertEquals(RecordType.PREKEYS, body(r).type)
        assertTrue("createdMs = now", body(r).createdMs in before..after)
        val p = payload(r)
        assertEquals(2, p.signedPrekey.id); assertEquals(2, p.kyberPrekey.id)
        assertTrue(p.oneTimeList.isEmpty())
        assertEquals(a.settings.installedMs(), p.installedMs)
        assertTrue(a.settings.signedPrekeyRotatedMs() in before..after)
        assertEquals(3, a.settings.signedPrekeyNextId())
        assertEquals(null, a.settings.pendingSignedRotation())
        assertEquals(2 to 2, served())
        assertEquals(true to true, has(1)) // replaced, kept 30 days
        assertTrue(a.settings.retiredSignedPrekeys().containsKey(1) && a.settings.retiredKyberPrekeys().containsKey(1))

        a.rotation.rotateIfDue(api) // once per 7 days
        clock.advance(6 * day)
        a.rotation.rotateIfDue(api)
        assertEquals(1, api.uploads.size)
    }

    @Test fun loginRotatesWhenDue() = runBlocking {
        registered()
        clock.advance(8 * day)
        a.online() // the sync engine rotates right after the one-time refill
        assertEquals(2 to 2, served())
    }

    @Test fun failedUploadRepublishesSameKeys() = runBlocking {
        val api = registered()
        val registeredAt = a.settings.signedPrekeyRotatedMs()
        clock.advance(8 * day)
        api.failing = true
        assertTrue(runCatching { a.rotation.rotateIfDue(api) }.isFailure)
        assertEquals("rotated_ms only after the node accepted", registeredAt, a.settings.signedPrekeyRotatedMs())
        assertEquals(2, a.settings.pendingSignedRotation())
        val stored = a.signal.withSessions { s, _ -> s.loadSignedPreKey(2).serialize() to s.loadKyberPreKey(2).serialize() }
        assertEquals(1 to 1, served())

        // the process dies; a new instance on the same database publishes the same pending keys
        api.failing = false
        clock.advance(day)
        val restarted = SignedPrekeyRotation(a.accounts, a.settings, a.signal, clock)
        restarted.rotateIfDue(api)
        assertEquals(1, api.uploads.size)
        val p = payload(api.uploads.single())
        assertEquals(2, p.signedPrekey.id); assertEquals(2, p.kyberPrekey.id)
        val again = a.signal.withSessions { s, _ -> s.loadSignedPreKey(2).serialize() to s.loadKyberPreKey(2).serialize() }
        assertArrayEquals(stored.first, again.first); assertArrayEquals(stored.second, again.second)
        assertArrayEquals(a.signal.withSessions { s, _ -> s.loadSignedPreKey(2).keyPair.publicKey.serialize() }, p.signedPrekey.publicKey.toByteArray())
        assertFalse(has(3).first || has(3).second) // no second pair minted
        assertEquals(null, a.settings.pendingSignedRotation())
        assertEquals(3, a.settings.signedPrekeyNextId())
        assertEquals(2 to 2, served())
    }

    @Test fun pendingMarkerWithoutKeysRegeneratesUnderTheSameId() = runBlocking {
        val api = registered()
        clock.advance(8 * day)
        a.settings.setPendingSignedRotation(5) // died after the marker, before the keys were stored
        a.rotation.rotateIfDue(api)
        val p = payload(api.uploads.single())
        assertEquals(5, p.signedPrekey.id); assertEquals(5, p.kyberPrekey.id)
        assertEquals(true to true, has(5))
        assertEquals(6, a.settings.signedPrekeyNextId())
    }

    @Test fun idsWrapToTwo() = runBlocking {
        val api = registered()
        a.settings.setSignedPrekeyNextId(0xFFFFFF)
        clock.advance(8 * day)
        a.rotation.rotateIfDue(api)
        assertEquals(0xFFFFFF, payload(api.uploads.last()).signedPrekey.id)
        assertEquals(2, a.settings.signedPrekeyNextId())
        clock.advance(8 * day)
        a.rotation.rotateIfDue(api)
        assertEquals(2, payload(api.uploads.last()).signedPrekey.id)
        assertEquals(2, payload(api.uploads.last()).kyberPrekey.id)
        assertEquals(3, a.settings.signedPrekeyNextId())
    }

    @Test fun retiredKeysDeletedAfter30Days() = runBlocking {
        val api = registered()
        clock.advance(8 * day)
        a.rotation.rotateIfDue(api) // 1 -> 2, id 1 retired now
        clock.advance(29 * day)
        a.rotation.rotateIfDue(api) // 2 -> 3
        assertEquals(true to true, has(1)) // 29 days: kept
        clock.advance(2 * day)
        a.rotation.rotateIfDue(api) // not due; prunes
        assertEquals(2, api.uploads.size)
        assertEquals(false to false, has(1))
        assertEquals(true to true, has(2))
        assertEquals(true to true, has(3))
        assertFalse(a.settings.retiredSignedPrekeys().containsKey(1) || a.settings.retiredKyberPrekeys().containsKey(1))

        // the current key is never deleted, even if it is listed as retired
        a.settings.setRetiredSignedPrekeys(mapOf(3 to 0L))
        a.settings.setRetiredKyberPrekeys(mapOf(3 to 0L))
        a.rotation.rotateIfDue(api)
        assertEquals(true to true, has(3))
    }

    @Test fun reclaimRestartsAtIdOneAndRetiresTheRest() = runBlocking {
        val api = registered()
        clock.advance(8 * day)
        a.rotation.rotateIfDue(api) // current 2
        a.offline()
        a.guard.reclaim() // «Этот телефон снова главный»: the next login publishes id 1 again
        val before = clock.now()
        a.online()
        assertEquals(1 to 1, served())
        assertEquals(1, a.settings.signedPrekeyCurrentId())
        assertEquals(2, a.settings.signedPrekeyNextId())
        assertTrue(a.settings.signedPrekeyRotatedMs() > before)
        assertTrue(a.settings.retiredSignedPrekeys().containsKey(2) && a.settings.retiredKyberPrekeys().containsKey(2))
        assertFalse(a.settings.retiredSignedPrekeys().containsKey(1))
        // the next rotation skips the retired id 2, which is still stored
        clock.advance(8 * day)
        val again = Recording(a.session!!)
        a.rotation.rotateIfDue(again)
        assertEquals(3, payload(again.uploads.single()).signedPrekey.id)
    }
}
