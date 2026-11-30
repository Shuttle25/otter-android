package app.ottermsg.core.data.avatar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** D162. Pure JVM (also run by core:data-jvm): hand-made headers. Real encoder output: [JpegHeaderBitmapTest]. */
class JpegHeaderTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** SOI, optional extra segments, then a SOFn with h x w and 3 components (17-byte segment). */
    private fun header(sof: Int, w: Int, h: Int, prefix: ByteArray = ByteArray(0)): ByteArray =
        bytes(0xFF, 0xD8) + prefix + bytes(0xFF, sof, 0x00, 0x11, 0x08, h shr 8, h and 0xFF, w shr 8, w and 0xFF, 0x03,
            0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01) + bytes(0xFF, 0xD9)

    @Test fun handMadeSof0Sof1Sof2() {
        assertEquals(100 to 80, JpegHeader.size(header(0xC0, 100, 80)))
        assertEquals(100 to 80, JpegHeader.size(header(0xC1, 100, 80)))
        assertEquals(100 to 80, JpegHeader.size(bytes(0xFF, 0xD8, 0xFF, 0xC2, 0x00, 0x11, 0x08, 0x00, 0x50, 0x00, 0x64, 0x03,
            0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01)))
    }

    @Test fun skipsApp0AndFillBytes() {
        val app0 = bytes(0xFF, 0xE0, 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00)
        assertEquals(300 to 200, JpegHeader.size(header(0xC0, 300, 200, app0 + bytes(0xFF))))
    }

    @Test fun rejectsNonJpegAndBrokenHeaders() {
        assertNull(JpegHeader.size(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D)))  // PNG
        assertNull(JpegHeader.size(bytes(0xFF, 0xD8)))                                                    // too short
        assertNull(JpegHeader.size(ByteArray(0)))
        assertNull(JpegHeader.size(ByteArray(64) { 0x5A }))                                              // garbage
        assertNull(JpegHeader.size(bytes(0xFF, 0xD8, 0xFF, 0xE1, 0xFF, 0xFF, 0x00, 0x00)))                // length past the end
        assertNull(JpegHeader.size(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x01, 0x00, 0x00)))                // length < 2
        assertNull(JpegHeader.size(header(0xC0, 100, 80).copyOf(12)))                                     // truncated SOF
        assertNull(JpegHeader.size(bytes(0xFF, 0xD8, 0xFF, 0xDA, 0x00, 0x08, 0, 0, 0, 0, 0, 0)))          // SOS before SOF
        assertNull(JpegHeader.size(bytes(0xFF, 0xD8, 0x12, 0x34, 0x00, 0x04, 0, 0)))                      // not a marker
        assertNull(JpegHeader.size(header(0xC0, 0, 80)))                                                  // zero width
        assertNull(JpegHeader.size(header(0xC3, 100, 80)))                                                // lossless: not supported
        assertNull(JpegHeader.size(bytes(0xFF, 0xD8, 0xFF, 0xC0, 0x00, 0x05, 0x08, 0x00, 0x50)))          // SOF too short
    }

    @Test fun noSofWithinFirst64KiB() {
        // 0xFFFE comment segments (max 65535 bytes each) pushing the SOF past 64 KiB
        val com = bytes(0xFF, 0xFE, 0xFF, 0xFF) + ByteArray(0xFFFF - 2)
        assertNull(JpegHeader.size(header(0xC0, 100, 80, com)))
        val small = bytes(0xFF, 0xFE, 0x10, 0x00) + ByteArray(0x1000 - 2)
        assertEquals(100 to 80, JpegHeader.size(header(0xC0, 100, 80, small)))
    }

    @Test fun avatarRulesOnHeaders() {
        assertTrue(AvatarRules.valid(header(0xC0, 640, 640)))
        assertTrue(AvatarRules.valid(header(0xC2, 64, 64)))
        assertFalse(AvatarRules.valid(header(0xC0, 4000, 10)))
        assertFalse(AvatarRules.valid(header(0xC0, 641, 640)))
        assertFalse(AvatarRules.valid(header(0xC0, 640, 63)))
        assertFalse(AvatarRules.valid(ByteArray(0)))
        assertFalse(AvatarRules.valid(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        val big = header(0xC0, 100, 80).let { it + ByteArray(AvatarRules.MAX_BYTES + 1 - it.size) }
        assertEquals(100 to 80, JpegHeader.size(big))
        assertFalse(AvatarRules.valid(big))               // over 96 KiB
        val edge = header(0xC0, 100, 80).let { it + ByteArray(AvatarRules.MAX_BYTES - it.size) }
        assertTrue(AvatarRules.valid(edge))
    }
}
