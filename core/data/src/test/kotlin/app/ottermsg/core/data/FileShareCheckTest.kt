package app.ottermsg.core.data

import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.data.media.FileKind
import app.ottermsg.core.data.media.FileLimits
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.FileShareCheck
import app.ottermsg.core.data.media.FileShareCheck.Result
import app.ottermsg.proto.v1.Attachment
import app.ottermsg.proto.v1.FileShare
import com.google.protobuf.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class) // FileNames.mimeFor needs MimeTypeMap
class FileShareCheckTest {
    private val slice = 1024L
    private val check = FileShareCheck(slice = slice, mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder)

    private fun part(cipher: Long, keyLen: Int = 32) = Attachment.newBuilder()
        .setBlobKey(ByteString.copyFrom(ByteArray(32))).setKey(ByteString.copyFrom(ByteArray(keyLen)))
        .setDigest(ByteString.copyFrom(ByteArray(32))).setSize(cipher).build()

    /** [partSizes] are the plaintext bytes each part holds; ciphertext sizes come from BlobCipher. */
    private fun share(size: Long, partSizes: List<Long>, name: String = "a.pdf", thumb: ByteArray = ByteArray(0)) =
        FileShare.newBuilder().setName(name).setSize(size).setThumbnail(ByteString.copyFrom(thumb))
            .addAllParts(partSizes.map { part(BlobCipher.ciphertextSize(it)) }).build()

    private fun good(size: Long, s: Long = slice): FileShare {
        val n = ((size + s - 1) / s).toInt()
        return share(size, List(n) { minOf(s, size - it * s) })
    }

    private fun invalid(f: FileShare, c: FileShareCheck = check) = assertTrue(c.check(f).toString(), c.check(f) is Result.Invalid)

    @Test fun oneBytePartValid() = assertTrue(check.check(good(1)) is Result.Valid)
    @Test fun elevenPartsValid() = assertTrue(FileShareCheck(slice = slice, maxFile = 11 * slice, mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder).check(good(11 * slice)) is Result.Valid)
    @Test fun partBoundaryPlusOneValid() = assertTrue(check.check(good(slice + 1)) is Result.Valid)

    @Test fun realConstantsMaxFileBoundary() {
        val c = FileShareCheck(mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder)
        val n = FileLimits.MAX_PARTS
        fun real(size: Long) = share(size, List(((size + FileLimits.SLICE - 1) / FileLimits.SLICE).toInt()) { minOf(FileLimits.SLICE, size - it * FileLimits.SLICE) })
        assertEquals(n, real(FileLimits.MAX_FILE).partsCount)
        assertTrue(c.check(real(FileLimits.MAX_FILE)) is Result.Valid)
        invalid(real(FileLimits.MAX_FILE + 1), c)
    }

    @Test fun zeroParts() = invalid(share(10, emptyList()))
    @Test fun twelveParts() {
        val c = FileShareCheck(slice = slice, maxFile = 12 * slice, mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder)
        invalid(share(12 * slice, List(12) { slice }), c)
    }
    @Test fun sizeZero() = invalid(share(0, listOf(0)))
    @Test fun sizeAboveMax() = invalid(good(FileLimits.MAX_FILE + 1), FileShareCheck(mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder))
    @Test fun sizeHugeOrNegative() {
        invalid(share(-1L, listOf(slice))) // uint64 max
        invalid(share(Long.MIN_VALUE, listOf(slice)))
        invalid(share(Long.MAX_VALUE, List(11) { slice }), FileShareCheck(mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder))
    }
    @Test fun partsCountMismatch() = invalid(share(3 * slice, listOf(slice, slice)))
    @Test fun partSizeOffByOne() {
        val f = good(slice)
        invalid(f.toBuilder().setParts(0, f.getParts(0).toBuilder().setSize(f.getParts(0).size + 1)).build())
        invalid(f.toBuilder().setParts(0, f.getParts(0).toBuilder().setSize(f.getParts(0).size - 1)).build())
    }
    @Test fun partSizeZeroOrHuge() {
        val f = good(slice)
        invalid(f.toBuilder().setParts(0, f.getParts(0).toBuilder().setSize(0)).build())
        invalid(f.toBuilder().setParts(0, f.getParts(0).toBuilder().setSize(-1)).build())
    }
    @Test fun partAboveMaxCiphertext() {
        val c = FileShareCheck(slice = FileLimits.SLICE + (2L shl 20), maxFile = FileLimits.MAX_FILE, mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder)
        val plain = FileLimits.SLICE + (2L shl 20)
        invalid(share(plain, listOf(plain)), c)
    }
    @Test fun shortKey() {
        val f = good(1)
        invalid(f.toBuilder().setParts(0, part(f.getParts(0).size, keyLen = 31)).build())
    }
    @Test fun shortBlobKeyOrDigest() {
        val f = good(1)
        invalid(f.toBuilder().setParts(0, f.getParts(0).toBuilder().setBlobKey(ByteString.copyFrom(ByteArray(31)))).build())
        invalid(f.toBuilder().setParts(0, f.getParts(0).toBuilder().setDigest(ByteString.EMPTY)).build())
    }
    @Test fun bigThumbnailDropped() {
        val r = check.check(share(1, listOf(1), thumb = ByteArray(5000)))
        assertTrue(r is Result.Valid)
        assertEquals(0, (r as Result.Valid).share.thumbnail.size())
        assertEquals(10, (check.check(share(1, listOf(1), thumb = ByteArray(10))) as Result.Valid).share.thumbnail.size())
    }
    @Test fun nameSanitizedAndCaptionCut() {
        val f = good(1).toBuilder().setName("../../x\u202Eexe").setCaption("c".repeat(5000)).build()
        val v = (check.check(f) as Result.Valid).share
        assertEquals("xexe", v.name); assertEquals(4096, v.caption.length)
    }
    @Test fun apkWithPdfMimeIsValidButStillRisky() {
        val f = good(1).toBuilder().setName("x.apk").setMime("application/pdf").build()
        val v = (check.check(f) as Result.Valid).share
        assertTrue(FileNames.risky(v.name)); assertEquals(FileKind.APP, FileNames.kind(v.name))
    }

    /** Review: nothing later may trust the sender's mime or absurd dimensions. */
    @Test fun mimeFromTheNameAndDimensionsClamped() {
        fun valid(f: FileShare) = (check.check(f) as Result.Valid).share
        val v = valid(good(10).toBuilder().setName("отчёт.pdf").setMime("text/html").setWidth(20_001).setHeight(20_000).build())
        assertEquals("application/pdf", v.mime)
        assertEquals(0, v.width); assertEquals(20_000, v.height)
        val w = valid(good(10).toBuilder().setName("x.unknownext").setMime("image/jpeg").setWidth(-1).setHeight(640).build())
        assertEquals("application/octet-stream", w.mime)
        assertEquals(0, w.width); assertEquals(640, w.height)
        assertEquals("image/jpeg", valid(good(10).toBuilder().setName("IMG_1.JPG").setMime("").build()).mime)
    }
}
