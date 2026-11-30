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
import app.ottermsg.core.database.entity.OutboxEntity
import app.ottermsg.core.database.entity.PinEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.core.data.media.DownloadResult
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.data.media.IncomingAttachments
import app.ottermsg.core.data.avatar.AvatarFixtures
import app.ottermsg.core.data.backup.BackupManager
import app.ottermsg.core.database.entity.AvatarEntity
import app.ottermsg.core.database.entity.AvatarSentEntity
import app.ottermsg.proto.v1.BackupAvatar
import app.ottermsg.proto.v1.BackupPin
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.FileShare
import app.ottermsg.proto.v1.Location
import app.ottermsg.proto.v1.PinMessage
import android.graphics.Bitmap
import android.graphics.Color
import com.google.protobuf.ByteString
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
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // thumbnails are decoded on import (D147)
class SnapshotCodecTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock)
    private val fresh = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OtterDatabase::class.java).build()

    private var restored: TestGraph? = null

    @After fun tearDown() { a.close(); fresh.close(); restored?.close() }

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
        SnapshotCodec.import(snap, fresh, settings, app.ottermsg.core.data.media.FileShareCheck(mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder))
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

        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()), app.ottermsg.core.data.media.FileShareCheck(mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder))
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
        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()), app.ottermsg.core.data.media.FileShareCheck(mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder))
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
        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()), app.ottermsg.core.data.media.FileShareCheck(mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder))
        assertTrue(fresh.conversationDao().byPeer(id(3))!!.muted)
    }

    @Test fun oldSnapshotRestoresUnmuted() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val anna = a.db.conversationDao().getOrCreateDirect(id(3), "Anna", 1)
        a.db.conversationDao().setMuted(anna, true)
        val snap = SnapshotCodec.export(a.db, a.me, a.settings, 999).toBuilder().clearNewsMuted()
            .also { b -> (0 until b.conversationsCount).forEach { b.setConversations(it, b.getConversations(it).toBuilder().clearMuted()) } }.build()
        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()), app.ottermsg.core.data.media.FileShareCheck(mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder))
        assertTrue(fresh.conversationDao().all().isNotEmpty())
        assertTrue(fresh.conversationDao().all().none { it.muted })
    }

    private fun image(w: Int, h: Int, format: Bitmap.CompressFormat): ByteArray = ByteArrayOutputStream().also { o ->
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 140, 120)) }.compress(format, 70, o)
    }.toByteArray()

    /** D147/D55: file messages keep name, size, caption and thumbnail; the files and their part keys never enter a backup. */
    @Test fun fileMessagesWithoutTheirFiles() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val db = a.db
        val boris = id(2)
        val direct = db.conversationDao().insert(ConversationEntity(peerUserId = boris, title = "Борис", lastActivityMs = 100))
        val jpeg = image(64, 48, Bitmap.CompressFormat.JPEG)
        val png = image(64, 48, Bitmap.CompressFormat.PNG)
        val keys = mutableListOf<ByteArray>()
        fun file(n: Int, share: FileShare?, raw: ByteArray? = share?.toByteArray(), parts: Int = 0): Long = runBlocking {
            val local = db.messageDao().insert(MessageEntity(messageId = id(80 + n), conversationId = direct, senderId = boris, outgoing = false,
                sentMs = n.toLong(), receivedMs = n.toLong(), body = share?.caption ?: "", status = MessageStatus.DELIVERED, kind = MessageKind.FILE,
                systemData = raw))
            repeat(parts) { i ->
                val k = List(3) { Random.nextBytes(32) }.also { keys += it }
                db.attachmentDao().insert(AttachmentEntity(messageLocalId = local, partIndex = i, blobKey = k[0], key = k[1], digest = k[2],
                    size = 1100, mime = "application/pdf", width = 0, height = 0, thumb = null, file = "p$n-$i.bin", state = AttachmentState.DOWNLOADED))
            }
            local
        }
        val pdf = FileShare.newBuilder().setName("отчёт.pdf").setSize(3000).setMime("application/pdf").setCaption("квартал").build()
        file(1, pdf, parts = 3)
        val photo = FileShare.newBuilder().setName("IMG_1.jpg").setSize(2000).setMime("image/jpeg").setCaption("кот").setOriginalPhoto(true)
            .setWidth(4000).setHeight(3000).setThumbnail(ByteString.copyFrom(jpeg)).build()
        file(2, photo, parts = 2)
        // a damaged row that still holds part keys: they are stripped on export
        val leaky = FileShare.newBuilder(pdf).setName("leak.txt").addParts(app.ottermsg.proto.v1.Attachment.newBuilder()
            .setBlobKey(ByteString.copyFrom(Random.nextBytes(32).also { keys += it })).setKey(ByteString.copyFrom(Random.nextBytes(32).also { keys += it }))
            .setDigest(ByteString.copyFrom(Random.nextBytes(32).also { keys += it })).setSize(1100)).build()
        file(3, leaky, parts = 1)
        file(4, null, raw = byteArrayOf(-1, -1, -1, 7)) // unparsable
        file(5, FileShare.newBuilder(pdf).setName("a.png").setThumbnail(ByteString.copyFrom(png)).build()) // not a JPEG thumbnail
        file(6, FileShare.newBuilder(pdf).setSize(0).build()) // fails the receivers' size rule
        file(7, pdf, raw = pdf.toByteArray() + byteArrayOf(0x98.toByte(), 0x06, 0x01)) // field 99 = 1, unknown to this build

        val snap = SnapshotCodec.export(db, a.me, a.settings, 999)
        val bytes = snap.toByteArray()
        fun ByteArray.contains(k: ByteArray) = (0..size - k.size).any { o -> k.indices.all { this[o + it] == k[it] } }
        assertEquals(21, keys.size)
        keys.forEach { assertFalse("a part key in the snapshot", bytes.contains(it)) }
        val files = snap.messagesList.filter { it.kind == MessageKind.FILE }
        assertEquals(7, files.size)
        assertTrue(files.none { it.hasAttachment() })
        assertEquals(pdf, FileShare.parseFrom(files[0].systemData))
        // an older app restoring this snapshot shows the same text a sender's old app gets
        assertEquals("📎 Файл: отчёт.pdf (2,9 КБ) — обновите Otter, чтобы открыть\nквартал", files[0].body)
        assertEquals(FileNames.fallbackText("отчёт.pdf", 3000, "квартал"), files[0].body)
        assertTrue(files[3].systemData.isEmpty) // unparsable bytes are not exported
        assertArrayEquals(pdf.toByteArray(), files[6].systemData.toByteArray()) // unknown fields are dropped
        assertEquals(0, FileShare.parseFrom(files[2].systemData).partsCount)

        val r = TestGraph(node, clock).also { restored = it }
        SnapshotCodec.import(SnapshotCodec.gunzip(SnapshotCodec.gzip(snap).inputStream()), r.db, r.settings, app.ottermsg.core.data.media.FileShareCheck(mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder))
        val msgs = r.db.messageDao().all()
        assertEquals(7, msgs.size)
        val rows = r.db.attachmentDao()
        // pdf: one empty row, NOT_IN_BACKUP
        rows.parts(msgs[0].localId).single().let {
            assertEquals(0, it.partIndex); assertEquals(AttachmentState.NOT_IN_BACKUP, it.state); assertNull(it.file); assertNull(it.thumb)
            assertArrayEquals(ByteArray(32), it.key); assertArrayEquals(ByteArray(32), it.blobKey); assertArrayEquals(ByteArray(32), it.digest)
            assertEquals(0L, it.size); assertEquals("application/pdf", it.mime)
        }
        r.photos.observeFile(msgs[0].localId).first()!!.let {
            assertEquals(FileState.NOT_IN_BACKUP, it.state); assertEquals("отчёт.pdf", it.name); assertEquals(3000L, it.size)
        }
        assertEquals("квартал", msgs[0].body)
        // original photo: thumbnail and size from the share
        rows.parts(msgs[1].localId).single().let {
            assertArrayEquals(jpeg, it.thumb); assertEquals(4000, it.width); assertEquals(3000, it.height); assertEquals("image/jpeg", it.mime)
        }
        r.photos.observeFile(msgs[1].localId).first()!!.let {
            assertEquals(FileState.NOT_IN_BACKUP, it.state); assertTrue(it.original); assertArrayEquals(jpeg, it.thumb)
        }
        assertEquals(0, FileShare.parseFrom(msgs[2].systemData).partsCount)
        // unparsable and invalid shares: «Не удалось прочитать файл», no rows
        listOf(msgs[3], msgs[5]).forEach { m ->
            assertNull(m.systemData); assertEquals("", m.body); assertTrue(rows.parts(m.localId).isEmpty())
            assertEquals(FileState.INVALID, r.photos.observeFile(m.localId).first()!!.state)
        }
        assertEquals(listOf("квартал", "кот", "квартал", "", "квартал", "", "квартал"), msgs.map { it.body }) // body = caption again
        assertArrayEquals(pdf.toByteArray(), msgs[6].systemData)
        // a PNG thumbnail is dropped, the file stays
        assertTrue(FileShare.parseFrom(msgs[4].systemData).thumbnail.isEmpty)
        assertNull(rows.parts(msgs[4].localId).single().thumb)
        // nothing to move: the transfers never pick these rows and a tap has nothing to fetch
        assertTrue(rows.due(Long.MAX_VALUE).isEmpty())
        msgs.forEach { assertEquals(DownloadResult.NotAvailable, r.photos.downloadFile(it.localId)) }
        assertTrue(rows.due(Long.MAX_VALUE).isEmpty())
        assertEquals(FileState.NOT_IN_BACKUP, r.photos.observeFile(msgs[0].localId).first()!!.state)
    }

    /** A restored outgoing file that failed can't be re-sent: its parts are not on the phone. */
    @Test fun restoredFailedFileIsNotRetried() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val cid = a.db.conversationDao().insert(ConversationEntity(peerUserId = id(2), title = "Борис", lastActivityMs = 100))
        val share = FileShare.newBuilder().setName("a.pdf").setSize(3000).build()
        val local = a.db.messageDao().insert(MessageEntity(messageId = id(90), conversationId = cid, senderId = a.me.userId, outgoing = true,
            sentMs = 1, receivedMs = 1, body = "", status = MessageStatus.FAILED, kind = MessageKind.FILE, systemData = share.toByteArray()))
        a.db.attachmentDao().insert(AttachmentEntity(messageLocalId = local, blobKey = ByteArray(32), key = ByteArray(32), digest = ByteArray(32),
            size = 0, mime = "application/pdf", width = 0, height = 0, thumb = null, file = null, state = AttachmentState.NOT_IN_BACKUP))
        assertFalse(a.messages.retry(local))
        assertEquals(MessageStatus.FAILED, a.db.messageDao().get(local)!!.status)
    }

    /** A restored failed photo can't be re-sent either: no outbox row, it stays failed. */
    @Test fun restoredFailedPhotoIsNotRetried() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val cid = a.db.conversationDao().insert(ConversationEntity(peerUserId = id(2), title = "Борис", lastActivityMs = 100))
        val local = a.db.messageDao().insert(MessageEntity(messageId = id(91), conversationId = cid, senderId = a.me.userId, outgoing = true,
            sentMs = 1, receivedMs = 1, body = "кот", status = MessageStatus.FAILED, kind = MessageKind.PHOTO))
        a.db.attachmentDao().insert(AttachmentEntity(messageLocalId = local, blobKey = ByteArray(32), key = ByteArray(32), digest = ByteArray(32),
            size = 100, mime = "image/jpeg", width = 640, height = 480, thumb = null, file = null, state = AttachmentState.NOT_IN_BACKUP))
        assertFalse(a.messages.retry(local))
        assertEquals(MessageStatus.FAILED, a.db.messageDao().get(local)!!.status)
        assertTrue(a.db.outboxDao().forMessage(local).isEmpty())
    }

    /** Deleting a message drops its held envelope whatever its parts' state (an orphan left by an earlier retry). */
    @Test fun deleteDropsAHeldEnvelope() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val cid = a.db.conversationDao().insert(ConversationEntity(peerUserId = id(2), title = "Борис", lastActivityMs = 100))
        val local = a.db.messageDao().insert(MessageEntity(messageId = id(92), conversationId = cid, senderId = a.me.userId, outgoing = true,
            sentMs = 1, receivedMs = 1, body = "кот", status = MessageStatus.PENDING, kind = MessageKind.PHOTO))
        a.db.attachmentDao().insert(AttachmentEntity(messageLocalId = local, blobKey = ByteArray(32), key = ByteArray(32), digest = ByteArray(32),
            size = 100, mime = "image/jpeg", width = 640, height = 480, thumb = null, file = null, state = AttachmentState.NOT_IN_BACKUP))
        a.db.outboxDao().insert(OutboxEntity(recipientUserId = id(2), contentBytes = byteArrayOf(1), messageLocalId = local, urgent = true,
            createdMs = 1, held = true))
        a.messages.deleteLocal(local)
        assertTrue(a.db.outboxDao().forMessage(local).isEmpty())
        assertNull(a.db.messageDao().get(local))
    }

    /** What a FILE row stores is rebuilt from the known fields: unknown ones never reach the database or a backup. */
    @Test fun storedShareDropsUnknownFields() {
        val share = FileShare.newBuilder().setName("a.pdf").setMime("application/pdf").setSize(3000).setCaption("к")
            .setWidth(1).setHeight(2).setOriginalPhoto(true).setThumbnail(ByteString.copyFrom(byteArrayOf(1, 2)))
            .addParts(app.ottermsg.proto.v1.Attachment.newBuilder().setSize(5)).build()
        val withUnknown = FileShare.parseFrom(share.toByteArray() + byteArrayOf(0x98.toByte(), 0x06, 0x01))
        assertArrayEquals(share.toBuilder().clearParts().build().toByteArray(), IncomingAttachments.stored(withUnknown))
    }

    private fun check() = app.ottermsg.core.data.media.FileShareCheck(mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder)

    /** Every field of a pin except the chat id (PinEntity.equals compares the key only). */
    private fun PinEntity.fields() = listOf(messageId.toList(), author.toList(), shared, hidden, active, pinnedBy.toList(), pinnedMs, updatedMs, pending)

    /**
     * D161: local, shared, hidden and unpinned (tombstone) pins survive a restore mapped to the restored chat ids; pending
     * pins and the news chat's pins are not backed up. SYSTEM_PIN lines are backed up like the other system lines.
     */
    @Test fun pinsRoundTrip() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val db = a.db
        val boris = id(2); val me = a.me.userId; val gid = id(9)
        // chat ids start high so the import has to remap them
        val direct = db.conversationDao().insert(ConversationEntity(id = 40, peerUserId = boris, title = "Борис", lastActivityMs = 100))
        val group = db.conversationDao().insert(ConversationEntity(id = 41, title = "Семья", lastActivityMs = 200, groupId = gid, type = ConversationType.GROUP))
        db.messageDao().insert(MessageEntity(messageId = id(50), conversationId = direct, senderId = me, outgoing = true, sentMs = 1, receivedMs = 1, body = "a", status = MessageStatus.READ))
        db.messageDao().insert(MessageEntity(messageId = id(51), conversationId = direct, senderId = boris, outgoing = false, sentMs = 2, receivedMs = 2, body = "b", status = MessageStatus.READ))
        db.messageDao().insert(MessageEntity(messageId = id(52), conversationId = group, senderId = boris, outgoing = false, sentMs = 3, receivedMs = 3, body = "c", status = MessageStatus.READ))
        val line = PinMessage.newBuilder().setMessageId(ByteString.copyFrom(id(51))).setAuthor(ByteString.copyFrom(boris)).setPinned(true).build()
        db.messageDao().insert(MessageEntity(messageId = id(56), conversationId = direct, senderId = boris, outgoing = false, sentMs = 20, receivedMs = 20, body = "",
            status = MessageStatus.READ, kind = MessageKind.SYSTEM_PIN, readReceiptSent = true, systemData = line.toByteArray()))
        val local = PinEntity(direct, id(50), me, shared = false, pinnedBy = me, pinnedMs = 10, updatedMs = 10)
        val shared = PinEntity(direct, id(51), boris, shared = true, pinnedBy = boris, pinnedMs = 20, updatedMs = 21)
        val hidden = PinEntity(group, id(52), boris, shared = true, hidden = true, pinnedBy = boris, pinnedMs = 30, updatedMs = 30)
        val unpinned = PinEntity(group, id(53), me, shared = true, active = false, pinnedBy = me, pinnedMs = 5, updatedMs = 40)
        listOf(local, shared, hidden, unpinned).forEach { db.pinDao().upsert(it) }
        db.pinDao().upsert(PinEntity(group, id(54), boris, shared = true, pinnedBy = boris, pinnedMs = 50, updatedMs = 50, pending = true))
        val news = db.conversationDao().getOrCreateNews(300)
        db.messageDao().insert(MessageEntity(messageId = ByteArray(32) { 60 }, conversationId = news, senderId = id(61), outgoing = false, sentMs = 9, receivedMs = 9, body = "новость", status = MessageStatus.DELIVERED, kind = MessageKind.NEWS))
        db.pinDao().upsert(PinEntity(news, ByteArray(32) { 60 }, id(61), shared = false, pinnedBy = me, pinnedMs = 60, updatedMs = 60))

        val snap = SnapshotCodec.gunzip(SnapshotCodec.gzip(SnapshotCodec.export(db, a.me, a.settings, 999)).inputStream())
        assertEquals(4, snap.pinsCount) // no pending pin, no news pin
        val p = snap.pinsList.single { it.messageId.toByteArray().contentEquals(id(51)) }
        assertEquals(direct, p.conversationId); assertArrayEquals(boris, p.author.toByteArray()); assertTrue(p.shared); assertFalse(p.hidden)
        assertArrayEquals(boris, p.pinnedBy.toByteArray()); assertEquals(20L, p.pinnedMs); assertEquals(21L, p.updatedMs); assertTrue(p.active)
        assertEquals(1, snap.messagesList.count { it.kind == MessageKind.SYSTEM_PIN })

        // the fresh database already holds another chat, so the restored ids differ from the exported ones
        fresh.conversationDao().getOrCreateDirect(id(7), "Галя", 1)
        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()), check())
        val d = fresh.conversationDao().byPeer(boris)!!.id
        val g = fresh.conversationDao().byGroup(gid)!!.id
        assertTrue(d != direct && g != group)
        val back = fresh.pinDao().everything()
        assertEquals(4, back.size)
        assertEquals(setOf(local.copy(conversationId = d), shared.copy(conversationId = d), hidden.copy(conversationId = g), unpinned.copy(conversationId = g)).map { it.conversationId to it.fields() }.toSet(),
            back.map { it.conversationId to it.fields() }.toSet())
        assertEquals(2, fresh.pinDao().visible(d).size)
        assertTrue(fresh.pinDao().visible(g).isEmpty())
        val restoredLine = fresh.messageDao().all().single { it.kind == MessageKind.SYSTEM_PIN }
        assertEquals(d, restoredLine.conversationId); assertEquals("", restoredLine.body)
        assertEquals(line, PinMessage.parseFrom(restoredLine.systemData))
    }

    /** A hostile or damaged snapshot: bad pins are dropped one by one, the restore itself still succeeds. */
    @Test fun badPinsAreIgnoredOnRestore() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val direct = a.db.conversationDao().insert(ConversationEntity(id = 40, peerUserId = id(2), title = "Борис", lastActivityMs = 100))
        a.db.messageDao().insert(MessageEntity(messageId = id(50), conversationId = direct, senderId = id(2), outgoing = false, sentMs = 1, receivedMs = 1, body = "a", status = MessageStatus.READ))
        // a SYSTEM_PIN line whose bytes don't parse: restored as it is (the chat shows nothing for it)
        a.db.messageDao().insert(MessageEntity(messageId = id(51), conversationId = direct, senderId = id(2), outgoing = false, sentMs = 2, receivedMs = 2, body = "",
            status = MessageStatus.READ, kind = MessageKind.SYSTEM_PIN, readReceiptSent = true, systemData = byteArrayOf(-1, -1, -1)))
        val good = BackupPin.newBuilder().setConversationId(40).setMessageId(ByteString.copyFrom(id(50))).setAuthor(ByteString.copyFrom(id(2)))
            .setShared(true).setPinnedBy(ByteString.copyFrom(id(2))).setPinnedMs(5).setUpdatedMs(5).setActive(true).build()
        val many = (0 until 15).map { n -> good.toBuilder().setMessageId(ByteString.copyFrom(id(100 + n))).setPinnedMs(100L + n).setUpdatedMs(100L + n).build() }
        val snap = SnapshotCodec.export(a.db, a.me, a.settings, 999).toBuilder().clearPins()
            .addPins(good)
            .addPins(good.toBuilder().setConversationId(77)) // a chat that is not in the snapshot
            .addPins(good.toBuilder().setConversationId(40).setMessageId(ByteString.copyFrom(byteArrayOf(1, 2)))) // not a message id
            .addPins(good.toBuilder().setMessageId(ByteString.copyFrom(id(60))).clearAuthor()) // no author
            .addAllPins(many) // more than 10 visible pins in one chat
            .build()
        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()), check())
        val cid = fresh.conversationDao().byPeer(id(2))!!.id
        assertEquals(2, fresh.messageDao().all().size)
        val pins = fresh.pinDao().everything()
        assertTrue(pins.all { it.conversationId == cid && it.messageId.size == 16 && it.author.isNotEmpty() && !it.pending })
        assertEquals(16, pins.size)
        // the cap holds: the newest 10 stay pinned, the rest are unpinned
        assertEquals((105 until 115).reversed().map { id(it).toList() }, fresh.pinDao().visible(cid).map { it.messageId.toList() })
    }

    /** A words-only restore may already hold a newer pin: an older backed-up one never replaces it. */
    @Test fun restoreKeepsANewerPin() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val direct = a.db.conversationDao().insert(ConversationEntity(peerUserId = id(2), title = "Борис", lastActivityMs = 100))
        a.db.pinDao().upsert(PinEntity(direct, id(50), id(2), shared = true, pinnedBy = id(2), pinnedMs = 5, updatedMs = 5))
        a.db.pinDao().upsert(PinEntity(direct, id(51), id(2), shared = true, pinnedBy = id(2), pinnedMs = 5, updatedMs = 5))
        val snap = SnapshotCodec.export(a.db, a.me, a.settings, 999)
        val cid = fresh.conversationDao().getOrCreateDirect(id(2), "Борис", 1)
        fresh.pinDao().upsert(PinEntity(cid, id(50), id(2), shared = true, active = false, pinnedBy = id(2), pinnedMs = 5, updatedMs = 9))
        fresh.pinDao().upsert(PinEntity(cid, id(51), id(2), shared = true, active = false, pinnedBy = id(2), pinnedMs = 1, updatedMs = 2))
        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()), check())
        assertFalse(fresh.pinDao().get(cid, id(50))!!.active) // newer local unpin kept
        assertTrue(fresh.pinDao().get(cid, id(51))!!.active)  // older local row replaced
    }
    /** Every field of an avatar row except the local change time (not backed up). */
    private fun AvatarEntity.fields() = listOf(userId.toList(), version, jpeg?.toList())

    /**
     * D162: my photo, a contact's photo and a removal tombstone (empty jpeg in the snapshot) come back; `avatar_sent` is
     * not backed up, so the restored phone re-sends my photo once to every target.
     */
    @Test fun avatarsRoundTrip() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val me = a.me.userId; val boris = id(2); val vera = id(3)
        val mine = AvatarEntity(me, 1_000, AvatarFixtures.jpeg(tag = "mama"), 1_001)
        val his = AvatarEntity(boris, 2_000, AvatarFixtures.jpeg(320, 240, tag = "boris"), 2_002)
        val removed = AvatarEntity(vera, 3_000, null, 3_003)
        listOf(mine, his, removed).forEach { a.db.avatarDao().upsert(it) }
        a.db.avatarDao().markSent(AvatarSentEntity(boris, false, 1_000))

        val snap = SnapshotCodec.gunzip(SnapshotCodec.gzip(SnapshotCodec.export(a.db, a.me, a.settings, 999)).inputStream())
        assertEquals(3, snap.avatarsCount)
        val t = snap.avatarsList.single { it.userId.toByteArray().contentEquals(vera) }
        assertEquals(3_000L, t.version); assertTrue(t.jpeg.isEmpty)

        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()), check())
        assertEquals(setOf(mine, his, removed).map { it.fields() }.toSet(), fresh.avatarDao().everything().map { it.fields() }.toSet())
        assertNull(fresh.avatarDao().sentVersion(boris, false))
    }

    /** A hostile or damaged snapshot: bad avatars are dropped one by one, the restore itself still succeeds. */
    @Test fun badAvatarsAreIgnoredOnRestore() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        a.db.conversationDao().insert(ConversationEntity(peerUserId = id(2), title = "Борис", lastActivityMs = 100))
        fun av(user: ByteArray, version: Long, jpeg: ByteArray) =
            BackupAvatar.newBuilder().setUserId(ByteString.copyFrom(user)).setVersion(version).setJpeg(ByteString.copyFrom(jpeg)).build()
        val good = AvatarFixtures.jpeg(tag = "good")
        val snap = SnapshotCodec.export(a.db, a.me, a.settings, 999).toBuilder().clearAvatars()
            .addAvatars(av(id(2), 10, good))
            .addAvatars(av(id(2), 5, AvatarFixtures.jpeg(tag = "older"))) // an older duplicate never replaces it
            .addAvatars(av(id(3), 10, ByteArray(0)))                       // a tombstone
            .addAvatars(av(ByteArray(15) { 4 }, 10, good))                 // not a user id
            .addAvatars(av(ByteArray(17) { 5 }, 10, good))
            .addAvatars(av(ByteArray(0), 10, good))
            .addAvatars(av(id(6), 0, good))                                // no version
            .addAvatars(av(id(7), -1, good))                               // uint64 above Long.MAX_VALUE
            .addAvatars(av(id(8), 10, AvatarFixtures.PNG))                 // not a JPEG
            .addAvatars(av(id(9), 10, AvatarFixtures.big(200 * 1024)))     // too big
            .addAvatars(av(id(10), 10, AvatarFixtures.jpeg(4000, 4000)))   // too large a frame
            .addAvatars(av(id(11), 10, AvatarFixtures.jpeg(16, 16)))       // too small a frame
            .build()
        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()), check())
        assertEquals(1, fresh.conversationDao().all().size)
        val rows = fresh.avatarDao().everything()
        assertEquals(setOf(listOf(id(2).toList(), 10L, good.toList()), listOf(id(3).toList(), 10L, null)), rows.map { it.fields() }.toSet())
    }

    /** A words-only restore may already hold a newer photo: an older (or same-version) backed-up one never replaces it. */
    @Test fun restoreKeepsANewerAvatar() = runBlocking<Unit> {
        a.register(node.bootstrapLink(), "Мама", "mama").getOrThrow()
        val old = AvatarFixtures.jpeg(tag = "old")
        a.db.avatarDao().upsert(AvatarEntity(id(2), 40, old, 40))
        a.db.avatarDao().upsert(AvatarEntity(id(3), 20, old, 20))
        a.db.avatarDao().upsert(AvatarEntity(id(4), 30, old, 30))
        val snap = SnapshotCodec.export(a.db, a.me, a.settings, 999)
        val newer = AvatarFixtures.jpeg(tag = "newer")
        fresh.avatarDao().upsert(AvatarEntity(id(2), 50, null, 50))   // a newer local removal
        fresh.avatarDao().upsert(AvatarEntity(id(3), 10, newer, 10))  // an older local photo
        fresh.avatarDao().upsert(AvatarEntity(id(4), 30, newer, 30))  // the same version
        SnapshotCodec.import(snap, fresh, Settings(fresh.settingsDao()), check())
        assertEquals(listOf(id(2).toList(), 50L, null), fresh.avatarDao().get(id(2))!!.fields())
        assertEquals(listOf(id(3).toList(), 20L, old.toList()), fresh.avatarDao().get(id(3))!!.fields())
        assertEquals(listOf(id(4).toList(), 30L, newer.toList()), fresh.avatarDao().get(id(4))!!.fields())
    }

    /**
     * D162 end to end: a phone restored with its password has my photo back but no `avatar_sent`, so the first message to
     * a peer and to a group queues one ProfileUpdate ahead of it; the next message to each does not.
     */
    @Test fun restoredPhoneResendsMyPhotoOncePerTarget() = runBlocking<Unit> {
        val b = TestGraph(node, clock)
        val r = TestGraph(node, clock).also { restored = it }
        try {
            a.register(node.bootstrapLink(), "Анна", "anna").getOrThrow(); a.online()
            b.register(a.invites.create().link, "Борис", "boris").getOrThrow(); b.online()
            eventually(what = "anna knows boris") { a.db.contactDao().get(b.me.userId) != null }
            b.messages.sendText(b.messages.conversationWith(a.me.userId), "привет")
            eventually(what = "anna has boris's chat") { a.db.conversationDao().byPeer(b.me.userId)?.let { a.db.messageDao().peerHasChat(it.id) } == true }
            val gcid = a.groups.create("Семья", false, listOf(b.me.userId))
            val gid = checkNotNull(a.db.conversationDao().get(gcid)!!.groupId)
            eventually(what = "group reaches boris") { b.db.groupDao().get(gid)?.version == 1L }
            val photo = AvatarFixtures.jpeg(tag = "anna")
            assertTrue(a.avatars.setMine(photo))
            val v = a.db.avatarDao().get(a.me.userId)!!.version
            assertEquals(v, a.db.avatarDao().sentVersion(b.me.userId, false))
            assertEquals(v, a.db.avatarDao().sentVersion(gid, true))
            eventually(what = "boris has anna's photo") { b.db.avatarDao().get(a.me.userId)?.jpeg?.contentEquals(photo) == true }
            val pw = "корова лодка зима семь"
            assertEquals(BackupManager.OK, a.backups.setPassword(pw))
            eventually(what = "anna's outbox drained") { a.db.outboxDao().all().none { it.sentMs == null } }
            a.offline()

            r.restore.withPassword(b.invites.create().link, "anna", pw).getOrThrow()
            assertEquals(listOf(a.me.userId.toList(), v, photo.toList()), r.db.avatarDao().get(a.me.userId)!!.fields())
            assertNull(r.db.avatarDao().sentVersion(b.me.userId, false))
            assertNull(r.db.avatarDao().sentVersion(gid, true))
            suspend fun profiles() = r.db.outboxDao().all().filter { Content.parseFrom(it.contentBytes).bodyCase == Content.BodyCase.PROFILE }
            assertTrue(profiles().isEmpty())

            val direct = r.db.conversationDao().byPeer(b.me.userId)!!.id
            val group = r.db.conversationDao().byGroup(gid)!!.id
            for ((cid, isGroup) in listOf(direct to false, group to true)) {
                val before = r.db.outboxDao().all().size
                val local = checkNotNull(r.messages.sendText(cid, "первое"))
                val added = r.db.outboxDao().all().drop(before)
                assertEquals(2, added.size)
                val u = Content.parseFrom(added[0].contentBytes)
                assertEquals(Content.BodyCase.PROFILE, u.bodyCase)
                assertEquals(v, u.profile.version); assertArrayEquals(photo, u.profile.avatarJpeg.toByteArray())
                if (isGroup) assertArrayEquals(gid, added[0].groupId) else assertArrayEquals(b.me.userId, added[0].recipientUserId)
                assertEquals(local, added[1].messageLocalId)
                val after = r.db.outboxDao().all().size
                r.messages.sendText(cid, "второе")
                assertEquals(after + 1, r.db.outboxDao().all().size) // the message only
            }
            assertEquals(2, profiles().size)
        } finally { b.close() }
    }
}
