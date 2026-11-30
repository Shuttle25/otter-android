package app.ottermsg.core.data.avatar

import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.TestClock
import app.ottermsg.core.data.TestGraph
import app.ottermsg.core.data.avatar.AvatarFixtures.PNG
import app.ottermsg.core.data.avatar.AvatarFixtures.big
import app.ottermsg.core.data.avatar.AvatarFixtures.jpeg
import app.ottermsg.core.data.avatar.AvatarFixtures.threeContacts
import app.ottermsg.core.data.avatar.AvatarFixtures.update
import app.ottermsg.core.data.eventually
import app.ottermsg.core.data.push.MessageAlerts
import app.ottermsg.proto.v1.Content
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections

/** M16 (D162): incoming profile photos, end to end and every check as its own hostile case (each is ignored). */
@RunWith(RobolectricTestRunner::class)
class AvatarReceiverTest {
    private class Recording : MessageAlerts {
        val incoming: MutableList<Long> = Collections.synchronizedList(mutableListOf())
        override suspend fun onIncoming(conversationId: Long) { incoming += conversationId }
        override fun onRead(conversationId: Long) {}
    }

    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val bAlerts = Recording()
    private val a = TestGraph(node, clock)
    private val b = TestGraph(node, clock, alerts = bAlerts)
    private val c = TestGraph(node, clock)
    private val all = listOf(a, b, c)

    @After fun tearDown() = all.forEach { it.close() }

    private suspend fun setup() = threeContacts(node, a, b, c)

    private suspend fun settle() {
        eventually(what = "outboxes drained") { all.all { it.db.outboxDao().all().none { o -> o.sentMs == null } } }
        eventually(what = "mailboxes drained") { all.all { node.mailbox(it.me.userId).isEmpty() } }
    }

    /** A text from [from] to [to] that [to] has stored (both have the 1:1 chat). */
    private suspend fun text(from: TestGraph, to: TestGraph, body: String = "Привет") {
        val local = checkNotNull(from.messages.sendText(from.messages.conversationWith(to.me.userId), body))
        val id = from.db.messageDao().get(local)!!.messageId
        eventually(what = "$body arrives") { to.db.messageDao().byMessageId(id) != null }
        settle()
    }

    /** A group of A (admin) with [members]; returns its id once every member has it. */
    private suspend fun group(vararg members: TestGraph): ByteArray {
        val cid = a.groups.create("Семья", false, members.map { it.me.userId })
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        for (m in members) eventually(what = "group reaches a member") { m.db.groupDao().get(gid)?.version == 1L }
        settle()
        return gid
    }

    private suspend fun TestGraph.avatarOf(g: TestGraph) = db.avatarDao().get(g.me.userId)

    // ---- end to end ----

    @Test fun photoReachesThePeerSilentlyAndRemovalLeavesATombstone() = runBlocking {
        setup()
        text(a, b)
        val bCid = b.messages.conversationWith(a.me.userId)
        b.messages.markConversationRead(bCid)
        settle()
        val before = b.db.conversationDao().get(bCid)!!
        val chats = b.db.conversationDao().all().size
        val msgs = b.db.messageDao().all().size
        val alerts = bAlerts.incoming.size
        val photo = jpeg(tag = "anna-1")
        assertTrue(a.avatars.setMine(photo))
        eventually(what = "B has A's photo") { b.avatarOf(a)?.jpeg != null }
        settle()
        val row = b.avatarOf(a)!!
        assertArrayEquals(photo, row.jpeg)
        assertEquals(a.avatarOf(a)!!.version, row.version)
        assertArrayEquals(photo, b.avatars.jpeg(a.me.userId))
        assertEquals(listOf(a.me.userId.toList()), b.avatars.observePhotos().first().map { it.userId.toList() })
        // silent: no chat, no message, no unread, no activity change, no alert, no receipt
        assertEquals(chats, b.db.conversationDao().all().size)
        assertEquals(msgs, b.db.messageDao().all().size)
        val after = b.db.conversationDao().get(bCid)!!
        assertEquals(before.unread, after.unread)
        assertEquals(before.lastActivityMs, after.lastActivityMs)
        assertEquals(alerts, bAlerts.incoming.size)
        assertTrue("no receipt for a photo", b.db.outboxDao().all().isEmpty())

        a.avatars.removeMine()
        eventually(what = "B sees the removal") { b.avatarOf(a)?.let { it.jpeg == null && it.version > row.version } == true }
        assertNull(b.avatars.jpeg(a.me.userId))
        assertTrue(b.avatars.observePhotos().first().isEmpty())
    }

    @Test fun groupPhotoReachesMembersWithoutA1to1Chat() = runBlocking {
        setup()
        val gid = group(b, c)
        val chats = c.db.conversationDao().all().size
        val photo = jpeg(tag = "anna-g")
        assertTrue(a.avatars.setMine(photo))
        for (g in listOf(b, c)) eventually(what = "a member has A's photo") { g.avatarOf(a)?.jpeg?.contentEquals(photo) == true }
        settle()
        assertEquals("no 1:1 chat is created", chats, c.db.conversationDao().all().size)
        assertNull(c.db.conversationDao().byPeer(a.me.userId))
        assertTrue(c.db.groupDao().get(gid)!!.iAmMember)
    }

    @Test fun strangerThroughTheReceiverCreatesNothing() = runBlocking {
        setup()
        assertNull(b.db.conversationDao().byPeer(c.me.userId))
        val chats = b.db.conversationDao().all().size
        c.outbox.enqueue(b.me.userId, Content.newBuilder().setProfile(update(clock.now(), jpeg())).setSentMs(clock.now()).build(),
            messageLocalId = null, urgent = false)
        settle()
        assertNull(b.avatarOf(c))
        assertEquals(chats, b.db.conversationDao().all().size)
        assertNull(b.db.conversationDao().byPeer(c.me.userId))
        assertTrue(b.db.messageDao().all().isEmpty())
        assertTrue("no receipt", b.db.outboxDao().all().isEmpty())
        assertTrue(bAlerts.incoming.isEmpty())
    }

    // ---- hostile cases (direct calls; each is ignored) ----

    @Test fun olderOrSameVersionReplayIsIgnored() = runBlocking {
        setup()
        text(a, b)
        val t = clock.now()
        val newer = jpeg(tag = "new")
        b.avatars.onIncoming(a.me.userId, null, update(t, newer))
        b.avatars.onIncoming(a.me.userId, null, update(t - 10, jpeg(tag = "old")))
        b.avatars.onIncoming(a.me.userId, null, update(t, jpeg(tag = "same")))
        b.avatars.onIncoming(a.me.userId, null, update(t - 5, removed = true))
        assertArrayEquals(newer, b.avatarOf(a)!!.jpeg)
        assertEquals(t, b.avatarOf(a)!!.version)
        // an older photo cannot come back after a removal either
        b.avatars.onIncoming(a.me.userId, null, update(t + 1, removed = true))
        b.avatars.onIncoming(a.me.userId, null, update(t, newer))
        assertNull(b.avatarOf(a)!!.jpeg)
        assertEquals(t + 1, b.avatarOf(a)!!.version)
    }

    @Test fun farFutureVersionIsIgnored() = runBlocking {
        setup()
        text(a, b)
        b.avatars.onIncoming(a.me.userId, null, update(clock.now() + 2 * 24 * 3600_000L, jpeg()))
        b.avatars.onIncoming(a.me.userId, null, update(-1L, jpeg()))  // uint64 above Long.MAX_VALUE
        b.avatars.onIncoming(a.me.userId, null, update(0L, jpeg()))
        assertNull(b.avatarOf(a))
        b.avatars.onIncoming(a.me.userId, null, update(clock.now() + AvatarRules.FUTURE_MS - 60_000, jpeg()))
        assertTrue("up to a day ahead is fine", b.avatarOf(a)?.jpeg != null)
    }

    @Test fun oversizedPayloadsAreIgnored() = runBlocking {
        setup()
        text(a, b)
        b.avatars.onIncoming(a.me.userId, null, update(clock.now(), big(200 * 1024)))
        b.avatars.onIncoming(a.me.userId, null, update(clock.now(), big(5 * 1024 * 1024)))
        assertNull(b.avatarOf(a))
    }

    @Test fun nonJpegAndHugeDimensionsAreIgnored() = runBlocking {
        setup()
        text(a, b)
        b.avatars.onIncoming(a.me.userId, null, update(clock.now(), PNG))
        b.avatars.onIncoming(a.me.userId, null, update(clock.now(), jpeg(4000, 4000)))
        b.avatars.onIncoming(a.me.userId, null, update(clock.now(), jpeg(10, 10)))
        b.avatars.onIncoming(a.me.userId, null, update(clock.now(), ByteArray(0))) // neither a photo nor removed
        assertNull(b.avatarOf(a))
    }

    @Test fun strangerWithoutChatOrSharedGroupIsIgnored() = runBlocking {
        setup()
        assertTrue(b.db.contactDao().get(c.me.userId)!!.entryVersion > 0)
        b.avatars.onIncoming(c.me.userId, null, update(clock.now(), jpeg()))
        assertNull(b.avatarOf(c))
        // an unknown account is ignored as well
        b.avatars.onIncoming(ByteArray(32) { 7 }, null, update(clock.now(), jpeg()))
        assertTrue(b.db.avatarDao().everything().isEmpty())
    }

    @Test fun sharedGroupAllows1to1Photo() = runBlocking {
        setup()
        group(b, c)
        assertNull(b.db.conversationDao().byPeer(c.me.userId))
        b.avatars.onIncoming(c.me.userId, null, update(clock.now(), jpeg()))
        assertTrue(b.avatarOf(c)?.jpeg != null)
        assertNull("still no chat", b.db.conversationDao().byPeer(c.me.userId))
    }

    @Test fun groupPhotoFromARemovedMemberIsIgnored() = runBlocking {
        setup()
        val gid = group(b, c)
        a.groups.removeMember(gid, c.me.userId)
        eventually(what = "B sees C removed") { b.db.groupDao().isMember(gid, c.me.userId) == 0 }
        settle()
        b.avatars.onIncoming(c.me.userId, gid, update(clock.now(), jpeg(), gid = gid))
        assertNull(b.avatarOf(c))
        // the admin, still a member: accepted
        b.avatars.onIncoming(a.me.userId, gid, update(clock.now(), jpeg(), gid = gid))
        assertTrue(b.avatarOf(a)?.jpeg != null)
    }

    @Test fun groupPhotoForAGroupILeftIsIgnored() = runBlocking {
        setup()
        val gid = group(b)
        b.groups.leave(gid)
        assertEquals(false, b.db.groupDao().get(gid)?.iAmMember)
        b.avatars.onIncoming(a.me.userId, gid, update(clock.now(), jpeg(), gid = gid))
        // and an unknown group: dropped, never parked
        b.avatars.onIncoming(a.me.userId, ByteArray(16) { 3 }, update(clock.now(), jpeg(), gid = ByteArray(16) { 3 }))
        assertTrue(b.db.avatarDao().everything().isEmpty())
    }

    @Test fun groupMismatchBetweenEnvelopeAndUpdateIsIgnored() = runBlocking {
        setup()
        val gid = group(b)
        b.avatars.onIncoming(a.me.userId, null, update(clock.now(), jpeg(), gid = gid))  // group update in a 1:1 envelope
        b.avatars.onIncoming(a.me.userId, gid, update(clock.now(), jpeg()))             // 1:1 update through a group
        assertTrue(b.db.avatarDao().everything().isEmpty())
        b.avatars.onIncoming(a.me.userId, gid, update(clock.now(), jpeg(), gid = gid))
        assertTrue(b.avatarOf(a)?.jpeg != null)
    }

    @Test fun revokedSenderIsIgnoredAndItsPhotoDeleted() = runBlocking {
        setup()
        text(a, b)
        text(c, b)
        b.avatars.onIncoming(c.me.userId, null, update(clock.now(), jpeg(tag = "vera")))
        assertTrue(b.avatarOf(c)?.jpeg != null)
        val contact = b.db.contactDao().get(c.me.userId)!!
        b.db.contactDao().upsert(contact.copy(revoked = true))
        b.avatars.onIncoming(c.me.userId, null, update(clock.now() + 1000, jpeg(tag = "vera-2")))
        assertArrayEquals(jpeg(tag = "vera"), b.avatarOf(c)!!.jpeg)
        // the revocation path deletes the row
        b.groupRevocations.handle()
        assertNull(b.avatarOf(c))
        b.avatars.onIncoming(c.me.userId, null, update(clock.now() + 2000, jpeg()))
        assertNull(b.avatarOf(c))
    }

    @Test fun myOwnIdIsIgnored() = runBlocking {
        setup()
        text(a, b)
        b.avatars.onIncoming(b.me.userId, null, update(clock.now(), jpeg()))
        assertNull(b.avatarOf(b))
    }
}
