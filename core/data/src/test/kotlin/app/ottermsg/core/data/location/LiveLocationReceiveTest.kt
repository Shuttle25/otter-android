package app.ottermsg.core.data.location

import app.ottermsg.core.data.FakeNode
import app.ottermsg.core.data.TestClock
import app.ottermsg.core.data.TestGraph
import app.ottermsg.core.data.bs
import app.ottermsg.core.data.eventually
import app.ottermsg.core.database.entity.LiveLocationEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.entity.OutboxEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.DataMessage
import app.ottermsg.proto.v1.Envelope
import app.ottermsg.proto.v1.GroupContext
import app.ottermsg.proto.v1.Location
import app.ottermsg.proto.v1.LocationUpdate
import app.ottermsg.proto.v1.Record
import app.ottermsg.proto.v1.RecordBody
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

/** M11 (D140): incoming pins and live starts become LOCATION messages; only the author's newer fixes move a live share. */
@RunWith(RobolectricTestRunner::class)
class LiveLocationReceiveTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock)
    private val b = TestGraph(node, clock)
    private val c = TestGraph(node, clock)
    private val all = listOf(a, b, c)
    /** A public landmark. */
    private val fix = Fix(557_558_000, 376_173_000, 12, fixMs = 1_800_000_000_000)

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

    /** Everything [from] queued has left its outbox and every graph has acked its mailbox (processed). */
    private suspend fun settle(vararg from: TestGraph = all.toTypedArray()) {
        eventually(what = "outboxes drained") { from.all { it.db.outboxDao().all().isEmpty() } }
        eventually(what = "mailboxes drained") { all.all { node.mailbox(it.me.userId).isEmpty() } }
    }

    private fun update(share: ByteArray, latE7: Int, lonE7: Int, fixMs: Long, stopped: Boolean = false, gid: ByteArray? = null) =
        Content.newBuilder().setLocationUpdate(LocationUpdate.newBuilder().setMessageId(bs(share)).setLatE7(latE7).setLonE7(lonE7)
            .setAccuracyM(5).setFixMs(fixMs).setStopped(stopped)
            .apply { if (gid != null) setGroup(GroupContext.newBuilder().setGroupId(bs(gid))) })
            .setSentMs(clock.now()).build()

    /** A raw 1:1 content from [from] to [to], as a hostile or buggy client could send it. */
    private suspend fun sendRawContent(from: TestGraph, to: TestGraph, content: Content, urgent: Boolean = false) {
        from.outbox.enqueue(to.me.userId, content, null, urgent, expiresMs = clock.now() + UpdatePolicy.UPDATE_TTL_MS)
        settle(from)
    }

    /** A raw group content from [from] (a member in its own state) to group [gid]. */
    private suspend fun sendRawGroup(from: TestGraph, gid: ByteArray, content: Content) {
        val now = clock.now()
        from.db.outboxDao().insert(OutboxEntity(recipientUserId = ByteArray(0), groupId = gid, contentBytes = content.toByteArray(),
            messageLocalId = null, urgent = false, createdMs = now, expiresMs = now + UpdatePolicy.UPDATE_TTL_MS))
        from.outbox.kick()
        settle(from)
    }

    private fun startContent(messageId: ByteArray, latE7: Int, lonE7: Int, periodS: Int, sentMs: Long, gid: ByteArray? = null) =
        Content.newBuilder().setData(DataMessage.newBuilder().setMessageId(bs(messageId)).setText("📍")
            .apply { if (gid != null) setGroup(GroupContext.newBuilder().setGroupId(bs(gid))) }
            .setLocation(Location.newBuilder().setLatE7(latE7).setLonE7(lonE7).setAccuracyM(10).setLivePeriodS(periodS)))
            .setSentMs(sentMs).build()

    private suspend fun TestGraph.share(id: ByteArray): LiveLocationEntity? = db.liveLocationDao().get(id)
    private suspend fun TestGraph.message(id: ByteArray): MessageEntity? = db.messageDao().byMessageId(id)
    private suspend fun TestGraph.chatsWith(other: TestGraph) =
        db.conversationDao().all().count { it.peerUserId?.contentEquals(other.me.userId) == true }
    private fun newId() = ByteArray(16).also(SecureRandom()::nextBytes)

    /** A live start from A arrives at B: a LOCATION message and an incoming share whose end B counts from its own clock. */
    private suspend fun liveFromAtoB(periodS: Int = 900): ByteArray {
        val share = checkNotNull(a.location.startLive(a.chatWith(b), fix, periodS))
        eventually(what = "B has the share") { b.share(share) != null }
        settle()
        return share
    }

    @Test fun pinBecomesLocationMessageWithoutShare() = runBlocking {
        threeContacts()
        val local = checkNotNull(a.location.sendPin(a.chatWith(b), fix))
        val id = a.db.messageDao().get(local)!!.messageId
        eventually(what = "B has the pin") { b.message(id) != null }
        val m = b.message(id)!!
        assertEquals(MessageKind.LOCATION, m.kind)
        assertEquals(LocationCodec.fallbackText(fix.latE7, fix.lonE7), m.body)
        val loc = Location.parseFrom(m.systemData)
        assertEquals(fix.latE7, loc.latE7); assertEquals(fix.lonE7, loc.lonE7); assertEquals(0, loc.livePeriodS)
        assertNull("a pin is not a live share", b.share(id))
    }

    @Test fun liveStartMakesIncomingShareAndAuthorsUpdatesMoveIt() = runBlocking {
        threeContacts()
        val share = liveFromAtoB()
        val m = b.message(share)!!
        assertEquals(MessageKind.LOCATION, m.kind)
        assertEquals(900, Location.parseFrom(m.systemData).livePeriodS)
        val row = b.share(share)!!
        assertFalse(row.outgoing); assertFalse(row.stopped)
        assertArrayEquals(a.me.userId, row.senderId)
        assertEquals(m.conversationId, row.conversationId)
        assertEquals(LocationCodec.liveUntil(minOf(m.sentMs, m.receivedMs), 900), row.liveUntilMs)

        val moved = fix.copy(latE7 = fix.latE7 + 10_000, fixMs = row.fixMs + 60_000)
        val messagesBefore = b.db.messageDao().all().size
        assertTrue(a.location.sendUpdate(share, moved))
        eventually(what = "B moves the share") { b.share(share)!!.latE7 == moved.latE7 }
        settle()
        assertEquals(moved.fixMs, b.share(share)!!.fixMs)
        assertEquals("an update is never a message", messagesBefore, b.db.messageDao().all().size)
        assertTrue("an update sends no receipt", b.db.outboxDao().all().isEmpty())

        assertTrue(a.location.stop(share))
        eventually(what = "B sees the stop") { b.share(share)!!.stopped }
    }

    @Test fun strangerCannotMoveSomeoneElsesShare() = runBlocking {
        threeContacts()
        val share = liveFromAtoB()
        val t = b.share(share)!!.fixMs // B counts the start fix from its own clock
        val forged = update(share, 0, 0, t + 60_000)
        sendRawContent(c, b, forged)
        assertEquals(fix.latE7, b.share(share)!!.latE7)
        assertEquals(0, b.chatsWith(c))
        sendRawContent(c, b, update(share, 0, 0, t + 61_000, stopped = true))
        assertFalse("a stranger cannot stop it either", b.share(share)!!.stopped)
        // the author still can
        sendRawContent(a, b, update(share, fix.latE7 + 1, fix.lonE7, t + 62_000))
        assertEquals(fix.latE7 + 1, b.share(share)!!.latE7)
    }

    @Test fun olderOrReplayedFixIsIgnored() = runBlocking {
        threeContacts()
        val share = liveFromAtoB()
        val t = b.share(share)!!.fixMs
        sendRawContent(a, b, update(share, fix.latE7 + 2, fix.lonE7, t + 120_000))
        assertEquals(fix.latE7 + 2, b.share(share)!!.latE7)
        sendRawContent(a, b, update(share, fix.latE7 + 1, fix.lonE7, t + 60_000))
        sendRawContent(a, b, update(share, fix.latE7 + 3, fix.lonE7, t + 120_000))
        val row = b.share(share)!!
        assertEquals(fix.latE7 + 2, row.latE7)
        assertEquals(t + 120_000, row.fixMs)
    }

    @Test fun updateAfterLiveEndIsIgnoredButStopStillCounts() = runBlocking {
        threeContacts()
        val share = liveFromAtoB()
        val t = b.share(share)!!.fixMs
        clock.advance(900_001)
        sendRawContent(a, b, update(share, fix.latE7 + 5, fix.lonE7, t + 1_000_000))
        assertEquals(fix.latE7, b.share(share)!!.latE7)
        sendRawContent(a, b, update(share, fix.latE7, fix.lonE7, t + 1_000_001, stopped = true))
        assertTrue("the author's stop marks it even after the end", b.share(share)!!.stopped)
    }

    @Test fun updateAfterStopIsIgnored() = runBlocking {
        threeContacts()
        val share = liveFromAtoB()
        assertTrue(a.location.stop(share))
        eventually(what = "B sees the stop") { b.share(share)!!.stopped }
        settle()
        sendRawContent(a, b, update(share, fix.latE7 + 5, fix.lonE7, clock.now() + 60_000))
        val row = b.share(share)!!
        assertTrue(row.stopped)
        assertEquals(fix.latE7, row.latE7)
    }

    @Test fun datingTheStartDoesNotExtendTheShare() = runBlocking {
        threeContacts()
        // sent_ms far in the future: the share still ends 15 min after B received it
        val future = newId()
        val sentAt = clock.now()
        sendRawContent(a, b, startContent(future, fix.latE7, fix.lonE7, 900, sentMs = sentAt + 30L * 86_400_000), urgent = true)
        val row = b.share(future)!!
        assertTrue("end counted from the receive time", row.liveUntilMs <= clock.now() + 900_000)
        assertTrue(row.liveUntilMs >= sentAt + 900_000)
        // back-dated by 10 min: ends 5 min after receipt
        val past = newId()
        sendRawContent(a, b, startContent(past, fix.latE7, fix.lonE7, 900, sentMs = clock.now() - 600_000), urgent = true)
        assertTrue(b.share(past)!!.liveUntilMs <= clock.now() + 300_000)

        clock.advance(900_001)
        sendRawContent(a, b, update(future, fix.latE7 + 7, fix.lonE7, clock.now()))
        sendRawContent(a, b, update(past, fix.latE7 + 7, fix.lonE7, clock.now()))
        assertEquals(fix.latE7, b.share(future)!!.latE7)
        assertEquals(fix.latE7, b.share(past)!!.latE7)
    }

    @Test fun updateForUnknownShareCreatesNoChat() = runBlocking {
        threeContacts()
        val before = b.db.conversationDao().all().size
        sendRawContent(c, b, update(newId(), fix.latE7, fix.lonE7, clock.now()))
        assertEquals(before, b.db.conversationDao().all().size)
        assertEquals(0, b.chatsWith(c))
        assertTrue(b.db.messageDao().all().isEmpty())
        assertTrue(b.db.liveLocationDao().ownActive().isEmpty())
    }

    @Test fun absurdCoordinatesAreDropped() = runBlocking {
        threeContacts()
        val share = liveFromAtoB()
        val t = b.share(share)!!.fixMs
        sendRawContent(a, b, update(share, 950_000_000, fix.lonE7, t + 60_000))
        sendRawContent(a, b, update(share, fix.latE7, -1_900_000_000, t + 61_000))
        val row = b.share(share)!!
        assertEquals(fix.latE7, row.latE7); assertEquals(fix.lonE7, row.lonE7); assertEquals(t, row.fixMs)
        // a live start with impossible coordinates is plain text: no map, no share
        val bad = newId()
        sendRawContent(a, b, startContent(bad, Int.MAX_VALUE, 0, 900, clock.now()), urgent = true)
        val m = b.message(bad)!!
        assertEquals(MessageKind.TEXT, m.kind)
        assertNull(m.systemData)
        assertNull(b.share(bad))
    }

    @Test fun groupUpdateFromMemberWhoIsNotTheAuthorIsIgnored() = runBlocking {
        threeContacts()
        val cid = a.groups.create("Семья", false, listOf(b.me.userId, c.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        for (g in listOf(b, c)) eventually(what = "group reaches a member") { g.db.groupDao().get(gid)?.version == 1L }
        val share = checkNotNull(a.location.startLive(cid, fix, 900))
        eventually(what = "B has the group share") { b.share(share) != null }
        settle()
        val row = b.share(share)!!
        assertEquals(b.db.conversationDao().byGroup(gid)!!.id, row.conversationId)
        val t = row.fixMs

        sendRawGroup(c, gid, update(share, 0, 0, t + 60_000, gid = gid))
        assertEquals(fix.latE7, b.share(share)!!.latE7)
        // the author's update through the group moves it; a 1:1 copy of a group share's update does not
        sendRawContent(a, b, update(share, fix.latE7 + 9, fix.lonE7, t + 61_000))
        assertEquals(fix.latE7, b.share(share)!!.latE7)
        assertTrue(a.location.sendUpdate(share, fix.copy(latE7 = fix.latE7 + 4, fixMs = t + 62_000)))
        eventually(what = "B moves the group share") { b.share(share)!!.latE7 == fix.latE7 + 4 }
    }

    @Test fun groupUpdateFromRemovedAuthorIsIgnored() = runBlocking {
        threeContacts()
        val cid = a.groups.create("Семья", false, listOf(b.me.userId, c.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        for (g in listOf(b, c)) eventually(what = "group reaches a member") { g.db.groupDao().get(gid)?.version == 1L }
        val share = checkNotNull(b.location.startLive(b.db.conversationDao().byGroup(gid)!!.id, fix, 900))
        eventually(what = "C has B's share") { c.share(share) != null }
        settle()
        val t = c.share(share)!!.fixMs
        // C is offline while B, still a member, sends two updates; C gets them only later, by hand
        eventually(what = "C's mailbox drained") { node.mailbox(c.me.userId).isEmpty() }
        c.offline()
        assertTrue(b.location.sendUpdate(share, fix.copy(latE7 = fix.latE7 + 1, fixMs = t + 60_000)))
        assertTrue(b.location.sendUpdate(share, fix.copy(latE7 = fix.latE7 + 2, fixMs = t + 120_000)))
        fun groupFromB(r: Record) = RecordBody.parseFrom(r.body).let { it.author.toByteArray().contentEquals(b.me.userId) &&
            Envelope.parseFrom(it.payload).kind == Envelope.Kind.SENDER_KEY }
        eventually(what = "both updates wait for C") { node.mailbox(c.me.userId).count(::groupFromB) == 2 }
        val (u1, u2) = node.mailbox(c.me.userId).filter(::groupFromB)
        node.forgetMailbox(c.me.userId)
        suspend fun deliverByHand(r: Record) {
            val body = RecordBody.parseFrom(r.body)
            c.groupReceiver.onEnvelope(b.me.userId, body.author.toByteArray() + body.id.toByteArray(), r, body, Envelope.parseFrom(body.payload))
        }
        deliverByHand(u1)
        assertEquals("a member's update applies", fix.latE7 + 1, c.share(share)!!.latE7)

        c.online()
        a.groups.removeMember(gid, b.me.userId)
        eventually(what = "C applies the removal") {
            c.db.groupDao().get(gid)?.version == 2L && c.db.groupDao().isMember(gid, b.me.userId) == 0
        }
        deliverByHand(u2)
        assertEquals("a removed member's update is ignored", fix.latE7 + 1, c.share(share)!!.latE7)
    }

    private fun groupFrom(g: TestGraph, r: Record) = RecordBody.parseFrom(r.body).let { it.author.toByteArray().contentEquals(g.me.userId) &&
        Envelope.parseFrom(it.payload).kind == Envelope.Kind.SENDER_KEY }

    private suspend fun TestGraph.deliverByHand(from: TestGraph, r: Record) {
        val body = RecordBody.parseFrom(r.body)
        groupReceiver.onEnvelope(from.me.userId, body.author.toByteArray() + body.id.toByteArray(), r, body, Envelope.parseFrom(body.payload))
    }

    @Test fun removedAuthorsStopStillStopsTheShare() = runBlocking {
        threeContacts()
        val cid = a.groups.create("Семья", false, listOf(b.me.userId, c.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        for (g in listOf(b, c)) eventually(what = "group reaches a member") { g.db.groupDao().get(gid)?.version == 1L }
        val share = checkNotNull(b.location.startLive(b.db.conversationDao().byGroup(gid)!!.id, fix, LocationCodec.UNTIL_STOPPED))
        eventually(what = "C has B's open-ended share") { c.share(share) != null }
        settle()
        assertEquals(Long.MAX_VALUE, c.share(share)!!.liveUntilMs)
        // B (still a member) stops while C is offline; the stop reaches C only after B was removed
        c.offline()
        assertTrue(b.location.stop(share))
        eventually(what = "the stop waits for C") { node.mailbox(c.me.userId).count { groupFrom(b, it) } == 1 }
        val stop = node.mailbox(c.me.userId).single { groupFrom(b, it) }
        node.forgetMailbox(c.me.userId)
        c.online()
        a.groups.removeMember(gid, b.me.userId)
        eventually(what = "C applies the removal") {
            c.db.groupDao().get(gid)?.version == 2L && c.db.groupDao().isMember(gid, b.me.userId) == 0
        }
        assertTrue("the removal itself ends the removed author's share", c.share(share)!!.stopped)
        c.deliverByHand(b, stop)
        assertTrue("the author's late stop changes nothing", c.share(share)!!.stopped)
    }

    /** A group of A (admin), B and C; returns (gid, B's conversation id of it). */
    private suspend fun groupOfThree(): Pair<ByteArray, Long> {
        threeContacts()
        val cid = a.groups.create("Семья", false, listOf(b.me.userId, c.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        for (g in listOf(b, c)) eventually(what = "group reaches a member") { g.db.groupDao().get(gid)?.version == 1L }
        return gid to b.db.conversationDao().byGroup(gid)!!.id
    }

    @Test fun leavingSendsTheStopOfOpenEndedShares() = runBlocking {
        val (gid, bCid) = groupOfThree()
        val share = checkNotNull(b.location.startLive(bCid, fix, LocationCodec.UNTIL_STOPPED))
        eventually(what = "A has B's open-ended share") { a.share(share) != null }
        settle()
        // A is offline: what B sends while leaving waits in A's mailbox
        eventually(what = "A's mailbox drained") { node.mailbox(a.me.userId).isEmpty() }
        a.offline()
        b.offline() // B leaves offline: its outbox sends the stop only after the leave took effect
        b.groups.leave(gid)
        assertTrue("B's own share stopped", b.share(share)!!.stopped)
        assertTrue(b.db.liveLocationDao().ownActive().isEmpty())
        assertEquals(false, b.db.groupDao().get(gid)?.iAmMember)
        b.online()
        eventually(what = "B's stop reaches A's mailbox although B left") { node.mailbox(a.me.userId).any { groupFrom(b, it) } }
        val stop = node.mailbox(a.me.userId).single { groupFrom(b, it) }
        assertFalse(a.share(share)!!.stopped)
        a.deliverByHand(b, stop)
        assertEquals("A has not applied the leave yet", 1, a.db.groupDao().isMember(gid, b.me.userId))
        assertTrue("the stop itself ends the share", a.share(share)!!.stopped)
        eventually(what = "C sees it stopped too") { c.share(share)?.stopped == true }
    }

    /** D104: a member revoked after B sealed its stop (before leaving) is dropped from the sealed record; the rest get it. */
    @Test fun sealedStopSkipsAMemberRevokedAfterSealing() = runBlocking {
        val (gid, bCid) = groupOfThree()
        val share = checkNotNull(b.location.startLive(bCid, fix, LocationCodec.UNTIL_STOPPED))
        eventually(what = "A and C have B's share") { a.share(share) != null && c.share(share) != null }
        settle()
        a.offline(); c.offline() // their mailboxes keep what arrives
        b.offline()
        b.groups.leave(gid) // seals the stop for A and C
        assertTrue(b.db.outboxDao().all().any { it.groupId != null && it.recipientUserId.isEmpty() && it.recordBytes != null })
        val contact = b.db.contactDao().get(c.me.userId)!!
        b.db.contactDao().upsert(contact.copy(revoked = true)) // C is revoked after sealing
        b.online()
        eventually(what = "B's stop reaches A's mailbox") { node.mailbox(a.me.userId).any { groupFrom(b, it) } }
        eventually(what = "B's group item sent") { b.db.outboxDao().all().none { it.groupId != null && it.recipientUserId.isEmpty() } }
        assertTrue("nothing of the group from B for the revoked C", node.mailbox(c.me.userId).none { groupFrom(b, it) })
        val stop = node.mailbox(a.me.userId).single { groupFrom(b, it) }
        val env = Envelope.parseFrom(RecordBody.parseFrom(stop.body).payload)
        assertEquals(listOf(a.me.userId.toList()), env.recipientsList.map { it.user.toByteArray().toList() })
        a.deliverByHand(b, stop)
        assertTrue("A still gets the stop", a.share(share)!!.stopped)
    }

    @Test fun removalEndsTheRemovedMembersSharesOnly() = runBlocking {
        val (gid, bCid) = groupOfThree()
        val open = checkNotNull(b.location.startLive(bCid, fix, LocationCodec.UNTIL_STOPPED))
        val timed = checkNotNull(c.location.startLive(c.db.conversationDao().byGroup(gid)!!.id, fix, 900))
        eventually(what = "A and C have B's share, A has C's") {
            a.share(open) != null && c.share(open) != null && a.share(timed) != null && b.share(timed) != null
        }
        settle()
        b.offline() // B does nothing: no stop ever comes from B
        a.groups.removeMember(gid, b.me.userId)
        assertTrue("the admin's own phone ends B's share", a.share(open)!!.stopped)
        eventually(what = "C applies the removal") { c.db.groupDao().isMember(gid, b.me.userId) == 0 }
        assertTrue("C ends B's share", c.share(open)!!.stopped)
        assertEquals(Long.MAX_VALUE, c.share(open)!!.liveUntilMs)
        assertFalse("C's timed share goes on", a.share(timed)!!.stopped)
        assertFalse(c.share(timed)!!.stopped)
        // B learns of its removal later: every share of the group ends on B's phone, its own included
        b.online()
        eventually(what = "B applies its removal") { b.db.groupDao().get(gid)?.iAmMember == false }
        assertTrue(b.share(open)!!.stopped)
        assertTrue(b.share(timed)!!.stopped)
    }

    @Test fun revokedAccountsSharesEnd() = runBlocking {
        threeContacts()
        val share = liveFromAtoB(LocationCodec.UNTIL_STOPPED)
        val other = checkNotNull(c.location.startLive(c.chatWith(b), fix, LocationCodec.UNTIL_STOPPED))
        eventually(what = "B has C's share") { b.share(other) != null }
        val contact = b.db.contactDao().get(a.me.userId)!!
        b.db.contactDao().upsert(contact.copy(revoked = true))
        b.groupRevocations.handle()
        assertTrue("a revoked account's share ends", b.share(share)!!.stopped)
        assertFalse("others' shares go on", b.share(other)!!.stopped)
    }

    @Test fun unknownLivePeriodIsAPin() = runBlocking {
        threeContacts()
        val id = newId()
        sendRawContent(a, b, startContent(id, fix.latE7, fix.lonE7, 1234, clock.now()), urgent = true)
        val m = b.message(id)!!
        assertEquals(MessageKind.LOCATION, m.kind)
        assertEquals(0, Location.parseFrom(m.systemData).livePeriodS)
        assertNull("no live share for an unknown period", b.share(id))
    }

    @Test fun redeliveredStartDoesNotResetTheShare() = runBlocking {
        threeContacts()
        val share = liveFromAtoB()
        val start = b.share(share)!!
        sendRawContent(a, b, update(share, fix.latE7 + 3, fix.lonE7, start.fixMs + 60_000))
        assertEquals(fix.latE7 + 3, b.share(share)!!.latE7)
        // the same start again (a re-sent copy under a new envelope): the moved share stays as it is
        sendRawContent(a, b, startContent(share, fix.latE7, fix.lonE7, 900, clock.now()), urgent = true)
        assertEquals(fix.latE7 + 3, b.share(share)!!.latE7)
        assertEquals(start.fixMs + 60_000, b.share(share)!!.fixMs)
        assertEquals(start.liveUntilMs, b.share(share)!!.liveUntilMs)
        assertTrue(a.location.stop(share))
        eventually(what = "B sees the stop") { b.share(share)!!.stopped }
        settle()
        sendRawContent(a, b, startContent(share, fix.latE7, fix.lonE7, 900, clock.now()), urgent = true)
        assertTrue("a redelivered start does not revive a stopped share", b.share(share)!!.stopped)
        assertEquals(1, b.db.messageDao().all().count { it.messageId.contentEquals(share) })
    }

    @Test fun parkedGroupStartEndsFromItsFirstReceiveTime() = runBlocking {
        threeContacts()
        c.offline() // C learns of the group only later
        val cid = a.groups.create("Семья", false, listOf(b.me.userId, c.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(cid)!!.groupId)
        eventually(what = "group reaches B") { b.db.groupDao().get(gid)?.version == 1L }
        // a start dated far in the future: only the receive time limits it
        val id = newId()
        val now = clock.now()
        a.db.outboxDao().insert(OutboxEntity(recipientUserId = ByteArray(0), groupId = gid,
            contentBytes = startContent(id, fix.latE7, fix.lonE7, 900, now + 30L * 86_400_000, gid).toByteArray(),
            messageLocalId = null, urgent = true, createdMs = now))
        a.outbox.kick()
        eventually(what = "the start waits for C") { node.mailbox(c.me.userId).any { groupFrom(a, it) } }
        val rec = node.mailbox(c.me.userId).first { groupFrom(a, it) }
        val before = clock.now()
        c.deliverByHand(a, rec) // no sender key, no group yet: parked
        val after = clock.now()
        assertNull(c.share(id))
        clock.advance(600_000)
        c.online()
        eventually(what = "C shows the parked start") { c.share(id) != null }
        val row = c.share(id)!!
        assertTrue("end from the first receive time, not from going online", row.liveUntilMs in (before + 900_000)..(after + 900_000))
    }
}
