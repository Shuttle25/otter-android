package app.ottermsg.core.data.calls

import app.ottermsg.core.data.calls.CallEffect.*
import app.ottermsg.core.data.calls.CallEvent.*
import app.ottermsg.core.data.calls.CallTimers.ADD_VIDEO_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** M10 amendment A: the first offer is audio-only; the caller adds video by one re-offer after the answer. */
class VideoNegotiationTest {
    private val anna = Peer.of(ByteArray(16) { 1 }, "Anna")
    private val id = CallId("00".repeat(16))

    private fun caller() = CallStateMachine().apply { on(Dial(id, anna, 0)) }

    @Test fun newCalleeGetsTheAddVideoOfferAfterTheFirstAnswer() {
        val m = caller()
        assertEquals(listOf(ApplyAnswer("a"), SendOffer(id, anna, restart = false, addVideo = true)),
            m.on(RemoteAnswer(id, "a", 1_000, video = true)))
        assertNull("unknown until the re-answer", m.video.peerVideo)
        m.on(IceConnected(1_500))
        assertEquals(listOf(ApplyAnswer("a2", addVideo = true)), m.on(RemoteAnswer(id, "a2", 2_000, video = true)))
        m.on(PeerVideo(true, 2_100))
        assertEquals(true, m.video.peerVideo)
        assertTrue("one negotiation only", m.on(RemoteAnswer(id, "a2", 2_500, video = true)).isEmpty())
        assertTrue("no timeout after the answer", m.on(Tick(1_000 + ADD_VIDEO_MS + 1)).isEmpty())
        assertEquals(true, m.video.peerVideo)
    }

    @Test fun oldCalleeMeansNoVideoAndNoReOffer() {
        val m = caller()
        assertEquals(listOf(ApplyAnswer("a")), m.on(RemoteAnswer(id, "a", 1_000, video = false)))
        assertEquals(false, m.video.peerVideo)
    }

    @Test fun oldCallerMeansNoVideoForTheCallee() {
        val m = CallStateMachine()
        m.on(RemoteOffer(id, anna, "o", false, 0, false, 0, video = false))
        assertEquals(false, m.video.peerVideo)
        assertEquals(listOf(SendAnswer(id, anna, "o")), m.on(Accept(1_000)))
        assertEquals(false, m.video.peerVideo)
        m.on(IceConnected(1_200))
        m.on(Tick(1_000 + 2 * ADD_VIDEO_MS + 1)); assertEquals(false, m.video.peerVideo)
    }

    @Test fun newCallerTheCalleeAnswersTheAddVideoOffer() {
        val m = CallStateMachine()
        m.on(RemoteOffer(id, anna, "o", false, 0, false, 0, video = true))
        assertNull(m.video.peerVideo)
        assertEquals(listOf(SendAnswer(id, anna, "o")), m.on(Accept(1_000)))
        m.on(IceConnected(1_200))
        assertEquals(listOf(SendAnswer(id, anna, "o2", addVideo = true)),
            m.on(RemoteOffer(id, anna, "o2", false, 1_500, false, 1_600, video = true, addVideo = true)))
        m.on(PeerVideo(true, 1_700))
        assertEquals(true, m.video.peerVideo)
        assertTrue(m.on(Tick(1_000 + 2 * ADD_VIDEO_MS + 1)).isEmpty())
        assertEquals(true, m.video.peerVideo)
    }

    @Test fun calleeGivesUpWhenNoAddVideoOfferComes() {
        val m = CallStateMachine()
        m.on(RemoteOffer(id, anna, "o", false, 0, false, 0, video = true)); m.on(Accept(1_000)); m.on(IceConnected(1_200))
        m.on(Tick(1_000 + 2 * ADD_VIDEO_MS - 1)); assertNull(m.video.peerVideo)
        m.on(Tick(1_000 + 2 * ADD_VIDEO_MS)); assertEquals(false, m.video.peerVideo)
    }

    @Test fun anAddVideoOfferIsNeverANewCall() {
        val m = CallStateMachine()
        assertTrue(m.on(RemoteOffer(id, anna, "o2", false, 0, false, 0, video = true, addVideo = true)).isEmpty())
        assertEquals(CallState.Idle, m.state)
        val c = caller() // our own outgoing call never answers an add-video offer
        assertTrue(c.on(RemoteOffer(id, anna, "o2", false, 0, false, 0, video = true, addVideo = true)).isEmpty())
    }

    @Test fun noReAnswerIn10sMeansNoVideoAndALateAnswerIsIgnored() {
        val m = caller()
        m.on(RemoteAnswer(id, "a", 1_000, video = true)); m.on(IceConnected(1_500))
        assertTrue(m.on(Tick(1_000 + ADD_VIDEO_MS - 1)).isEmpty()); assertNull(m.video.peerVideo)
        m.on(Tick(1_000 + ADD_VIDEO_MS))
        assertEquals(false, m.video.peerVideo)
        assertTrue(m.on(RemoteAnswer(id, "late", 12_000, video = true)).isEmpty())
    }

    @Test fun anIceRestartWaitsForThePendingAddVideoExchange() {
        val m = caller()
        m.on(RemoteAnswer(id, "a", 1_000, video = true)); m.on(IceConnected(1_500))
        assertTrue("restart queued", m.on(IceLost(2_000)).isEmpty())
        assertEquals(listOf(ApplyAnswer("a2", addVideo = true), SendOffer(id, anna, restart = true)),
            m.on(RemoteAnswer(id, "a2", 3_000, video = true)))
        assertEquals(listOf(ApplyAnswer("a3")), m.on(RemoteAnswer(id, "a3", 4_000, video = true)))
    }

    @Test fun aQueuedRestartGoesOutWhenTheAddVideoExchangeTimesOut() {
        val m = caller()
        m.on(RemoteAnswer(id, "a", 1_000, video = true)); m.on(IceConnected(1_500))
        m.on(IceLost(2_000))
        assertEquals(listOf(SendOffer(id, anna, restart = true)), m.on(Tick(1_000 + ADD_VIDEO_MS)))
        assertEquals(false, m.video.peerVideo)
        assertEquals(listOf(ApplyAnswer("a3")), m.on(RemoteAnswer(id, "a3", 12_000, video = true)))
    }
}
