package app.ottermsg.files

import app.ottermsg.core.data.platform.AndroidAppDirs
import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ProviderInfo
import android.net.Uri
import android.provider.OpenableColumns
import android.system.ErrnoException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.media.FileReaders
import app.ottermsg.core.data.media.uri
import app.ottermsg.core.data.media.FileSealer
import app.ottermsg.core.data.media.MediaFiles
import app.ottermsg.core.data.media.MultiPartReader
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.FileShare
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class) // plain Application: OtterApp would open the real (SQLCipher) graph
class FileContentProviderTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(app, OtterDatabase::class.java).allowMainThreadQueries().build()
    private val files = object : MediaFiles(AndroidAppDirs(app)) { override val mediaDir get() = File(app.filesDir, "media-test").also { it.mkdirs() } }
    private val authority = FileReaders.authority(app.packageName)
    private val provider = Robolectric.buildContentProvider(FileContentProvider::class.java).create(ProviderInfo().apply {
        this.authority = this@FileContentProviderTest.authority; grantUriPermissions = true; exported = false
    }).get().apply {
        deps = object : FileContentProvider.Deps { override fun db() = this@FileContentProviderTest.db; override fun files() = this@FileContentProviderTest.files }
    }

    @After fun tearDown() { db.close() }

    /** A downloaded FILE message holding [bytes] sealed with [slice]; returns its local id. */
    private fun stored(name: String, bytes: ByteArray, slice: Long = 99L shl 20): Long = runBlocking {
        val ok = FileSealer(slice).seal(bytes.inputStream(), { files.file(files.newName()) }, { Random.nextBytes(16) },
            { Random.nextBytes(32) }) as FileSealer.Result.Ok
        val share = FileShare.newBuilder().setName(name).setMime("text/html").setSize(bytes.size.toLong()).build()
        val m = db.messageDao().insert(MessageEntity(messageId = Random.nextBytes(16), conversationId = 1, senderId = ByteArray(32),
            outgoing = false, sentMs = 1, receivedMs = 1, body = "", status = MessageStatus.DELIVERED, kind = MessageKind.FILE,
            systemData = share.toByteArray()))
        ok.parts.forEachIndexed { i, p ->
            db.attachmentDao().insert(AttachmentEntity(messageLocalId = m, partIndex = i, blobKey = p.blobKey, key = p.key,
                digest = p.sealed.sha256, size = p.sealed.size, mime = "application/pdf", width = 0, height = 0, thumb = null,
                file = p.file.name, state = AttachmentState.DOWNLOADED))
        }
        m
    }

    private fun uri(path: String) = Uri.parse("content://$authority/$path")

    @Test fun queryGivesSanitizedNameAndSize() {
        val id = stored("отчёт‮.pdf", Random.nextBytes(2500))
        val u = FileReaders.uri(app.packageName, id, "отчёт.pdf")
        app.contentResolver.query(u, null, null, null, null)!!.use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("отчёт.pdf", c.getString(c.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
            assertEquals(2500L, c.getLong(c.getColumnIndexOrThrow(OpenableColumns.SIZE)))
        }
        app.contentResolver.query(u, arrayOf(OpenableColumns.SIZE, "_data"), null, null, null)!!.use { c ->
            assertEquals(listOf(OpenableColumns.SIZE), c.columnNames.toList())
        }
        app.contentResolver.query(uri("999/x.pdf"), null, null, null, null)!!.use { assertEquals(0, it.count) }
    }

    @Test fun typeComesFromTheName() {
        assertEquals("application/pdf", app.contentResolver.getType(uri("5/a.pdf")))
        assertEquals("application/octet-stream", app.contentResolver.getType(uri("5/a.unknownext")))
        assertNull(app.contentResolver.getType(uri("x/a.pdf")))
    }

    @Test fun onlyReadAndOnlyValidIds() {
        val id = stored("a.pdf", Random.nextBytes(100))
        for (mode in listOf("w", "rw", "wt", "wa", "rwt")) {
            try { provider.openFile(uri("$id/a.pdf"), mode); fail(mode) } catch (_: FileNotFoundException) {}
        }
        for (bad in listOf("abc/a.pdf", "$id", "0/a.pdf", "-1/a.pdf", "$id/a.pdf/x", "+$id/a.pdf", "${Long.MAX_VALUE}0/a.pdf")) {
            assertNull(bad, FileContentProvider.localId(uri(bad)))
            try { provider.openFile(uri(bad), "r"); fail(bad) } catch (_: FileNotFoundException) {}
        }
        // not downloaded: nothing to read
        runBlocking { db.attachmentDao().parts(id).forEach { db.attachmentDao().update(it.copy(state = AttachmentState.REMOTE)) } }
        try { provider.openFile(uri("$id/a.pdf"), "r"); fail("remote") } catch (_: FileNotFoundException) {}
    }

    @Test fun proxyReadsEqualTheOriginal() {
        val bytes = Random.nextBytes(5000)
        val id = stored("a.bin", bytes, slice = 1024)
        val reader = runBlocking { FileReaders.open(db, files, id, slice = 1024) }!!
        val cb = PlainCallback(reader)
        assertEquals(5000L, cb.onGetSize())
        for ((off, len) in listOf(0L to 5000, 1000L to 100, 1023L to 2, 4990L to 64, 2048L to 1024)) {
            val buf = ByteArray(len)
            val n = cb.onRead(off, len, buf)
            assertEquals(minOf(len.toLong(), 5000 - off).toInt(), n)
            assertArrayEquals(bytes.copyOfRange(off.toInt(), off.toInt() + n), buf.copyOf(n))
        }
        assertEquals("end of file", 0, cb.onRead(5000, 10, ByteArray(10)))
        cb.onRelease()
        try { cb.onRead(0, 10, ByteArray(10)); fail("closed") } catch (_: ErrnoException) {}
    }

    @Test fun damagedCiphertextReadsAsEio() {
        val id = stored("a.bin", Random.nextBytes(3000))
        val part = runBlocking { db.attachmentDao().parts(id) }.single()
        files.file(part.file!!).let { f -> val b = f.readBytes(); b[b.size / 2] = (b[b.size / 2] + 1).toByte(); f.writeBytes(b) }
        val cb = PlainCallback(runBlocking { FileReaders.open(db, files, id) }!!)
        try { cb.onRead(0, 3000, ByteArray(3000)); fail("damaged") } catch (_: ErrnoException) {}
    }

    @Test fun declaredNotExportedWithGrants() {
        val info = app.packageManager.resolveContentProvider(authority, 0)!!
        assertEquals(FileContentProvider::class.java.name, info.name)
        assertFalse(info.exported)
        assertTrue(info.grantUriPermissions)
        assertTrue(info.readPermission == null && info.writePermission == null)
    }

    @Test fun lockRevokesEveryGrant() {
        val revoked = mutableListOf<Pair<Uri, Int>>()
        val ctx = object : ContextWrapper(app) {
            override fun revokeUriPermission(uri: Uri, modeFlags: Int) { revoked += uri to modeFlags }
        }
        FileContentProvider.revokeAll(ctx)
        assertEquals(listOf(Uri.parse("content://$authority") to Intent.FLAG_GRANT_READ_URI_PERMISSION), revoked)
    }
}
