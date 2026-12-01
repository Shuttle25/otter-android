package app.ottermsg.core.data

import app.ottermsg.core.data.messaging.Outbox
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.Location
import app.ottermsg.proto.v1.Status
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OutboxTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock)
    private val b = TestGraph(node, clock)

    @After fun tearDown() { a.close(); b.close() }

    /** A and B registered; only B has a session object, which the tests drive by hand (no workers). */
    private suspend fun setup(): Pair<Long, FakeNode.Session> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        a.online()
        b.register(a.invites.create().link, "Боря", "borya").getOrThrow()
        a.offline()
        val s = node.connect()
        s.login(b.me.userId, b.me.accountKey, 0, app.ottermsg.proto.v1.ClientKind.PHONE)
        b.directory.sync(s) // the inviter from the link is used only once the directory confirms it (C23)
        return b.messages.conversationWith(a.me.userId) to s
    }

    @Test fun transientErrorBacksOffAndKeepsRecord() = runBlocking {
        val (cid, s) = setup()
        val local = b.messages.sendText(cid, "hi")!!
        node.failSend = Status.STATUS_RETRY_LATER // transient: prekeys fetched, record built, send refused
        b.outbox.drainOnce(s)
        val item = b.db.outboxDao().due(Long.MAX_VALUE).single()
        assertEquals(1, item.attempts)
        assertTrue(item.nextAttemptMs > clock.now())
        val record = item.recordBytes!! // encrypted once and persisted before the first send
        assertEquals(MessageStatus.PENDING, b.db.messageDao().get(local)!!.status)

        node.failSend = null
        node.reachable = false
        clock.advance(Outbox.MAX_BACKOFF_MS)
        b.outbox.drainOnce(s) // unreachable: transient again
        assertEquals(2, b.db.outboxDao().due(Long.MAX_VALUE).single().attempts)
        assertTrue(record.contentEquals(b.db.outboxDao().due(Long.MAX_VALUE).single().recordBytes))

        node.reachable = true
        b.outbox.drainOnce(s) // not due yet
        assertEquals(1, b.db.outboxDao().due(Long.MAX_VALUE).size)
        clock.advance(Outbox.MAX_BACKOFF_MS)
        b.outbox.drainOnce(s)
        assertTrue(b.db.outboxDao().due(clock.now()).isEmpty()) // sent: kept for a possible 24 h resend, not due now
        assertEquals(MessageStatus.SENT, b.db.messageDao().get(local)!!.status)
        assertEquals(1, node.mailbox(a.me.userId).size)
    }

    @Test fun permanentErrorFailsThenRetryRequeues() = runBlocking {
        val (cid, s) = setup()
        val local = b.messages.sendText(cid, "hi")!!
        node.failSend = Status.STATUS_INVALID
        b.outbox.drainOnce(s)
        assertEquals(MessageStatus.FAILED, b.db.messageDao().get(local)!!.status)
        assertTrue(b.db.outboxDao().due(Long.MAX_VALUE).isEmpty())

        node.failSend = null
        assertTrue(b.messages.retry(local))
        assertEquals(MessageStatus.PENDING, b.db.messageDao().get(local)!!.status)
        b.outbox.drainOnce(s)
        assertEquals(MessageStatus.SENT, b.db.messageDao().get(local)!!.status)
        assertTrue(!b.messages.retry(local)) // only FAILED messages can be retried
    }

    /** M11 (D140): a failed location message is re-sent with its original Location. */
    @Test fun retryResendsLocation() = runBlocking {
        val (cid, _) = setup()
        // a public landmark (a city square)
        val loc = Location.newBuilder().setLatE7(557_539_000).setLonE7(376_208_000).setAccuracyM(15).setLivePeriodS(900).build()
        val mid = ByteArray(16) { 5 }
        val local = b.db.messageDao().insert(MessageEntity(messageId = mid, conversationId = cid, senderId = b.me.userId, outgoing = true,
            sentMs = 7, receivedMs = 7, body = "📍 fallback", status = MessageStatus.FAILED, kind = MessageKind.LOCATION, systemData = loc.toByteArray()))
        assertTrue(b.messages.retry(local))
        assertEquals(MessageStatus.PENDING, b.db.messageDao().get(local)!!.status)
        val item = b.db.outboxDao().due(Long.MAX_VALUE).single()
        assertTrue(item.urgent)
        val data = Content.parseFrom(item.contentBytes).data
        assertTrue(data.messageId.toByteArray().contentEquals(mid))
        assertEquals("📍 fallback", data.text)
        assertEquals(loc, data.location)
    }

    @Test fun retryOfUnreadableLocationFailsQuietly() = runBlocking {
        val (cid, _) = setup()
        val local = b.db.messageDao().insert(MessageEntity(messageId = ByteArray(16) { 6 }, conversationId = cid, senderId = b.me.userId,
            outgoing = true, sentMs = 7, receivedMs = 7, body = "📍", status = MessageStatus.FAILED, kind = MessageKind.LOCATION,
            systemData = byteArrayOf(0x0a, 0x7f, 0x01))) // truncated length-delimited field: not a Location
        assertTrue(!b.messages.retry(local))
        assertEquals(MessageStatus.FAILED, b.db.messageDao().get(local)!!.status)
        assertTrue(b.db.outboxDao().due(Long.MAX_VALUE).isEmpty())
    }

    @Test fun backoffCapsAtFiveMinutes() = runBlocking {
        val (cid, s) = setup()
        b.messages.sendText(cid, "hi")
        node.reachable = false
        repeat(12) {
            clock.advance(Outbox.MAX_BACKOFF_MS)
            b.outbox.drainOnce(s)
        }
        val item = b.db.outboxDao().due(Long.MAX_VALUE).single()
        assertTrue(item.nextAttemptMs - clock.now() <= Outbox.MAX_BACKOFF_MS)
        assertEquals(12, item.attempts)
    }

    @Test fun retryLaterKeepsPending() = runBlocking {
        val (cid, s) = setup()
        val local = b.messages.sendText(cid, "hi")!!
        node.failFetch = Status.STATUS_RETRY_LATER // our recipient is not replicated to this node yet
        b.outbox.drainOnce(s)
        assertEquals(MessageStatus.PENDING, b.db.messageDao().get(local)!!.status)
        assertEquals(1, b.db.outboxDao().due(Long.MAX_VALUE).single().attempts)
        node.failFetch = null
        node.failSend = Status.STATUS_RETRY_LATER
        clock.advance(Outbox.MAX_BACKOFF_MS)
        b.outbox.drainOnce(s)
        assertEquals(MessageStatus.PENDING, b.db.messageDao().get(local)!!.status)
    }

    @Test fun resendAfter24hRecoversALostRecordOnce() = runBlocking {
        val (cid, s) = setup()
        val local = b.messages.sendText(cid, "hi")!!
        b.outbox.drainOnce(s)
        assertEquals(MessageStatus.SENT, b.db.messageDao().get(local)!!.status)
        node.forgetMailbox(a.me.userId) // the node holding it died before A fetched it
        clock.advance(app.ottermsg.core.database.dao.OutboxDao.RESEND_AFTER_MS - 1_000)
        b.outbox.drainOnce(s)
        assertEquals(0, node.mailbox(a.me.userId).size) // not yet
        clock.advance(2_000)
        b.outbox.drainOnce(s)
        assertEquals(1, node.mailbox(a.me.userId).size) // the identical record again
        clock.advance(app.ottermsg.core.database.dao.OutboxDao.RESEND_AFTER_MS)
        b.outbox.drainOnce(s)
        assertEquals("resent only once", 2, node.sends)
        a.online()
        eventually(what = "A has it once") { a.messages.observeMessages(a.messages.conversationWith(b.me.userId)).first().size == 1 }
        a.receiver.handle(a.session!!, node.mailbox(a.me.userId)) // duplicate delivery is ignored
        assertEquals(1, a.messages.observeMessages(a.messages.conversationWith(b.me.userId)).first().size)
    }

    @Test fun deliveryReceiptRemovesOutboxRow() = runBlocking {
        val (cid, s) = setup()
        val local = b.messages.sendText(cid, "hi")!!
        b.outbox.drainOnce(s)
        assertEquals(1, b.db.outboxDao().due(Long.MAX_VALUE).size)
        a.online() // receives, sends a DELIVERED receipt
        eventually(what = "receipt in B's mailbox") { node.mailbox(b.me.userId).isNotEmpty() }
        b.receiver.handle(s, node.mailbox(b.me.userId))
        assertEquals(MessageStatus.DELIVERED, b.db.messageDao().get(local)!!.status)
        assertTrue(b.db.outboxDao().due(Long.MAX_VALUE).isEmpty())
    }
    @Test fun expiredItemIsDroppedAndLiveItemCarriesExpiry() = runBlocking {
        val (_, s) = setup()
        val content = app.ottermsg.proto.v1.Content.newBuilder().setSentMs(1).build()
        val dead = b.outbox.enqueue(a.me.userId, content, messageLocalId = null, urgent = true, expiresMs = clock.now() - 1)
        val expires = clock.now() + 120_000
        b.outbox.enqueue(a.me.userId, content, messageLocalId = null, urgent = true, expiresMs = expires)
        assertEquals(expires, b.db.outboxDao().due(Long.MAX_VALUE).last().expiresMs)
        b.outbox.drainOnce(s)
        assertNull(b.db.outboxDao().get(dead))
        assertEquals(1, node.sends) // only the live item went out
        val sent = node.mailbox(a.me.userId).single()
        assertEquals(expires, app.ottermsg.proto.v1.RecordBody.parseFrom(sent.body).expiresMs)
        assertTrue(b.db.outboxDao().due(Long.MAX_VALUE).isEmpty()) // not a data message: not kept for the 24 h resend
    }
}
