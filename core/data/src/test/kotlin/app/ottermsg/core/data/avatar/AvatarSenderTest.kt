package app.ottermsg.core.data.avatar

import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.TestClock
import app.ottermsg.core.data.TestGraph
import app.ottermsg.core.data.avatar.AvatarFixtures.jpeg
import app.ottermsg.core.data.avatar.AvatarFixtures.profileItems
import app.ottermsg.core.data.avatar.AvatarFixtures.threeContacts
import app.ottermsg.core.data.eventually
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.Content
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** M16 (D162): setting my photo, the eager fan-out and the lazy catch-up before data messages. */
@RunWith(RobolectricTestRunner::class)
class AvatarSenderTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock)
    private val b = TestGraph(node, clock)
    private val c = TestGraph(node, clock)
    private val all = listOf(a, b, c)

    @After fun tearDown() = all.forEach { it.close() }

    private suspend fun settle() {
        eventually(what = "outboxes drained") { all.all { it.db.outboxDao().all().none { o -> o.sentMs == null } } }
        eventually(what = "mailboxes drained") { all.all { node.mailbox(it.me.userId).isEmpty() } }
    }

    private suspend fun group(vararg members: TestGraph): ByteArray {
        val cid = a.groups.create("Семья", false, members.map { it.me.userId })
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        for (m in members) eventually(what = "group reaches a member") { m.db.groupDao().get(gid)?.version == 1L }
        settle()
        return gid
    }

    @Test fun setMineRejectsInvalidPhotos() = runBlocking {
        threeContacts(node, a, b, c)
        assertFalse(a.avatars.setMine(jpeg(4000, 4000)))
        assertFalse(a.avatars.setMine(AvatarFixtures.PNG))
        assertFalse(a.avatars.setMine(AvatarFixtures.big(200 * 1024)))
        assertNull(a.db.avatarDao().get(a.me.userId))
        assertNull(a.avatars.myJpeg())
    }

    @Test fun fanOutReachesEveryPeerAndGroupOnce() = runBlocking {
        threeContacts(node, a, b, c)
        a.messages.conversationWith(b.me.userId)
        a.messages.conversationWith(c.me.userId)
        val gid = group(b, c)
        a.db.conversationDao().getOrCreateNews(clock.now())
        // C is revoked on A's phone: its chat stays, but it gets nothing
        a.db.contactDao().upsert(a.db.contactDao().get(c.me.userId)!!.copy(revoked = true))
        a.offline() // keep the items in A's outbox to look at them
        val triggers = a.sendTriggers.get()
        val photo = jpeg(tag = "anna")
        assertTrue(a.avatars.setMine(photo))
        assertTrue("a change wakes the sender", a.sendTriggers.get() > triggers)
        val mine = a.db.avatarDao().get(a.me.userId)!!
        assertArrayEquals(photo, mine.jpeg)
        assertArrayEquals(photo, a.avatars.myJpeg())
        assertArrayEquals(photo, a.avatars.observeMine().first())
        val items = a.profileItems()
        assertEquals(2, items.size)
        val direct = items.single { it.groupId == null }
        assertArrayEquals(b.me.userId, direct.recipientUserId)
        val grp = items.single { it.groupId != null }
        assertArrayEquals(gid, grp.groupId); assertTrue(grp.recipientUserId.isEmpty())
        for (i in items) {
            assertFalse(i.urgent); assertNull(i.messageLocalId)
            assertEquals(i.createdMs + AvatarRules.RECORD_TTL_MS, i.expiresMs)
            val u = Content.parseFrom(i.contentBytes).profile
            assertEquals(mine.version, u.version); assertArrayEquals(photo, u.avatarJpeg.toByteArray()); assertFalse(u.removed)
        }
        assertArrayEquals(gid, Content.parseFrom(grp.contentBytes).profile.group.groupId.toByteArray())
        assertFalse(Content.parseFrom(direct.contentBytes).profile.hasGroup())
        assertEquals(mine.version, a.db.avatarDao().sentVersion(b.me.userId, false))
        assertEquals(mine.version, a.db.avatarDao().sentVersion(gid, true))
        assertNull(a.db.avatarDao().sentVersion(c.me.userId, false))

        // a second fan-out without a change sends nothing more
        a.avatarSender.fanOut()
        assertEquals(2, a.profileItems().size)
        // a removal goes everywhere again, as `removed`, with a larger version
        a.avatars.removeMine()
        val removal = a.profileItems().drop(2)
        assertEquals(2, removal.size)
        for (i in removal) {
            val u = Content.parseFrom(i.contentBytes).profile
            assertTrue(u.removed); assertTrue(u.avatarJpeg.isEmpty); assertTrue(u.version > mine.version)
        }
        assertNull(a.avatars.myJpeg())
        assertNull(a.avatars.observeMine().first())
    }

    /** A text from [from] to [to] that [to] has stored (both have the 1:1 chat). */
    private suspend fun text(from: TestGraph, to: TestGraph, body: String = "Привет") {
        val local = checkNotNull(from.messages.sendText(from.messages.conversationWith(to.me.userId), body))
        val id = from.db.messageDao().get(local)!!.messageId
        eventually(what = "$body arrives") { to.db.messageDao().byMessageId(id) != null }
        settle()
    }

    @Test fun catchUpWaitsUntilThePeerHasTheChat() = runBlocking {
        threeContacts(node, a, b, c)
        val photo = jpeg(tag = "anna")
        assertTrue(a.avatars.setMine(photo))
        assertTrue("no chats, no groups: nobody to send to", a.profileItems().isEmpty())
        // the first message: B has no chat with A yet, so a photo ahead of it would be dropped; nothing is marked
        val cid = a.messages.conversationWith(b.me.userId)
        a.messages.sendText(cid, "Привет")
        assertTrue(a.profileItems().isEmpty())
        assertNull(a.db.avatarDao().sentVersion(b.me.userId, false))
        settle()
        assertNull(b.db.avatarDao().get(a.me.userId))
        // the next message: the photo goes first
        a.offline()
        val local = checkNotNull(a.messages.sendText(cid, "Ещё"))
        val unsent = a.db.outboxDao().all().filter { it.sentMs == null }
        assertEquals(2, unsent.size)
        assertEquals(Content.BodyCase.PROFILE, Content.parseFrom(unsent[0].contentBytes).bodyCase)
        assertArrayEquals(b.me.userId, unsent[0].recipientUserId)
        assertEquals(local, unsent[1].messageLocalId)
        assertTrue("the photo goes first", unsent[0].id < unsent[1].id)
        // and only once
        a.messages.sendText(cid, "И ещё")
        assertEquals(1, a.profileItems().count { it.sentMs == null })
        a.online()
        eventually(what = "B has A's photo") { b.db.avatarDao().get(a.me.userId)?.jpeg?.contentEquals(photo) == true }
    }

    @Test fun catchUpBeforeMyFirstReplyWhenThePeerWroteFirst() = runBlocking {
        threeContacts(node, a, b, c)
        a.messages.sendText(a.messages.conversationWith(c.me.userId), "до фото") // no photo yet: nothing extra
        assertTrue(a.profileItems().isEmpty())
        settle()
        assertTrue(a.avatars.setMine(jpeg(tag = "anna")))
        text(b, a, "Здравствуйте")
        a.offline()
        val local = checkNotNull(a.messages.sendText(a.messages.conversationWith(b.me.userId), "Добрый день"))
        val unsent = a.db.outboxDao().all().filter { it.sentMs == null }
        assertEquals(Content.BodyCase.PROFILE, Content.parseFrom(unsent[0].contentBytes).bodyCase)
        assertEquals(local, unsent.last().messageLocalId)
        a.online()
        eventually(what = "B has A's photo") { b.db.avatarDao().get(a.me.userId)?.jpeg != null }
    }

    @Test fun retryCatchesUpToo() = runBlocking {
        threeContacts(node, a, b, c)
        text(b, a)
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val local = checkNotNull(a.messages.sendText(cid, "Привет"))
        a.db.outboxDao().deleteForMessage(local)
        a.db.messageDao().markFailed(local)
        assertTrue(a.avatars.setMine(jpeg()))
        a.db.outboxDao().deleteAll()          // the fan-out item is lost (e.g. it expired)
        a.db.avatarDao().markSent(app.ottermsg.core.database.entity.AvatarSentEntity(b.me.userId, false, 0))
        assertTrue(a.messages.retry(local))
        val items = a.db.outboxDao().all()
        assertEquals(Content.BodyCase.PROFILE, Content.parseFrom(items[0].contentBytes).bodyCase)
        assertEquals(local, items[1].messageLocalId)
        assertEquals(MessageStatus.PENDING, a.db.messageDao().get(local)!!.status)
    }

    @Test fun newGroupMemberGetsThePhotoBeforeTheNextGroupMessage() = runBlocking {
        threeContacts(node, a, b, c)
        val gid = group(b)
        val gcid = a.db.conversationDao().byGroup(gid)!!.id
        assertTrue(a.avatars.setMine(jpeg()))
        settle()
        val v = a.db.avatarDao().get(a.me.userId)!!.version
        assertEquals(v, a.db.avatarDao().sentVersion(gid, true))
        a.offline()
        a.messages.sendText(gcid, "Привет")
        assertTrue("already sent to the group", a.profileItems().isEmpty())
        a.online()
        settle()
        a.groups.addMembers(gid, listOf(c.me.userId))
        assertNull("a new member resets the group", a.db.avatarDao().sentVersion(gid, true))
        eventually(what = "C is in the group") { c.db.groupDao().get(gid)?.iAmMember == true }
        settle()
        a.offline()
        val before = a.db.outboxDao().all().size
        a.messages.sendText(gcid, "Добро пожаловать")
        val fresh = a.db.outboxDao().all().drop(before)
        assertEquals(Content.BodyCase.PROFILE, Content.parseFrom(fresh[0].contentBytes).bodyCase)
        assertArrayEquals(gid, fresh[0].groupId)
        assertEquals(Content.BodyCase.DATA, Content.parseFrom(fresh[1].contentBytes).bodyCase)
        a.online()
        eventually(what = "C has A's photo") { c.db.avatarDao().get(a.me.userId)?.jpeg != null }
    }
}
