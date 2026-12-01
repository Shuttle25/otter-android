package app.ottermsg.core.data

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.media.DownloadResult
import app.ottermsg.core.data.media.DownloadsSaver
import app.ottermsg.core.data.media.FileLimits
import app.ottermsg.core.data.media.FileKind
import app.ottermsg.core.data.media.FileReaders
import app.ottermsg.core.data.media.FileSealer
import app.ottermsg.core.data.media.FileState
import app.ottermsg.core.data.media.MultiPartReader
import app.ottermsg.core.data.media.MediaTransfers
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.proto.v1.FileShare
import app.ottermsg.proto.v1.Status
import app.ottermsg.core.network.RpcException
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

/** A MediaStore stand-in at the "media" authority: rows per collection, bytes in files. */
class FakeMediaStore : ContentProvider() {
    class Row(val collection: Uri, val id: Long, val values: ContentValues, val file: File)
    companion object {
        val rows = CopyOnWriteArrayList<Row>()
    }
    override fun onCreate() = true
    private fun row(uri: Uri) = rows.firstOrNull { ContentUris.withAppendedId(it.collection, it.id) == uri }
    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val id = rows.size + 1L
        rows += Row(uri, id, ContentValues(values), File.createTempFile("media", ".bin"))
        return ContentUris.withAppendedId(uri, id)
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val r = row(uri) ?: throw java.io.FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(r.file, ParcelFileDescriptor.parseMode(mode))
    }
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
        val r = row(uri) ?: return 0
        r.values.putAll(values)
        return 1
    }
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int =
        if (rows.removeIf { ContentUris.withAppendedId(it.collection, it.id) == uri }) 1 else 0
    /** Only "display_name = ?" lookups (collision checks). */
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor =
        MatrixCursor(arrayOf(MediaStore.MediaColumns._ID)).apply {
            rows.filter { it.collection == uri && it.values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) == args?.firstOrNull() }
                .forEach { addRow(arrayOf(it.id)) }
        }
    override fun getType(uri: Uri): String? = null
}

/** D147 Task 7: download on tap, cancel, combined state, readers, Downloads. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34]) // MediaStore Downloads (API 29+); the module's tests run on 26 otherwise
class FileStoreTest {
    private val slice = 1024L
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val graphs = mutableListOf<TestGraph>()
    private fun graph() = TestGraph(node, clock, fileSlice = slice).also { graphs += it }
    private val a = graph()
    private val b = graph()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() {
        Robolectric.setupContentProvider(TestFilesProvider::class.java, TestFilesProvider.AUTHORITY)
        Robolectric.setupContentProvider(FakeMediaStore::class.java, MediaStore.AUTHORITY)
    }
    @After fun tearDown() { graphs.forEach { it.close() }; TestFilesProvider.entries.clear(); FakeMediaStore.rows.clear() }

    private suspend fun family() {
        a.register(node.bootstrapLink(), "Анна", "anna").getOrThrow()
        a.online()
        b.register(a.invites.create().link, "Борис", "boris").getOrThrow()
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

    /** A sends [bytes] as [name]; returns B's incoming message once it arrived. */
    private suspend fun received(name: String, bytes: ByteArray): MessageEntity {
        val cid = a.messages.conversationWith(b.me.userId)
        val local = a.messages.sendFile(cid, picked(name, bytes), "").second!!
        val id = a.db.messageDao().get(local)!!.messageId
        eventually(what = "B gets $name") { b.db.messageDao().byMessageId(id)?.takeIf { !it.outgoing } != null }
        return b.db.messageDao().byMessageId(id)!!
    }

    private fun readAll(r: MultiPartReader): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(700)
        var pos = 0L
        while (true) {
            val n = r.read(pos, buf)
            if (n < 0) break
            out.write(buf, 0, n); pos += n
        }
        return out.toByteArray()
    }

    @Test fun downloadOnTapCombinesPartsAndReadsBack() = runBlocking {
        family()
        val bytes = Random.nextBytes(3000)
        val m = received("отчёт.pdf", bytes)
        val ui = b.photos.observeFile(m.localId).first()!!
        assertEquals("отчёт.pdf", ui.name); assertEquals(3000L, ui.size); assertEquals(FileKind.PDF, ui.kind)
        assertFalse(ui.risky); assertFalse(ui.outgoing); assertFalse(ui.original)
        assertEquals(FileState.REMOTE, ui.state); assertEquals(0f, ui.progress)
        assertNull("not READY: no uri", b.photos.contentUri(m.localId))
        assertNull(FileReaders.open(b.db, b.files, m.localId, slice))

        // a FAILED part is queued again too
        val parts = b.db.attachmentDao().parts(m.localId)
        b.db.attachmentDao().update(parts[1].copy(state = AttachmentState.FAILED, attempts = 3))
        assertEquals(FileState.FAILED, b.photos.observeFile(m.localId).first()!!.state)
        assertEquals(DownloadResult.Ok, b.photos.downloadFile(m.localId))
        assertTrue(b.db.attachmentDao().parts(m.localId).all { it.state == AttachmentState.QUEUED && it.attempts == 0 })
        assertEquals("nothing left to fetch", DownloadResult.NotAvailable, b.photos.downloadFile(m.localId))
        assertEquals(FileState.MOVING, b.photos.observeFile(m.localId).first()!!.state)

        b.media.drainOnce(b.session!!)
        val done = b.photos.observeFile(m.localId).first()!!
        assertEquals(FileState.READY, done.state); assertEquals(1f, done.progress)
        FileReaders.open(b.db, b.files, m.localId, slice)!!.use { assertArrayEquals(bytes, readAll(it)) }
        val uri = b.photos.contentUri(m.localId)!!
        assertEquals("content", uri.scheme)
        assertEquals("${ctx.packageName}.filecontent", uri.authority)
        assertEquals(listOf(m.localId.toString(), "отчёт.pdf"), uri.pathSegments)
        assertEquals("отчёт.pdf", FileReaders.share(b.db.messageDao().get(m.localId))!!.name)
    }

    @Test fun combinedStateRules() = runBlocking {
        family()
        val m = received("a.apk", Random.nextBytes(3000))
        val dao = b.db.attachmentDao()
        val p = dao.parts(m.localId)
        assertTrue(b.photos.observeFile(m.localId).first()!!.risky)
        // one of three single-chunk parts done, one moving: MOVING at 1/3
        dao.update(p[0].copy(state = AttachmentState.DOWNLOADED, doneChunks = 1))
        dao.update(p[1].copy(state = AttachmentState.QUEUED, nextAttemptMs = Long.MAX_VALUE))
        b.photos.observeFile(m.localId).first()!!.let { assertEquals(FileState.MOVING, it.state); assertEquals(1f / 3, it.progress, 1e-6f) }
        // a cancelled download keeps finished parts but shows «Скачать»
        dao.update(dao.get(p[1].id)!!.copy(state = AttachmentState.REMOTE))
        assertEquals(FileState.REMOTE, b.photos.observeFile(m.localId).first()!!.state)
        dao.update(dao.get(p[2].id)!!.copy(state = AttachmentState.GONE))
        assertEquals(FileState.GONE, b.photos.observeFile(m.localId).first()!!.state)
        dao.update(dao.get(p[1].id)!!.copy(state = AttachmentState.FAILED))
        assertEquals("FAILED wins", FileState.FAILED, b.photos.observeFile(m.localId).first()!!.state)

        // invalid share, restored without parts, not a file
        val cid = m.conversationId
        fun row(kind: Int, data: ByteArray?) = MessageEntity(messageId = Random.nextBytes(16), conversationId = cid, senderId = a.me.userId,
            outgoing = false, sentMs = clock.now(), receivedMs = clock.now(), body = "", status = MessageStatus.DELIVERED, kind = kind,
            systemData = data)
        val share = FileShare.newBuilder().setName("b.pdf").setSize(10).build().toByteArray()
        val invalid = b.db.messageDao().insert(row(MessageKind.FILE, null))
        assertEquals(FileState.INVALID, b.photos.observeFile(invalid).first()!!.state)
        // a share without rows: a 0.14 app restored a 0.15 backup, then was upgraded
        val noRows = b.db.messageDao().insert(row(MessageKind.FILE, share))
        assertEquals(FileState.NOT_IN_BACKUP, b.photos.observeFile(noRows).first()!!.state)
        val restored = b.db.messageDao().insert(row(MessageKind.FILE, share))
        dao.insert(AttachmentEntity(messageLocalId = restored, blobKey = ByteArray(32), key = ByteArray(32), digest = ByteArray(32), size = 0,
            mime = "application/pdf", width = 0, height = 0, thumb = null, file = null, state = AttachmentState.NOT_IN_BACKUP))
        assertEquals(FileState.NOT_IN_BACKUP, b.photos.observeFile(restored).first()!!.state)
        assertNull(b.photos.observeFile(b.db.messageDao().insert(row(MessageKind.TEXT, null))).first())
        assertNull(b.photos.observeFile(999_999).first())
    }

    /** The bubble's caption: the body, or the share's caption when the body is the fallback line an old app stored. */
    @Test fun captionComesFromTheShareWhenTheBodyIsTheFallbackLine() = runBlocking {
        family()
        val m = received("a.pdf", Random.nextBytes(100))
        fun row(body: String, caption: String) = MessageEntity(messageId = Random.nextBytes(16), conversationId = m.conversationId,
            senderId = a.me.userId, outgoing = false, sentMs = clock.now(), receivedMs = clock.now(), body = body,
            status = MessageStatus.DELIVERED, kind = MessageKind.FILE,
            systemData = FileShare.newBuilder().setName("b.pdf").setSize(3000).setCaption(caption).build().toByteArray())
        val old = b.db.messageDao().insert(row(FileNames.fallbackText("b.pdf", 3000, "Договор"), "Договор"))
        assertEquals("Договор", b.photos.observeFile(old).first()!!.caption)
        val bare = b.db.messageDao().insert(row(FileNames.fallbackText("b.pdf", 3000, ""), ""))
        assertEquals("", b.photos.observeFile(bare).first()!!.caption)
        val normal = b.db.messageDao().insert(row("Договор", "Договор"))
        assertEquals("Договор", b.photos.observeFile(normal).first()!!.caption)
    }

    /** STATUS_QUOTA is a failed upload the bubble explains («Слишком много неполученных файлов»). */
    @Test fun quotaIsAFailureWithItsReason() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val local = a.messages.sendFile(cid, picked("a.pdf", Random.nextBytes(2500)), "").second!!
        val dao = a.db.attachmentDao()
        dao.parts(local).forEach { dao.update(it.copy(state = AttachmentState.UPLOAD_QUOTA)) }
        a.photos.observeFile(local).first()!!.let { assertEquals(FileState.FAILED, it.state); assertTrue(it.quota) }
        dao.parts(local).forEach { dao.update(it.copy(state = AttachmentState.UPLOAD_FAILED)) }
        a.photos.observeFile(local).first()!!.let { assertEquals(FileState.FAILED, it.state); assertFalse(it.quota) }
    }

    @Test fun cancelIncomingGoesBackToRemote() = runBlocking {
        family()
        val m = received("a.zip", Random.nextBytes(3000))
        b.offline() // nothing moves while we look
        b.photos.downloadFile(m.localId)
        val parts = b.db.attachmentDao().parts(m.localId)
        parts.forEach { b.files.part(it.file!!).writeBytes(ByteArray(10)); b.db.attachmentDao().progress(it.id, 1) }
        // one part already finished stays
        b.db.attachmentDao().update(b.db.attachmentDao().get(parts[0].id)!!.copy(state = AttachmentState.DOWNLOADED))
        b.photos.cancel(m.localId)
        val after = b.db.attachmentDao().parts(m.localId)
        assertEquals(AttachmentState.DOWNLOADED, after[0].state)
        assertTrue(after.drop(1).all { it.state == AttachmentState.REMOTE && it.doneChunks == 0 })
        assertTrue("partial ciphertext deleted", after.drop(1).none { b.files.part(it.file!!).exists() })
        assertEquals(FileState.REMOTE, b.photos.observeFile(m.localId).first()!!.state)
    }

    @Test fun cancelOutgoingPendingDeletesTheMessage() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val bytes = Random.nextBytes(2500)
        val local = a.messages.sendFile(cid, picked("a.txt", bytes), "").second!!
        val ui = a.photos.observeFile(local).first()!!
        assertTrue(ui.outgoing); assertEquals(FileState.MOVING, ui.state)
        // own originals are on the phone from the start: readable while uploading
        FileReaders.open(a.db, a.files, local, slice)!!.use { assertArrayEquals(bytes, readAll(it)) }
        assertNotNull(a.photos.contentUri(local))
        val names = a.db.attachmentDao().parts(local).map { it.file!! }
        a.photos.cancel(local)
        assertNull(a.db.messageDao().get(local))
        assertTrue(a.db.attachmentDao().parts(local).isEmpty())
        assertTrue(a.db.outboxDao().forMessage(local).isEmpty())
        assertTrue(names.none { a.files.file(it).exists() })

        // a sent file is not cancelled
        a.online()
        val sent = a.messages.sendFile(cid, picked("b.txt", bytes), "").second!!
        eventually(what = "sent") { a.db.messageDao().get(sent)!!.status != MessageStatus.PENDING }
        a.photos.cancel(sent)
        assertNotNull(a.db.messageDao().get(sent))
    }

    @Test fun savesToDownloadsWithUniqueNames() = runBlocking {
        family()
        val bytes = Random.nextBytes(3000)
        val m = received("отчёт.pdf", bytes)
        assertFalse(b.photos.downloadsNeedPermission())
        assertFalse("not downloaded yet", b.photos.saveToDownloads(m.localId))
        b.photos.downloadFile(m.localId)
        b.media.drainOnce(b.session!!)
        assertTrue(b.photos.saveToDownloads(m.localId))
        assertTrue(b.photos.saveToDownloads(m.localId))
        val rows = FakeMediaStore.rows.filter { it.collection == MediaStore.Downloads.EXTERNAL_CONTENT_URI }
        assertEquals(listOf("отчёт.pdf", "отчёт (2).pdf"), rows.map { it.values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) })
        rows.forEach { r ->
            assertEquals("application/pdf", r.values.getAsString(MediaStore.MediaColumns.MIME_TYPE))
            assertEquals(0, r.values.getAsInteger(MediaStore.MediaColumns.IS_PENDING))
            assertArrayEquals(bytes, r.file.readBytes())
        }
    }

    @Test fun uniqueNames() {
        val taken = setOf("a.pdf", "a (2).pdf", "noext", ".hidden")
        assertEquals("b.pdf", DownloadsSaver.uniqueName("b.pdf") { it in taken })
        assertEquals("a (3).pdf", DownloadsSaver.uniqueName("a.pdf") { it in taken })
        assertEquals("noext (2)", DownloadsSaver.uniqueName("noext") { it in taken })
        assertEquals(".hidden (2)", DownloadsSaver.uniqueName(".hidden") { it in taken })
    }

    /** Carry-over: «Сохранять в галерею» is for photos only; a file named .jpg never lands in Pictures. */
    @Test fun gallerySaveIsForPhotosOnly() = runBlocking {
        family()
        b.settings.setPhotoSaveToGallery(true)
        b.settings.setPhotoAutoDownload(Settings.AUTO_ANY)
        val jpeg = ByteArrayOutputStream().also { o ->
            Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.JPEG, 90, o)
        }.toByteArray()
        val m = received("фото.jpg", jpeg)
        b.photos.downloadFile(m.localId)
        b.media.drainOnce(b.session!!)
        assertEquals(FileState.READY, b.photos.observeFile(m.localId).first()!!.state)
        val images = { FakeMediaStore.rows.count { it.collection == MediaStore.Images.Media.EXTERNAL_CONTENT_URI } }
        assertEquals(0, images())

        // control: a photo still goes to the gallery
        val src = File(ctx.cacheDir, "p.jpg").also { it.writeBytes(jpeg) }
        val local = a.messages.sendPhoto(a.messages.conversationWith(b.me.userId), src, "")!!
        val id = a.db.messageDao().get(local)!!.messageId
        eventually(what = "B downloads the photo") {
            b.db.messageDao().byMessageId(id)?.let { b.db.attachmentDao().forMessage(it.localId)?.state } == AttachmentState.DOWNLOADED
        }
        eventually(what = "B saves the photo to the gallery") { images() == 1 } // saved right after DOWNLOADED
    }

    @Test fun downloadNeedsFreeSpace() = runBlocking {
        family()
        val m = received("a.zip", Random.nextBytes(3000))
        val need = b.db.attachmentDao().parts(m.localId).sumOf { it.size } + FileLimits.FREE_SPACE_MARGIN
        b.freeBytes = need - 1
        assertEquals(DownloadResult.NoSpace, b.photos.downloadFile(m.localId))
        assertTrue(b.db.attachmentDao().parts(m.localId).all { it.state == AttachmentState.REMOTE })
        b.freeBytes = need
        assertEquals(DownloadResult.Ok, b.photos.downloadFile(m.localId))
        assertEquals(DownloadResult.NotAvailable, b.photos.downloadFile(999_999))
    }

    /** Cancel while a chunk is on its way: nothing of the file stays on the phone, nothing reaches the gallery. */
    @Test fun cancelMidDownload() = runBlocking {
        family()
        b.settings.setPhotoSaveToGallery(true)
        val m = received("фото.jpg", Random.nextBytes(3000))
        b.offline()
        b.photos.downloadFile(m.localId)
        node.blobGetHook = { _, _, data -> b.photos.cancel(m.localId); data }
        b.media.drainOnce(node.connect().also { it.login(b.me.userId, b.me.accountKey, 0, app.ottermsg.proto.v1.ClientKind.PHONE) })
        val parts = b.db.attachmentDao().parts(m.localId)
        assertTrue(parts.map { it.state }.toString(), parts.all { it.state == AttachmentState.REMOTE && it.doneChunks == 0 })
        assertTrue(parts.none { b.files.part(it.file!!).exists() || b.files.file(it.file!!).exists() })
        assertEquals(0, FakeMediaStore.rows.size)
    }

    /** A part the node no longer has (or that keeps failing) stops its queued siblings like «Отменить». */
    @Test fun lostPartStopsItsQueuedSiblings() = runBlocking {
        family()
        val m = received("a.zip", Random.nextBytes(3000))
        b.offline()
        b.photos.downloadFile(m.localId)
        val parts = b.db.attachmentDao().parts(m.localId)
        parts.drop(1).forEach { b.files.part(it.file!!).writeBytes(ByteArray(10)) }
        node.blobGetHook = { key, _, data -> if (key.contentEquals(parts[0].blobKey)) throw RpcException(Status.STATUS_NOT_FOUND, "gone"); data }
        b.media.drainOnce(node.connect().also { it.login(b.me.userId, b.me.accountKey, 0, app.ottermsg.proto.v1.ClientKind.PHONE) })
        val after = b.db.attachmentDao().parts(m.localId)
        assertEquals(AttachmentState.GONE, after[0].state)
        assertTrue(after.map { it.state }.toString(), after.drop(1).all { it.state == AttachmentState.REMOTE && it.doneChunks == 0 })
        assertTrue("partial ciphertext deleted", after.drop(1).none { b.files.part(it.file!!).exists() })

        // digest failures: the third one gives up (FAILED) and stops the rest the same way
        node.blobGetHook = null
        b.online()
        val n = received("b.zip", Random.nextBytes(3000))
        b.offline()
        b.photos.downloadFile(n.localId)
        val ps = b.db.attachmentDao().parts(n.localId)
        node.blobGetHook = { key, _, data -> if (key.contentEquals(ps[0].blobKey)) data.copyOf().also { it[0] = (it[0] + 1).toByte() } else data }
        val dao = b.db.attachmentDao()
        dao.update(dao.get(ps[0].id)!!.copy(attempts = MediaTransfers.MAX_DIGEST_FAILURES - 1))
        // only the first part is due this pass: the others wait
        ps.drop(1).forEach { dao.update(dao.get(it.id)!!.copy(nextAttemptMs = Long.MAX_VALUE)); b.files.part(it.file!!).writeBytes(ByteArray(10)) }
        b.media.drainOnce(node.connect().also { it.login(b.me.userId, b.me.accountKey, 0, app.ottermsg.proto.v1.ClientKind.PHONE) })
        val failed = dao.parts(n.localId)
        assertEquals(AttachmentState.FAILED, failed[0].state)
        assertTrue(failed.map { it.state }.toString(), failed.drop(1).all { it.state == AttachmentState.REMOTE })
        assertTrue(failed.drop(1).none { b.files.part(it.file!!).exists() })
    }

    /** Cancel after the last chunk, while the digest is checked (and fails): still REMOTE, not re-queued. */
    @Test fun cancelDuringAFailedDigest() = runBlocking {
        family()
        val m = received("a.pdf", Random.nextBytes(1000))
        b.offline()
        b.photos.downloadFile(m.localId)
        node.blobGetHook = { _, _, data -> data.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() } }
        b.media.beforeVerify = { b.photos.cancel(m.localId) }
        b.media.drainOnce(node.connect().also { it.login(b.me.userId, b.me.accountKey, 0, app.ottermsg.proto.v1.ClientKind.PHONE) })
        val p = b.db.attachmentDao().parts(m.localId).single()
        assertEquals(AttachmentState.REMOTE, p.state)
        assertEquals(0, p.attempts)
        assertFalse(b.files.part(p.file!!).exists())
    }
}

/** D147: a resumed download trusts only the chunks the database recorded, not the .part length. */
@RunWith(RobolectricTestRunner::class)
class FileResumeTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val a = TestGraph(node, clock, fileSlice = 800L shl 10)
    private val b = TestGraph(node, clock, fileSlice = 800L shl 10)

    @After fun tearDown() { a.close(); b.close() }

    @Test fun resumesFromTheRecordedChunk() = runBlocking {
        a.register(node.bootstrapLink(), "Анна", "anna").getOrThrow(); a.online()
        b.register(a.invites.create().link, "Борис", "boris").getOrThrow(); b.online()
        eventually(what = "A sees B") { a.db.contactDao().get(b.me.userId) != null }
        val bytes = Random.nextBytes(700 shl 10) // one part of three 256 KiB chunks
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val f = File(ctx.cacheDir, "big").also { it.writeBytes(bytes) }
        TestFilesProvider.entries["big"] = TestFilesProvider.Entry("big.bin", bytes.size.toLong(), f)
        Robolectric.setupContentProvider(TestFilesProvider::class.java, TestFilesProvider.AUTHORITY)
        val local = a.messages.sendFile(a.messages.conversationWith(b.me.userId), app.ottermsg.core.data.media.UriPickedFile(ctx.contentResolver, TestFilesProvider.uri("big")), "").second!!
        val id = a.db.messageDao().get(local)!!.messageId
        eventually(what = "B gets it") { b.db.messageDao().byMessageId(id)?.takeIf { !it.outgoing } != null }
        val m = b.db.messageDao().byMessageId(id)!!
        b.offline()
        val api = node.connect().also { it.login(b.me.userId, b.me.accountKey, 0, app.ottermsg.proto.v1.ClientKind.PHONE) }
        b.photos.downloadFile(m.localId)
        var cut = true
        node.blobGetHook = { _, idx, data -> if (idx == 2 && cut) { cut = false; throw RpcException(Status.STATUS_RETRY_LATER, "cut") }; data }
        b.media.drainOnce(api)
        val p = b.db.attachmentDao().parts(m.localId).single()
        assertEquals(2, p.doneChunks)
        // chunk 1 was torn although the file has its length; the row says only chunk 0 is safe
        val part = b.files.part(p.file!!)
        part.writeBytes(part.readBytes().also { it[it.size - 10] = (it[it.size - 10] + 1).toByte() })
        b.db.attachmentDao().update(b.db.attachmentDao().get(p.id)!!.copy(doneChunks = 1, nextAttemptMs = 0))
        b.media.drainOnce(api)
        assertEquals(AttachmentState.DOWNLOADED, b.db.attachmentDao().get(p.id)!!.state)
        FileReaders.open(b.db, b.files, m.localId, 800L shl 10)!!.use { r ->
            val out = ByteArray(bytes.size); var pos = 0
            while (pos < out.size) { val buf = ByteArray(out.size - pos); val n = r.read(pos.toLong(), buf); System.arraycopy(buf, 0, out, pos, n); pos += n }
            assertArrayEquals(bytes, out)
        }
        TestFilesProvider.entries.clear()
    }
}

/** Android 8–9: the public Download directory, with WRITE_EXTERNAL_STORAGE. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class DownloadsSaverLegacyTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun writesToPublicDownloads() {
        val bytes = Random.nextBytes(2500)
        val dir = File(app.cacheDir, "sealed").also { it.mkdirs() }
        val ok = FileSealer(slice = 1024).seal(bytes.inputStream(), { File.createTempFile("part", ".otb", dir) }, { Random.nextBytes(16) },
            { Random.nextBytes(32) }) as FileSealer.Result.Ok
        fun reader() = MultiPartReader(ok.parts.map { MultiPartReader.Src(it.file, it.key, it.blobKey) }, ok.size, 1024)
        val saver = DownloadsSaver(app)
        assertTrue(saver.needsPermission())
        assertFalse(reader().use { saver.save("a.txt", "text/plain", it) })
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        assertFalse(saver.needsPermission())
        assertTrue(reader().use { saver.save("a.txt", "text/plain", it) })
        assertTrue(reader().use { saver.save("a.txt", "text/plain", it) })
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        assertArrayEquals(bytes, File(downloads, "a.txt").readBytes())
        assertArrayEquals(bytes, File(downloads, "a (2).txt").readBytes())
    }
}
