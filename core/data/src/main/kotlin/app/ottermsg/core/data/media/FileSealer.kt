package app.ottermsg.core.data.media

import app.ottermsg.core.crypto.BlobCipher
import java.io.File
import java.io.InputStream

/** D147: cuts a plaintext stream into slices and encrypts each into its own blob file with a fresh key. */
open class FileSealer(private val slice: Long = FileLimits.SLICE, private val maxFile: Long = FileLimits.MAX_FILE) {
    class Part(
        val file: File,
        val key: ByteArray,
        val blobId: ByteArray,
        val blobKey: ByteArray,
        val sealed: BlobCipher.Sealed,
        val plain: Long,
    )

    sealed interface Result {
        data class Ok(val parts: List<Part>, val size: Long) : Result
        data object Empty : Result
        data object TooLarge : Result
    }

    /** [newFile] gives a fresh file in filesDir/media; [blobKeyOf] maps a fresh 16-byte id to the blob key (author+id). */
    open fun seal(input: InputStream, newFile: () -> File, newId: () -> ByteArray, blobKeyOf: (ByteArray) -> ByteArray): Result {
        val parts = ArrayList<Part>()
        var total = 0L
        var out: File? = null
        try {
            while (true) {
                val limited = LimitedStream(input, slice)
                val id = newId(); val blobKey = blobKeyOf(id); val key = BlobCipher.newKey()
                val f = newFile().also { out = it }
                val sealed = BlobCipher.encrypt(limited, f, key, blobKey)
                if (limited.count == 0L) { f.delete(); break }
                total += limited.count
                parts += Part(f, key, id, blobKey, sealed, limited.count)
                if (total > maxFile) { parts.forEach { it.file.delete() }; return Result.TooLarge }
                if (limited.count < slice) break
            }
        } catch (e: Throwable) {
            out?.delete()
            parts.forEach { it.file.delete() }
            throw e
        }
        return if (parts.isEmpty()) Result.Empty else Result.Ok(parts, total)
    }

    private class LimitedStream(private val src: InputStream, private val limit: Long) : InputStream() {
        var count = 0L; private set
        override fun read(): Int = if (count >= limit) -1 else src.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (count >= limit) return -1
            val n = src.read(b, off, minOf(len.toLong(), limit - count).toInt())
            if (n > 0) count += n
            return n
        }
        override fun close() {} // the caller owns src
    }
}
