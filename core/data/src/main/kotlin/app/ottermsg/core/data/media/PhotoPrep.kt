package app.ottermsg.core.data.media

import java.io.File

/**
 * Photo policy (D47): re-encode as JPEG, long edge ≤ 2560 px (never upscaled), orientation applied, quality 85,
 * **no metadata** (Bitmap.compress writes none, so EXIF/GPS never leave the phone); a ≤ 4 KiB 64 px thumbnail.
 * DSK1: the phone's implementation is AndroidPhotoPrep (src/android).
 */
interface PhotoPrep {
    class Prepared(val jpeg: ByteArray, val width: Int, val height: Int, val thumb: ByteArray)
    class Unreadable : Exception("photo can't be decoded")

    fun prepare(source: File, maxEdge: Int = MAX_EDGE): Prepared

    /** D147: an original-quality photo's 64 px thumbnail and its displayed (oriented) size; the file is not changed. */
    class Thumb(val width: Int, val height: Int, val thumb: ByteArray)

    fun thumb(source: File): Thumb

    companion object {
        const val MAX_EDGE = 2560
        const val QUALITY = 85
        const val THUMB_EDGE = 64
        const val THUMB_MAX = 4096
    }
}
