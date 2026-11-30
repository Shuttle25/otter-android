package app.ottermsg.core.data.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Build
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
    override fun prepare(source: File, maxEdge: Int): Prepared = prepareQuality(source, maxEdge, QUALITY)

    override fun prepare(source: File, maxEdge: Int, edit: PhotoEdit?, quality: Int): Prepared {
        if (edit == null || edit.isIdentity) return prepareQuality(source, maxEdge, quality)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)
        val w = bounds.outWidth; val h = bounds.outHeight
        if (w <= 0 || h <= 0) throw Unreadable()
        val degrees = runCatching { ExifInterface(source).rotationDegrees }.getOrDefault(0)
        val turns = (CropGeometry.exifTurns(degrees) + edit.rotation) % 4
        val s = CropGeometry.toSource(edit.crop, turns, edit.flipH)
        val rect = Rect((s.left * w).roundToInt().coerceIn(0, w - 1), (s.top * h).roundToInt().coerceIn(0, h - 1),
            (s.right * w).roundToInt().coerceIn(1, w), (s.bottom * h).roundToInt().coerceIn(1, h))
        if (rect.width() <= 0 || rect.height() <= 0) throw Unreadable()
        var sample = 1
        while (max(rect.width(), rect.height()) / (sample * 2) >= maxEdge) sample *= 2
        val region = decodeRegion(source, rect, sample) ?: decodeByCut(source, rect, sample) ?: throw Unreadable()
        val m = Matrix().apply { postRotate(-90f * turns); if (edit.flipH) postScale(-1f, 1f) }
        val turned = Bitmap.createBitmap(region, 0, 0, region.width, region.height, m, true)
        if (turned !== region) region.recycle()
        val scaled = scaleDown(turned, maxEdge)
        return Prepared(compress(scaled, quality), scaled.width, scaled.height, thumbnail(scaled))
    }

    private fun decodeRegion(source: File, rect: Rect, sample: Int): Bitmap? = runCatching {
        @Suppress("DEPRECATION")
        val d = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(source.path)
                else BitmapRegionDecoder.newInstance(source.path, false)
        try { d?.decodeRegion(rect, BitmapFactory.Options().apply { inSampleSize = sample }) } finally { d?.recycle() }
    }.getOrNull()

    /** Formats the region decoder can't read (some HEIF): decode the whole file sampled, then cut. */
    private fun decodeByCut(source: File, rect: Rect, sample: Int): Bitmap? = runCatching {
        val full = BitmapFactory.decodeFile(source.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val l = rect.left / sample; val t = rect.top / sample
        val cw = (rect.width() / sample).coerceIn(1, full.width - l); val ch = (rect.height() / sample).coerceIn(1, full.height - t)
        Bitmap.createBitmap(full, l, t, cw, ch).also { if (it !== full) full.recycle() }
    }.getOrNull()

    private fun prepareQuality(source: File, maxEdge: Int, quality: Int): Prepared {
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
        return Prepared(compress(scaled, quality), scaled.width, scaled.height, thumbnail(scaled))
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
