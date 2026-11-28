package app.ottermsg.core.data.media

import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * D147: removes location and camera identity from an original photo in place; pixels untouched. Clearing tags with
 * ExifInterface 1.3.7 keeps the embedded thumbnail and leaves XMP alone (it lives outside EXIF), so every metadata
 * block is dropped at the container level (JPEG APP1/APP13, PNG eXIf and text chunks, WebP `EXIF`/`XMP `) and only
 * the harmless tags in [KEEP] (orientation first) are written back with ExifInterface.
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

    /** Cleans [file] (of header type [mime]) in place; [Result.Unsupported] leaves it untouched. */
    fun strip(file: File, mime: String): Result {
        if (!cleanable(mime)) return Result.Unsupported
        val kept = runCatching { ExifInterface(file).let { e -> KEEP.mapNotNull { t -> e.getAttribute(t)?.let { t to it } } } }
            .getOrDefault(emptyList())
        val b = file.readBytes()
        val bare = when (mime) {
            "image/jpeg" -> jpegBare(b)
            "image/png" -> pngBare(b)
            else -> webpBare(b)
        } ?: throw IOException("malformed $mime")
        val tmp = File(file.parentFile, file.name + ".strip")
        try {
            tmp.writeBytes(bare)
            if (kept.isNotEmpty()) ExifInterface(tmp).apply { kept.forEach { (t, v) -> setAttribute(t, v) }; saveAttributes() }
            if (!tmp.renameTo(file)) throw IOException("can't replace ${file.name}")
        } finally { tmp.delete() }
        return Result.Stripped
    }

    /** The JPEG without APP1 (EXIF, XMP) and APP13 (IPTC) segments; everything from SOS on is copied as is. */
    private fun jpegBare(b: ByteArray): ByteArray? {
        if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return null
        val out = ByteArrayOutputStream(b.size).apply { write(b, 0, 2) }
        var i = 2
        while (true) {
            if (i + 4 > b.size || b[i] != 0xFF.toByte()) return null
            val marker = b[i + 1].toInt() and 0xFF
            if (marker == 0xFF) { i++; continue } // fill byte
            if (marker == 0xDA) break // SOS: image data follows
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (len < 2 || i + 2 + len > b.size) return null
            if (marker != 0xE1 && marker != 0xED) out.write(b, i, 2 + len)
            i += 2 + len
        }
        out.write(b, i, b.size - i)
        return out.toByteArray()
    }

    /** The PNG without eXIf and tEXt/zTXt/iTXt (XMP, free text) chunks. */
    private fun pngBare(b: ByteArray): ByteArray? {
        if (b.size < 8) return null
        val out = ByteArrayOutputStream(b.size).apply { write(b, 0, 8) }
        var i = 8
        while (i + 12 <= b.size) {
            val len = ByteBuffer.wrap(b, i, 4).int
            if (len < 0 || i + 12L + len > b.size) return null
            val type = String(b, i + 4, 4, Charsets.ISO_8859_1)
            if (type !in PNG_DROP) out.write(b, i, 12 + len)
            i += 12 + len
        }
        out.write(b, i, b.size - i)
        return out.toByteArray()
    }

    private val PNG_DROP = setOf("eXIf", "tEXt", "zTXt", "iTXt")

    /** The WebP without `EXIF` and `XMP ` chunks; the VP8X flags for them are cleared. */
    private fun webpBare(b: ByteArray): ByteArray? {
        if (b.size < 12 || String(b, 0, 4, Charsets.ISO_8859_1) != "RIFF" || String(b, 8, 4, Charsets.ISO_8859_1) != "WEBP") return null
        val out = ByteArrayOutputStream(b.size).apply { write(b, 0, 12) }
        var i = 12
        while (i + 8 <= b.size) {
            val len = ByteBuffer.wrap(b, i + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val padded = len.toLong() + (len and 1)
            if (len < 0 || i + 8L + padded > b.size) return null
            val type = String(b, i, 4, Charsets.ISO_8859_1)
            if (type != "EXIF" && type != "XMP ") out.write(b, i, 8 + padded.toInt())
            i += 8 + padded.toInt()
        }
        val r = out.toByteArray()
        ByteBuffer.wrap(r).order(ByteOrder.LITTLE_ENDIAN).putInt(4, r.size - 8)
        if (r.size >= 21 && String(r, 12, 4, Charsets.ISO_8859_1) == "VP8X") r[20] = (r[20].toInt() and (0x08 or 0x04).inv()).toByte()
        return r
    }
}
