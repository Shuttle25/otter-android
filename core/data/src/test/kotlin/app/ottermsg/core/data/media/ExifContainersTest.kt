package app.ottermsg.core.data.media

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Pure JVM (also runs in core:data-jvm): the container allow-list shared by the phone and the desktop. */
class ExifContainersTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private fun ascii(s: String) = s.toByteArray(Charsets.ISO_8859_1)
    private fun cat(vararg parts: ByteArray) = ByteArrayOutputStream().apply { parts.forEach { write(it) } }.toByteArray()

    private fun seg(marker: Int, body: ByteArray) = cat(bytes(0xFF, marker, (body.size + 2) shr 8, (body.size + 2) and 0xFF), body)

    private fun run(input: ByteArray, mime: String): Pair<Boolean, ByteArray> {
        val src = tmp.newFile().apply { writeBytes(input) }
        val dst = tmp.newFile()
        val ok = ExifContainers.bare(src, dst, mime)
        return ok to dst.readBytes()
    }

    private fun ByteArray.has(s: String) = String(this, Charsets.ISO_8859_1).contains(s)

    @Test fun jpegKeepsImageSegmentsAndDropsMetadataAndTrailer() {
        val jfifHead = cat(ascii("JFIF\u0000"), bytes(1, 2, 0, 0, 1, 0, 1)) // version, units, density
        val jfif = cat(jfifHead, bytes(2, 1), bytes(9, 9, 9, 9, 9, 9)) // 2×1 thumbnail, RGB
        val exif = cat(ascii("Exif\u0000\u0000"), ascii("GPS 55.75N 37.62E"))
        val icc = cat(ascii("ICC_PROFILE\u0000"), bytes(1, 1), ascii("icc-data"))
        val dqt = bytes(0x00, 1, 2, 3, 4)
        val sof = bytes(8, 0, 1, 0, 1, 1, 1, 0x11, 0)
        val dht = bytes(0x00, 0, 1, 5)
        val sos = bytes(1, 1, 0, 0, 0x3F, 0)
        val scan = bytes(0x12, 0xFF, 0x00, 0x34, 0xFF, 0xD0, 0x56)
        val soi = bytes(0xFF, 0xD8)
        val eoi = bytes(0xFF, 0xD9)
        val input = cat(
            soi, seg(0xE0, jfif), seg(0xE1, exif), seg(0xE2, icc), seg(0xFE, ascii("secret")),
            seg(0xDB, dqt), seg(0xC0, sof), seg(0xC4, dht), seg(0xDA, sos), scan, eoi, ascii("TRAILER-junk"),
        )
        val (ok, out) = run(input, "image/jpeg")
        assertTrue(ok)
        val expected = cat(
            soi, seg(0xE0, cat(jfifHead, bytes(0, 0))), seg(0xE2, icc),
            seg(0xDB, dqt), seg(0xC0, sof), seg(0xC4, dht), seg(0xDA, sos), scan, eoi,
        )
        assertArrayEquals(expected, out)
        assertFalse(out.has("Exif")); assertFalse(out.has("secret")); assertFalse(out.has("TRAILER"))
    }

    private fun chunk(type: String, data: ByteArray) =
        cat(ByteBuffer.allocate(4).putInt(data.size).array(), ascii(type), data, bytes(0xC1, 0xC2, 0xC3, 0xC4))

    @Test fun pngKeepsOnlyImageChunks() {
        val sig = bytes(0x89, 'P'.code, 'N'.code, 'G'.code, 0x0D, 0x0A, 0x1A, 0x0A)
        val ihdr = chunk("IHDR", ByteArray(13) { it.toByte() })
        val idat = chunk("IDAT", bytes(1, 2, 3, 4, 5))
        val iend = chunk("IEND", ByteArray(0))
        val input = cat(
            sig, ihdr, chunk("tEXt", ascii("Author\u0000secret")), chunk("eXIf", ascii("MM\u0000*GPS")),
            chunk("iTXt", ascii("XML:com.adobe.xmp\u0000\u0000\u0000\u0000\u0000<x/>")), idat, iend,
        )
        val (ok, out) = run(input, "image/png")
        assertTrue(ok)
        assertArrayEquals(cat(sig, ihdr, idat, iend), out)
    }

    private fun riffChunk(type: String, data: ByteArray) = cat(
        ascii(type), ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(data.size).array(),
        data, if (data.size % 2 == 1) bytes(0) else ByteArray(0),
    )

    private fun riff(vararg chunks: ByteArray): ByteArray {
        val body = cat(ascii("WEBP"), *chunks)
        return cat(ascii("RIFF"), ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(body.size).array(), body)
    }

    @Test fun webpDropsExifAndXmpClearsFlagsAndPatchesSize() {
        val vp8x = { flags: Int -> riffChunk("VP8X", cat(bytes(flags, 0, 0, 0), bytes(9, 0, 0, 9, 0, 0))) }
        val vp8 = riffChunk("VP8 ", bytes(1, 2, 3, 4, 5))
        val input = riff(vp8x(0x10 or 0x08 or 0x04), vp8, riffChunk("EXIF", ascii("MM\u0000*GPS")), riffChunk("XMP ", ascii("<x/>!")))
        val (ok, out) = run(input, "image/webp")
        assertTrue(ok)
        assertArrayEquals(riff(vp8x(0x10), vp8), out)
        assertEquals(out.size - 8, ByteBuffer.wrap(out, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        assertFalse(out.has("EXIF")); assertFalse(out.has("XMP "))
    }

    @Test fun malformedInputGivesFalse() {
        val truncatedJpeg = cat(bytes(0xFF, 0xD8), seg(0xDB, bytes(0, 1, 2, 3))).copyOf(7)
        assertFalse(run(truncatedJpeg, "image/jpeg").first)
        assertFalse(run(cat(ascii("NOTAPNG!"), chunk("IEND", ByteArray(0))), "image/png").first)
        assertFalse(run(ascii("RIFF\u0000\u0000\u0000\u0000WAVE"), "image/webp").first)
    }
}
