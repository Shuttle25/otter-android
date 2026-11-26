package app.ottermsg.core.data.location

import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.TestClock
import app.ottermsg.core.data.TestGraph
import app.ottermsg.core.data.eventually
import app.ottermsg.proto.v1.Content
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** M11 (D140, D142): the service's orchestrator applies the update policy, ends timed shares and stops orphans. */
@RunWith(RobolectricTestRunner::class)
class LiveSharesTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock)
    private val b = TestGraph(node, clock)
    private val shares = LiveShares(a.db, a.location, clock)
    /** A public landmark. */
    private val fix = Fix(557_558_000, 376_173_000, 12, fixMs = 1_800_000_000_000)

    @After fun tearDown() { a.close(); b.close() }

    private suspend fun direct(): Long {
        a.register(node.bootstrapLink(), "Анна", "anna").getOrThrow()
        a.online()
        b.register(a.invites.create().link, "Борис", "boris").getOrThrow()
        b.online()
        eventually(what = "inviter and invitee know each other") {
            a.db.contactDao().get(b.me.userId) != null && b.db.contactDao().get(a.me.userId)?.entryVersion?.let { it > 0 } == true
        }
        a.offline(); b.offline()
        return a.messages.conversationWith(b.me.userId)
    }

    private suspend fun updates() = a.db.outboxDao().all().map { Content.parseFrom(it.contentBytes) }.filter { it.hasLocationUpdate() }

    @Test fun movingFixesEveryTenSecondsSendAtMostEveryThirtySeconds() = runBlocking {
        val cid = direct()
        a.location.startLive(cid, fix, 3600)!!
        val sentAt = mutableListOf<Long>()
        var f = fix
        repeat(18) { i -> // 3 minutes at 5 m/s (50 m per 10 s, about 4497 x 1e-7 degrees of latitude)
            clock.advance(10_000)
            f = f.copy(latE7 = f.latE7 + 4_497, fixMs = f.fixMs + 10_000)
            val before = updates().size
            assertTrue(shares.onFix(f))
            if (updates().size > before) sentAt += i * 10_000L
        }
        assertTrue("some updates are sent", sentAt.size >= 4)
        assertTrue("at most one per 30 s: $sentAt", sentAt.zipWithNext().all { (x, y) -> y - x >= 30_000 })
        assertTrue(updates().none { it.locationUpdate.stopped })
    }

    @Test fun timedShareEndsAndServiceStops() = runBlocking {
        val cid = direct()
        val share = a.location.startLive(cid, fix, 900)!!
        assertTrue(shares.onFix(fix.copy(fixMs = fix.fixMs + 1_000)))
        clock.advance(901_000)
        assertFalse("no own share left: the service stops", shares.onFix(fix.copy(fixMs = fix.fixMs + 901_000)))
        assertTrue(a.db.liveLocationDao().get(share)!!.stopped)
        assertTrue(a.db.liveLocationDao().ownActive().isEmpty())
        assertFalse("standing still, the ticker alone ends it too", shares.expire())
    }

    @Test fun tickerEndsTimedShareWithoutFix() = runBlocking {
        val cid = direct()
        val share = a.location.startLive(cid, fix, 900)!!
        assertTrue(shares.expire())
        clock.advance(901_000)
        assertFalse(shares.expire())
        assertTrue(a.db.liveLocationDao().get(share)!!.stopped)
    }

    @Test fun stopOrphansStopsEveryOwnShare() = runBlocking {
        val cid = direct()
        val one = a.location.startLive(cid, fix, 900)!!
        val two = a.location.startLive(cid, fix, LocationCodec.UNTIL_STOPPED)!!
        val before = updates().size
        shares.stopOrphans()
        assertTrue(a.db.liveLocationDao().get(one)!!.stopped)
        assertTrue(a.db.liveLocationDao().get(two)!!.stopped)
        val stops = updates().drop(before)
        assertEquals(2, stops.size)
        assertTrue(stops.all { it.locationUpdate.stopped })
        assertFalse(shares.onFix(fix.copy(fixMs = fix.fixMs + 60_000)))
    }
}
