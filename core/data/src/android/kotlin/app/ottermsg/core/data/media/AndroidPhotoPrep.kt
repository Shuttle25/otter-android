package app.ottermsg.core.data.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import app.ottermsg.core.data.media.PhotoPrep.Companion.MAX_EDGE
import app.ottermsg.core.data.media.PhotoPrep.Companion.QUALITY
import app.ottermsg.core.data.media.PhotoPrep.Companion.THUMB_EDGE
import app.ottermsg.core.data.media.PhotoPrep.Companion.THUMB_MAX
import app.ottermsg.core.data.media.PhotoPrep.Prepared
import app.ottermsg.core.data.media.PhotoPrep.Thumb
import app.ottermsg.core.data.media.PhotoPrep.Unreadable
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.roundToInt

/** The phone's [PhotoPrep] (D47) with BitmapFactory, ExifInterface and Bitmap.compress (moved verbatim in DSK1). */
class AndroidPhotoPrep @Inject constructor() : PhotoPrep {
    override fun prepare(source: File, maxEdge: Int): Prepared {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw Unreadable()
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        val raw = BitmapFactory.decodeFile(source.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw Unreadable()
        val degrees = runCatching { ExifInterface(source).rotationDegrees }.getOrDefault(0)
        val rotated = rotate(raw, degrees)
        val scaled = scaleDown(rotated, maxEdge)
        return Prepared(compress(scaled, QUALITY), scaled.width, scaled.height, thumbnail(scaled))
    }

    override fun thumb(source: File): Thumb {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw Unreadable()
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= THUMB_EDGE * 4) sample *= 2
        val raw = BitmapFactory.decodeFile(source.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw Unreadable()
        val degrees = runCatching { ExifInterface(source).rotationDegrees }.getOrDefault(0)
        val turned = degrees == 90 || degrees == 270
        return Thumb(if (turned) bounds.outHeight else bounds.outWidth, if (turned) bounds.outWidth else bounds.outHeight,
            thumbnail(rotate(raw, degrees)))
    }

    private fun rotate(b: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return b
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    private fun scaleDown(b: Bitmap, maxEdge: Int): Bitmap {
        val long = max(b.width, b.height)
        if (long <= maxEdge) return b
        val f = maxEdge.toFloat() / long
        return Bitmap.createScaledBitmap(b, (b.width * f).roundToInt(), (b.height * f).roundToInt(), true)
    }

    private fun compress(b: Bitmap, q: Int): ByteArray =
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()

    private fun thumbnail(b: Bitmap): ByteArray {
        val small = scaleDown(b, THUMB_EDGE)
        for (q in intArrayOf(60, 45, 30, 15)) {
            val out = compress(small, q)
            if (out.size <= THUMB_MAX) return out
        }
        return compress(scaleDown(small, THUMB_EDGE / 2), 15)
    }
}
