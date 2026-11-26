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

    private fun offers() = synchronized(transport.sent) { transport.sent.filter { it.second.kindCase == CallMessage.KindCase.OFFER }.map { it.second.offer } }
    private fun answers() = synchronized(transport.sent) { transport.sent.filter { it.second.kindCase == CallMessage.KindCase.ANSWER }.map { it.second.answer } }

    /** Our outgoing call answered by a 0.12 peer, video added by the re-offer (amendment A), connected. */
    private fun activeOutgoing(): CallId {
        manager.dial(peer)
        settle("offer") { transport.sent.isNotEmpty() }
        val id = (manager.state.value as CallState.Outgoing).id
        deliver(msg(id).setAnswer(CallAnswer.newBuilder().setSdp("answer-sdp").setVideo(true)).build())
        settle("add-video offer") { offers().size == 2 }
        assertEquals("addVideo", engine().video.first())
        deliver(msg(id).setAnswer(CallAnswer.newBuilder().setSdp("answer-2").setVideo(true)).build())
        settle("re-answer applied") { "apply:answer-2" in engine().calls }
        engine().listener!!.onIce(IcePhase.CONNECTED)
        settle("active") { manager.state.value is CallState.Active && manager.video.value.peerVideo == true }
        return id
    }

    @Test fun theFirstOfferIsAudioOnlyAndTheReOfferAddsVideo() {
        val id = activeOutgoing()
        val (first, add) = offers()
        assertTrue(first.video); assertFalse(first.addVideo); assertFalse(first.restart)
        assertTrue(add.video); assertTrue(add.addVideo); assertFalse(add.restart)
        assertEquals("offer, answer, re-offer, re-answer", listOf("offer:false", "apply:answer-sdp", "offer:false", "apply:answer-2"),
            engine().calls.filter { it.startsWith("offer") || it.startsWith("apply") })
        assertEquals(1, engine().video.count { it == "addVideo" })
        assertEquals(id, (manager.state.value as CallState.Active).id)
    }

    @Test fun theCalleeAnswersTheAddVideoOfferWithoutAReceipt() {
        val id = CallId.random()
        deliver(msg(id).setOffer(CallOffer.newBuilder().setSdp("their-offer").setVideo(true)).build())
        settle("ringing") { alerts.incoming.isNotEmpty() }
        manager.accept()
        settle("answered") { answers().size == 1 }
        assertTrue("every 0.12 answer says it can do video", answers().single().video)
        engine().listener!!.onIce(IcePhase.CONNECTED)
        settle("active") { manager.state.value is CallState.Active }
        assertEquals(null, manager.video.value.peerVideo)
        deliver(msg(id).setOffer(CallOffer.newBuilder().setSdp("add-offer").setVideo(true).setAddVideo(true)).build())
        settle("re-answered") { answers().size == 2 && manager.video.value.peerVideo == true }
        assertTrue(answers().last().video)
        assertTrue("answer:add-offer" in engine().calls)
        assertEquals("a receipt for the first offer only", listOf(id), transport.delivered.toList())
        assertEquals("the callee never adds video itself", 0, engine().video.count { it == "addVideo" })
    }

    @Test fun anOldCallerMeansNoVideo() {
        val id = CallId.random()
        deliver(msg(id).setOffer(CallOffer.newBuilder().setSdp("their-offer")).build()) // 0.11: no video field
        settle("ringing") { alerts.incoming.isNotEmpty() }
        manager.accept()
        settle("old caller seen") { answers().size == 1 && manager.video.value.peerVideo == false }
        manager.userCamera(true)
        test.advanceTimeBy(1_000); test.runCurrent()
        assertTrue(engine().video.isEmpty())
    }

    private fun cameraOn() { manager.userCamera(true); settle("camera") { "camera:true" in engine().video } }

    @Test fun aTapOpensTheCameraAndTellsThePeer() {
        val id = activeOutgoing()
        cameraOn()
        settle("media sent") { media().isNotEmpty() }
        assertEquals(listOf("addVideo", "camera:true", "paused:false"), engine().video.toList())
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
        deliver(msg(id).setOffer(CallOffer.newBuilder().setSdp("their-offer").setVideo(true)).build())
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
        val id = (manager.state.value as CallState.Outgoing).id
        deliver(msg(id).setAnswer(CallAnswer.newBuilder().setSdp("answer-sdp")).build()) // 0.11: video = false
        settle("old peer seen") { manager.video.value.peerVideo == false }
        assertEquals("no add-video offer to an old app", 1, offers().size)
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
