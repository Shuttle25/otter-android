package app.ottermsg.core.crypto

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import java.io.File
import java.io.InputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Encryption of blobs (photos) at rest and in transit (D46): Tink AES-256-GCM-HKDF streaming (HMAC-SHA256, 1 MiB
 * segments) with a fresh 32-byte key per blob and the blob key as associated data. The ciphertext file is what is
 * uploaded in 256 KiB chunks and what the phone keeps as the encrypted original.
 */
object BlobCipher {
    const val SEGMENT = 1 shl 20
    const val CHUNK = 256 * 1024

    /** [chunkSha256]: the BLOB_META hashes of every [CHUNK] of the ciphertext, taken while it was written. */
    class Sealed(val size: Long, val sha256: ByteArray, val chunkSha256: List<ByteArray>)

    fun newKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    private fun aead(key: ByteArray) = AesGcmHkdfStreaming(key, "HmacSha256", 32, SEGMENT, 0)

    /** Exact ciphertext bytes Tink produces for [plaintext] bytes with this blob setup (D147 receiver checks). */
    fun ciphertextSize(plaintext: Long): Long = aead(ByteArray(32)).expectedCiphertextSize(plaintext)

    /** Encrypts [input] into [out]; returns the ciphertext size, SHA-256 and chunk hashes (one pass, no re-read). */
    fun encrypt(input: InputStream, out: File, key: ByteArray, aad: ByteArray): Sealed {
        val md = MessageDigest.getInstance("SHA-256")
        val chunks = ChunkHasher(out.outputStream().buffered())
        DigestOutputStream(chunks, md).use { o ->
            aead(key).newEncryptingStream(o, aad).use { input.copyTo(it) }
        }
        return Sealed(out.length(), md.digest(), chunks.hashes())
    }

    /** Passes bytes through and hashes every [CHUNK]-sized piece, like [chunkHashes] on the written file. */
    private class ChunkHasher(out: java.io.OutputStream) : java.io.FilterOutputStream(out) {
        private val done = ArrayList<ByteArray>()
        private var md = MessageDigest.getInstance("SHA-256")
        private var n = 0
        override fun write(b: Int) { out.write(b); md.update(b.toByte()); if (++n == CHUNK) next() }
        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            var o = off; var left = len
            while (left > 0) {
                val c = minOf(left, CHUNK - n)
                md.update(b, o, c); o += c; left -= c; n += c
                if (n == CHUNK) next()
            }
        }
        private fun next() { done += md.digest(); md = MessageDigest.getInstance("SHA-256"); n = 0 }
        fun hashes(): List<ByteArray> = if (n > 0) done + md.digest() else done
    }

    /** Plaintext stream; reading fails with an IOException on a wrong key, wrong aad or tampered bytes. */
    fun decrypt(file: File, key: ByteArray, aad: ByteArray): InputStream =
        aead(key).newDecryptingStream(file.inputStream().buffered(), aad)

    /** Random-access plaintext of a blob file (D147 open-in-app); tampering fails the read with an IOException. */
    fun seekable(file: File, key: ByteArray, aad: ByteArray): java.nio.channels.SeekableByteChannel {
        val ch = java.io.RandomAccessFile(file, "r").channel
        try {
            return aead(key).newSeekableDecryptingChannel(ch, aad)
        } catch (e: Exception) {
            runCatching { ch.close() }
            throw if (e is java.io.IOException) e else java.io.IOException("cannot open blob", e)
        }
    }

    /** SHA-256 of every [chunk]-sized piece of [file] (the hashes in BLOB_META). */
    fun chunkHashes(file: File, chunk: Int = CHUNK): List<ByteArray> = file.inputStream().buffered().use { s ->
        val buf = ByteArray(chunk)
        val out = ArrayList<ByteArray>()
        while (true) {
            val n = readFully(s, buf)
            if (n <= 0) break
            out += MessageDigest.getInstance("SHA-256").apply { update(buf, 0, n) }.digest()
        }
        out
    }

    /** Fills [buf] as far as the stream allows (InputStream.readNBytes needs API 33). */
    fun readFully(s: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
        return n
    }

    fun sha256(file: File): ByteArray = file.inputStream().buffered().use { s ->
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        md.digest()
    }
}
