package app.ottermsg.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.media.ExifStripper
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** Fixtures are built here from 16×16 bitmaps (never a real photo). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExifStripperTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private val identity = listOf(
        ExifInterface.TAG_MAKE to "Otterphone", ExifInterface.TAG_MODEL to "X1", ExifInterface.TAG_BODY_SERIAL_NUMBER to "SN123",
        ExifInterface.TAG_CAMERA_OWNER_NAME to "Anna", ExifInterface.TAG_ARTIST to "Anna", ExifInterface.TAG_USER_COMMENT to "home",
    )
    private val gone = identity.map { it.first } + listOf(
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_MAKER_NOTE, ExifInterface.TAG_XMP,
    )
    private val xmp = """<x:xmpmeta xmlns:x="adobe:ns:meta/"><exif:GPSLatitude>55,45N</exif:GPSLatitude></x:xmpmeta>"""

    private fun bitmap() = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
        for (x in 0 until 16) for (y in 0 until 16) setPixel(x, y, android.graphics.Color.rgb(x * 16, y * 16, (x + y) * 8))
    }

    private fun pixels(f: File): IntArray {
        val b = BitmapFactory.decodeFile(f.path)
        assertNotNull("decodes", b)
        return IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    }

    private fun tagAndLocate(f: File) {
        ExifInterface(f).apply {
            setLatLong(55.75, 37.62)
            identity.forEach { (t, v) -> setAttribute(t, v) }
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:11:28 10:00:00")
            saveAttributes()
        }
        ExifInterface(f).let { e -> assertNotNull("fixture has GPS", e.latLong); assertEquals("Otterphone", e.getAttribute(ExifInterface.TAG_MAKE)) }
    }

    private fun assertClean(f: File) {
        val e = ExifInterface(f)
        assertNull(e.latLong)
        gone.forEach { assertNull(it, e.getAttribute(it)) }
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, e.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        assertEquals("2026:11:28 10:00:00", e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertFalse("thumbnail", e.hasThumbnail())
        val text = String(f.readBytes(), Charsets.ISO_8859_1)
        listOf("xmpmeta", "ns.adobe.com/xap", "Otterphone", "SN123", "Anna").forEach { assertFalse(it, text.contains(it)) }
    }

    // ---- JPEG: an EXIF APP1 with a thumbnail (IFD1) and a separate XMP APP1 ----

    private fun jpeg(): File {
        val raw = ByteArrayOutputStream().also { bitmap().compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        val thumb = ByteArrayOutputStream().also {
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it)
        }.toByteArray()
        // TIFF (big endian): IFD0 { Make "Cam" } → IFD1 { JPEGInterchangeFormat, JPEGInterchangeFormatLength } → thumbnail
        val tiff = ByteBuffer.allocate(8 + 18 + 30 + thumb.size).order(ByteOrder.BIG_ENDIAN).apply {
            put(byteArrayOf('M'.code.toByte(), 'M'.code.toByte(), 0, 42)); putInt(8)
            putShort(1); putShort(0x010F); putShort(2); putInt(4); put("Cam\u0000".toByteArray()); putInt(26)
            putShort(2)
            putShort(0x0201); putShort(4); putInt(1); putInt(56)
            putShort(0x0202); putShort(4); putInt(1); putInt(thumb.size)
            putInt(0)
            put(thumb)
        }.array()
        val exif = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff
        val xmpBody = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.ISO_8859_1) + xmp.toByteArray()
        fun app1(body: ByteArray) = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte()) + body
        val bytes = raw.copyOfRange(0, 2) + app1(exif) + app1(xmpBody) + raw.copyOfRange(2, raw.size)
        return File(ctx.cacheDir, "gps.jpg").apply { writeBytes(bytes) }
    }

    @Test fun jpegLosesLocationCameraXmpAndThumbnail() {
        val f = jpeg()
        assertTrue("fixture has a thumbnail", ExifInterface(f).hasThumbnail())
        tagAndLocate(f)
        assertTrue("fixture has XMP", String(f.readBytes(), Charsets.ISO_8859_1).contains("xmpmeta"))
        val before = pixels(f)
        assertEquals("image/jpeg", ExifStripper.mimeOf(f))
        assertEquals(ExifStripper.Result.Stripped, ExifStripper.strip(f, "image/jpeg"))
        assertClean(f)
        assertArrayEquals(before, pixels(f))
    }

    // ---- PNG: eXIf written by ExifInterface plus an iTXt XMP chunk ----

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val td = type.toByteArray(Charsets.ISO_8859_1) + data
        val crc = CRC32().apply { update(td) }.value.toInt()
        return ByteBuffer.allocate(4).putInt(data.size).array() + td + ByteBuffer.allocate(4).putInt(crc).array()
    }

    private fun png(): File {
        val raw = ByteArrayOutputStream().also { bitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val f = File(ctx.cacheDir, "gps.png").apply { writeBytes(raw) }
        tagAndLocate(f)
        val b = f.readBytes()
        val iend = b.size - 12
        val itxt = pngChunk("iTXt", "XML:com.adobe.xmp".toByteArray() + byteArrayOf(0, 0, 0, 0, 0) + xmp.toByteArray())
        f.writeBytes(b.copyOfRange(0, iend) + itxt + b.copyOfRange(iend, b.size))
        return f
    }

    @Test fun pngLosesLocationCameraAndXmp() {
        val f = png()
        assertTrue(String(f.readBytes(), Charsets.ISO_8859_1).contains("xmpmeta"))
        val before = pixels(f)
        assertEquals("image/png", ExifStripper.mimeOf(f))
        assertEquals(ExifStripper.Result.Stripped, ExifStripper.strip(f, "image/png"))
        assertClean(f)
        assertArrayEquals(before, pixels(f))
    }

    // ---- WebP: EXIF chunk written by ExifInterface plus an "XMP " chunk (VP8X flag set) ----

    private fun webp(): File {
        @Suppress("DEPRECATION")
        val raw = ByteArrayOutputStream().also { bitmap().compress(Bitmap.CompressFormat.WEBP, 100, it) }.toByteArray()
        val f = File(ctx.cacheDir, "gps.webp").apply { writeBytes(raw) }
        tagAndLocate(f)
        val b = f.readBytes()
        assertEquals("VP8X", String(b, 12, 4, Charsets.ISO_8859_1))
        val x = xmp.toByteArray().let { if (it.size % 2 == 1) it + byteArrayOf(0x20) else it }
        val chunk = "XMP ".toByteArray(Charsets.ISO_8859_1) + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(x.size).array() + x
        val out = b + chunk
        ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).putInt(4, out.size - 8)
        out[20] = (out[20].toInt() or 0x04).toByte()
        f.writeBytes(out)
        return f
    }

    @Test fun webpLosesLocationCameraAndXmp() {
        val f = webp()
        assertTrue(String(f.readBytes(), Charsets.ISO_8859_1).contains("xmpmeta"))
        val before = pixels(f)
        assertEquals("image/webp", ExifStripper.mimeOf(f))
        assertEquals(ExifStripper.Result.Stripped, ExifStripper.strip(f, "image/webp"))
        assertClean(f)
        assertArrayEquals(before, pixels(f))
    }

    // ---- anything else: the UI asks ----

    @Test fun otherFormatsAreUnsupportedAndUntouched() {
        val f = File(ctx.cacheDir, "photo.heic").apply { writeBytes(bmp()) }
        val bytes = f.readBytes()
        assertEquals("image/bmp", ExifStripper.mimeOf(f)) // the header decides, not the name
        assertEquals(ExifStripper.Result.Unsupported, ExifStripper.strip(f, "image/bmp"))
        assertEquals(ExifStripper.Result.Unsupported, ExifStripper.strip(f, "image/heif"))
        assertEquals(ExifStripper.Result.Unsupported, ExifStripper.strip(f, "image/x-adobe-dng"))
        assertArrayEquals(bytes, f.readBytes())
        assertNull(ExifStripper.mimeOf(File(ctx.cacheDir, "noise.jpg").apply { writeBytes(ByteArray(64) { it.toByte() }) }))
    }

    companion object {
        /** A 2×2 24-bit BMP: decodable, but not a type the stripper can clean. */
        fun bmp(): ByteArray {
            val row = 8 // 2 px × 3 bytes, padded to 4
            val data = 2 * row
            return ByteBuffer.allocate(54 + data).order(ByteOrder.LITTLE_ENDIAN).apply {
                put('B'.code.toByte()); put('M'.code.toByte()); putInt(54 + data); putInt(0); putInt(54)
                putInt(40); putInt(2); putInt(2); putShort(1); putShort(24); putInt(0); putInt(data); putInt(2835); putInt(2835); putInt(0); putInt(0)
                repeat(2) { put(byteArrayOf(0, 0, -1, 0, -1, 0, 0, 0)) }
            }.array()
        }
    }
}
