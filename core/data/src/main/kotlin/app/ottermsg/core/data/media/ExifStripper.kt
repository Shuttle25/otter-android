package app.ottermsg.core.data.media

import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * D147: removes location and camera identity from an original photo in place; pixels untouched. Clearing tags with
 * ExifInterface 1.3.7 keeps the embedded thumbnail and leaves XMP alone (it lives outside EXIF), so the file is
 * streamed through an allow-list at the container level (JPEG: JFIF without its thumbnail, ICC, Adobe and image segments up to EOI; PNG:
 * all but eXIf and text chunks; WebP: all but `EXIF`/`XMP `) and only the harmless tags in [KEEP] (orientation first)
 * are written back with ExifInterface. Never reads the whole file into memory.
 */
object ExifStripper {
    enum class Result { Stripped, Unsupported }

    private val SUPPORTED = setOf("image/jpeg", "image/png", "image/webp")

    /** Display and capture settings only: no GPS, camera identity, owner, maker notes, comments or thumbnail. */
    private val KEEP = listOf(
        ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_OFFSET_TIME_DIGITIZED, ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_SUBSEC_TIME_DIGITIZED, ExifInterface.TAG_COLOR_SPACE, ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
    )

    /** The real type from the file header (never the picker's name), or null when it is not a decodable image. */
    fun mimeOf(file: File): String? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        return o.outMimeType?.takeIf { o.outWidth > 0 && o.outHeight > 0 }
    }

    /** JPEG, PNG and WebP can be cleaned; anything else (HEIC, DNG…) makes the UI ask. */
    fun cleanable(mime: String) = mime in SUPPORTED

    /**
     * Cleans [file] (of header type [mime]) in place, streaming through a temp file next to it. A type it can't clean or
     * a file it can't parse gives [Result.Unsupported] with [file] untouched; I/O errors (a full disk) are thrown.
     */
    fun strip(file: File, mime: String): Result {
        if (!cleanable(mime)) return Result.Unsupported
        // ExifInterface reports Orientation "0" (undefined) for a file without one: nothing to keep then
        val kept = runCatching { ExifInterface(file).let { e -> KEEP.mapNotNull { t -> e.getAttribute(t)?.let { t to it } } } }
            .getOrDefault(emptyList()).filterNot { (t, v) -> t == ExifInterface.TAG_ORIENTATION && v == "0" }
        val tmp = File.createTempFile(file.name.padEnd(3, '_'), ".strip", file.parentFile)
        try {
            try {
                file.inputStream().use { i ->
                    tmp.outputStream().buffered(BUF).use { o ->
                        val src = Src(i)
                        when (mime) {
                            "image/jpeg" -> jpegBare(src, o)
                            "image/png" -> pngBare(src, o)
                            else -> webpBare(src, o, file.length())
                        }
                    }
                }
            } catch (e: Malformed) { return Result.Unsupported }
            if (mime == "image/webp") RandomAccessFile(tmp, "rw").use { r ->
                r.seek(4); r.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt((r.length() - 8).toInt()).array())
            }
            if (kept.isNotEmpty()) ExifInterface(tmp).apply { kept.forEach { (t, v) -> setAttribute(t, v) }; saveAttributes() }
            if (!tmp.renameTo(file)) throw IOException("can't replace ${file.name}")
        } finally { tmp.delete() }
        return Result.Stripped
    }

    private const val BUF = 64 * 1024

    /** The input doesn't parse as the claimed type (not an I/O error). */
    private class Malformed : Exception()

    /** A buffered reader that counts what it consumed; running out of input is [Malformed]. */
    private class Src(private val input: InputStream) {
        private val buf = ByteArray(BUF)
        private var pos = 0
        private var lim = 0
        var consumed = 0L; private set

        private fun fill(): Boolean {
            if (pos < lim) return true
            pos = 0; lim = input.read(buf).coerceAtLeast(0)
            return lim > 0
        }

        fun more(): Boolean = fill()
        fun u8(): Int { if (!fill()) throw Malformed(); consumed++; return buf[pos++].toInt() and 0xFF }
        fun bytes(n: Int): ByteArray = ByteArray(n).also { a -> var k = 0; while (k < n) { if (!fill()) throw Malformed()
            val c = minOf(n - k, lim - pos); System.arraycopy(buf, pos, a, k, c); pos += c; k += c; consumed += c } }
        /** Copies [n] bytes to [out] (null: skips them). */
        fun copy(n: Long, out: OutputStream?) {
            var left = n
            while (left > 0) { if (!fill()) throw Malformed()
                val c = minOf(left, (lim - pos).toLong()).toInt(); out?.write(buf, pos, c); pos += c; left -= c; consumed += c }
        }
        /** Copies bytes to [out] up to the next 0xFF, which is consumed but not written. */
        fun copyToFF(out: OutputStream) {
            while (true) {
                if (!fill()) throw Malformed()
                var i = pos
                while (i < lim && buf[i] != 0xFF.toByte()) i++
                out.write(buf, pos, i - pos); consumed += i - pos
                if (i < lim) { pos = i + 1; consumed++; return }
                pos = lim
            }
        }
    }

    private val ICC = "ICC_PROFILE\u0000".toByteArray(Charsets.ISO_8859_1)

    private fun ByteArray.startsWith(p: ByteArray) = size >= p.size && p.indices.all { this[it] == p[it] }

    private val JFIF = "JFIF\u0000".toByteArray(Charsets.ISO_8859_1)

    /**
     * JPEG allow-list: the segment body to write, or null to drop it. APP0 only as a JFIF header, its thumbnail cut
     * (0×0); APP2 ICC_PROFILE, APP14 (Adobe) and non-APP markers; other APPn (EXIF, XMP, MPF, IPTC, JFXX…) and COM go.
     */
    private fun jpegKept(marker: Int, body: ByteArray): ByteArray? = when (marker) {
        0xE0 -> if (body.size >= 14 && body.startsWith(JFIF)) body.copyOf(14).also { it[12] = 0; it[13] = 0 } else null
        0xEE -> body
        0xE2 -> body.takeIf { it.startsWith(ICC) }
        in 0xE1..0xEF, 0xFE -> null
        else -> body
    }

    /**
     * Copies a JPEG keeping only allowed segments. Inside entropy-coded data FF00 and RSTn are data; any other marker
     * (DHT/SOS between progressive scans…) goes through the same rule; EOI ends the copy, so trailers (motion-photo
     * video, MPF secondary images) are cut.
     */
    private fun jpegBare(src: Src, out: OutputStream) {
        if (src.u8() != 0xFF || src.u8() != 0xD8) throw Malformed()
        out.write(0xFF); out.write(0xD8)
        var inScan = false
        while (true) {
            var m: Int
            if (inScan) {
                src.copyToFF(out)
                m = src.u8()
                while (m == 0xFF) m = src.u8()
                if (m == 0x00 || m == 0x01 || m in 0xD0..0xD7) { out.write(0xFF); out.write(m); continue }
            } else {
                if (src.u8() != 0xFF) continue // stray byte between segments
                m = src.u8()
                while (m == 0xFF) m = src.u8() // fill bytes
                if (m == 0x00) throw Malformed()
                if (m == 0x01 || m in 0xD0..0xD7) { out.write(0xFF); out.write(m); continue } // no length
            }
            if (m == 0xD9) {
                if (!inScan) throw Malformed() // no image data
                out.write(0xFF); out.write(0xD9); return
            }
            if (m == 0xD8) throw Malformed()
            val len = (src.u8() shl 8) or src.u8()
            if (len < 2) throw Malformed()
            val body = src.bytes(len - 2) // at most 64 KiB
            jpegKept(m, body)?.let { k ->
                val n = k.size + 2
                out.write(0xFF); out.write(m); out.write(n shr 8); out.write(n and 0xFF); out.write(k)
            }
            if (m == 0xDA) inScan = true
        }
    }

    private val PNG_SIG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A)
    private val PNG_DROP = setOf("eXIf", "tEXt", "zTXt", "iTXt")

    /** Copies a PNG without eXIf and tEXt/zTXt/iTXt (XMP, free text) chunks, up to and including IEND. */
    private fun pngBare(src: Src, out: OutputStream) {
        val sig = src.bytes(8)
        if (!sig.contentEquals(PNG_SIG)) throw Malformed()
        out.write(sig)
        while (true) {
            val head = src.bytes(8)
            val len = ByteBuffer.wrap(head, 0, 4).int
            if (len < 0) throw Malformed()
            val type = String(head, 4, 4, Charsets.ISO_8859_1)
            val keep = type !in PNG_DROP
            if (keep) out.write(head)
            src.copy(len + 4L, if (keep) out else null) // data + CRC
            if (type == "IEND") return
        }
    }

    /**
     * Copies a WebP without `EXIF` and `XMP ` chunks and their VP8X flags; chunks are read up to
     * min(file size, 8 + RIFF size). The caller patches the RIFF size afterwards.
     */
    private fun webpBare(src: Src, out: OutputStream, fileSize: Long) {
        val head = src.bytes(12)
        if (String(head, 0, 4, Charsets.ISO_8859_1) != "RIFF" || String(head, 8, 4, Charsets.ISO_8859_1) != "WEBP") throw Malformed()
        val riff = ByteBuffer.wrap(head, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
        val end = minOf(fileSize, 8 + riff)
        out.write(head)
        var chunks = 0
        while (src.consumed + 8 <= end) {
            val ch = src.bytes(8)
            val type = String(ch, 0, 4, Charsets.ISO_8859_1)
            val len = ByteBuffer.wrap(ch, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val padded = len + (len and 1)
            if (src.consumed + padded > end) throw Malformed()
            chunks++
            when (type) {
                "EXIF", "XMP " -> src.copy(padded, null)
                "VP8X" -> {
                    if (padded > 64) throw Malformed()
                    val body = src.bytes(padded.toInt())
                    if (body.isEmpty()) throw Malformed()
                    body[0] = (body[0].toInt() and (0x08 or 0x04).inv()).toByte()
                    out.write(ch); out.write(body)
                }
                else -> { out.write(ch); src.copy(padded, out) }
            }
        }
        if (chunks == 0) throw Malformed()
    }
}
