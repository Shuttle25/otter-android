package app.ottermsg.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.database.entity.AccountEntity
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.GroupMemberEntity
import app.ottermsg.core.database.entity.ManifestEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.TransferStall
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DaoTest {
    private lateinit var db: OtterDatabase

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), OtterDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun tearDown() = db.close()

    @Test fun latestManifest() = runTest {
        assertNull(db.manifestDao().latest())
        db.manifestDao().insert(ManifestEntity(3, byteArrayOf(3)))
        db.manifestDao().insert(ManifestEntity(5, byteArrayOf(5)))
        assertEquals(5L, db.manifestDao().latest()!!.version)
        assertEquals(5L, db.manifestDao().observeLatest().first()!!.version)
    }

    @Test fun account() = runTest {
        assertNull(db.accountDao().get())
        db.accountDao().insert(AccountEntity(ByteArray(16) { 1 }, "mama", "Мама", byteArrayOf(9), 42))
        val a = db.accountDao().get()!!
        assertEquals("mama", a.username)
        assertArrayEquals(byteArrayOf(9), a.seedEnc)
    }

    @Test fun catalogHasListedRelatedChatAndGroupPartnersOnly() = runTest { // D136
        val c = db.contactDao()
        fun contact(n: Int, name: String, listed: Boolean = false, related: Boolean = false, revoked: Boolean = false) =
            ContactEntity(ByteArray(16) { n.toByte() }, name, name, ByteArray(32), ByteArray(33), verified = false,
                identityChanged = false, revoked = revoked, entryVersion = 1, listed = listed, related = related)
        c.upsert(contact(1, "open", listed = true))
        c.upsert(contact(2, "kid", related = true))
        c.upsert(contact(3, "chat"))
        c.upsert(contact(4, "group"))
        c.upsert(contact(5, "ancestor"))
        c.upsert(contact(6, "gone", listed = true, revoked = true))
        db.conversationDao().insert(ConversationEntity(peerUserId = ByteArray(16) { 3 }, title = "chat", lastActivityMs = 1))
        db.groupDao().insertMembers(listOf(GroupMemberEntity(ByteArray(16) { 9 }, ByteArray(16) { 4 }, admin = false)))
        assertEquals(listOf("chat", "group", "kid", "open"), c.observeCatalog().first().map { it.username })
        assertEquals(6, c.observeAllKnown().first().size)
        assertEquals("kid", c.byUsername("kid")!!.username)
    }

    @Test fun muteIsStoredAndListed() = runTest {
        val id = db.conversationDao().getOrCreateDirect(ByteArray(16) { 7 }, "Anna", 1)
        assertFalse(db.conversationDao().get(id)!!.muted)
        db.conversationDao().setMuted(id, true)
        assertTrue(db.conversationDao().get(id)!!.muted)
        assertTrue(db.conversationDao().observe(id).first()!!.muted)
        assertTrue(db.conversationDao().observeSummaries().first().single { it.id == id }.muted)
        db.conversationDao().setMuted(id, false)
        assertFalse(db.conversationDao().get(id)!!.muted)
    }

    @Test fun attachmentPartsAreOrdered() = runTest {
        val cid = db.conversationDao().insert(ConversationEntity(peerUserId = ByteArray(16) { 3 }, title = "chat", lastActivityMs = 1))
        val m = db.messageDao().insert(app.ottermsg.core.database.entity.MessageEntity(
            messageId = ByteArray(16) { 1 }, conversationId = cid, senderId = ByteArray(16) { 3 }, outgoing = false,
            sentMs = 1, receivedMs = 1, body = "", status = 0))
        for (i in listOf(2, 0, 1)) db.attachmentDao().insert(app.ottermsg.core.database.entity.AttachmentEntity(
            messageLocalId = m, partIndex = i, blobKey = byteArrayOf(i.toByte()), key = byteArrayOf(1), digest = byteArrayOf(2),
            size = 10, mime = "x", width = 0, height = 0, thumb = null, file = null, state = 0))
        assertEquals(listOf(0, 1, 2), db.attachmentDao().parts(m).map { it.partIndex })
        assertEquals(listOf(0, 1, 2), db.attachmentDao().observeParts(m).first().map { it.partIndex })
        assertEquals(0, db.attachmentDao().forMessage(m)!!.partIndex)
        assertEquals(0, db.attachmentDao().observeMessage(m).first()!!.partIndex)
    }

    /** D148: a part deep in backoff leaves the active set; a chunk that goes through brings it back. */
    @Test fun stalledPartsLeaveTheActiveSet() = runTest {
        val dao = db.attachmentDao()
        val cid = db.conversationDao().insert(ConversationEntity(peerUserId = ByteArray(16) { 3 }, title = "chat", lastActivityMs = 1))
        fun msg(id: Byte, kind: Int) = app.ottermsg.core.database.entity.MessageEntity(messageId = ByteArray(16) { id },
            conversationId = cid, senderId = ByteArray(16) { 3 }, outgoing = true, sentMs = 1, receivedMs = 1, body = "", status = 0, kind = kind)
        fun part(m: Long, state: Int, attempts: Int) = app.ottermsg.core.database.entity.AttachmentEntity(messageLocalId = m,
            blobKey = byteArrayOf(m.toByte()), key = byteArrayOf(1), digest = byteArrayOf(2), size = 10, mime = "x", width = 0,
            height = 0, thumb = null, file = null, state = state, attempts = attempts)
        val up = dao.insert(part(db.messageDao().insert(msg(1, MessageKind.FILE)), AttachmentState.UPLOADING, TransferStall.ATTEMPTS))
        val down = dao.insert(part(db.messageDao().insert(msg(2, MessageKind.FILE)), AttachmentState.QUEUED, TransferStall.ATTEMPTS))
        dao.insert(part(db.messageDao().insert(msg(3, MessageKind.PHOTO)), AttachmentState.UPLOADING, 0))
        assertTrue(dao.observeActiveFileTransfers().first().isEmpty())

        dao.chunkUploaded(up, 1)
        assertEquals(0, dao.get(up)!!.attempts)
        assertEquals(1, dao.get(up)!!.doneChunks)
        assertEquals(listOf(up), dao.observeActiveFileTransfers().first().map { it.id })

        assertEquals(1, dao.chunkDownloaded(down, 2))
        assertEquals(0, dao.get(down)!!.attempts)
        assertEquals(2, dao.get(down)!!.doneChunks)
        assertEquals(listOf(up, down), dao.observeActiveFileTransfers().first().map { it.id })
        // below the stall line a download keeps its count (digest failures count there too)
        dao.update(dao.get(down)!!.copy(attempts = 2))
        dao.chunkDownloaded(down, 3)
        assertEquals(2, dao.get(down)!!.attempts)
        // cancelled (no longer QUEUED): nothing written
        dao.update(dao.get(down)!!.copy(state = AttachmentState.REMOTE))
        assertEquals(0, dao.chunkDownloaded(down, 4))
        assertEquals(3, dao.get(down)!!.doneChunks)
    }
}
