package app.ottermsg.core.data.calls

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.proto.v1.CallAnswer
import app.ottermsg.proto.v1.CallMedia
import app.ottermsg.proto.v1.CallMessage
import app.ottermsg.proto.v1.CallOffer
import app.ottermsg.proto.v1.TurnCredentials
import com.google.protobuf.ByteString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CallManagerVideoTest {
    private val test = TestScope(StandardTestDispatcher())
    private val job = Job()
    private val scope = CoroutineScope(test.coroutineContext.minusKey(Job) + job)
    private val clock = Clock { 1_800_000_000_000L + test.testScheduler.currentTime }
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OtterDatabase::class.java).build()
    private val settings = Settings(db.settingsDao())
    private val turn = TurnCredentials.newBuilder().setUsername("${clock.now() / 1000 + 43_200}:abcd").setPassword("pw").setTtlS(43_200)
        .addUrls("turn:203.0.113.7:3478?transport=udp").build()
    private val transport = RecordingTransport()
    private val alerts = RecordingAlerts()
    private val engines: MutableList<FakeEngine> = Collections.synchronizedList(mutableListOf())
    private val manager = CallManager(transport, CallLines(db, clock), { FakeEngine().also { engines += it } }, TurnCache(clock),
        FakeLink(TurnApi(turn)), settings, alerts, CallNetLog(), clock, scope)
    private val peer = Peer.of(ByteArray(16) { 5 }, "Анна")

    @After fun tearDown() { job.cancel(); test.cancel(); db.close() }

    private fun settle(what: String = "condition", cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) { test.runCurrent(); if (cond()) return; Thread.sleep(5) }
        throw AssertionError("timed out waiting for $what")
    }
    private fun msg(id: CallId) = CallMessage.newBuilder().setCallId(ByteString.copyFrom(id.bytes()))
    private fun deliver(m: CallMessage) = runBlocking { manager.onCallMessage(peer.id, peer.name, m, clock.now()) }
    private fun engine() = engines.last()
    private fun media() = synchronized(transport.sent) { transport.sent.filter { it.second.kindCase == CallMessage.KindCase.MEDIA }.map { it.second } }

    /** Our outgoing call answered by a 0.11 peer and connected. */
    private fun activeOutgoing(): CallId {
        manager.dial(peer)
        settle("offer") { transport.sent.isNotEmpty() }
        val id = (manager.state.value as CallState.Outgoing).id
        deliver(msg(id).setAnswer(CallAnswer.newBuilder().setSdp("answer-sdp")).build())
        settle("answer applied") { "apply:answer-sdp" in engine().calls }
        engine().listener!!.onIce(IcePhase.CONNECTED)
        settle("active") { manager.state.value is CallState.Active && manager.video.value.peerVideo == true }
        return id
    }

    private fun cameraOn() { manager.userCamera(true); settle("camera") { "camera:true" in engine().video } }

    @Test fun aTapOpensTheCameraAndTellsThePeer() {
        val id = activeOutgoing()
        cameraOn()
        settle("media sent") { media().isNotEmpty() }
        assertEquals(listOf("camera:true", "paused:false"), engine().video.toList())
        val m = media().single()
        assertEquals(id, CallId.of(m.callId.toByteArray()))
        assertTrue(m.media.cameraOn); assertFalse(m.media.paused)
        manager.userCamera(false)
        settle("off sent") { media().size == 2 }
        assertEquals("camera:false", engine().video.last())
        assertFalse(media().last().media.cameraOn)
    }

    @Test fun answeringWithTheCallersCameraOnNeverOpensOurs() {
        val id = CallId.random()
        deliver(msg(id).setOffer(CallOffer.newBuilder().setSdp("their-offer")).build())
        deliver(msg(id).setMedia(CallMedia.newBuilder().setCameraOn(true)).build())
        settle("ringing") { alerts.incoming.isNotEmpty() && manager.video.value.remote?.cameraOn == true }
        manager.accept()
        settle("answered") { transport.sent.any { it.second.kindCase == CallMessage.KindCase.ANSWER } }
        engine().listener!!.onIce(IcePhase.CONNECTED)
        engine().listener!!.onRemoteVideo(true)
        settle("remote shown") { manager.state.value is CallState.Active && manager.video.value.showRemote }
        test.advanceTimeBy(5_000); test.runCurrent()
        assertTrue("camera never touched: ${engine().video}", engine().video.none { it == "camera:true" })
        assertFalse(manager.video.value.cameraOn)
        assertTrue(media().isEmpty())
    }

    @Test fun anOldPeerKeepsTheCameraOff() {
        manager.dial(peer)
        settle("offer") { transport.sent.isNotEmpty() }
        engine().peerVideoResult = false
        val id = (manager.state.value as CallState.Outgoing).id
        deliver(msg(id).setAnswer(CallAnswer.newBuilder().setSdp("answer-sdp")).build())
        settle("old peer seen") { manager.video.value.peerVideo == false }
        manager.userCamera(true)
        test.advanceTimeBy(1_000); test.runCurrent()
        assertTrue(engine().video.isEmpty())
        assertTrue(media().isEmpty())
    }

    @Test fun aWeakLinkPausesSendingAndAGoodOneResumes() {
        activeOutgoing(); cameraOn()
        engine().nextStats = MediaStats(100, 90, 0, 640, 360, 0, 0)
        test.advanceTimeBy(12_000)
        settle("paused") { manager.video.value.netPaused && media().lastOrNull()?.media?.paused == true }
        assertEquals("paused:true", engine().video.last())
        engine().nextStats = MediaStats(900, 800, 0, 1280, 720, 0, 0)
        test.advanceTimeBy(35_000) // burst 15 s after the pause, resume 16 s later
        settle("resumed") { !manager.video.value.netPaused && media().last().media.let { it.cameraOn && !it.paused } }
        assertEquals("paused:false", engine().video.last())
    }

    @Test fun theSaverSettingStartsEveryCallAndTheButtonChangesOnlyThisCall() {
        runBlocking { settings.setVideoSaver(true) }
        manager.dial(peer)
        settle("offer") { transport.sent.isNotEmpty() }
        assertEquals(true, engine().saver)
        assertTrue(manager.video.value.saver)
        manager.setSaver(false)
        settle("saver off") { engine().saver == false && !manager.video.value.saver }
        assertTrue(runBlocking { settings.videoSaver() })
    }

    @Test fun aHiddenScreenStopsSendingAndShowsTheCameraOffToThePeer() {
        activeOutgoing(); cameraOn()
        manager.setScreenVisible(false)
        settle("hidden") { engine().video.last() == "paused:true" && media().last().media.let { !it.cameraOn && !it.paused } }
        manager.setScreenVisible(true)
        settle("visible") { engine().video.last() == "paused:false" && media().last().media.cameraOn }
        assertEquals("the camera was opened once", 1, engine().video.count { it == "camera:true" })
    }

    @Test fun theCallEndClosesTheCameraWithTheEngine() {
        activeOutgoing(); cameraOn()
        manager.hangUp()
        settle("released") { alerts.released == 1 }
        assertTrue(engine().closed)
        assertEquals(VideoState(), manager.video.value)
    }
}
