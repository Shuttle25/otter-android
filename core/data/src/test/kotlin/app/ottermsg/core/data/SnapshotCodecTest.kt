package app.ottermsg.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.backup.SnapshotCodec
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.ConversationType
import app.ottermsg.core.database.entity.GroupEntity
import app.ottermsg.core.database.entity.GroupMemberEntity
import app.ottermsg.core.database.entity.LiveLocationEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.entity.MessageRecipientEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.Location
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

@RunWith(RobolectricTestRunner::class)
class SnapshotCodecTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock)
    private val fresh = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OtterDatabase::class.java).build()

    @After fun tearDown() { a.close(); fresh.close() }

    private fun id(n: Int) = ByteArray(16) { n.toByte() }

    @Test fun exportImportRoundTrip() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val db = a.db
        val boris = id(2); val vera = id(3); val me = a.me.userId
        db.contactDao().upsert(ContactEntity(boris, "boris", "Борис", id(20), ByteArray(33) { 5 }, verified = true, identityChanged = false, revoked = false, entryVersion = 3))
        db.contactDao().upsert(ContactEntity(vera, "vera", "Вера", id(30), ByteArray(33) { 6 }, verified = false, identityChanged = true, revoked = false, entryVersion = 1))
        // conversation ids start high so the import has to remap them
        val direct = db.conversationDao().insert(ConversationEntity(id = 40, peerUserId = boris, title = "Борис", lastActivityMs = 100, unread = 2, draft = "черн"))
        val gid = id(9)
        val group = db.conversationDao().insert(ConversationEntity(id = 41, title = "Семья", lastActivityMs = 200, groupId = gid, type = ConversationType.GROUP))
        db.messageDao().insert(MessageEntity(messageId = id(50), conversationId = direct, senderId = me, outgoing = true, sentMs = 1, receivedMs = 1, body = "привет", status = MessageStatus.READ))
        db.messageDao().insert(MessageEntity(messageId = id(51), conversationId = direct, senderId = boris, outgoing = false, sentMs = 2, receivedMs = 3, body = "и тебе", status = MessageStatus.DELIVERED, readReceiptSent = true))
        val photo = db.messageDao().insert(MessageEntity(messageId = id(52), conversationId = direct, senderId = boris, outgoing = false, sentMs = 4, receivedMs = 5, body = "кот", status = MessageStatus.DELIVERED, kind = MessageKind.PHOTO))
        db.attachmentDao().insert(AttachmentEntity(messageLocalId = photo, blobKey = ByteArray(32) { 1 }, key = ByteArray(32) { 2 }, digest = ByteArray(32) { 3 },
            size = 1000, mime = "image/jpeg", width = 640, height = 480, thumb = byteArrayOf(9, 9, 9), file = "x.bin", state = AttachmentState.DOWNLOADED))
        db.messageDao().insert(MessageEntity(messageId = id(53), conversationId = direct, senderId = me, outgoing = true, sentMs = 6, receivedMs = 6, body = "не ушло", status = MessageStatus.PENDING))
        val gm = db.messageDao().insert(MessageEntity(messageId = id(54), conversationId = group, senderId = me, outgoing = true, sentMs = 7, receivedMs = 7, body = "всем", status = MessageStatus.SENT))
        db.messageRecipientDao().insertAll(listOf(MessageRecipientEntity(gm, boris, deliveredMs = 8), MessageRecipientEntity(gm, vera)))
        db.groupDao().upsert(GroupEntity(gid, "Семья", family = true, version = 2, stateSigned = byteArrayOf(1, 2, 3), prevState = null, iAmMember = true, createdBy = me))
        db.groupDao().replaceMembers(gid, listOf(GroupMemberEntity(gid, me, true), GroupMemberEntity(gid, boris, false), GroupMemberEntity(gid, vera, false)))
        val news = db.conversationDao().getOrCreateNews(300) // never backed up: news.list refills it (D67)
        db.messageDao().insert(MessageEntity(messageId = ByteArray(32) { 60 }, conversationId = news, senderId = id(61), outgoing = false, sentMs = 9, receivedMs = 9, body = "новость", status = MessageStatus.DELIVERED, kind = MessageKind.NEWS))
        // call lines are local only, never backed up (D80)
        db.messageDao().insert(MessageEntity(messageId = id(55), conversationId = direct, senderId = boris, outgoing = true, sentMs = 8, receivedMs = 8, body = "", status = MessageStatus.READ, kind = MessageKind.CALL, readReceiptSent = true, callOutcome = 1, callDurationS = 30))
        a.settings.setPhotoAutoDownload(Settings.AUTO_MANUAL); a.settings.setPhotoSaveToGallery(true); a.settings.setEntryVersion(4)

        val snap = SnapshotCodec.gunzip(SnapshotCodec.gzip(SnapshotCodec.export(db, a.me, a.settings, 999)).inputStream())
        assertArrayEquals(a.seed, snap.seed.toByteArray())
        assertEquals("mama", snap.username); assertEquals("Мама", snap.displayName); assertEquals(4, snap.entryVersion)
        assertEquals(a.me.createdMs, snap.registeredMs)
        assertEquals(0, snap.conversationsList.count { it.type == ConversationType.NEWS })
        assertEquals(0, snap.messagesList.count { it.kind == MessageKind.NEWS })
        assertEquals(0, snap.messagesList.count { it.kind == MessageKind.CALL })

        val settings = Settings(fresh.settingsDao())
        SnapshotCodec.import(snap, fresh, settings)
        assertEquals(2, fresh.contactDao().all().size)
        assertEquals(true, fresh.contactDao().get(vera)!!.identityChanged)
        val convs = fresh.conversationDao().all()
        assertEquals(2, convs.size)
        val d = convs.single { it.peerUserId?.contentEquals(boris) == true }
        assertEquals("черн", d.draft); assertEquals(2, d.unread)
        val msgs = fresh.messageDao().all()
        assertEquals(listOf("привет", "и тебе", "кот", "не ушло", "всем"), msgs.map { it.body })
        assertEquals(d.id, msgs[0].conversationId)
        assertEquals(MessageStatus.FAILED, msgs[3].status) // unsent: no outbox in the backup
        assertEquals(true, msgs[1].readReceiptSent)
        val att = fresh.attachmentDao().forMessage(msgs[2].localId)!!
        assertEquals(AttachmentState.NOT_IN_BACKUP, att.state); assertNull(att.file)
        assertArrayEquals(byteArrayOf(9, 9, 9), att.thumb); assertEquals(640, att.width)
        val rs = fresh.messageRecipientDao().forMessage(msgs[4].localId)
        assertEquals(2, rs.size); assertEquals(8L, rs.single { it.userId.contentEquals(boris) }.deliveredMs)
        assertNull(rs.single { it.userId.contentEquals(vera) }.deliveredMs)
        val g = fresh.groupDao().get(gid)!!
        assertArrayEquals(byteArrayOf(1, 2, 3), g.stateSigned); assertEquals(2L, g.version); assertNull(g.prevState)
        assertEquals(3, fresh.groupDao().members(gid).size)
        assertEquals(convs.single { it.groupId != null }.id, msgs[4].conversationId)
        assertEquals(Settings.AUTO_MANUAL, settings.photoAutoDownload()); assertEquals(true, settings.photoSaveToGallery())
        assertEquals(4, settings.entryVersion())
    }

    /** M11 (D140): pins are backed up; a live start comes back as a plain pin and live_locations is never exported. */
    @Test fun locationBackedUpAsPlainPin() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val db = a.db
        val boris = id(2)
        val direct = db.conversationDao().insert(ConversationEntity(peerUserId = boris, title = "Борис", lastActivityMs = 100))
        // a public landmark (a city square)
        val live = Location.newBuilder().setLatE7(557_539_000).setLonE7(376_208_000).setAccuracyM(15).setLivePeriodS(900).build()
        val pin = live.toBuilder().setLivePeriodS(0).setAccuracyM(30).build()
        db.messageDao().insert(MessageEntity(messageId = id(70), conversationId = direct, senderId = boris, outgoing = false, sentMs = 1, receivedMs = 2,
            body = "📍 live", status = MessageStatus.DELIVERED, kind = MessageKind.LOCATION, systemData = live.toByteArray()))
        db.messageDao().insert(MessageEntity(messageId = id(71), conversationId = direct, senderId = boris, outgoing = false, sentMs = 3, receivedMs = 4,
            body = "📍 pin", status = MessageStatus.DELIVERED, kind = MessageKind.LOCATION, systemData = pin.toByteArray()))
        db.liveLocationDao().upsert(LiveLocationEntity(messageId = id(70), conversationId = direct, senderId = boris, outgoing = false,
            latE7 = 557_539_000, lonE7 = 376_208_000, accuracyM = 15, fixMs = 1, liveUntilMs = 900_001, updatedMs = 2))

        val snap = SnapshotCodec.gunzip(SnapshotCodec.gzip(SnapshotCodec.export(db, a.me, a.settings, 999)).inputStream())
        val exported = snap.messagesList.filter { it.kind == MessageKind.LOCATION }
        assertEquals(2, exported.size)
        exported.forEach { assertEquals(0, Location.parseFrom(it.systemData).livePeriodS) }

        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()))
        val msgs = fresh.messageDao().all()
        assertEquals(listOf("📍 live", "📍 pin"), msgs.map { it.body })
        assertTrue(msgs.all { it.kind == MessageKind.LOCATION })
        val restored = Location.parseFrom(msgs[0].systemData)
        assertEquals(0, restored.livePeriodS); assertEquals(557_539_000, restored.latE7); assertEquals(376_208_000, restored.lonE7)
        assertEquals(pin, Location.parseFrom(msgs[1].systemData))
        assertNull(fresh.liveLocationDao().get(id(70)))
        assertTrue(fresh.liveLocationDao().ownActive().isEmpty())
    }

    /** D146: mutes are backed up for direct and group chats and for the news chat (news_muted, the chat itself is not). */
    @Test fun mutesSurviveBackup() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val db = a.db
        val annaId = id(3); val borisId = id(4); val gid = id(9)
        val anna = db.conversationDao().getOrCreateDirect(annaId, "Anna", 1)
        db.conversationDao().getOrCreateDirect(borisId, "Boris", 1)
        val group = db.conversationDao().getOrCreateGroupConversation(gid, "Семья", 1)
        db.conversationDao().setMuted(anna, true)
        db.conversationDao().setMuted(group, true)
        db.conversationDao().setMuted(db.conversationDao().getOrCreateNews(1), true)
        val snap = SnapshotCodec.gunzip(SnapshotCodec.gzip(SnapshotCodec.export(db, a.me, a.settings, 999)).inputStream())
        assertTrue(snap.newsMuted)
        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()))
        assertTrue(fresh.conversationDao().byPeer(annaId)!!.muted)
        assertFalse(fresh.conversationDao().byPeer(borisId)!!.muted)
        assertTrue(fresh.conversationDao().byGroup(gid)!!.muted)
        assertTrue(fresh.conversationDao().news()!!.muted)
        assertEquals(0L, fresh.conversationDao().news()!!.lastActivityMs) // sorts by real news time once news arrive
    }

    /** A words-only restore may already hold the chat: its mute is still applied. */
    @Test fun muteAppliesToAnExistingChat() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val anna = a.db.conversationDao().getOrCreateDirect(id(3), "Anna", 1)
        a.db.conversationDao().setMuted(anna, true)
        val snap = SnapshotCodec.gunzip(SnapshotCodec.gzip(SnapshotCodec.export(a.db, a.me, a.settings, 999)).inputStream())
        fresh.conversationDao().getOrCreateDirect(id(3), "Anna", 1)
        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()))
        assertTrue(fresh.conversationDao().byPeer(id(3))!!.muted)
    }

    @Test fun oldSnapshotRestoresUnmuted() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val anna = a.db.conversationDao().getOrCreateDirect(id(3), "Anna", 1)
        a.db.conversationDao().setMuted(anna, true)
        val snap = SnapshotCodec.export(a.db, a.me, a.settings, 999).toBuilder().clearNewsMuted()
            .also { b -> (0 until b.conversationsCount).forEach { b.setConversations(it, b.getConversations(it).toBuilder().clearMuted()) } }.build()
        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()))
        assertTrue(fresh.conversationDao().all().isNotEmpty())
        assertTrue(fresh.conversationDao().all().none { it.muted })
    }
}
