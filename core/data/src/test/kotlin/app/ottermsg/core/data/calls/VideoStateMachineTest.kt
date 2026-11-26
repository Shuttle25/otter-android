package app.ottermsg.core.data.calls

import app.ottermsg.core.data.calls.CallEffect.*
import app.ottermsg.core.data.calls.CallEvent.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoStateMachineTest {
    private val anna = Peer.of(ByteArray(16) { 1 }, "Anna")
    private val id = CallId("00".repeat(16))

    /** Outgoing call, answered by a video-capable peer, media connected, camera on at t = 10 s. */
    private fun activeWithCamera(): CallStateMachine = CallStateMachine().apply {
        on(Dial(id, anna, 0)); on(RemoteAnswer(id, "a", 1_000)); on(PeerVideo(true, 1_100)); on(IceConnected(2_000))
        on(UserCamera(true, 10_000))
    }

    @Test fun tapOnAndOffTellThePeer() {
        val m = CallStateMachine()
        m.on(Dial(id, anna, 0)); m.on(RemoteAnswer(id, "a", 1_000)); m.on(PeerVideo(true, 1_100)); m.on(IceConnected(2_000))
        assertEquals(listOf(StartCamera, SetVideoPaused(false), SendMedia(id, anna, cameraOn = true, paused = false)), m.on(UserCamera(true, 3_000)))
        assertTrue(m.video.cameraOn)
        assertEquals(listOf(StopCamera, SendMedia(id, anna, cameraOn = false, paused = false)), m.on(UserCamera(false, 4_000)))
        assertFalse(m.video.cameraOn)
    }

    @Test fun cameraBeforeTheAnswerIsAllowedAndAnOldPeerTurnsItOff() {
        val m = CallStateMachine()
        m.on(Dial(id, anna, 0))
        assertTrue(StartCamera in m.on(UserCamera(true, 500)))               // ringing on their side: preview here
        // an old app's answer has video = false (amendment A): no add-video offer, the camera goes off at once
        assertEquals(listOf(ApplyAnswer("a"), StopCamera), m.on(RemoteAnswer(id, "a", 1_000, video = false)))
        assertFalse(m.video.cameraOn)
        assertEquals(false, m.video.peerVideo)
        assertTrue(m.on(UserCamera(true, 2_000)).isEmpty())
        assertTrue(m.on(ScreenVisible(false, 3_000)).none { it is SendMedia })
    }

    @Test fun remoteMediaAndFramesDriveTheRemoteView() {
        val m = activeWithCamera()
        m.on(RemoteVideo(true, 11_000)); assertTrue(m.video.showRemote)      // frames before their CallMedia
        m.on(RemoteCamera(id, false, false, 12_000)); assertFalse(m.video.showRemote)
        m.on(RemoteCamera(id, true, false, 13_000)); assertTrue(m.video.showRemote)
        m.on(RemoteCamera(id, true, true, 14_000)); assertFalse(m.video.showRemote); assertTrue(m.video.weakLink)
        m.on(RemoteCamera(CallId("ff".repeat(16)), true, false, 15_000)); assertTrue("other call ids are ignored", m.video.weakLink)
    }

    @Test fun hiddenScreenPausesAndShowsCameraOffToThePeer() {
        val m = activeWithCamera()
        assertEquals(listOf(SetVideoPaused(true), SendMedia(id, anna, cameraOn = false, paused = false)), m.on(ScreenVisible(false, 11_000)))
        assertTrue(m.video.cameraOn); assertFalse(m.video.sending)
        assertTrue("no watchdog while hidden", m.on(Bandwidth(10, 30_000)).isEmpty())
        assertEquals(listOf(SetVideoPaused(false), SendMedia(id, anna, cameraOn = true, paused = false)), m.on(ScreenVisible(true, 31_000)))
        assertTrue(m.on(ScreenVisible(true, 32_000)).isEmpty())
    }

    @Test fun weakLinkPausesBurstsAndResumes() {
        val m = activeWithCamera()
        val fx = (11..21).flatMap { s -> m.on(Bandwidth(100, s * 1_000L)) }  // 11 … 21 s below 150 → pause at 21 s
        assertEquals(listOf(SetVideoPaused(true), SendMedia(id, anna, cameraOn = true, paused = true)), fx)
        assertTrue(m.video.netPaused)
        assertEquals(listOf(SetVideoPaused(false)), (22..36).flatMap { s -> m.on(Bandwidth(900, s * 1_000L)) })  // burst at 36 s
        val resume = (37..52).flatMap { s -> m.on(Bandwidth(900, s * 1_000L)) }  // ≥ 400 from 37 s → resume at 52 s
        assertEquals(listOf(SendMedia(id, anna, cameraOn = true, paused = false)), resume)
        assertFalse(m.video.netPaused)
    }

    @Test fun saverSwitchAndFailures() {
        val m = activeWithCamera()
        assertEquals(listOf(ApplySaver(true)), m.on(SaverChanged(true, 11_000)))
        assertTrue(m.video.saver)
        assertEquals(listOf(SwitchCamera), m.on(UserSwitchCamera(12_000)))
        m.on(CameraSwitched(false, 12_500)); assertFalse(m.video.front)
        assertEquals(listOf(StopCamera, SendMedia(id, anna, cameraOn = false, paused = false)), m.on(CameraFailed(13_000)))
        assertTrue(m.on(UserSwitchCamera(14_000)).isEmpty())
        m.on(CameraDenied(15_000)); assertTrue(m.video.cameraDenied)
    }

    @Test fun theEndResetsVideoButKeepsHidden() {
        val m = activeWithCamera()
        m.on(ScreenVisible(false, 11_000))
        m.on(HangUp(12_000))
        assertEquals(VideoState(hidden = true), m.video)
    }
}
