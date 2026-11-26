package app.ottermsg.core.data

import app.ottermsg.core.data.push.MessageAlerts
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** D146: muting stores the flag and clears the shown notification; unmuting only stores the flag. */
@RunWith(RobolectricTestRunner::class)
class MuteTest {
    private class RecordingAlerts : MessageAlerts {
        val read = mutableListOf<Long>()
        override suspend fun onIncoming(conversationId: Long) {}
        override fun onRead(conversationId: Long) { read += conversationId }
    }

    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val alerts = RecordingAlerts()
    private val g = TestGraph(node, clock, alerts = alerts)

    @After fun tearDown() { g.close() }

    @Test fun muteStoresAndClearsTheShownNotification() = runBlocking<Unit> {
        val dao = g.db.conversationDao()
        val cid = dao.getOrCreateDirect(ByteArray(16) { 3 }, "Anna", 1)
        g.messages.setMuted(cid, true)
        assertTrue(dao.get(cid)!!.muted)
        assertEquals(listOf(cid), alerts.read)
        g.messages.setMuted(cid, false)
        assertFalse(dao.get(cid)!!.muted)
        assertEquals(listOf(cid), alerts.read) // unmuting posts or clears nothing
    }
}
