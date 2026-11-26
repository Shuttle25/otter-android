package app.ottermsg.core.data.calls

import app.ottermsg.core.data.calls.CallEffect.*
import app.ottermsg.core.data.calls.CallEvent.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** D127 privacy rules on the pure machine. */
class VideoPrivacyTest {
    private val anna = Peer.of(ByteArray(16) { 1 }, "Anna")
    private val id = CallId("00".repeat(16))

    /** One event of every kind except UserCamera(on = true). */
    private fun others(now: Long, r: Random): List<CallEvent> = listOf(
        Dial(id, anna, now), OfferDelivered(id, now), RemoteOffer(id, anna, "o", r.nextBoolean(), now - 1, false, now,
            video = r.nextBoolean(), addVideo = r.nextBoolean()),
        RemoteAnswer(id, "a", now, video = r.nextBoolean()), RemoteHangup(id, HangupReason.NORMAL, now), Accept(now), Decline(now), HangUp(now),
        IceConnected(now), IceLost(now), Tick(now), UserCamera(false, now), UserSwitchCamera(now),
        SaverChanged(r.nextBoolean(), now), CameraDenied(now), CameraFailed(now), CameraSwitched(r.nextBoolean(), now),
        PeerVideo(r.nextBoolean(), now), RemoteCamera(id, true, r.nextBoolean(), now), RemoteVideo(r.nextBoolean(), now),
        ScreenVisible(r.nextBoolean(), now), Bandwidth(if (r.nextInt(5) == 0) null else r.nextLong(0, 3_000), now),
    )

    /** Exhaustive on purpose (no else): a new CallEvent kind fails to compile here until it is added to [others]. */
    private fun kind(e: CallEvent): Int = when (e) {
        is Dial -> 0; is OfferDelivered -> 1; is RemoteOffer -> 2; is RemoteAnswer -> 3; is RemoteHangup -> 4
        is Accept -> 5; is Decline -> 6; is HangUp -> 7; is IceConnected -> 8; is IceLost -> 9; is Tick -> 10
        is UserCamera -> 11; is UserSwitchCamera -> 12; is SaverChanged -> 13; is CameraDenied -> 14; is CameraFailed -> 15
        is CameraSwitched -> 16; is PeerVideo -> 17; is RemoteCamera -> 18; is RemoteVideo -> 19; is ScreenVisible -> 20
        is Bandwidth -> 21
    }

    @Test fun onlyATapStartsTheCamera() {
        val r = Random(2026)
        assertEquals("every event kind is exercised", 22, others(0, r).map(::kind).toSet().size)
        var reachedActive = 0
        repeat(200) { run ->
            val m = CallStateMachine()
            var now = 0L
            repeat(300) {
                now += r.nextLong(1, 3_000)
                val e = others(now, r).random(r)
                assertFalse("run $run: $e opened the camera", StartCamera in m.on(e))
                if (m.state is CallState.Active) reachedActive++
            }
        }
        assertTrue("the random walks must reach active calls", reachedActive > 0)
    }

    @Test fun aTapStartsTheCameraOnlyInACall() {
        val m = CallStateMachine()
        assertTrue(m.on(UserCamera(true, 0)).isEmpty())                     // idle
        m.on(RemoteOffer(id, anna, "o", false, 0, false, 1, video = true))  // a 0.12 caller
        assertTrue("never while ringing", m.on(UserCamera(true, 2)).isEmpty())
        m.on(Accept(3)); m.on(IceConnected(4))
        assertTrue(StartCamera in m.on(UserCamera(true, 5)))
        assertTrue("already on", m.on(UserCamera(true, 6)).isEmpty())
    }

    @Test fun answeringWithTheCallersCameraOnKeepsOursOff() {
        val m = CallStateMachine()
        m.on(RemoteOffer(id, anna, "o", false, 0, false, 1))
        m.on(RemoteCamera(id, cameraOn = true, paused = false, nowMs = 2))
        val fx = m.on(Accept(3)) + m.on(IceConnected(4)) + m.on(PeerVideo(true, 5)) + m.on(RemoteVideo(true, 6)) +
            m.on(ScreenVisible(true, 7)) + m.on(RemoteCamera(id, true, false, 8))
        assertFalse(StartCamera in fx)
        assertFalse(m.video.cameraOn)
        assertTrue(m.video.showRemote)
        assertTrue("no camera state is sent for a camera that is off", fx.none { it is SendMedia })
    }
}
