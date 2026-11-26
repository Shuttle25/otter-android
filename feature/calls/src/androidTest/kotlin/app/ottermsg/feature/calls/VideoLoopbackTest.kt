package app.ottermsg.feature.calls

import android.Manifest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.ottermsg.core.data.calls.Candidate
import app.ottermsg.core.data.calls.IcePhase
import app.ottermsg.core.data.calls.MediaListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.webrtc.FileVideoCapturer
import org.webrtc.VideoSink
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * M10 Task 11: two engines in one process over loopback host candidates (no TURN). The exchange follows CallManager
 * (amendment A): an audio-only first offer, then — only when the callee's answer said it can do video — the caller's
 * addVideo() and one re-offer.
 */
@RunWith(AndroidJUnit4::class)
class VideoLoopbackTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val engines = mutableListOf<WebRtcEngine>()

    private class Events : MediaListener {
        val connected = CompletableDeferred<Unit>()
        @Volatile var remoteVideo = false
        override fun onIce(phase: IcePhase) { if (phase == IcePhase.CONNECTED) connected.complete(Unit) }
        override fun onCandidate(c: Candidate) {}
        override fun onRemoteVideo(active: Boolean) { remoteVideo = active }
        override fun onCameraError() {}
    }

    @Before fun grant() {
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.RECORD_AUDIO)
    }

    @After fun close() { engines.forEach { it.close() } }

    /** 320×240 I420, 30 frames of changing grey (FileVideoCapturer loops it). */
    private val y4m: String by lazy {
        val f = File(ctx.cacheDir, "m10-test.y4m")
        f.outputStream().use { o ->
            o.write("YUV4MPEG2 W320 H240 F30:1 C420\n".toByteArray())
            repeat(30) { i -> o.write("FRAME\n".toByteArray()); o.write(ByteArray(320 * 240 * 3 / 2) { (i * 8).toByte() }) }
        }
        f.path
    }

    private fun engine(sinks: VideoSinks, video: Boolean = true) =
        WebRtcEngine(ctx, sinks, video, capturers = { FileVideoCapturer(y4m) }).also { engines += it }

    /** [calleeVideo]: the callee's answer carries `CallAnswer.video = true` (a 0.12+ app). */
    private suspend fun connect(caller: WebRtcEngine, ec: Events, callee: WebRtcEngine, ee: Events, calleeVideo: Boolean) {
        caller.open(emptyList(), relayOnly = false, listener = ec)
        callee.open(emptyList(), relayOnly = false, listener = ee)
        val offer = caller.offer(false)
        assertFalse("the first offer is audio-only", offer.contains("m=video"))
        val answer = callee.answer(offer)
        caller.applyAnswer(answer)
        withTimeout(20_000) { ec.connected.await(); ee.connected.await() }
        assertFalse("no video before the add-video exchange", caller.peerVideo() || callee.peerVideo())
        if (!calleeVideo) return
        caller.addVideo()
        val reOffer = caller.offer(false)
        assertTrue("the re-offer adds the video section", reOffer.contains("m=video"))
        caller.applyAnswer(callee.answer(reOffer))
    }

    @Test fun cameraFramesReachThePeerAndStopWithTheTrack() = runBlocking {
        val sa = VideoSinks(); val sb = VideoSinks()
        val frames = AtomicInteger()
        sb.remote = VideoSink { frames.incrementAndGet() }
        val ea = Events(); val eb = Events()
        val a = engine(sa); val b = engine(sb)
        connect(a, ea, b, eb, calleeVideo = true)
        assertTrue(a.peerVideo()); assertTrue(b.peerVideo())
        delay(2_000)
        assertEquals("nothing is sent before the camera is turned on", 0, frames.get())

        a.setCamera(true)
        withTimeout(15_000) { while (frames.get() < 10) delay(100) }
        assertTrue(eb.remoteVideo)
        b.stats(); delay(1_000)
        val rx = b.stats()!!
        assertTrue("received ${rx.receivedVideoKbps} kbit/s", rx.receivedVideoKbps > 0)
        assertTrue(rx.receivedHeight > 0)

        a.setPaused(true)                       // RtpSender.setTrack(null)
        delay(2_000); a.stats(); delay(1_000)
        assertEquals("video bytes sent after setTrack(null)", 0L, a.stats()!!.sentVideoKbps)
        val before = frames.get(); delay(2_000)
        assertEquals("frames after setTrack(null)", before, frames.get())
        withTimeout(6_000) { while (eb.remoteVideo) { b.stats(); delay(500) } }

        a.setPaused(false)
        withTimeout(10_000) { while (frames.get() <= before) delay(100) }
        a.setCamera(false)
    }

    /** A 0.11 app crashes natively on an offer with a video section: it must only ever see audio-only offers. */
    @Test fun anOldPeerConnectsAudioOnlyBothWays() = runBlocking {
        val newCaller = engine(VideoSinks()); val oldCallee = engine(VideoSinks(), video = false)
        connect(newCaller, Events(), oldCallee, Events(), calleeVideo = false) // its answer has video = false
        delay(1_000)
        assertFalse(newCaller.peerVideo()); assertFalse(oldCallee.peerVideo())

        val oldCaller = engine(VideoSinks(), video = false); val newCallee = engine(VideoSinks())
        connect(oldCaller, Events(), newCallee, Events(), calleeVideo = false) // an old caller never re-offers
        delay(1_000)
        assertFalse(oldCaller.peerVideo()); assertFalse(newCallee.peerVideo())
    }
}
