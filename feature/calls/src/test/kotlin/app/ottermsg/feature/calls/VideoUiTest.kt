package app.ottermsg.feature.calls

import app.ottermsg.core.data.calls.CallId
import app.ottermsg.core.data.calls.CallState
import app.ottermsg.core.data.calls.Peer
import app.ottermsg.core.data.calls.RemoteMedia
import app.ottermsg.core.data.calls.VideoState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoUiTest {
    private val id = CallId("00".repeat(16))
    private val peer = Peer.of(ByteArray(16) { 1 }, "Мама")
    private val incoming = CallState.Incoming(id, peer, "sdp", 0)
    private val outgoing = CallState.Outgoing(id, peer, ringing = true, sinceMs = 0)
    private val active = CallState.Active(id, peer, true, startMs = 0)
    private val theirVideo = VideoState(peerVideo = true, remote = RemoteMedia(true, false), remoteFrames = true)

    @Test fun ringingShowsNoVideoAndNoCameraButton() {
        val v = videoUi(incoming, theirVideo, locked = false)
        assertEquals(CameraButton.HIDDEN, v.cameraButton)
        assertFalse(v.showRemote); assertFalse(v.showLocal); assertFalse(pipWanted(incoming, v))
    }

    @Test fun remoteVideoOnlyAfterAnsweringAndPipOnlyWhenActive() {
        assertFalse(videoUi(outgoing, theirVideo, false).showRemote)
        val v = videoUi(active, theirVideo, false)
        assertTrue(v.showRemote); assertTrue(pipWanted(active, v)); assertNull(v.notice)
        assertEquals(CameraButton.OFF, v.cameraButton)
    }

    @Test fun theLockScreenShowsNoVideo() {
        val v = videoUi(active, theirVideo.copy(cameraOn = true), locked = true)
        assertFalse(v.showRemote); assertFalse(v.showLocal); assertFalse(v.canSwitch)
        assertEquals(VideoNotice.LOCKED, v.notice); assertFalse(pipWanted(active, v))
    }

    @Test fun cameraOnShowsTheMirroredTileAndSwitch() {
        val v = videoUi(active, VideoState(peerVideo = true, cameraOn = true, front = true), false)
        assertEquals(CameraButton.ON, v.cameraButton); assertTrue(v.showLocal); assertTrue(v.canSwitch); assertTrue(v.mirrorLocal)
        assertFalse(videoUi(active, VideoState(peerVideo = true, cameraOn = true, front = false), false).mirrorLocal)
    }

    @Test fun noticesInPriorityOrder() {
        assertEquals(VideoNotice.OLD_PEER, videoUi(active, VideoState(peerVideo = false, cameraDenied = true), false).notice)
        assertEquals(CameraButton.DISABLED, videoUi(active, VideoState(peerVideo = false), false).cameraButton)
        assertEquals(VideoNotice.NO_CAMERA, videoUi(active, VideoState(peerVideo = true, cameraDenied = true, netPaused = true), false).notice)
        assertEquals(VideoNotice.WEAK_LINK, videoUi(active, VideoState(peerVideo = true, cameraOn = true, netPaused = true), false).notice)
        assertEquals(VideoNotice.WEAK_LINK, videoUi(active, VideoState(peerVideo = true, remote = RemoteMedia(true, true)), false).notice)
        assertEquals(CameraButton.HIDDEN, videoUi(CallState.Idle, VideoState(peerVideo = false), false).cameraButton)
        assertNull(videoUi(CallState.Idle, VideoState(peerVideo = false), false).notice)
    }

    /** Amendment A: until the add-video exchange answers, the button is disabled and nothing claims an old version. */
    @Test fun unknownPeerVideoDisablesTheButtonWithoutANotice() {
        for (s in listOf(outgoing, CallState.Connecting(id, peer, outgoing = true, sinceMs = 0), active)) {
            val v = videoUi(s, VideoState(peerVideo = null), false)
            assertEquals(CameraButton.DISABLED, v.cameraButton)
            assertNull(v.notice)
        }
        assertEquals(VideoNotice.NO_CAMERA, videoUi(active, VideoState(peerVideo = null, cameraDenied = true), false).notice)
    }

    /** D127: the camera starts only from the call screen's button; no other main source may ask the manager for it. */
    @Test fun onlyCameraTappedCallsUserCamera() {
        var root = File(System.getProperty("user.dir")!!).absoluteFile
        while (!File(root, "settings.gradle.kts").exists()) root = root.parentFile ?: error("project root not found")
        val callers = root.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".gradle" && it.name != "test" && it.name != "androidTest" }
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { f -> f.readText().contains(Regex("""\.userCamera\s*\(""")) }
            .map { it.relativeTo(root).path }.toList()
        assertEquals(listOf("feature/calls/src/main/kotlin/app/ottermsg/feature/calls/CallViewModel.kt"), callers)
        val vm = File(root, callers.single()).readText()
        assertEquals(1, Regex("""\.userCamera\s*\(""").findAll(vm).count())
        assertTrue(Regex("""fun cameraTapped\(on: Boolean\) = manager\.userCamera\(on\)""").containsMatchIn(vm))
    }
}
