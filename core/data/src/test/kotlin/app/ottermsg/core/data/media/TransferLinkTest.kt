package app.ottermsg.core.data.media

import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.TestClock
import app.ottermsg.core.data.TestGraph
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** D148: the transfer service's lease is the engine's `transfer` tag; a second release is harmless. */
@RunWith(RobolectricTestRunner::class)
class TransferLinkTest {
    private val clock = TestClock()
    private val g = TestGraph(FakeNode(clock::now), clock)

    @After fun tearDown() = g.close()

    @Test fun acquireAndReleaseTheTransferTag() {
        val link = EngineTransferLink { g.engine }
        link.acquire()
        assertTrue(g.engine.holds("transfer"))
        link.release()
        assertFalse(g.engine.holds(EngineTransferLink.TAG))
        link.release()
        assertFalse(g.engine.holds(EngineTransferLink.TAG))
    }
}
