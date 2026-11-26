package app.ottermsg.core.data.location

import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.TestClock
import app.ottermsg.core.data.TestGraph
import app.ottermsg.core.data.eventually
import app.ottermsg.core.database.entity.OutboxEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.Location
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** M11 (D140): pins and live starts are messages; updates and stops are expiring, non-urgent outbox items only. */
@RunWith(RobolectricTestRunner::class)
class LocationSenderTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock)
    private val b = TestGraph(node, clock)
    /** A public landmark. */
    private val fix = Fix(557_558_000, 376_173_000, 12, fixMs = 1_800_000_000_000)

    @After fun tearDown() { a.close(); b.close() }

    /** A and B know each other; both offline afterwards so the outbox keeps what is queued. */
    private suspend fun family() {
        a.register(node.bootstrapLink(), "Анна", "anna").getOrThrow()
        a.online()
        b.register(a.invites.create().link, "Борис", "boris").getOrThrow()
        b.online()
        eventually(what = "inviter and invitee know each other") {
            a.db.contactDao().get(b.me.userId) != null && b.db.contactDao().get(a.me.userId)?.entryVersion?.let { it > 0 } == true
        }
    }

    private suspend fun direct(): Long {
        family()
        a.offline(); b.offline()
        return a.messages.conversationWith(b.me.userId)
    }

    private suspend fun group(): Pair<Long, ByteArray> {
        family()
        val cid = a.groups.create("Семья", false, listOf(b.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        eventually(what = "group reaches B") { b.db.groupDao().get(gid)?.version == 1L }
        a.offline(); b.offline()
        return cid to gid
    }

    private suspend fun lastItem(): OutboxEntity = a.db.outboxDao().all().last()
    private fun OutboxEntity.content(): Content = Content.parseFrom(contentBytes)

    @Test fun pinCarriesFallbackText() = runBlocking {
        val cid = direct()
        val before = a.db.outboxDao().all().size
        val local = a.location.sendPin(cid, fix)!!
        val m = a.db.messageDao().get(local)!!
        assertEquals(MessageKind.LOCATION, m.kind)
        assertEquals(MessageStatus.PENDING, m.status)
        assertTrue(m.outgoing)
        assertEquals(0, Location.parseFrom(m.systemData).livePeriodS)

        val items = a.db.outboxDao().all().drop(before)
        assertEquals(1, items.size)
        val item = items.single()
        assertTrue(item.urgent)
        assertEquals(local, item.messageLocalId)
        assertEquals(0L, item.expiresMs)
        assertArrayEquals(b.me.userId, item.recipientUserId)
        val data = item.content().data
        assertEquals("📍 Местоположение: 55.75580, 37.61730\ngeo:55.75580,37.61730", data.text)
        assertTrue(data.text.startsWith("📍 Местоположение: 55.75580, 37.61730"))
        assertTrue(data.hasLocation())
        assertEquals(fix.latE7, data.location.latE7)
        assertEquals(fix.lonE7, data.location.lonE7)
        assertEquals(12, data.location.accuracyM)
        assertEquals(0, data.location.livePeriodS)
        assertArrayEquals(m.messageId, data.messageId.toByteArray())
        assertNull("a pin is no live share", a.db.liveLocationDao().get(m.messageId))
    }

    @Test fun startLiveInsertsOutgoingShare() = runBlocking {
        val cid = direct()
        val start = clock.now()
        val share = a.location.startLive(cid, fix, 900)!!
        val row = a.db.liveLocationDao().get(share)!!
        assertTrue(row.outgoing)
        assertFalse(row.stopped)
        assertEquals(cid, row.conversationId)
        assertArrayEquals(a.me.userId, row.senderId)
        assertEquals(start + 900_000.0, row.liveUntilMs.toDouble(), 5.0)
        val item = lastItem()
        assertTrue(item.urgent)
        assertNotNull(item.messageLocalId)
        assertEquals(900, item.content().data.location.livePeriodS)
        assertArrayEquals(share, item.content().data.messageId.toByteArray())
        assertEquals(MessageKind.LOCATION, a.db.messageDao().get(item.messageLocalId!!)!!.kind)
    }

    @Test fun liveUpdateIsNeverUrgentAndExpiresIn300s() = runBlocking {
        val cid = direct()
        val share = a.location.startLive(cid, fix, 900)!!
        val moved = fix.copy(latE7 = fix.latE7 + 5_000, headingDeg = 90, speedCms = 140, fixMs = fix.fixMs + 40_000)
        assertTrue(a.location.sendUpdate(share, moved))
        val item = lastItem()
        assertFalse(item.urgent)
        assertNull(item.messageLocalId)
        assertEquals((clock.now() + 300_000).toDouble(), item.expiresMs.toDouble(), 5.0)
        assertArrayEquals(b.me.userId, item.recipientUserId)
        assertNull(item.groupId)
        val c = item.content()
        assertTrue(c.hasLocationUpdate())
        assertFalse(c.hasData())
        val u = c.locationUpdate
        assertArrayEquals(share, u.messageId.toByteArray())
        assertEquals(moved.latE7, u.latE7)
        assertEquals(moved.lonE7, u.lonE7)
        assertEquals(90, u.headingDeg)
        assertEquals(140, u.speedCms)
        assertEquals(moved.fixMs, u.fixMs)
        assertFalse(u.stopped)
        assertFalse(u.hasGroup())
        // never a message row: only the start is a LOCATION message
        assertEquals(1, a.db.messageDao().all().count { it.kind == MessageKind.LOCATION })
        assertEquals(1, a.db.messageDao().all().count { it.outgoing })
        assertEquals(moved.latE7, a.db.liveLocationDao().get(share)!!.latE7)
    }

    @Test fun stopExpiresAtLiveEndAndMarksRow() = runBlocking {
        val cid = direct()
        val share = a.location.startLive(cid, fix, 900)!!
        val liveUntil = a.db.liveLocationDao().get(share)!!.liveUntilMs
        assertTrue(a.location.stop(share))
        val item = lastItem()
        assertEquals(liveUntil, item.expiresMs)
        assertFalse(item.urgent)
        assertNull(item.messageLocalId)
        val u = item.content().locationUpdate
        assertTrue(u.stopped)
        assertArrayEquals(share, u.messageId.toByteArray())
        assertTrue(a.db.liveLocationDao().get(share)!!.stopped)
        // a stopped share sends nothing more
        val n = a.db.outboxDao().all().size
        assertFalse(a.location.sendUpdate(share, fix.copy(fixMs = fix.fixMs + 60_000)))
        assertFalse(a.location.stop(share))
        assertEquals(n, a.db.outboxDao().all().size)
    }

    @Test fun openEndedStopKeptSevenDays() = runBlocking {
        val cid = direct()
        val share = a.location.startLive(cid, fix, LocationCodec.UNTIL_STOPPED)!!
        assertEquals(Long.MAX_VALUE, a.db.liveLocationDao().get(share)!!.liveUntilMs)
        assertEquals(LocationCodec.UNTIL_STOPPED, lastItem().content().data.location.livePeriodS)
        clock.advance(3_600_000)
        assertTrue(a.location.stop(share))
        val item = lastItem()
        assertEquals((clock.now() + 7 * 86_400_000L).toDouble(), item.expiresMs.toDouble(), 5.0)
        assertTrue(item.content().locationUpdate.stopped)
        assertTrue(a.db.liveLocationDao().get(share)!!.stopped)
    }

    @Test fun stopAfterLiveEndOnlyMarksRow() = runBlocking {
        val cid = direct()
        val share = a.location.startLive(cid, fix, 900)!!
        clock.advance(901_000)
        val n = a.db.outboxDao().all().size
        assertFalse(a.location.stop(share))
        assertEquals(n, a.db.outboxDao().all().size)
        assertTrue(a.db.liveLocationDao().get(share)!!.stopped)
    }

    @Test fun groupUpdateGoesThroughGroupPathWithExpiry() = runBlocking {
        val (cid, gid) = group()
        val share = a.location.startLive(cid, fix, 1800)!!
        val start = lastItem()
        assertArrayEquals(gid, start.groupId)
        assertTrue(start.urgent)
        assertEquals(gid.toList(), start.content().data.group.groupId.toByteArray().toList())
        assertEquals(1, a.db.messageRecipientDao().forMessage(start.messageLocalId!!).size)

        assertTrue(a.location.sendUpdate(share, fix.copy(fixMs = fix.fixMs + 40_000)))
        val item = lastItem()
        assertArrayEquals(gid, item.groupId)
        assertEquals(0, item.recipientUserId.size)
        assertFalse(item.urgent)
        assertNull(item.messageLocalId)
        assertEquals((clock.now() + 300_000).toDouble(), item.expiresMs.toDouble(), 5.0)
        val u = item.content().locationUpdate
        assertArrayEquals(gid, u.group.groupId.toByteArray())
        assertArrayEquals(share, u.messageId.toByteArray())

        assertTrue(a.location.stop(share))
        assertArrayEquals(gid, lastItem().groupId)
        assertEquals(a.db.liveLocationDao().get(share)!!.liveUntilMs, lastItem().expiresMs)
        assertEquals(1, a.db.messageDao().all().count { it.kind == MessageKind.LOCATION })
    }

    @Test fun everyEnqueueTriggersSend() = runBlocking {
        val cid = direct()
        assertEquals(0, a.sendTriggers.get())
        a.location.sendPin(cid, fix)
        val share = a.location.startLive(cid, fix, 900)!!
        a.location.sendUpdate(share, fix.copy(fixMs = fix.fixMs + 40_000))
        a.location.stop(share)
        assertEquals(4, a.sendTriggers.get())
    }

    @Test fun locationSendsKeepTheDraft() = runBlocking {
        val cid = direct()
        a.messages.setDraft(cid, "черновик")
        a.location.sendPin(cid, fix)
        assertEquals("черновик", a.db.conversationDao().get(cid)!!.draft)
        a.location.startLive(cid, fix, 3600)
        assertEquals("черновик", a.db.conversationDao().get(cid)!!.draft)
        a.messages.sendText(cid, "текст")
        assertEquals("", a.db.conversationDao().get(cid)!!.draft)
    }

    @Test fun onlyKnownLivePeriods() = runBlocking {
        val cid = direct()
        for (p in listOf(0, 60, 7200)) {
            try { a.location.startLive(cid, fix, p); throw AssertionError("period $p accepted") } catch (_: IllegalArgumentException) {}
        }
        assertEquals(0, a.db.messageDao().all().count { it.kind == MessageKind.LOCATION })
    }

    @Test fun incomingShareIsNotOurs() = runBlocking {
        val cid = direct()
        val share = a.location.startLive(cid, fix, 900)!!
        val row = a.db.liveLocationDao().get(share)!!
        a.db.liveLocationDao().upsert(row.copy(outgoing = false))
        val n = a.db.outboxDao().all().size
        assertFalse(a.location.sendUpdate(share, fix.copy(fixMs = fix.fixMs + 40_000)))
        assertFalse(a.location.stop(share))
        assertEquals(n, a.db.outboxDao().all().size)
    }
}
