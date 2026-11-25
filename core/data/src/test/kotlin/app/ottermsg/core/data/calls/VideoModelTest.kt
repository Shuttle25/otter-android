package app.ottermsg.core.data.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoModelTest {
    @Test fun capsMatchTheSpec() {
        assertEquals(VideoProfile(1280, 720, 30, 1_500_000), VideoProfile.of(saver = false))
        assertEquals(VideoProfile(640, 360, 20, 500_000), VideoProfile.of(saver = true))
    }

    @Test fun remoteVideoIsShownFromFramesUntilTheMessageSaysOtherwise() {
        assertFalse(VideoState().showRemote)
        assertTrue("frames before any CallMedia (it may be late)", VideoState(remoteFrames = true).showRemote)
        assertTrue(VideoState(remoteFrames = true, remote = RemoteMedia(cameraOn = true, paused = false)).showRemote)
        assertFalse("camera_on but no frames yet", VideoState(remote = RemoteMedia(true, false)).showRemote)
        assertFalse("off wins over stray frames", VideoState(remoteFrames = true, remote = RemoteMedia(false, false)).showRemote)
        assertFalse("paused wins over test-burst frames", VideoState(remoteFrames = true, remote = RemoteMedia(true, true)).showRemote)
    }

    @Test fun weakLinkAndSending() {
        assertTrue(VideoState(netPaused = true).weakLink)
        assertTrue(VideoState(remote = RemoteMedia(true, true)).weakLink)
        assertFalse(VideoState(remote = RemoteMedia(true, false)).weakLink)
        assertTrue(VideoState(cameraOn = true).sending)
        assertFalse(VideoState(cameraOn = true, netPaused = true).sending)
        assertFalse(VideoState(cameraOn = true, hidden = true).sending)
    }
}
