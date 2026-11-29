package app.ottermsg.core.data

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.MultiPartReader
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.entity.MessageRecipientEntity
import app.ottermsg.core.database.entity.OutboxEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.Attachment
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.DataMessage
import app.ottermsg.proto.v1.FileShare
import app.ottermsg.proto.v1.GroupContext
import com.google.protobuf.ByteString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random

/** D147 receiving: valid shares become FILE messages with REMOTE parts; hostile ones show «Не удалось прочитать файл». */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileReceiveTest {
    private val slice = 1024L
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val graphs = mutableListOf<TestGraph>()
    private fun graph() = TestGraph(node, clock, fileSlice = slice).also { graphs += it }
    private val a = graph()
    private val b = graph()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() { Robolectric.setupContentProvider(TestFilesProvider::class.java, TestFilesProvider.AUTHORITY) }
    @After fun tearDown() { graphs.forEach { it.close() }; TestFilesProvider.entries.clear() }

    private suspend fun family() {
        a.register(node.bootstrapLink(), "Анна", "anna").getOrThrow()
        a.online()
        b.register(a.invites.create().link, "Борис", "boris").getOrThrow()
        b.settings.setPhotoAutoDownload(Settings.AUTO_ANY) // files still never auto-download
        b.online()
        eventually(what = "A and B know each other") {
            a.db.contactDao().get(b.me.userId) != null && (b.db.contactDao().get(a.me.userId)?.entryVersion ?: 0) > 0
        }
    }

    private fun picked(name: String, bytes: ByteArray): app.ottermsg.core.data.media.PickedFile {
        val key = "f${Random.nextInt(1_000_000)}"
        val f = File(ctx.cacheDir, key).also { it.writeBytes(bytes) }
        TestFilesProvider.entries[key] = TestFilesProvider.Entry(name, bytes.size.toLong(), f)
        return app.ottermsg.core.data.media.UriPickedFile(ctx.contentResolver, TestFilesProvider.uri(key))
    }

    private suspend fun TestGraph.incoming(messageId: ByteArray): MessageEntity? =
        db.messageDao().byMessageId(messageId)?.takeIf { !it.outgoing }

    private fun rnd(n: Int = 32): ByteString = ByteString.copyFrom(Random.nextBytes(n))

    /** A well-formed share of [size] bytes for the test slice, with fake part keys (never fetched here). */
    private fun share(size: Long, name: String = "отчёт.pdf"): FileShare.Builder {
        val n = ((size + slice - 1) / slice).toInt()
        return FileShare.newBuilder().setName(name).setMime("application/pdf").setSize(size).addAllParts((0 until n).map { i ->
            val plain = minOf(slice, size - i * slice)
            Attachment.newBuilder().setBlobKey(rnd()).setKey(rnd()).setDigest(rnd()).setSize(BlobCipher.ciphertextSize(plain)).build()
        })
    }

    /**
     * The hostile sender is a real contact running a modified app: its own outbox signs and encrypts whatever it is given
     * (a forged signature, as in ForgedEnvelopeTest, is dropped before any content is read). A fake outgoing row on A's
     * side turns DELIVERED when B's receipt arrives.
     */
    private suspend fun sendRaw(d: DataMessage.Builder, gid: ByteArray? = null): ByteArray {
        val id = Random.nextBytes(16)
        val content = Content.newBuilder().setData(d.setMessageId(ByteString.copyFrom(id))
            .apply { if (gid != null) setGroup(GroupContext.newBuilder().setGroupId(ByteString.copyFrom(gid))) })
            .setSentMs(clock.now()).build()
        if (gid != null) {
            val cid = a.db.conversationDao().byGroup(gid)!!.id
            val local = a.db.messageDao().insert(MessageEntity(messageId = id, conversationId = cid, senderId = a.me.userId, outgoing = true,
                sentMs = clock.now(), receivedMs = clock.now(), body = "", status = MessageStatus.PENDING, kind = MessageKind.FILE))
            a.db.messageRecipientDao().insertAll(listOf(MessageRecipientEntity(local, b.me.userId)))
            a.db.outboxDao().insert(OutboxEntity(recipientUserId = ByteArray(0), groupId = gid, contentBytes = content.toByteArray(),
                messageLocalId = local, urgent = true, createdMs = clock.now()))
            a.outbox.kick()
        } else {
            val cid = a.messages.conversationWith(b.me.userId)
            a.db.messageDao().insert(MessageEntity(messageId = id, conversationId = cid, senderId = a.me.userId, outgoing = true,
                sentMs = clock.now(), receivedMs = clock.now(), body = "", status = MessageStatus.SENT, kind = MessageKind.FILE))
            a.outbox.enqueue(b.me.userId, content, messageLocalId = null, urgent = true)
        }
        return id
    }

    private suspend fun receiptArrived(id: ByteArray) =
        eventually(what = "B's DELIVERED receipt") { a.db.messageDao().byMessageId(id)?.status == MessageStatus.DELIVERED }

    @Test fun validFileFromAContact() = runBlocking {
        family()
        val bytes = Random.nextBytes(3000)
        val cid = a.messages.conversationWith(b.me.userId)
        val local = a.messages.sendFile(cid, picked("отчёт.pdf", bytes), "подпись").second!!
        val messageId = a.db.messageDao().get(local)!!.messageId
        eventually(what = "B gets the file") { b.incoming(messageId) != null }
        val m = b.incoming(messageId)!!
        assertEquals(MessageKind.FILE, m.kind)
        assertEquals("подпись", m.body)
        val stored = FileShare.parseFrom(m.systemData)
        assertEquals("отчёт.pdf", stored.name); assertEquals(3000L, stored.size); assertEquals("подпись", stored.caption)
        assertEquals("no part keys in the message row", 0, stored.partsCount)
        val parts = b.db.attachmentDao().parts(m.localId)
        assertEquals(listOf(0, 1, 2), parts.map { it.partIndex })
        assertTrue(parts.all { it.state == AttachmentState.REMOTE && !it.auto && it.mime == "application/pdf" })
        assertEquals(1, b.db.conversationDao().get(m.conversationId)!!.unread)
        eventually(what = "A sees DELIVERED") { a.db.messageDao().get(local)!!.status == MessageStatus.DELIVERED }

        // files never auto-download, even with «любая сеть»
        b.media.drainOnce(b.session!!)
        assertTrue(b.db.attachmentDao().parts(m.localId).all { it.state == AttachmentState.REMOTE })

        // the tap (Task 7: MediaRepository.downloadFile) queues every part
        parts.forEach { b.db.attachmentDao().update(it.copy(state = AttachmentState.QUEUED)) }
        b.media.drainOnce(b.session!!)
        val done = b.db.attachmentDao().parts(m.localId)
        assertTrue(done.map { it.state }.toString(), done.all { it.state == AttachmentState.DOWNLOADED })
        MultiPartReader(done.map { MultiPartReader.Src(b.files.file(it.file!!), it.key, it.blobKey) }, 3000, slice).use { r ->
            val all = ByteArray(3000)
            var pos = 0
            while (pos < 3000) {
                val buf = ByteArray(3000 - pos)
                val n = r.read(pos.toLong(), buf)
                assertTrue(n > 0)
                System.arraycopy(buf, 0, all, pos, n)
                pos += n
            }
            assertArrayEquals(bytes, all)
        }

        // a read FILE sends its READ receipt like a photo
        b.messages.markConversationRead(m.conversationId)
        eventually(what = "A sees READ") { a.db.messageDao().get(local)!!.status == MessageStatus.READ }
    }

    @Test fun validFileFromAGroupMember() = runBlocking {
        family()
        val gcid = a.groups.create("Семья", true, listOf(b.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(gcid)!!.groupId)
        eventually(what = "group reaches B") { b.db.groupDao().get(gid)?.iAmMember == true }
        val local = a.messages.sendFile(gcid, picked("отчёт.pdf", Random.nextBytes(2500)), "").second!!
        val messageId = a.db.messageDao().get(local)!!.messageId
        eventually(what = "B gets the group file") { b.incoming(messageId) != null }
        val m = b.incoming(messageId)!!
        assertEquals(MessageKind.FILE, m.kind); assertEquals("", m.body)
        assertArrayEquals(a.me.userId, m.senderId)
        assertEquals(b.db.conversationDao().byGroup(gid)!!.id, m.conversationId)
        assertEquals("отчёт.pdf", FileShare.parseFrom(m.systemData).name)
        val parts = b.db.attachmentDao().parts(m.localId)
        assertEquals(3, parts.size)
        assertTrue(parts.all { it.state == AttachmentState.REMOTE && !it.auto })
        assertEquals(1, b.db.conversationDao().get(m.conversationId)!!.unread)
        eventually(what = "A sees B's receipt") { a.db.messageRecipientDao().counts(local).delivered == 1 }
    }

    @Test fun hostileSharesAreShownButNeverFetched() = runBlocking {
        family()
        val bad = listOf(
            share(12 * slice), // 12 parts
            share(3000).apply { setParts(1, getParts(1).toBuilder().setSize(getParts(1).size + 1)) }, // wrong part size
            share(slice).setSize(2L shl 30), // 2 GiB
        )
        val ids = bad.map { sendRaw(DataMessage.newBuilder().setText("📎 Файл").setFile(it)) }
        ids.forEach { id ->
            eventually(what = "B shows the hostile share") { b.incoming(id) != null }
            val m = b.incoming(id)!!
            assertEquals(MessageKind.FILE, m.kind)
            assertEquals("", m.body)
            assertNull(m.systemData)
            assertTrue("no attachment rows", b.db.attachmentDao().parts(m.localId).isEmpty())
            receiptArrived(id)
        }
        assertEquals(3, b.db.conversationDao().get(b.incoming(ids[0])!!.conversationId)!!.unread)

        // a dangerous name alone is not hostile: stored sanitized, parts kept for a tap
        val id = sendRaw(DataMessage.newBuilder().setFile(share(3000, name = "../../x")))
        eventually(what = "B gets ../../x") { b.incoming(id) != null }
        val m = b.incoming(id)!!
        val name = FileShare.parseFrom(m.systemData).name
        assertEquals(FileNames.sanitize("../../x"), name)
        assertFalse(name, name.contains('/'))
        val parts = b.db.attachmentDao().parts(m.localId)
        assertEquals(3, parts.size)
        receiptArrived(id)
        b.media.drainOnce(b.session!!)
        assertTrue("nothing downloaded", b.db.attachmentDao().parts(m.localId).all { it.state == AttachmentState.REMOTE })
    }

    @Test fun hostileGroupShare() = runBlocking {
        family()
        val gcid = a.groups.create("Семья", true, listOf(b.me.userId))
        val gid = checkNotNull(a.db.conversationDao().get(gcid)!!.groupId)
        eventually(what = "group reaches B") { b.db.groupDao().get(gid)?.iAmMember == true }
        val id = sendRaw(DataMessage.newBuilder().setFile(share(12 * slice)), gid)
        eventually(what = "B shows it") { b.incoming(id) != null }
        val m = b.incoming(id)!!
        assertEquals(MessageKind.FILE, m.kind); assertNull(m.systemData)
        assertTrue(b.db.attachmentDao().parts(m.localId).isEmpty())
        val local = a.db.messageDao().byMessageId(id)!!.localId
        eventually(what = "A gets B's DELIVERED receipt") { a.db.messageRecipientDao().counts(local).delivered == 1 }
    }

    @Test fun fileWinsOverAPhotoAttachment() = runBlocking {
        family()
        val f = share(3000).build()
        val photo = Attachment.newBuilder().setBlobKey(rnd()).setKey(rnd()).setDigest(rnd()).setSize(500).setMime("image/jpeg")
            .setWidth(10).setHeight(10).build()
        val id = sendRaw(DataMessage.newBuilder().setFile(f).addAttachments(photo))
        eventually(what = "B gets it") { b.incoming(id) != null }
        val m = b.incoming(id)!!
        assertEquals(MessageKind.FILE, m.kind)
        val parts = b.db.attachmentDao().parts(m.localId)
        assertEquals(f.partsList.map { it.blobKey.toByteArray().toList() }, parts.map { it.blobKey.toList() })
        assertTrue(parts.none { it.mime.startsWith("image/") })
    }

    /** Spec rule 5 + review: only a small JPEG (≤ 256 px a side, checked from its header first) is kept. */
    @Test fun thumbnailsMustDecode() = runBlocking {
        family()
        fun image(w: Int, h: Int, format: Bitmap.CompressFormat) = ByteArrayOutputStream().also { o ->
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 140, 120)) }.compress(format, 70, o)
        }.toByteArray()
        val jpeg = image(64, 64, Bitmap.CompressFormat.JPEG)
        val wide = image(300, 1, Bitmap.CompressFormat.JPEG)
        val png = image(64, 64, Bitmap.CompressFormat.PNG)
        listOf(jpeg, wide, png).forEach { assertTrue(it.size <= 4096) }
        val good = sendRaw(DataMessage.newBuilder().setFile(share(3000, "a.jpg").setThumbnail(ByteString.copyFrom(jpeg))))
        val dropped = listOf(rnd(200), ByteString.copyFrom(wide), ByteString.copyFrom(png)).mapIndexed { i, t ->
            sendRaw(DataMessage.newBuilder().setFile(share(3000, "b$i.jpg").setThumbnail(t)))
        }
        eventually(what = "B gets all") { (dropped + good).all { b.incoming(it) != null } }
        val g = b.incoming(good)!!
        assertArrayEquals(jpeg, b.db.attachmentDao().parts(g.localId)[0].thumb)
        assertArrayEquals(jpeg, FileShare.parseFrom(g.systemData).thumbnail.toByteArray())
        dropped.forEach { id ->
            val x = b.incoming(id)!!
            assertEquals(MessageKind.FILE, x.kind)
            val parts = b.db.attachmentDao().parts(x.localId)
            assertEquals(3, parts.size)
            assertTrue("thumbnail dropped", parts.all { it.thumb == null })
            assertNotNull(x.systemData)
            assertTrue(FileShare.parseFrom(x.systemData).thumbnail.isEmpty)
        }
    }
}
