package app.ottermsg.core.data.media

import java.io.File

/**
 * D147: removes location and camera identity from an original photo in place; pixels untouched.
 * DSK1: the phone's implementation is AndroidExifStripper (src/android); the container rules are documented there.
 */
interface ExifStripper {
    enum class Result { Stripped, Unsupported }

    /** The real type from the file header (never the picker's name), or null when it is not a decodable image. */
    fun mimeOf(file: File): String?

    /**
     * Cleans [file] (of header type [mime]) in place, streaming through a temp file next to it. A type it can't clean or
     * a file it can't parse gives [Result.Unsupported] with [file] untouched; I/O errors (a full disk) are thrown.
     */
    fun strip(file: File, mime: String): Result

    companion object {
        private val SUPPORTED = setOf("image/jpeg", "image/png", "image/webp")

        /** JPEG, PNG and WebP can be cleaned; anything else (HEIC, DNG…) makes the UI ask. */
        fun cleanable(mime: String) = mime in SUPPORTED
    }
}
