package app.ottermsg.core.data.media

import android.graphics.BitmapFactory
import app.ottermsg.core.data.media.IncomingAttachments.MAX_THUMB_SIDE

/** Spec rule 5: a JPEG of at most [MAX_THUMB_SIDE] px a side (read from its header before decoding) that decodes. */
object AndroidThumbDecoder : ThumbDecoder {
    override fun decodes(jpeg: ByteArray): Boolean = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outMimeType != "image/jpeg" || bounds.outWidth !in 1..MAX_THUMB_SIDE || bounds.outHeight !in 1..MAX_THUMB_SIDE) return false
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.also { it.recycle() } != null
    }.getOrDefault(false)
}
