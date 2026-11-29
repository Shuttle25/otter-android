package app.ottermsg.core.data.media

import app.ottermsg.core.data.platform.AndroidAppDirs
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.model.AttachmentState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.max

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoHelpersTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun jpegFile(w: Int, h: Int, name: String = "src.jpg"): File {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 120, 40)) }
        return File(context.cacheDir, name).also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
    }

    @Test fun rotatesScalesAndStripsMetadata() {
        val src = jpegFile(4000, 3000)
        ExifInterface(src).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setLatLong(55.75, 37.62)
            setAttribute(ExifInterface.TAG_MAKE, "Phone")
            saveAttributes()
        }
        val p = AndroidPhotoPrep().prepare(src)
        assertEquals(1920, p.width); assertEquals(2560, p.height)
        val out = File(context.cacheDir, "out.jpg").apply { writeBytes(p.jpeg) }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(out.path, bounds)
        assertEquals(1920, bounds.outWidth); assertEquals(2560, bounds.outHeight)
        val exif = ExifInterface(out)
        assertNull(exif.latLong)
        assertNull(exif.getAttribute(ExifInterface.TAG_MAKE))
        assertEquals(0, exif.rotationDegrees)
        assertTrue("thumbnail ${p.thumb.size} bytes", p.thumb.size <= 4096)
        val t = BitmapFactory.decodeByteArray(p.thumb, 0, p.thumb.size)
        assertEquals(64, max(t.width, t.height))
    }

    @Test fun smallImageIsNotUpscaled() {
        val png = File(context.cacheDir, "small.png").also { f ->
            f.outputStream().use { Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val p = AndroidPhotoPrep().prepare(png)
        assertEquals(100, p.width); assertEquals(50, p.height)
    }

    @Test(expected = PhotoPrep.Unreadable::class) fun garbageIsUnreadable() {
        AndroidPhotoPrep().prepare(File(context.cacheDir, "junk").apply { writeText("not an image") })
    }

    @Test fun loaderDecodesBoundedAndCacheClearKeepsMedia() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, OtterDatabase::class.java).allowMainThreadQueries().build()
        val files = MediaFiles(AndroidAppDirs(context))
        val jpeg = AndroidPhotoPrep().prepare(jpegFile(2000, 1000)).jpeg
        val name = files.newName()
        val key = BlobCipher.newKey(); val blobKey = ByteArray(32) { 3 }
        val sealed = BlobCipher.encrypt(ByteArrayInputStream(jpeg), files.file(name), key, blobKey)
        db.attachmentDao().insert(AttachmentEntity(messageLocalId = 9, blobKey = blobKey, key = key, digest = sealed.sha256,
            size = sealed.size, mime = "image/jpeg", width = 2000, height = 1000, thumb = null, file = name, state = AttachmentState.DOWNLOADED))
        val loader = PhotoLoader(db, files)
        val bmp = loader.load(9, 400)
        assertNotNull(bmp)
        assertTrue("decoded ${bmp!!.width}", max(bmp.width, bmp.height) in 400..800)
        assertNull(loader.load(10, 400))
        File(files.tempDir("pick"), "x.jpg").writeText("tmp")
        assertTrue(files.cacheBytes() > 0)
        files.clearCache()
        assertEquals(0L, files.cacheBytes())
        assertTrue(files.file(name).exists())
        assertTrue(files.mediaBytes() > 0)
        db.close()
    }

    @Test fun sampleForBoundsDecodedSizeAndRefusesHugeSources() {
        assertNull(PhotoLoader.sampleFor(20_000, 20_000, 400))   // 400 MP
        assertNull(PhotoLoader.sampleFor(0, 100, 400))
        assertEquals(4, PhotoLoader.sampleFor(2000, 1000, 400))  // 500 px long edge, as before
        val s = PhotoLoader.sampleFor(9000, 9000, 4096)!!         // 81 MP, viewer size
        assertTrue(9000 / s <= PhotoLoader.MAX_DECODED_EDGE)
    }

    @Test fun hugeHeaderIsCorruptNotDecoded() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, OtterDatabase::class.java).allowMainThreadQueries().build()
        val files = MediaFiles(AndroidAppDirs(context))
        val name = files.newName()
        val key = BlobCipher.newKey(); val blobKey = ByteArray(32) { 4 }
        val sealed = BlobCipher.encrypt(ByteArrayInputStream(pngHeader(20_000, 20_000)), files.file(name), key, blobKey)
        db.attachmentDao().insert(AttachmentEntity(messageLocalId = 11, blobKey = blobKey, key = key, digest = sealed.sha256,
            size = sealed.size, mime = "image/png", width = 1, height = 1, thumb = null, file = name, state = AttachmentState.DOWNLOADED))
        val loader = PhotoLoader(db, files)
        assertNull(loader.load(11, 4096))
        assertTrue(loader.isCorrupt(11))
        assertNull(loader.thumb(pngHeader(20_000, 20_000)))
        db.close()
    }

    /** A PNG with only IHDR (+ IEND): enough for inJustDecodeBounds to report the claimed size. */
    private fun pngHeader(w: Int, h: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, data: ByteArray) {
            out.write(java.nio.ByteBuffer.allocate(4).putInt(data.size).array())
            val td = type.toByteArray() + data
            out.write(td)
            out.write(java.nio.ByteBuffer.allocate(4).putInt(java.util.zip.CRC32().apply { update(td) }.value.toInt()).array())
        }
        chunk("IHDR", java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(2).put(0).put(0).put(0).array())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }
}
