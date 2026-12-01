package app.ottermsg.core.data

import app.ottermsg.core.data.messaging.GroupReceiver
import app.ottermsg.core.database.entity.OutboxEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.proto.v1.DataMessage
import app.ottermsg.proto.v1.GroupContext
import app.ottermsg.proto.v1.GroupEvent
import app.ottermsg.proto.v1.LocationUpdate
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.Envelope
import app.ottermsg.proto.v1.RecordBody
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * M11 (D140): a group outbox item past its expiry is dropped unsent; a sent one signs its expiry into the record; a parked
 * record past its expiry is dropped quietly.
 */
@RunWith(RobolectricTestRunner::class)
class GroupExpiryTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock)
    private val b = TestGraph(node, clock)

    @After fun tearDown() { a.close(); b.close() }

    @Test fun expiredGroupItemIsDroppedAndTheSentOneCarriesItsExpiry() = runBlocking {
        a.register(node.bootstrapLink(), "Анна", "anna").getOrThrow()
        a.online()
        b.register(a.invites.create().link, "Борис", "boris").getOrThrow()
        b.online()
        eventually(what = "inviter and invitee know each other") {
            a.db.contactDao().get(b.me.userId) != null && b.db.contactDao().get(a.me.userId)?.entryVersion?.let { it > 0 } == true
        }
        val cid = a.groups.create("Семья", false, listOf(b.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        eventually(what = "group reaches B") { b.db.groupDao().get(gid)?.version == 1L }
        // both offline: A's outbox is driven by hand, B does not ack what lands in its mailbox
        a.offline(); b.offline()
        val s = node.connect().also { it.login(a.me.userId, a.me.accountKey, 0, app.ottermsg.proto.v1.ClientKind.PHONE) }

        val content = Content.newBuilder().setSentMs(clock.now()).build().toByteArray()
        val live = clock.now() + 300_000
        val keep = a.db.outboxDao().insert(OutboxEntity(recipientUserId = ByteArray(0), contentBytes = content, messageLocalId = null,
            urgent = true, createdMs = clock.now(), groupId = gid, expiresMs = live))
        val gone = a.db.outboxDao().insert(OutboxEntity(recipientUserId = ByteArray(0), contentBytes = content, messageLocalId = null,
            urgent = true, createdMs = clock.now(), groupId = gid, expiresMs = clock.now() - 1))
        a.outbox.drainOnce(s)

        val group = node.mailbox(b.me.userId).filter {
            Envelope.parseFrom(RecordBody.parseFrom(it.body).payload).kind == Envelope.Kind.SENDER_KEY
        }
        assertEquals(1, group.size)
        assertEquals(live, RecordBody.parseFrom(group.single().body).expiresMs)
        assertTrue("expired item deleted unsent", a.db.outboxDao().get(gone) == null)
        assertTrue("live item sent", a.db.outboxDao().get(keep)?.sentMs != null || a.db.outboxDao().get(keep) == null)
    }

    /** A parked group envelope (no sender key yet) past its own expiry is dropped quietly after 7 days, not shown. */
    @Test fun expiredParkedRecordIsDroppedQuietly() = runBlocking {
        a.register(node.bootstrapLink(), "Анна", "anna").getOrThrow()
        a.online()
        b.register(a.invites.create().link, "Борис", "boris").getOrThrow()
        b.online()
        eventually(what = "inviter and invitee know each other") {
            a.db.contactDao().get(b.me.userId) != null && b.db.contactDao().get(a.me.userId)?.entryVersion?.let { it > 0 } == true
        }
        val cid = a.groups.create("Семья", false, listOf(b.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        eventually(what = "group reaches B") { b.db.groupDao().get(gid)?.version == 1L }
        eventually(what = "B's mailbox drained") { node.mailbox(b.me.userId).isEmpty() }
        a.offline(); b.offline()
        val s = node.connect().also { it.login(a.me.userId, a.me.accountKey, 0, app.ottermsg.proto.v1.ClientKind.PHONE) }

        val update = Content.newBuilder().setLocationUpdate(LocationUpdate.newBuilder().setMessageId(bs(ByteArray(16) { 1 }))
            .setGroup(GroupContext.newBuilder().setGroupId(bs(gid))).setFixMs(clock.now())).setSentMs(clock.now()).build()
        val text = Content.newBuilder().setData(DataMessage.newBuilder().setMessageId(bs(ByteArray(16) { 2 })).setText("привет")
            .setGroup(GroupContext.newBuilder().setGroupId(bs(gid)))).setSentMs(clock.now()).build()
        a.db.outboxDao().insert(OutboxEntity(recipientUserId = ByteArray(0), contentBytes = update.toByteArray(), messageLocalId = null,
            urgent = false, createdMs = clock.now(), groupId = gid, expiresMs = clock.now() + 300_000))
        a.db.outboxDao().insert(OutboxEntity(recipientUserId = ByteArray(0), contentBytes = text.toByteArray(), messageLocalId = null,
            urgent = true, createdMs = clock.now(), groupId = gid))
        a.outbox.drainOnce(s)

        // B gets both group envelopes without A's sender key (its SKDM stays in the mailbox): both are parked
        val group = node.mailbox(b.me.userId).filter {
            Envelope.parseFrom(RecordBody.parseFrom(it.body).payload).kind == Envelope.Kind.SENDER_KEY
        }
        assertEquals(2, group.size)
        for (r in group) {
            val body = RecordBody.parseFrom(r.body)
            b.groupReceiver.onEnvelope(a.me.userId, body.author.toByteArray() + body.id.toByteArray(), r, body, Envelope.parseFrom(body.payload))
        }
        assertEquals(2, b.db.groupDao().pendingEnvelopesBefore(Long.MAX_VALUE).size)

        clock.advance(GroupReceiver.PENDING_SHOW_AFTER_MS + 1)
        b.groupReceiver.expirePending()
        assertTrue(b.db.groupDao().pendingEnvelopesBefore(Long.MAX_VALUE).isEmpty())
        val undecryptable = b.db.messageDao().all().filter {
            it.kind == MessageKind.SYSTEM_GROUP && GroupEvent.parseFrom(it.systemData).type == GroupEvent.Type.UNDECRYPTABLE
        }
        assertEquals("only the normal message is shown as undecryptable", 1, undecryptable.size)
    }
}
