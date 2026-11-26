package app.ottermsg.core.data

import app.ottermsg.core.database.entity.OutboxEntity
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

/** M11 (D140): a group outbox item past its expiry is dropped unsent; a sent one signs its expiry into the record. */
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
        val s = node.connect().also { it.login(a.me.userId, a.me.accountKey) }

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
}
