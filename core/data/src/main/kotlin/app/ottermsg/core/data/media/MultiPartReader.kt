package app.ottermsg.core.data.media

import app.ottermsg.core.crypto.BlobCipher
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

/** D147: random-access plaintext over the encrypted parts of one file; nothing is written to disk. */
class MultiPartReader(private val parts: List<Src>, val size: Long, private val slice: Long = FileLimits.SLICE) : Closeable {
    class Src(val file: File, val key: ByteArray, val blobKey: ByteArray)
    private val open = HashMap<Int, SeekableByteChannel>()

    /** Fills [dst] from plaintext [offset]; returns bytes read, -1 at the end. */
    @Synchronized fun read(offset: Long, dst: ByteArray, len: Int = dst.size): Int {
        require(len >= 0 && len <= dst.size) { "len $len outside buffer of ${dst.size}" }
        if (offset >= size) return -1
        var done = 0
        while (done < len && offset + done < size) {
            val pos = offset + done
            val idx = (pos / slice).toInt()
            val ch = open.getOrPut(idx) { parts[idx].let { BlobCipher.seekable(it.file, it.key, it.blobKey) } }
            ch.position(pos - idx * slice)
            val want = minOf((len - done).toLong(), slice - (pos - idx * slice), size - pos).toInt()
            val n = ch.read(ByteBuffer.wrap(dst, done, want))
            if (n <= 0) throw java.io.IOException("short read in part $idx")
            done += n
        }
        return done
    }

    @Synchronized override fun close() { open.values.forEach { runCatching { it.close() } }; open.clear() }
}
