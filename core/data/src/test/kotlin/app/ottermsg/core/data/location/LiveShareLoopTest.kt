package app.ottermsg.core.data.location

import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.TestClock
import app.ottermsg.core.data.TestGraph
import app.ottermsg.core.data.eventually
import app.ottermsg.proto.v1.Content
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger

/** D142: the service loop ends with the last share, re-checks on a nudge and never loses a share started while ending. */
@RunWith(RobolectricTestRunner::class)
class LiveShareLoopTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock)
    private val b = TestGraph(node, clock)
    private val shares = LiveShares(a.db, a.location, clock)
    /** A public landmark. */
    private val fix = Fix(557_558_000, 376_173_000, 12, fixMs = 1_800_000_000_000)

    private class FakePositions(val next: (Int) -> Flow<Fix>) : PositionSource {
        val calls = AtomicInteger()
        override fun fixes(intervalMs: Long): Flow<Fix> = next(calls.incrementAndGet())
        override suspend fun current(): Fix? = null
    }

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

    @Test fun noShareEndsAtOnce() = runBlocking {
        val positions = FakePositions { flow { awaitCancellation() } }
        withTimeout(5_000) { LiveShareLoop(shares, positions, tickMs = 3_600_000).run() }
        assertEquals("no positions asked for", 0, positions.calls.get())
    }

    @Test fun fixesGoOutAndNudgeEndsLoopAfterLastStop() = runBlocking {
        val cid = direct()
        val share = a.location.startLive(cid, fix, 3600)!!
        val fixes = Channel<Fix>(Channel.UNLIMITED)
        val loop = LiveShareLoop(shares, FakePositions { fixes.receiveAsFlow() }, tickMs = 3_600_000)
        val running = async(Dispatchers.Default) { loop.run() }
        clock.advance(40_000)
        fixes.send(fix.copy(latE7 = fix.latE7 + 5_000, fixMs = fix.fixMs + 40_000))
        eventually(what = "the update is queued") { updates().any { !it.locationUpdate.stopped } }
        assertTrue(running.isActive)
        a.location.stop(share)
        loop.nudge() // the hour-long ticker would be far too late
        withTimeout(5_000) { running.await() }
    }

    @Test fun shareStartedWhileEndingKeepsLoopRunning() = runBlocking {
        val cid = direct()
        val first = a.location.startLive(cid, fix, 3600)!!
        var second: ByteArray? = null
        lateinit var loop: LiveShareLoop
        val positions = FakePositions { n ->
            flow {
                try { awaitCancellation() } finally {
                    // the user starts a new share exactly while the loop is ending (after its last check)
                    if (n == 1) withContext(NonCancellable) { second = a.location.startLive(cid, fix, 900); loop.nudge() }
                }
            }
        }
        loop = LiveShareLoop(shares, positions, tickMs = 3_600_000)
        val running = async(Dispatchers.Default) { loop.run() }
        eventually(what = "positions requested") { positions.calls.get() == 1 }
        a.location.stop(first)
        loop.nudge()
        eventually(what = "the loop runs again for the new share") { positions.calls.get() == 2 }
        delay(100)
        assertTrue(running.isActive)
        assertFalse(a.db.liveLocationDao().get(second!!)!!.stopped)
        a.location.stop(second!!)
        loop.nudge()
        withTimeout(5_000) { running.await() }
        assertFalse(loop.takeNudge())
    }

    @Test fun lostPermissionStopsEveryShare() = runBlocking {
        val cid = direct()
        val share = a.location.startLive(cid, fix, 3600)!!
        withTimeout(5_000) { LiveShareLoop(shares, FakePositions { flow { throw SecurityException("revoked") } }).run() }
        assertTrue(a.db.liveLocationDao().get(share)!!.stopped)
        assertTrue(updates().single().locationUpdate.stopped)
    }
}
