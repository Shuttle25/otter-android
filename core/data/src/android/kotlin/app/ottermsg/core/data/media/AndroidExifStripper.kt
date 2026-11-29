package app.ottermsg.core.data.media

import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import app.ottermsg.core.data.media.ExifStripper.Companion.cleanable
import app.ottermsg.core.data.media.ExifStripper.Result
import java.io.File
import java.io.IOException

/**
 * D147: removes location and camera identity from an original photo in place; pixels untouched. Clearing tags with
 * ExifInterface 1.3.7 keeps the embedded thumbnail and leaves XMP alone (it lives outside EXIF), so the file is
 * streamed through an allow-list at the container level (JPEG: JFIF without its thumbnail, ICC, Adobe and image segments up to EOI; PNG:
 * all but eXIf and text chunks; WebP: all but `EXIF`/`XMP `) and only the harmless tags in [KEEP] (orientation first)
 * are written back with ExifInterface. Never reads the whole file into memory.
 */
object AndroidExifStripper : ExifStripper {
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
    override fun mimeOf(file: File): String? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        return o.outMimeType?.takeIf { o.outWidth > 0 && o.outHeight > 0 }
    }

    /**
     * Cleans [file] (of header type [mime]) in place, streaming through a temp file next to it. A type it can't clean or
     * a file it can't parse gives [Result.Unsupported] with [file] untouched; I/O errors (a full disk) are thrown.
     */
    override fun strip(file: File, mime: String): Result {
        if (!cleanable(mime)) return Result.Unsupported
        // ExifInterface reports Orientation "0" (undefined) for a file without one: nothing to keep then
        val kept = runCatching { ExifInterface(file).let { e -> KEEP.mapNotNull { t -> e.getAttribute(t)?.let { t to it } } } }
            .getOrDefault(emptyList()).filterNot { (t, v) -> t == ExifInterface.TAG_ORIENTATION && v == "0" }
        val tmp = File.createTempFile(file.name.padEnd(3, '_'), ".strip", file.parentFile)
        try {
            if (!ExifContainers.bare(file, tmp, mime)) return Result.Unsupported
            if (kept.isNotEmpty()) ExifInterface(tmp).apply { kept.forEach { (t, v) -> setAttribute(t, v) }; saveAttributes() }
            if (!tmp.renameTo(file)) throw IOException("can't replace ${file.name}")
        } finally { tmp.delete() }
        return Result.Stripped
    }
}
