package app.ottermsg.core.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.media.BlobMetaBuilder
import app.ottermsg.core.data.media.AndroidExifStripper
import app.ottermsg.core.data.media.FileLimits
import app.ottermsg.core.data.media.FileReaders
import app.ottermsg.core.data.media.NRect
import app.ottermsg.core.data.media.PhotoEdit
import app.ottermsg.core.data.media.SendFileResult
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.FileShare
import app.ottermsg.proto.v1.Record
import app.ottermsg.proto.v1.RecordBody
import app.ottermsg.proto.v1.Status
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/** A picker-like provider: name and declared size from [OpenableColumns], bytes from a file (none: unreadable). */
class TestFilesProvider : ContentProvider() {
    class Entry(val name: String, val size: Long, val file: File?)
    companion object {
        const val AUTHORITY = "app.ottermsg.test.files"
        val entries = ConcurrentHashMap<String, Entry>()
        fun uri(key: String): Uri = Uri.parse("content://$AUTHORITY/$key")
    }
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val e = entries[uri.lastPathSegment] ?: return null
        return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf(e.name, e.size)) }
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val f = entries[uri.lastPathSegment]?.file ?: throw FileNotFoundException("gone")
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileFlowTest {
    private val clock = TestClock()
    private val node = FakeNode(clock::now)
    private val graphs = mutableListOf<TestGraph>()
    private fun graph() = TestGraph(node, clock, fileSlice = 1024).also { graphs += it }
    private val a = graph()
    private val b = graph()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() { Robolectric.setupContentProvider(TestFilesProvider::class.java, TestFilesProvider.AUTHORITY) }
    @After fun tearDown() { graphs.forEach { it.close() }; TestFilesProvider.entries.clear() }

    private suspend fun family() {
        a.register(node.bootstrapLink(), "Анна", "anna").getOrThrow()
        a.online()
        b.register(a.invites.create().link, "Борис", "boris").getOrThrow()
        b.settings.setPhotoAutoDownload(Settings.AUTO_ANY)
        b.online()
        eventually(what = "A sees B") { a.db.contactDao().get(b.me.userId) != null }
    }

    /** A picked file of [bytes] random bytes named [name]; [declared] overrides the reported size. */
    private fun picked(name: String, bytes: Int, declared: Long = bytes.toLong(), readable: Boolean = true): app.ottermsg.core.data.media.PickedFile {
        val key = "f${Random.nextInt(1_000_000)}"
        val f = File(ctx.cacheDir, key).also { it.writeBytes(Random.nextBytes(bytes)) }
        TestFilesProvider.entries[key] = TestFilesProvider.Entry(name, declared, f.takeIf { readable })
        return app.ottermsg.core.data.media.UriPickedFile(ctx.contentResolver, TestFilesProvider.uri(key))
    }

    private suspend fun TestGraph.lastIncoming() =
        db.messageDao().observe(messages.conversationWith(a.me.userId)).first().lastOrNull { !it.outgoing }

    private fun recordBody(meta: ByteArray) = RecordBody.parseFrom(Record.parseFrom(meta).body)

    private val fallback = "📎 Файл: a.pdf (2,9 КБ) — обновите Otter, чтобы открыть"

    @Test fun threePartsUploadBeforeTheEnvelope() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val (r, local) = a.messages.sendFile(cid, picked("a.pdf", 3000), "")
        assertEquals(SendFileResult.Ok, r)
        val m = a.db.messageDao().get(local!!)!!
        assertEquals(MessageKind.FILE, m.kind); assertEquals(MessageStatus.PENDING, m.status); assertEquals("", m.body)
        val stored = FileShare.parseFrom(m.systemData)
        assertEquals("a.pdf", stored.name); assertEquals(3000L, stored.size); assertEquals(0, stored.partsCount)
        val parts = a.db.attachmentDao().parts(local)
        assertEquals(listOf(0, 1, 2), parts.map { it.partIndex })
        assertTrue(parts.all { it.state == AttachmentState.UPLOADING && a.files.file(it.file!!).exists() })
        parts.forEach { p -> recordBody(p.metaRecord!!).let { assertEquals(FileLimits.PART_TTL_MS, it.expiresMs - it.createdMs) } }
        val row = a.db.outboxDao().forMessage(local).single()
        assertTrue("held", row.held)
        val data = Content.parseFrom(row.contentBytes).data
        assertEquals(3, data.file.partsCount)
        assertEquals(fallback, data.text)
        assertEquals(parts.map { it.blobKey.toList() }, data.file.partsList.map { it.blobKey.toByteArray().toList() })

        // the third part keeps failing for a while: the envelope must wait for it
        val third = parts[2].blobKey
        node.failBlobFor = { k -> if (k.contentEquals(third)) Status.STATUS_RETRY_LATER else null }
        a.online()
        eventually(what = "two parts up, third retrying") {
            val ps = a.db.attachmentDao().parts(local)
            ps[0].state == AttachmentState.UPLOADED && ps[1].state == AttachmentState.UPLOADED && ps[2].attempts > 0
        }
        assertTrue("still held", a.db.outboxDao().forMessage(local).single().held)
        assertTrue("no envelope", node.mailbox(b.me.userId).isEmpty())
        assertNull(b.lastIncoming())

        node.failBlobFor = null
        clock.advance(600_000)
        a.media.drainOnce(a.session!!)
        assertTrue(a.db.attachmentDao().parts(local).all { it.state == AttachmentState.UPLOADED })
        eventually(what = "B gets the envelope") { b.lastIncoming() != null }
        b.lastIncoming()!!.let { assertEquals(MessageKind.FILE, it.kind); assertEquals("", it.body) } // the fallback text is for apps < 0.15
    }

    /** D149: every file of a chat from one parts query; a chunk's progress shows up in that same flow. */
    @Test fun filesOfAChatComeFromOneFlow() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val one = a.messages.sendFile(cid, picked("a.pdf", 3000), "Договор").second!!
        val two = a.messages.sendFile(cid, picked("b.zip", 1500), "").second!!
        a.messages.sendText(cid, "просто текст")
        val all = a.photos.observeFiles(cid).first()
        assertEquals(setOf(one, two), all.keys)
        assertEquals("a.pdf", all[one]!!.name); assertEquals("Договор", all[one]!!.caption)
        assertEquals(all[one], a.photos.observeFile(one).first())
        assertEquals(all[two], a.photos.observeFile(two).first())
        val part = a.db.attachmentDao().parts(two).first()
        a.db.attachmentDao().progress(part.id, 1)
        eventually(what = "progress in the chat flow") { a.photos.observeFiles(cid).first()[two]!!.progress > 0f }
        assertTrue(a.photos.observeFiles(cid + 1000).first().isEmpty())
    }

    /** D147: BLOB_META hashes come from the seal (off the caller's thread); the parts aren't read a second time. */
    @Test fun partHashesComeFromTheSealNotASecondRead() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val sealedOn = mutableListOf<String>()
        val sealedHashes = mutableListOf<List<List<Byte>>>()
        val spy = object : app.ottermsg.core.data.media.FileSealer(slice = 1024) {
            override fun seal(input: java.io.InputStream, newFile: () -> File, newId: () -> ByteArray,
                              blobKeyOf: (ByteArray) -> ByteArray): Result = super.seal(input, newFile, newId, blobKeyOf).also { r ->
                sealedOn += Thread.currentThread().name
                // a second read of a part would now hash zeros
                (r as Result.Ok).parts.forEach { p ->
                    sealedHashes += p.sealed.chunkSha256.map { it.toList() }
                    p.file.writeBytes(ByteArray(p.file.length().toInt()))
                }
            }
        }
        val repo = app.ottermsg.core.data.messaging.MessageRepository(a.db, a.accounts, a.outbox, clock, a.files,
            app.ottermsg.core.data.media.AndroidPhotoPrep(), a.media, sealer = spy, stripper = app.ottermsg.core.data.media.AndroidExifStripper, mimes = app.ottermsg.core.data.media.AndroidMimeTypes)
        val caller = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "caller") }
        val (r, local) = try {
            kotlinx.coroutines.withContext(caller.asCoroutineDispatcher()) {
                repo.sendStream(cid, ByteArray(3000) { 7 }.inputStream(), "a.pdf", "", null, 0, 0, false)
            }
        } finally { caller.shutdown() }
        assertEquals(SendFileResult.Ok, r)
        assertEquals(1, sealedOn.size)
        assertFalse("sealed on the caller's thread", sealedOn.single() == "caller")
        val metas = a.db.attachmentDao().parts(local!!).map {
            app.ottermsg.proto.v1.BlobMeta.parseFrom(recordBody(it.metaRecord!!).payload).chunkSha256List.map { h -> h.toByteArray().toList() }
        }
        assertEquals(sealedHashes, metas)
    }

    @Test fun captionFollowsTheFallbackLine() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val (_, local) = a.messages.sendFile(cid, picked("a.pdf", 3000), "  Договор ")
        assertEquals("Договор", a.db.messageDao().get(local!!)!!.body)
        val data = Content.parseFrom(a.db.outboxDao().forMessage(local).single().contentBytes).data
        assertEquals("$fallback\nДоговор", data.text)
        assertEquals("Договор", data.file.caption)
    }

    @Test fun photosKeepThirtyDays() = runBlocking {
        family()
        a.offline()
        val bmp = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 140, 120)) }
        val src = File(ctx.cacheDir, "pick-${Random.nextInt()}.jpg").also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        val local = a.messages.sendPhoto(a.messages.conversationWith(b.me.userId), src, "")!!
        val body = recordBody(a.db.attachmentDao().forMessage(local)!!.metaRecord!!)
        assertEquals(BlobMetaBuilder.TTL_MS, body.expiresMs - body.createdMs)
    }

    @Test fun originalPhotoGoesAsAFile() = runBlocking {
        family()
        a.offline()
        val bmp = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 140, 120)) }
        val src = File(ctx.cacheDir, "IMG_1.jpg").also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        val (r, local) = a.messages.sendOriginalPhoto(a.messages.conversationWith(b.me.userId), src, "")
        assertEquals(SendFileResult.Ok, r)
        val share = FileShare.parseFrom(a.db.messageDao().get(local!!)!!.systemData)
        assertTrue(share.originalPhoto); assertOriginalName("jpg", share.name); assertEquals(src.length(), share.size)
        assertEquals(80, share.width); assertEquals(60, share.height); assertTrue(share.thumbnail.size() > 0)
    }

    private fun gpsJpeg(dir: File, name: String): File {
        val bmp = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 140, 120)) }
        return File(dir, name).also { f ->
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            ExifInterface(f).apply { setLatLong(55.75, 37.62); setAttribute(ExifInterface.TAG_MAKE, "Otterphone"); saveAttributes() }
        }
    }

    /** The plaintext of a stored FILE message, read back through its parts. */
    private suspend fun sentBytes(local: Long): ByteArray =
        FileReaders.open(a.db, a.files, local, slice = 1024)!!.use { r -> ByteArray(r.size.toInt()).also { r.read(0, it) } }

    @Test fun originalPhotoLosesLocationInOwnCopy() = runBlocking {
        family()
        a.offline()
        val src = gpsJpeg(File(ctx.cacheDir, "pick").apply { mkdirs() }, "IMG_2.jpg")
        val (r, local) = a.messages.sendOriginalPhoto(a.messages.conversationWith(b.me.userId), src, "")
        assertEquals(SendFileResult.Ok, r)
        ExifInterface(src).let { assertNull(it.latLong); assertNull(it.getAttribute(ExifInterface.TAG_MAKE)) }
        val share = FileShare.parseFrom(a.db.messageDao().get(local!!)!!.systemData)
        assertTrue(share.originalPhoto); assertEquals(src.length(), share.size)
        assertEquals(80, share.width); assertEquals(60, share.height); assertTrue(share.thumbnail.size() > 0)
        assertArrayEquals(src.readBytes(), sentBytes(local))
    }

    @Test fun originalPhotoOutsideAppStorageIsCopiedNotChanged() = runBlocking {
        family()
        a.offline()
        val outside = java.nio.file.Files.createTempDirectory("gallery").toFile()
        try {
            val src = gpsJpeg(outside, "IMG_3.jpg")
            val before = src.readBytes()
            val (r, local) = a.messages.sendOriginalPhoto(a.messages.conversationWith(b.me.userId), src, "")
            assertEquals(SendFileResult.Ok, r)
            assertArrayEquals("the user's file is untouched", before, src.readBytes())
            val sent = File(ctx.cacheDir, "sent.jpg").apply { writeBytes(sentBytes(local!!)) }
            ExifInterface(sent).let { assertNull(it.latLong); assertNull(it.getAttribute(ExifInterface.TAG_MAKE)) }
            assertOriginalName("jpg", FileShare.parseFrom(a.db.messageDao().get(local!!)!!.systemData).name)
            assertTrue("temp copy deleted", a.files.tempDir("strip").listFiles().isNullOrEmpty())
        } finally { outside.deleteRecursively() }
    }

    @Test fun originalPhotoInAFormatThatCantBeCleanedAsks() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val src = File(ctx.cacheDir, "IMG_4.jpg").apply { writeBytes(ExifStripperTest.bmp()) } // the header says BMP
        val before = a.db.messageDao().observe(cid).first().size
        assertEquals(SendFileResult.NeedsChoice to null, a.messages.sendOriginalPhoto(cid, src, ""))
        assertEquals("nothing queued", before, a.db.messageDao().observe(cid).first().size)
        val (r, local) = a.messages.sendOriginalPhoto(cid, src, "", asIs = true)
        assertEquals(SendFileResult.Ok, r)
        FileShare.parseFrom(a.db.messageDao().get(local!!)!!.systemData).let { assertTrue(it.originalPhoto); assertOriginalName("bmp", it.name) }
        assertArrayEquals(ExifStripperTest.bmp(), sentBytes(local))
    }

    /** D159: an edited original is rendered (q95, ≤ 4096 px, no metadata) and sent as-is — never NeedsChoice. */
    @Test fun editedOriginalPhotoIsRenderedWithoutQuestion() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val src = gpsJpeg(ctx.cacheDir, "edit-src.jpg")
        val edit = PhotoEdit(rotation = 1, crop = NRect(0f, 0f, 1f, 0.5f))       // 80×60 → turned 60×80 → top half 60×40
        val (r, local) = a.messages.sendOriginalPhoto(cid, src, "", edit = edit)
        assertEquals(SendFileResult.Ok, r)
        val share = FileShare.parseFrom(a.db.messageDao().get(local!!)!!.systemData)
        assertTrue(share.originalPhoto); assertOriginalName("jpg", share.name)
        assertEquals(60, share.width); assertEquals(40, share.height); assertTrue(share.thumbnail.size() > 0)
        val sent = File(ctx.cacheDir, "sent-edit.jpg").apply { writeBytes(sentBytes(local)) }
        ExifInterface(sent).let { assertNull(it.latLong); assertNull(it.getAttribute(ExifInterface.TAG_MAKE)) }
        assertTrue("rendered temp deleted", a.files.tempDir("edit").listFiles().isNullOrEmpty())
        // a format that can't be cleaned asks without an edit, but not with one
        val bmp = File(ctx.cacheDir, "IMG_6.jpg").apply {
            Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
                .let { b -> outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        assertEquals(SendFileResult.Ok, a.messages.sendOriginalPhoto(cid, bmp, "", edit = PhotoEdit(flipH = true)).first)
    }

    @Test fun editedCompressedPhotoHasTheEditedSize() = runBlocking {
        family()
        a.offline()
        val src = gpsJpeg(ctx.cacheDir, "edit-c.jpg")
        val local = a.messages.sendPhoto(a.messages.conversationWith(b.me.userId), src, "", PhotoEdit(rotation = 1))!!
        val att = a.db.attachmentDao().forMessage(local)!!
        assertEquals(60, att.width); assertEquals(80, att.height)
    }

    /** Gallery copies are named "<uuid>.img": originals get IMG_<local date>_<time>.<type from the header>. */
    private fun assertOriginalName(ext: String, name: String) {
        val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date(clock.now()))
        assertTrue(name, Regex("IMG_${day}_\\d{6}\\.$ext").matches(name))
    }

    @Test fun originalPhotoNameComesFromTheClockAndHeader() = runBlocking {
        family()
        a.offline()
        val bmp = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(30, 140, 120)) }
        val src = File(ctx.cacheDir, "3f2a-uuid.img").also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val local = a.messages.sendOriginalPhoto(a.messages.conversationWith(b.me.userId), src, "").second!!
        assertOriginalName("png", FileShare.parseFrom(a.db.messageDao().get(local)!!.systemData).name)
    }

    @Test fun originalPhotoChecksSizeAndFreeSpace() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val huge = File(ctx.cacheDir, "huge.jpg")
        java.io.RandomAccessFile(huge, "rw").use { it.setLength(FileLimits.MAX_FILE + 1) } // sparse
        try { assertEquals(SendFileResult.TooLarge to null, a.messages.sendOriginalPhoto(cid, huge, "")) } finally { huge.delete() }

        val own = gpsJpeg(ctx.cacheDir, "own.jpg")
        a.freeBytes = 2 * own.length() + FileLimits.FREE_SPACE_MARGIN - 1
        assertEquals(SendFileResult.NoSpace to null, a.messages.sendOriginalPhoto(cid, own, ""))
        a.freeBytes = 2 * own.length() + FileLimits.FREE_SPACE_MARGIN
        assertEquals(SendFileResult.Ok, a.messages.sendOriginalPhoto(cid, own, "").first)

        val outside = java.nio.file.Files.createTempDirectory("gallery").toFile()
        try {
            val src = gpsJpeg(outside, "IMG_5.jpg")
            a.freeBytes = 3 * src.length() + FileLimits.FREE_SPACE_MARGIN - 1
            assertEquals(SendFileResult.NoSpace to null, a.messages.sendOriginalPhoto(cid, src, ""))
            a.freeBytes = 3 * src.length() + FileLimits.FREE_SPACE_MARGIN
            assertEquals(SendFileResult.Ok, a.messages.sendOriginalPhoto(cid, src, "").first)
        } finally { outside.deleteRecursively(); a.freeBytes = Long.MAX_VALUE }
    }

    @Test fun originalPhotoThatCantBeParsedAsks() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val whole = gpsJpeg(ctx.cacheDir, "cut.jpg").readBytes()
        val src = File(ctx.cacheDir, "cut.jpg").apply { writeBytes(whole.copyOfRange(0, whole.size - 2)) } // no end of image
        assertEquals("image/jpeg", AndroidExifStripper.mimeOf(src))
        assertEquals(SendFileResult.NeedsChoice to null, a.messages.sendOriginalPhoto(cid, src, ""))
        assertArrayEquals(whole.copyOfRange(0, whole.size - 2), src.readBytes())
    }

    @Test fun quotaOnPartTwoFailsEveryPartAndRetryResendsAll() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val local = a.messages.sendFile(cid, picked("a.pdf", 3000), "").second!!
        val second = a.db.attachmentDao().parts(local)[1].blobKey
        val first = Content.parseFrom(a.db.outboxDao().forMessage(local).single().contentBytes).data
        node.failBlobFor = { k -> if (k.contentEquals(second)) Status.STATUS_QUOTA else null }
        a.online()
        eventually(what = "FAILED") { a.db.messageDao().get(local)!!.status == MessageStatus.FAILED }
        val failed = a.db.attachmentDao().parts(local)
        assertTrue(failed.map { it.state }.toString(), failed.all { it.state == AttachmentState.UPLOAD_QUOTA })
        assertTrue("quota reason shown", a.photos.observeFile(local).first()!!.quota)
        assertTrue("outbox row gone", a.db.outboxDao().forMessage(local).isEmpty())

        node.failBlobFor = null
        a.offline() // look at the re-created row before it can go out
        assertTrue(a.messages.retry(local))
        val again = a.db.attachmentDao().parts(local)
        val resent = Content.parseFrom(a.db.outboxDao().forMessage(local).single().contentBytes).data
        assertEquals("same message_id", first.messageId, resent.messageId)
        assertEquals(first.file.partsList.map { it.blobKey }, resent.file.partsList.map { it.blobKey })
        assertEquals(first.text, resent.text)
        failed.zip(again).forEach { (o, n) ->
            assertArrayEquals("same record id", recordBody(o.metaRecord!!).id.toByteArray(), recordBody(n.metaRecord!!).id.toByteArray())
            assertEquals(FileLimits.PART_TTL_MS, recordBody(n.metaRecord!!).let { it.expiresMs - it.createdMs })
        }
        assertTrue("held again", a.db.outboxDao().forMessage(local).single().held)
        a.online()
        eventually(what = "every part up") { a.db.attachmentDao().parts(local).all { it.state == AttachmentState.UPLOADED } }
        eventually(what = "B gets it after retry") { b.lastIncoming() != null }
        b.lastIncoming()!!.let { assertEquals(MessageKind.FILE, it.kind); assertEquals("", it.body) } // the fallback text is for apps < 0.15
    }

    @Test fun retryOfACancelledSendWaitsForItsParts() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val local = a.messages.sendFile(cid, picked("a.pdf", 3000), "").second!!
        a.outbox.cancelAll() // e.g. sign-out: the message is FAILED while its parts are still UPLOADING
        assertEquals(MessageStatus.FAILED, a.db.messageDao().get(local)!!.status)
        assertTrue(a.db.attachmentDao().parts(local).all { it.state == AttachmentState.UPLOADING })
        assertTrue(a.messages.retry(local))
        assertTrue("held until the parts are up", a.db.outboxDao().forMessage(local).single().held)
        val third = a.db.attachmentDao().parts(local)[2].blobKey
        node.failBlobFor = { k -> if (k.contentEquals(third)) Status.STATUS_RETRY_LATER else null }
        a.online()
        eventually(what = "two parts up") { a.db.attachmentDao().parts(local).count { it.state == AttachmentState.UPLOADED } == 2 }
        assertTrue("still held", a.db.outboxDao().forMessage(local).single().held)
        assertNull(b.lastIncoming())
        node.failBlobFor = null
        clock.advance(600_000)
        a.media.drainOnce(a.session!!)
        eventually(what = "B gets it") { b.lastIncoming()?.kind == MessageKind.FILE }
    }

    @Test fun deletingDuringUploadSendsNothing() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val local = a.messages.sendFile(cid, picked("a.pdf", 3000), "").second!!
        val parts = a.db.attachmentDao().parts(local)
        node.failBlobFor = { k -> if (k.contentEquals(parts[2].blobKey)) Status.STATUS_RETRY_LATER else null }
        a.online()
        eventually(what = "two parts up") { a.db.attachmentDao().parts(local).count { it.state == AttachmentState.UPLOADED } == 2 }
        a.messages.deleteLocal(local)
        assertTrue("no outbox row", a.db.outboxDao().forMessage(local).isEmpty())
        parts.forEach { assertFalse(a.files.file(it.file!!).exists()) }
        node.failBlobFor = null
        clock.advance(600_000)
        a.media.drainOnce(a.session!!)
        a.outbox.kick()
        kotlinx.coroutines.delay(500)
        assertTrue("no envelope", node.mailbox(b.me.userId).isEmpty())
        assertNull(b.lastIncoming())
    }

    /** Reads [bytes] bytes, calling [onRead] once [at] bytes were read (or at the end when [at] is past it). */
    private class HookedStream(private val bytes: Int, private val at: Int, private val onRead: () -> Unit) : java.io.InputStream() {
        private var pos = 0
        private var fired = false
        override fun read(): Int {
            if (!fired && pos >= minOf(at, bytes)) { fired = true; onRead() }
            return if (pos >= bytes) -1 else { pos++; 7 }
        }
    }

    private suspend fun cancelledSend(at: Int) {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            var self: kotlinx.coroutines.Job? = null
            self = coroutineContext[kotlinx.coroutines.Job]
            a.messages.sendStream(cid, HookedStream(3000, at) { self!!.cancel() }, "a.pdf", "", null, 0, 0, false)
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue("no part files left", a.files.mediaDir.listFiles().orEmpty().isEmpty())
        assertTrue("no message", a.db.messageDao().observe(cid).first().isEmpty())
    }

    @Test fun cancelWhileSealingLeavesNothing() = runBlocking { cancelledSend(at = 1500) }
    @Test fun cancelAfterSealingLeavesNothing() = runBlocking { cancelledSend(at = 3000) }

    @Test fun ioErrorWithoutSpaceIsNoSpace() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val failing = object : java.io.InputStream() {
            var n = 0
            override fun read(): Int = if (n++ < 1500) 1 else throw java.io.IOException("ENOSPC")
        }
        a.freeBytes = 0
        assertEquals(SendFileResult.NoSpace to null, a.messages.sendStream(cid, failing, "a.pdf", "", null, 0, 0, false))
        // unknown size (-1): the early check is skipped, the send itself works when the disk has room
        assertEquals(SendFileResult.Ok, a.messages.sendFile(cid, picked("a.pdf", 3000, declared = -1), "").first)
        a.freeBytes = Long.MAX_VALUE
        failing.n = 0
        assertEquals(SendFileResult.Unreadable to null, a.messages.sendStream(cid, failing, "a.pdf", "", null, 0, 0, false))
    }

    @Test fun deletingRemovesEveryPartFile() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        val local = a.messages.sendFile(cid, picked("a.pdf", 3000), "").second!!
        val names = a.db.attachmentDao().parts(local).map { it.file!! }
        assertEquals(3, names.size)
        a.messages.deleteLocal(local)
        names.forEach { assertFalse(it, a.files.file(it).exists()) }
        assertTrue(a.db.attachmentDao().parts(local).isEmpty())
        assertTrue(a.db.outboxDao().forMessage(local).isEmpty())
        assertNull(a.db.messageDao().get(local))
    }

    @Test fun refusedFiles() = runBlocking {
        family()
        a.offline()
        val cid = a.messages.conversationWith(b.me.userId)
        a.freeBytes = 0
        assertEquals(SendFileResult.NoSpace to null, a.messages.sendFile(cid, picked("a.pdf", 3000), ""))
        a.freeBytes = Long.MAX_VALUE
        assertEquals(SendFileResult.TooLarge to null, a.messages.sendFile(cid, picked("big.iso", 10, declared = (1L shl 30) + 1), ""))
        assertEquals(SendFileResult.Empty to null, a.messages.sendFile(cid, picked("empty.txt", 0), ""))
        assertEquals(SendFileResult.Unreadable to null, a.messages.sendFile(cid, picked("gone.pdf", 3000, readable = false), ""))
        assertTrue("nothing queued", a.db.messageDao().observe(cid).first().isEmpty())
        assertTrue("no part files left", a.files.mediaDir.listFiles().orEmpty().isEmpty())
    }
}
