package app.ottermsg.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import app.ottermsg.core.data.media.AndroidExifStripper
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
        assertEquals("image/jpeg", AndroidExifStripper.mimeOf(f))
        assertEquals(ExifStripper.Result.Stripped, AndroidExifStripper.strip(f, "image/jpeg"))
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
        assertEquals("image/png", AndroidExifStripper.mimeOf(f))
        assertEquals(ExifStripper.Result.Stripped, AndroidExifStripper.strip(f, "image/png"))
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
        assertEquals("image/webp", AndroidExifStripper.mimeOf(f))
        assertEquals(ExifStripper.Result.Stripped, AndroidExifStripper.strip(f, "image/webp"))
        assertClean(f)
        assertArrayEquals(before, pixels(f))
    }

    // ---- streaming, trailers, allow-list, malformed input ----

    private fun hex(s: String) = s.split(" ").filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()
    private fun seg(marker: Int, body: ByteArray) =
        byteArrayOf(0xFF.toByte(), marker.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte()) + body
    private fun latin(s: String) = s.toByteArray(Charsets.ISO_8859_1)
    private fun noTemps() = assertTrue(ctx.cacheDir.listFiles()!!.none { it.name.endsWith(".strip") })

    @Test fun largeJpegIsStreamed() {
        val small = jpeg().also { tagAndLocate(it) }.readBytes()
        val big = File(ctx.cacheDir, "big.jpg")
        val filler = ByteArray(1 shl 20) { 0x55 }
        big.outputStream().buffered().use { o ->
            o.write(small, 0, small.size - 2) // without EOI
            repeat(64) { o.write(filler) }
            o.write(hex("FF D9"))
        }
        val size = big.length()
        assertEquals(ExifStripper.Result.Stripped, AndroidExifStripper.strip(big, "image/jpeg"))
        assertNull(ExifInterface(big).latLong)
        assertTrue("scan kept: ${big.length()}", big.length() > size - small.size && big.length() <= size)
        noTemps()
        big.delete()
    }

    @Test fun jpegTrailerAfterEndOfImageIsCut() {
        val f = jpeg().also { tagAndLocate(it) }
        val before = pixels(f)
        f.appendBytes(latin("ftypmp42 MOTIONTRAILER") + hex("FF D8 FF E1 00 04 00 00 FF D9"))
        assertEquals(ExifStripper.Result.Stripped, AndroidExifStripper.strip(f, "image/jpeg"))
        assertFalse(String(f.readBytes(), Charsets.ISO_8859_1).contains("MOTIONTRAILER"))
        assertArrayEquals(before, pixels(f))
        val b = f.readBytes()
        assertEquals(0xFF.toByte(), b[b.size - 2]); assertEquals(0xD9.toByte(), b[b.size - 1])
    }

    /** A hand-made JPEG (not decoded): which segments survive, including markers between progressive scans. */
    @Test fun jpegKeepsOnlyAllowedSegments() {
        val app0 = seg(0xE0, latin("JFIF\u0000") + hex("01 02 01 00 48 00 48 00 00"))
        val icc = seg(0xE2, latin("ICC_PROFILE\u0000\u0001\u0001profile"))
        val mpf = seg(0xE2, latin("MPF\u0000MM\u0000*"))
        val app3 = seg(0xE3, latin("secret3"))
        val app14 = seg(0xEE, latin("Adobe\u0000d\u0000\u0000\u0000\u0000\u0001"))
        val com = seg(0xFE, latin("secretcomment"))
        val dqt = seg(0xDB, ByteArray(5) { 1 })
        val sof = seg(0xC2, ByteArray(6) { 2 })
        val dht = seg(0xC4, ByteArray(4) { 3 })
        val sos = seg(0xDA, ByteArray(6) { 4 })
        val scan1 = hex("12 FF 00 34 FF D3 56")
        val scan2 = hex("78 FF 00 9A")
        val f = File(ctx.cacheDir, "hand.jpg").apply {
            writeBytes(hex("FF D8") + app0 + icc + mpf + app3 + hex("FF FF") + app14 + com + dqt + sof + dht + sos + scan1 +
                com + dht + seg(0xE1, latin("Exif\u0000\u0000late")) + sos + scan2 + hex("FF D9") + latin("trailer"))
        }
        assertEquals(ExifStripper.Result.Stripped, AndroidExifStripper.strip(f, "image/jpeg"))
        val want = hex("FF D8") + app0 + icc + app14 + dqt + sof + dht + sos + scan1 + dht + sos + scan2 + hex("FF D9")
        assertArrayEquals(want, f.readBytes())
        noTemps()
    }

    /** APP0: only a JFIF header goes, and without its thumbnail; JFXX (thumbnail extension) and other APP0 go. */
    @Test fun jfifThumbnailIsDropped() {
        val head = latin("JFIF\u0000") + hex("01 02 01 00 48 00 48")
        val withThumb = seg(0xE0, head + hex("02 01") + ByteArray(6) { 0x7F })
        val jfxx = seg(0xE0, latin("JFXX\u0000") + hex("10") + latin("thumbjpeg"))
        val other = seg(0xE0, latin("AVI1\u0000secret"))
        val short = seg(0xE0, latin("JFIF\u0000x"))
        val sos = seg(0xDA, ByteArray(6) { 4 })
        val f = File(ctx.cacheDir, "jfif.jpg").apply {
            writeBytes(hex("FF D8") + withThumb + jfxx + other + short + sos + hex("01 FF D9"))
        }
        assertEquals(ExifStripper.Result.Stripped, AndroidExifStripper.strip(f, "image/jpeg"))
        assertArrayEquals(hex("FF D8") + seg(0xE0, head + hex("00 00")) + sos + hex("01 FF D9"), f.readBytes())
    }

    @Test fun malformedJpegIsUnsupportedAndUntouched() {
        val cases = listOf(
            hex("FF D8") + hex("FF E1 00 40 01 02"), // segment runs past the end
            hex("FF D8") + hex("FF E1 00 01") + seg(0xDA, ByteArray(6)) + hex("00 FF D9"), // bogus length
            hex("FF D8") + seg(0xDA, ByteArray(6)) + hex("11 22 33"), // no end of image
            hex("00 11 22 33"), // not a JPEG
        )
        cases.forEachIndexed { i, bytes ->
            val f = File(ctx.cacheDir, "bad$i.jpg").apply { writeBytes(bytes) }
            assertEquals("case $i", ExifStripper.Result.Unsupported, AndroidExifStripper.strip(f, "image/jpeg"))
            assertArrayEquals("case $i", bytes, f.readBytes())
        }
        noTemps()
    }

    @Test fun jpegFillBytesAndStrayBytesBetweenSegmentsAreSkipped() {
        val sos = seg(0xDA, ByteArray(6) { 4 })
        val f = File(ctx.cacheDir, "fill.jpg").apply {
            writeBytes(hex("FF D8 FF FF FF") + seg(0xE1, latin("Exif")).copyOfRange(1, 8) + hex("00 00") + seg(0xDB, byteArrayOf(9)) +
                hex("FF 01 FF D0") + sos + hex("01 FF D9"))
        }
        assertEquals(ExifStripper.Result.Stripped, AndroidExifStripper.strip(f, "image/jpeg"))
        assertArrayEquals(hex("FF D8") + seg(0xDB, byteArrayOf(9)) + hex("FF 01 FF D0") + sos + hex("01 FF D9"), f.readBytes())
    }

    private fun pngChunks(b: ByteArray): List<Pair<String, Boolean>> {
        val out = mutableListOf<Pair<String, Boolean>>()
        var i = 8
        while (i + 12 <= b.size) {
            val len = ByteBuffer.wrap(b, i, 4).int
            val crc = CRC32().apply { update(b, i + 4, 4 + len) }.value.toInt()
            out += String(b, i + 4, 4, Charsets.ISO_8859_1) to (crc == ByteBuffer.wrap(b, i + 8 + len, 4).int)
            i += 12 + len
        }
        assertEquals("nothing after IEND", b.size, i)
        return out
    }

    @Test fun pngKeepsIccAndValidChunks() {
        val f = png()
        val b = f.readBytes()
        val iccp = pngChunk("iCCP", latin("sRGB\u0000\u0000") + byteArrayOf(0x78, 0x9C.toByte(), 3, 0, 0, 0, 0, 1))
        f.writeBytes(b.copyOfRange(0, 33) + iccp + b.copyOfRange(33, b.size) + latin("trailer"))
        assertEquals(ExifStripper.Result.Stripped, AndroidExifStripper.strip(f, "image/png"))
        val chunks = pngChunks(f.readBytes())
        assertTrue(chunks.toString(), chunks.all { it.second })
        assertTrue(chunks.toString(), chunks.any { it.first == "iCCP" })
        assertTrue(chunks.toString(), chunks.none { it.first in setOf("tEXt", "iTXt", "zTXt") })
        assertEquals("IEND", chunks.last().first)
        assertNull(ExifInterface(f).latLong)
    }

    @Test fun webpKeepsIccAndItsFlag() {
        val f = webp()
        val b = f.readBytes()
        val icc = latin("ICCP") + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(6).array() + latin("prof!!")
        val out = b.copyOfRange(0, 30) + icc + b.copyOfRange(30, b.size)
        ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).putInt(4, out.size - 8)
        out[20] = (out[20].toInt() or 0x20).toByte()
        f.writeBytes(out + latin("trailer"))
        assertEquals(ExifStripper.Result.Stripped, AndroidExifStripper.strip(f, "image/webp"))
        val r = f.readBytes()
        assertTrue(String(r, Charsets.ISO_8859_1).contains("prof!!"))
        assertEquals(0x20, r[20].toInt() and 0x20)
        assertEquals(0, r[20].toInt() and 0x04)
        assertEquals(r.size - 8, ByteBuffer.wrap(r).order(ByteOrder.LITTLE_ENDIAN).getInt(4))
        assertFalse(String(r, Charsets.ISO_8859_1).contains("trailer"))
        assertNull(ExifInterface(f).latLong)
    }

    @Test fun malformedWebpAndPngAreUnsupported() {
        val webp = latin("RIFF") + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(100).array() + latin("WEBPVP8 ") +
            ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(50).array() + ByteArray(10)
        val png = byteArrayOf(0x89.toByte()) + latin("PNG\r\n\u001a\n") + ByteBuffer.allocate(4).putInt(1000).array() + latin("IHDR") + ByteArray(8)
        listOf("image/webp" to webp, "image/png" to png).forEach { (mime, bytes) ->
            val f = File(ctx.cacheDir, "bad.${mime.substringAfter('/')}").apply { writeBytes(bytes) }
            assertEquals(mime, ExifStripper.Result.Unsupported, AndroidExifStripper.strip(f, mime))
            assertArrayEquals(mime, bytes, f.readBytes())
        }
        noTemps()
    }

    // ---- anything else: the UI asks ----

    @Test fun otherFormatsAreUnsupportedAndUntouched() {
        val f = File(ctx.cacheDir, "photo.heic").apply { writeBytes(bmp()) }
        val bytes = f.readBytes()
        assertEquals("image/bmp", AndroidExifStripper.mimeOf(f)) // the header decides, not the name
        assertEquals(ExifStripper.Result.Unsupported, AndroidExifStripper.strip(f, "image/bmp"))
        assertEquals(ExifStripper.Result.Unsupported, AndroidExifStripper.strip(f, "image/heif"))
        assertEquals(ExifStripper.Result.Unsupported, AndroidExifStripper.strip(f, "image/x-adobe-dng"))
        assertArrayEquals(bytes, f.readBytes())
        assertNull(AndroidExifStripper.mimeOf(File(ctx.cacheDir, "noise.jpg").apply { writeBytes(ByteArray(64) { it.toByte() }) }))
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
