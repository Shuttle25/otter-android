package app.ottermsg.core.data.pins

import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.TestClock
import app.ottermsg.core.data.TestGraph
import app.ottermsg.core.data.bs
import app.ottermsg.core.data.eventually
import app.ottermsg.core.data.push.MessageAlerts
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.entity.PinEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.GroupContext
import app.ottermsg.proto.v1.PinMessage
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
import java.security.SecureRandom
import java.util.Collections

/** M15 (D161): local and shared pins, incoming pins with every check (hostile cases), pending pins, the 10-cap. */
@RunWith(RobolectricTestRunner::class)
class PinRepositoryTest {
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

    /** A invites B and C; B and C look each other up by id (M9.5), so all three are contacts of each other. */
    private suspend fun threeContacts() {
        a.register(node.bootstrapLink(), "Анна", "anna").getOrThrow()
        a.online()
        b.register(a.invites.create().link, "Борис", "boris").getOrThrow()
        b.online()
        c.register(a.invites.create().link, "Вера", "vera").getOrThrow()
        c.online()
        eventually(what = "inviter and invitees know each other") {
            listOf(b, c).all { y -> a.db.contactDao().get(y.me.userId) != null && y.db.contactDao().get(a.me.userId)?.entryVersion?.let { it > 0 } == true }
        }
        b.meet(c); c.meet(b)
        eventually(what = "B and C know each other") {
            b.db.contactDao().get(c.me.userId)?.entryVersion?.let { it > 0 } == true &&
                c.db.contactDao().get(b.me.userId)?.entryVersion?.let { it > 0 } == true
        }
    }

    private suspend fun TestGraph.chatWith(other: TestGraph): Long = messages.conversationWith(other.me.userId)

    private suspend fun settle(vararg from: TestGraph = all.toTypedArray()) {
        eventually(what = "outboxes drained") { from.all { it.db.outboxDao().all().isEmpty() } }
        eventually(what = "mailboxes drained") { all.all { node.mailbox(it.me.userId).isEmpty() } }
    }

    /** A text from [from] to [to] that [to] has stored; returns (from's local id, the message id). */
    private suspend fun text(from: TestGraph, to: TestGraph, body: String = "Купить хлеб"): Pair<Long, ByteArray> {
        val local = checkNotNull(from.messages.sendText(from.chatWith(to), body))
        val id = from.db.messageDao().get(local)!!.messageId
        eventually(what = "$body arrives") { to.db.messageDao().byMessageId(id) != null }
        settle()
        return local to id
    }

    private fun pinMsg(id: ByteArray, author: ByteArray, pinned: Boolean = true, gid: ByteArray? = null) =
        PinMessage.newBuilder().setMessageId(bs(id)).setAuthor(bs(author)).setPinned(pinned)
            .apply { if (gid != null) setGroup(GroupContext.newBuilder().setGroupId(bs(gid))) }.build()

    private suspend fun TestGraph.pin(cid: Long, id: ByteArray): PinEntity? = db.pinDao().get(cid, id)
    private suspend fun TestGraph.visible(cid: Long) = db.pinDao().visible(cid)
    private suspend fun TestGraph.pinLines() = db.messageDao().all().filter { it.kind == MessageKind.SYSTEM_PIN }
    private suspend fun TestGraph.outboxPins() =
        db.outboxDao().all().map { Content.parseFrom(it.contentBytes) }.filter { it.bodyCase == Content.BodyCase.PIN }
    private fun newId() = ByteArray(16).also(SecureRandom()::nextBytes)

    /** A group of A (admin) and B only; returns (gid, B's conversation id of it). */
    private suspend fun groupOfAandB(): Pair<ByteArray, Long> {
        val cid = a.groups.create("Семья", false, listOf(b.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        eventually(what = "group reaches B") { b.db.groupDao().get(gid)?.version == 1L }
        settle()
        return gid to b.db.conversationDao().byGroup(gid)!!.id
    }

    // ---- send side ----

    @Test fun localPinSendsNothingAndAddsNoLine() = runBlocking {
        threeContacts()
        val (local, id) = text(a, b)
        val cid = a.chatWith(b)
        val triggers = a.sendTriggers.get()
        assertTrue(a.pins.pin(local, shared = false))
        val row = a.pin(cid, id)!!
        assertFalse(row.shared); assertTrue(row.active); assertFalse(row.pending)
        assertArrayEquals(a.me.userId, row.author); assertArrayEquals(a.me.userId, row.pinnedBy)
        assertEquals(listOf(row), a.pins.observe(cid).first())
        assertTrue(a.outboxPins().isEmpty())
        assertTrue(a.pinLines().isEmpty())
        assertEquals(triggers, a.sendTriggers.get())
        // unpinning a local pin is immediate, whatever [everyone] says, and sends nothing
        assertTrue(a.pins.unpin(local, everyone = true))
        assertFalse(a.pin(cid, id)!!.active)
        assertTrue(a.visible(cid).isEmpty())
        assertTrue(a.outboxPins().isEmpty())
        assertTrue(a.pinLines().isEmpty())
        settle()
        assertNull("B never hears of a local pin", b.pin(b.chatWith(a), id))
    }

    @Test fun sharedPinReachesThePeerSilently() = runBlocking {
        threeContacts()
        val (_, id) = text(a, b)
        val bCid = b.chatWith(a)
        val bLocal = b.db.messageDao().byMessageId(id)!!.localId
        b.messages.markConversationRead(bCid)
        settle()
        val before = b.db.conversationDao().get(bCid)!!
        val alertsBefore = bAlerts.incoming.size
        val aLocal = a.db.messageDao().byMessageId(id)!!.localId

        val triggers = a.sendTriggers.get()
        assertTrue(a.pins.pin(aLocal, shared = true))
        assertTrue("a shared pin wakes the sender", a.sendTriggers.get() > triggers)
        val mine = a.pinLines().single()
        assertTrue(mine.outgoing); assertArrayEquals(a.me.userId, mine.senderId)
        val sent = PinMessage.parseFrom(mine.systemData)
        assertArrayEquals(id, sent.messageId.toByteArray()); assertTrue(sent.pinned); assertFalse(sent.hasGroup())
        assertTrue(a.pin(a.chatWith(b), id)!!.shared)

        eventually(what = "B has the pin") { b.pin(bCid, id)?.active == true }
        settle()
        val row = b.pin(bCid, id)!!
        assertTrue(row.shared); assertArrayEquals(a.me.userId, row.pinnedBy); assertArrayEquals(a.me.userId, row.author)
        assertEquals(bLocal, b.db.messageDao().byMessageId(row.messageId)!!.localId)
        val line = b.pinLines().single()
        assertFalse(line.outgoing); assertArrayEquals(a.me.userId, line.senderId); assertEquals(bCid, line.conversationId)
        assertArrayEquals(id, PinMessage.parseFrom(line.systemData).messageId.toByteArray())
        // silent: no unread, no activity change, no alert, no receipt, not the chat-list preview
        val after = b.db.conversationDao().get(bCid)!!
        assertEquals(before.unread, after.unread)
        assertEquals(before.lastActivityMs, after.lastActivityMs)
        assertEquals(alertsBefore, bAlerts.incoming.size)
        assertTrue(b.db.outboxDao().all().isEmpty())
        assertEquals(MessageKind.TEXT, b.db.conversationDao().observeSummaries().first().single { it.id == bCid }.lastKind)
        assertTrue(b.db.messageDao().unreadReceiptsPending(bCid).isEmpty())

        // A unpins for everyone: B's pin goes, with a second silent line
        assertTrue(a.pins.unpin(aLocal, everyone = true))
        assertEquals(2, a.pinLines().size)
        eventually(what = "B sees the unpin") { b.pin(bCid, id)?.active == false }
        settle()
        assertEquals(2, b.pinLines().size)
        assertFalse(PinMessage.parseFrom(b.pinLines().last().systemData).pinned)
        assertEquals(before.unread, b.db.conversationDao().get(bCid)!!.unread)
        assertEquals(alertsBefore, bAlerts.incoming.size)
    }

    @Test fun hidingASharedPinStaysOnThisPhoneAndANewPinShowsItAgain() = runBlocking {
        threeContacts()
        val (aLocal, id) = text(a, b)
        val bCid = b.chatWith(a)
        val bLocal = b.db.messageDao().byMessageId(id)!!.localId
        assertTrue(a.pins.pin(aLocal, shared = true))
        eventually(what = "B has the pin") { b.pin(bCid, id)?.active == true }
        settle()
        assertTrue(b.pins.unpin(bLocal, everyone = false))
        val hidden = b.pin(bCid, id)!!
        assertTrue(hidden.hidden); assertTrue(hidden.active)
        assertTrue(b.visible(bCid).isEmpty())
        assertTrue("hiding sends nothing", b.outboxPins().isEmpty())
        assertEquals(1, b.pinLines().size)
        settle()
        assertTrue("A keeps it", a.pin(a.chatWith(b), id)!!.active)
        // A pins it again for everyone: B's hide is cleared
        clock.advance(1_000)
        assertTrue(a.pins.pin(aLocal, shared = true))
        eventually(what = "B shows it again") { b.pin(bCid, id)?.hidden == false }
        assertEquals(listOf(id.toList()), b.visible(bCid).map { it.messageId.toList() })
    }

    @Test fun groupPinGoesThroughTheGroup() = runBlocking {
        threeContacts()
        val cid = a.groups.create("Семья", false, listOf(b.me.userId, c.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        for (g in listOf(b, c)) eventually(what = "group reaches a member") { g.db.groupDao().get(gid)?.version == 1L }
        settle()
        val local = checkNotNull(b.messages.sendText(b.db.conversationDao().byGroup(gid)!!.id, "Встреча в 7"))
        val id = b.db.messageDao().get(local)!!.messageId
        eventually(what = "C has B's message") { c.db.messageDao().byMessageId(id) != null }
        settle()
        val aLocal = a.db.messageDao().byMessageId(id)!!.localId
        val cCid = c.db.conversationDao().byGroup(gid)!!.id
        val cUnread = c.db.conversationDao().get(cCid)!!.unread
        a.offline() // keep the item in A's outbox to look at it
        assertTrue(a.pins.pin(aLocal, shared = true))
        val item = a.db.outboxDao().all().single { Content.parseFrom(it.contentBytes).bodyCase == Content.BodyCase.PIN }
        assertArrayEquals(gid, item.groupId); assertTrue(item.recipientUserId.isEmpty()); assertFalse(item.urgent)
        assertArrayEquals(gid, Content.parseFrom(item.contentBytes).pin.group.groupId.toByteArray())
        a.online()
        for (g in listOf(b, c)) {
            val gc = g.db.conversationDao().byGroup(gid)!!.id
            eventually(what = "the pin reaches a member") { g.pin(gc, id)?.active == true }
        }
        settle()
        assertArrayEquals(b.me.userId, c.pin(cCid, id)!!.author)
        assertArrayEquals(a.me.userId, c.pinLines().single().senderId)
        assertEquals("silent in groups too", cUnread, c.db.conversationDao().get(cCid)!!.unread)
    }

    @Test fun newsChatPinIsAlwaysLocal() = runBlocking {
        threeContacts()
        val news = a.db.conversationDao().getOrCreateNews(clock.now())
        val local = a.db.messageDao().insert(MessageEntity(messageId = newId(), conversationId = news, senderId = ByteArray(16),
            outgoing = false, sentMs = clock.now(), receivedMs = clock.now(), body = "Новость", status = MessageStatus.DELIVERED,
            kind = MessageKind.NEWS))
        assertTrue(a.pins.pin(local, shared = true))
        assertFalse(a.db.pinDao().all(news).single().shared)
        assertTrue(a.outboxPins().isEmpty())
        assertTrue(a.pinLines().isEmpty())
    }

    @Test fun systemLinesCannotBePinned() = runBlocking {
        threeContacts()
        val (aLocal, _) = text(a, b)
        assertTrue(a.pins.pin(aLocal, shared = true))
        val line = a.pinLines().single()
        assertFalse(a.pins.pin(line.localId, shared = true))
        assertFalse(a.pins.pin(Long.MAX_VALUE, shared = false))
        assertNull(a.db.pinDao().get(line.conversationId, line.messageId))
    }

    @Test fun capKeepsTheNewestTen() = runBlocking {
        threeContacts()
        val cid = a.chatWith(b)
        val locals = (1..11).map { n ->
            a.db.messageDao().insert(MessageEntity(messageId = newId(), conversationId = cid, senderId = b.me.userId, outgoing = false,
                sentMs = n.toLong(), receivedMs = n.toLong(), body = "m$n", status = MessageStatus.DELIVERED))
        }
        locals.forEach { assertTrue(a.pins.pin(it, shared = false)) }
        val visible = a.visible(cid)
        assertEquals(PinRules.MAX_VISIBLE, visible.size)
        val first = a.db.messageDao().get(locals[0])!!.messageId
        assertFalse("the oldest pin went", a.pin(cid, first)!!.active)
        assertEquals(locals.drop(1).reversed(), visible.map { v -> a.db.messageDao().byMessageId(v.messageId)!!.localId })
    }

    // ---- incoming: hostile cases (each is ignored) ----

    @Test fun groupPinFromNonMemberIsIgnored() = runBlocking {
        threeContacts()
        val (gid, bCid) = groupOfAandB()
        val local = checkNotNull(a.messages.sendText(a.db.conversationDao().byGroup(gid)!!.id, "Привет"))
        val id = a.db.messageDao().get(local)!!.messageId
        eventually(what = "B has A's group message") { b.db.messageDao().byMessageId(id) != null }
        b.pins.onIncoming(c.me.userId, gid, pinMsg(id, a.me.userId, gid = gid), clock.now())
        assertNull(b.pin(bCid, id))
        assertTrue(b.pinLines().isEmpty())
        // a member's pin is accepted
        b.pins.onIncoming(a.me.userId, gid, pinMsg(id, a.me.userId, gid = gid), clock.now())
        assertTrue(b.pin(bCid, id)!!.active)
    }

    @Test fun groupPinWhileIAmNotAMemberIsIgnored() = runBlocking {
        threeContacts()
        val (gid, bCid) = groupOfAandB()
        val local = checkNotNull(a.messages.sendText(a.db.conversationDao().byGroup(gid)!!.id, "Привет"))
        val id = a.db.messageDao().get(local)!!.messageId
        eventually(what = "B has A's group message") { b.db.messageDao().byMessageId(id) != null }
        settle()
        b.groups.leave(gid)
        assertEquals(false, b.db.groupDao().get(gid)?.iAmMember)
        b.pins.onIncoming(a.me.userId, gid, pinMsg(id, a.me.userId, gid = gid), clock.now())
        assertNull(b.pin(bCid, id))
        // and an unknown group is dropped, never parked
        val other = newId()
        b.pins.onIncoming(a.me.userId, other, pinMsg(id, a.me.userId, gid = other), clock.now())
        assertTrue(b.db.pinDao().everything().isEmpty())
        assertTrue(b.pinLines().isEmpty())
    }

    @Test fun groupMismatchBetweenEnvelopeAndPinIsIgnored() = runBlocking {
        threeContacts()
        val (gid, bCid) = groupOfAandB()
        val local = checkNotNull(a.messages.sendText(a.db.conversationDao().byGroup(gid)!!.id, "Привет"))
        val id = a.db.messageDao().get(local)!!.messageId
        eventually(what = "B has A's group message") { b.db.messageDao().byMessageId(id) != null }
        // a group pin inside a 1:1 envelope, and a 1:1 pin through a group
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, a.me.userId, gid = gid), clock.now())
        b.pins.onIncoming(a.me.userId, gid, pinMsg(id, a.me.userId), clock.now())
        assertNull(b.pin(bCid, id))
        assertTrue(b.db.pinDao().everything().isEmpty())
    }

    @Test fun targetInAnotherConversationIsIgnored() = runBlocking {
        threeContacts()
        val (gid, bGroup) = groupOfAandB()
        val local = checkNotNull(a.messages.sendText(a.db.conversationDao().byGroup(gid)!!.id, "В группе"))
        val id = a.db.messageDao().get(local)!!.messageId
        eventually(what = "B has A's group message") { b.db.messageDao().byMessageId(id) != null }
        text(a, b, "Лично") // the 1:1 chat exists
        val bDirect = b.chatWith(a)
        // A's 1:1 pin names A's group message: it is not in the 1:1 chat
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, a.me.userId), clock.now())
        assertNull(b.pin(bDirect, id))
        assertNull(b.pin(bGroup, id))
        assertTrue(b.pinLines().isEmpty())
        // a group pin naming a message of the 1:1 chat is ignored too
        val direct = b.db.messageDao().forConversation(bDirect).first { it.kind == MessageKind.TEXT }
        b.pins.onIncoming(a.me.userId, gid, pinMsg(direct.messageId, a.me.userId, gid = gid), clock.now())
        assertTrue(b.db.pinDao().everything().isEmpty())
    }

    @Test fun wrongAuthorIsIgnored() = runBlocking {
        threeContacts()
        val (_, id) = text(a, b)
        val bCid = b.chatWith(a)
        // in 1:1 the author must be me or the sender
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, c.me.userId), clock.now())
        b.pins.onIncoming(a.me.userId, null, pinMsg(newId(), c.me.userId), clock.now())
        // the author must be the target's sender
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, b.me.userId), clock.now())
        assertTrue(b.db.pinDao().everything().isEmpty())
        assertTrue(b.pinLines().isEmpty())
        // a malformed id is ignored
        b.pins.onIncoming(a.me.userId, null, pinMsg(byteArrayOf(1, 2, 3), a.me.userId), clock.now())
        assertTrue(b.db.pinDao().everything().isEmpty())
        // the real author: accepted
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, a.me.userId), clock.now())
        assertTrue(b.pin(bCid, id)!!.active)
    }

    @Test fun replayedOlderPinCannotUndoANewerUnpin() = runBlocking {
        threeContacts()
        val (_, id) = text(a, b)
        val bCid = b.chatWith(a)
        val t = clock.now()
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, a.me.userId), t + 10)
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, a.me.userId, pinned = false), t + 20)
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, a.me.userId), t + 15) // replay / reordered
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, a.me.userId), t + 20) // same time: not newer
        val row = b.pin(bCid, id)!!
        assertFalse(row.active)
        assertEquals(t + 20, row.updatedMs)
        assertEquals("two accepted events, two lines", 2, b.pinLines().size)
        // a far-future sent_ms is clamped to now + 5 min: it cannot block later events for longer
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, a.me.userId), Long.MAX_VALUE)
        assertTrue(b.pin(bCid, id)!!.updatedMs <= clock.now() + PinRules.FUTURE_MS)
        clock.advance(PinRules.FUTURE_MS + 1)
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, a.me.userId, pinned = false), clock.now())
        assertFalse(b.pin(bCid, id)!!.active)
    }

    @Test fun directPinFromSomeoneWithoutAChatCreatesNothing() = runBlocking {
        threeContacts()
        assertNull(b.db.conversationDao().byPeer(c.me.userId))
        val chats = b.db.conversationDao().all().size
        b.pins.onIncoming(c.me.userId, null, pinMsg(newId(), c.me.userId), clock.now())
        // and end to end, through the receiver: a raw PinMessage from C
        c.outbox.enqueue(b.me.userId, Content.newBuilder().setPin(pinMsg(newId(), c.me.userId)).setSentMs(clock.now()).build(),
            messageLocalId = null, urgent = false)
        settle()
        assertEquals(chats, b.db.conversationDao().all().size)
        assertNull(b.db.conversationDao().byPeer(c.me.userId))
        assertTrue(b.db.pinDao().everything().isEmpty())
        assertTrue(b.db.messageDao().all().isEmpty())
        assertTrue("no receipt for a pin", b.db.outboxDao().all().isEmpty())
    }

    // ---- pending pins ----

    @Test fun pinBeforeItsMessageBecomesRealWhenTheMessageArrives() = runBlocking {
        threeContacts()
        text(a, b, "Первое") // the chat exists on both phones
        val bCid = b.chatWith(a)
        settle()
        b.offline()
        val local = checkNotNull(a.messages.sendText(a.chatWith(b), "Пришло позже"))
        val id = a.db.messageDao().get(local)!!.messageId
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, a.me.userId), clock.now())
        val pending = b.pin(bCid, id)!!
        assertTrue(pending.pending)
        assertTrue(b.visible(bCid).isEmpty())
        assertTrue("no line while pending", b.pinLines().isEmpty())
        b.online()
        eventually(what = "the message arrives and the pin applies") { b.pin(bCid, id)?.pending == false }
        assertEquals(listOf(id.toList()), b.visible(bCid).map { it.messageId.toList() })
        assertArrayEquals(a.me.userId, b.pinLines().single().senderId)
    }

    @Test fun pendingPinWithAWrongAuthorNeverApplies() = runBlocking {
        threeContacts()
        text(a, b, "Первое")
        val bCid = b.chatWith(a)
        settle()
        b.offline()
        val local = checkNotNull(a.messages.sendText(a.chatWith(b), "Пришло позже"))
        val id = a.db.messageDao().get(local)!!.messageId
        // claims the coming message is mine (B's): allowed as a claim, but it does not match when the message arrives
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, b.me.userId), clock.now())
        assertTrue(b.pin(bCid, id)!!.pending)
        b.online()
        eventually(what = "the message arrives") { b.db.messageDao().byMessageId(id) != null }
        settle()
        assertTrue(b.pin(bCid, id)!!.pending)
        assertTrue(b.visible(bCid).isEmpty())
        // the real author's pin replaces the wrong claim
        b.pins.onIncoming(a.me.userId, null, pinMsg(id, a.me.userId), clock.now())
        assertFalse(b.pin(bCid, id)!!.pending)
        assertEquals(1, b.visible(bCid).size)
    }

    @Test fun pendingPinsAreCappedAndExpire() = runBlocking {
        threeContacts()
        text(a, b)
        val bCid = b.chatWith(a)
        repeat(PinRules.MAX_PENDING + 5) { b.pins.onIncoming(a.me.userId, null, pinMsg(newId(), a.me.userId), clock.now()) }
        assertEquals(PinRules.MAX_PENDING, b.db.pinDao().pendingCount(bCid))
        b.pins.dropOldPending()
        assertEquals(PinRules.MAX_PENDING, b.db.pinDao().pendingCount(bCid))
        clock.advance(PinRules.PENDING_TTL_MS + 1)
        b.pins.dropOldPending()
        assertEquals(0, b.db.pinDao().pendingCount(bCid))
    }
}
