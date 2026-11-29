package app.ottermsg.core.data

import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.data.media.FileSealer
import app.ottermsg.core.data.media.FileSealer.Result
import app.ottermsg.core.data.media.MultiPartReader
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileSealerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val slice = 1024L
    private var counter = 0

    private fun data(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }
    private fun newFile() = File(tmp.root, "p${counter++}")
    private fun newId() = ByteArray(16).also { SecureRandom().nextBytes(it) }
    private fun blobKeyOf(id: ByteArray) = ByteArray(16) + id

    private fun seal(input: InputStream, sealer: FileSealer = FileSealer(slice = slice, maxFile = 4096)) =
        sealer.seal(input, ::newFile, ::newId, ::blobKeyOf)

    private fun reader(ok: Result.Ok, n: Int) =
        MultiPartReader(ok.parts.map { MultiPartReader.Src(it.file, it.key, it.blobKey) }, n.toLong(), slice)

    private fun readAll(r: MultiPartReader, from: Int, to: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(300)
        var pos = from.toLong()
        while (pos < to) {
            val n = r.read(pos, buf, minOf(buf.size.toLong(), to - pos).toInt())
            if (n < 0) break
            out.write(buf, 0, n); pos += n
        }
        return out.toByteArray()
    }

    @Test fun sealsAndReadsBackAllSizes() {
        for (n in listOf(1, 1023, 1024, 1025, 3000, 4096)) {
            tmp.root.listFiles()!!.forEach { it.delete() }
            val src = data(n)
            val ok = seal(ByteArrayInputStream(src)) as Result.Ok
            assertEquals(n.toLong(), ok.size)
            assertEquals((n + 1023) / 1024, ok.parts.size)
            assertEquals(ok.parts.size, tmp.root.listFiles()!!.size)
            ok.parts.forEachIndexed { i, p ->
                val plain = minOf(slice, n - i * slice)
                assertEquals(plain, p.plain)
                assertEquals(BlobCipher.ciphertextSize(plain), p.sealed.size)
                assertEquals(p.sealed.size, p.file.length())
                assertArrayEquals(BlobCipher.sha256(p.file), p.sealed.sha256)
            }
            reader(ok, n).use { r ->
                assertArrayEquals(src, readAll(r, 0, n))
                if (n >= 1100) assertArrayEquals(src.copyOfRange(1000, 1100), readAll(r, 1000, 1100))
                assertArrayEquals(src.copyOfRange(n - 3.coerceAtMost(n), n), readAll(r, n - 3.coerceAtMost(n), n))
                assertEquals(-1, r.read(n.toLong(), ByteArray(8)))
                assertEquals(-1, r.read(n + 100L, ByteArray(8)))
            }
        }
    }

    @Test fun boundaryRangeReadsInOneCall() {
        val src = data(3000)
        val ok = seal(ByteArrayInputStream(src)) as Result.Ok
        reader(ok, 3000).use { r ->
            val buf = ByteArray(100)
            assertEquals(100, r.read(1000, buf))
            assertArrayEquals(src.copyOfRange(1000, 1100), buf)
            // len larger than the data left: clipped at size
            val tail = ByteArray(500)
            assertEquals(10, r.read(2990, tail))
            assertArrayEquals(src.copyOfRange(2990, 3000), tail.copyOf(10))
            // len smaller than dst; offset-free destination stays untouched past len
            val big = ByteArray(50) { 7 }
            assertEquals(5, r.read(0, big, 5))
            assertEquals(7, big[5].toInt())
            assertEquals(0, r.read(0, big, 0))
        }
    }

    @Test fun lenBeyondDstFails() {
        val ok = seal(ByteArrayInputStream(data(100))) as Result.Ok
        reader(ok, 100).use { r ->
            val failed = runCatching { r.read(0, ByteArray(10), 50) }.exceptionOrNull()
            assertTrue(failed is IndexOutOfBoundsException || failed is IllegalArgumentException)
        }
    }

    @Test fun emptyInputIsEmptyAndLeavesNoFile() {
        assertSame(Result.Empty, seal(ByteArrayInputStream(ByteArray(0))))
        assertEquals(0, tmp.root.listFiles()!!.size)
    }

    @Test fun tooLargeDeletesEveryPart() {
        assertTrue(seal(ByteArrayInputStream(data(4096))) is Result.Ok)
        tmp.root.listFiles()!!.forEach { it.delete() }
        assertSame(Result.TooLarge, seal(ByteArrayInputStream(data(4097))))
        assertEquals(0, tmp.root.listFiles()!!.size)
    }

    @Test fun failureMidSealDeletesPartialAndDoneParts() {
        val src = data(3000)
        val failing = object : InputStream() {
            var pos = 0
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= 1500) throw IOException("boom")
                val n = minOf(len, 1500 - pos, 100)
                System.arraycopy(src, pos, b, off, n); pos += n
                return n
            }
        }
        val e = runCatching { seal(failing) }.exceptionOrNull()
        assertTrue(e is IOException)
        assertEquals(0, tmp.root.listFiles()!!.size)
    }

    @Test fun tamperedPartFailsRead() {
        val src = data(3000)
        val ok = seal(ByteArrayInputStream(src)) as Result.Ok
        val f = ok.parts[1].file
        val bytes = f.readBytes(); bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 1).toByte(); f.writeBytes(bytes)
        reader(ok, 3000).use { r ->
            assertArrayEquals(src.copyOfRange(0, 100), readAll(r, 0, 100))
            assertTrue(runCatching { readAll(r, 1024, 2048) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun wrongKeyFailsRead() {
        val ok = seal(ByteArrayInputStream(data(500))) as Result.Ok
        val p = ok.parts[0]
        MultiPartReader(listOf(MultiPartReader.Src(p.file, BlobCipher.newKey(), p.blobKey)), 500, slice).use { r ->
            assertTrue(runCatching { r.read(0, ByteArray(10)) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun sequentialReadOfFivePartsAndBackwards() {
        val src = data(5 * 1024 - 7)
        val ok = seal(ByteArrayInputStream(src), FileSealer(slice = slice, maxFile = 8192)) as Result.Ok
        assertEquals(5, ok.parts.size)
        reader(ok, src.size).use { r ->
            assertArrayEquals(src, readAll(r, 0, src.size))
            assertArrayEquals(src.copyOfRange(10, 2500), readAll(r, 10, 2500))
        }
    }

    @Test fun truncatedPartFailsWithIOException() {
        val ok = seal(ByteArrayInputStream(data(500))) as Result.Ok
        val f = ok.parts[0].file
        f.writeBytes(f.readBytes().copyOf(10))
        reader(ok, 500).use { r ->
            assertTrue(runCatching { r.read(0, ByteArray(10)) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun readAfterCloseFails() {
        val ok = seal(ByteArrayInputStream(data(500))) as Result.Ok
        val r = reader(ok, 500)
        assertEquals(10, r.read(0, ByteArray(10)))
        r.close()
        val e = runCatching { r.read(0, ByteArray(10)) }.exceptionOrNull()
        assertTrue(e is IOException)
    }

    @Test fun constructorAndOffsetChecks() {
        val ok = seal(ByteArrayInputStream(data(2000))) as Result.Ok
        val src = ok.parts.map { MultiPartReader.Src(it.file, it.key, it.blobKey) }
        assertTrue(runCatching { MultiPartReader(src, 3000, slice) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { MultiPartReader(src, 2000, 0) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { MultiPartReader(src, -1, slice) }.exceptionOrNull() is IllegalArgumentException)
        MultiPartReader(src, 2000, slice).use { r ->
            assertTrue(runCatching { r.read(-1, ByteArray(4)) }.exceptionOrNull() is IOException)
        }
    }
}
