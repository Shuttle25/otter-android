package app.ottermsg.core.data.media

import app.ottermsg.core.data.media.CropGeometry.Handle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CropGeometryTest {
    private fun eq(a: NRect, b: NRect, tol: Float = 1e-4f) =
        assertTrue("$a != $b", abs(a.left - b.left) < tol && abs(a.top - b.top) < tol && abs(a.right - b.right) < tol && abs(a.bottom - b.bottom) < tol)

    @Test fun forRatio_isLargestCentred() {
        eq(CropGeometry.forRatio(1f, 400, 200), NRect(0.25f, 0f, 0.75f, 1f))
        eq(CropGeometry.forRatio(16f / 9f, 1000, 1000), NRect(0f, 0.21875f, 1f, 0.78125f))
        eq(CropGeometry.forRatio(null, 10, 10), NRect.FULL)
    }

    @Test fun freeDrag_clampsToPhotoAndMinimum() {
        val c = CropGeometry.drag(NRect.FULL, Handle.LEFT, -50f, 0f, null, 1000, 800)
        eq(c, NRect.FULL)                                     // can't leave the photo
        val m = CropGeometry.drag(NRect.FULL, Handle.RIGHT, -5000f, 0f, null, 1000, 800)
        assertEquals(0.064f, m.width, 1e-4f)                  // min = max(5 % of 1000, 64 px) = 64 px
        val mv = CropGeometry.drag(NRect(0.1f, 0.1f, 0.5f, 0.5f), Handle.MOVE, 10_000f, -10_000f, null, 1000, 800)
        eq(mv, NRect(0.6f, 0f, 1f, 0.4f))                      // moved as far as possible, size kept
    }

    @Test fun ratioDrag_keepsRatioFromEveryHandle() {
        val w = 1200; val h = 900; val ratio = 4f / 3f
        val start = CropGeometry.forRatio(ratio, w, h)
        for (hd in Handle.values().filter { it != Handle.MOVE }) for ((dx, dy) in listOf(-300f to -40f, 200f to 500f, -10f to 10f)) {
            val c = CropGeometry.drag(start, hd, dx, dy, ratio, w, h)
            assertEquals("$hd $dx $dy", ratio, c.width * w / (c.height * h), 0.01f)
            assertTrue("$hd inside", c.left >= -1e-4f && c.top >= -1e-4f && c.right <= 1.0001f && c.bottom <= 1.0001f)
        }
    }

    @Test fun rotateFourTimesAndFlipTwice_isIdentity() {
        val e = PhotoEdit(crop = NRect(0.1f, 0.2f, 0.6f, 0.9f))
        var r = e
        repeat(4) { r = CropGeometry.rotateCcw(r) }
        assertEquals(e, r.copy(crop = r.crop.rounded()))
        eq(CropGeometry.flip(CropGeometry.flip(e)).crop, e.crop)
        var f = CropGeometry.flip(e); repeat(4) { f = CropGeometry.rotateCcw(f) }
        assertEquals(0, f.rotation); assertTrue(f.flipH)
    }

    @Test fun rotateCcw_movesCropWithPicture() {
        // a crop in the top-right corner ends in the top-left after one counter-clockwise turn
        val r = CropGeometry.rotateCcw(PhotoEdit(crop = NRect(0.5f, 0f, 1f, 0.5f)))
        assertEquals(1, r.rotation); eq(r.crop, NRect(0f, 0f, 0.5f, 0.5f))
    }

    @Test fun toSource_inversesEveryCombination() {
        // forward map of a display point for k CCW turns then mirror, and its inverse through toSource
        fun fwd(x: Float, y: Float, k: Int, flip: Boolean): Pair<Float, Float> {
            var p = x to y
            repeat(k) { p = p.second to 1f - p.first }
            return if (flip) 1f - p.first to p.second else p
        }
        val src = NRect(0.1f, 0.2f, 0.4f, 0.7f)
        for (k in 0..3) for (flip in listOf(false, true)) {
            val a = fwd(src.left, src.top, k, flip); val b = fwd(src.right, src.bottom, k, flip)
            val display = NRect(minOf(a.first, b.first), minOf(a.second, b.second), maxOf(a.first, b.first), maxOf(a.second, b.second))
            eq(CropGeometry.toSource(display, k, flip), src)
        }
    }

    @Test fun encodeDecode() {
        val e = PhotoEdit(3, true, NRect(0.125f, 0.25f, 0.5f, 1f))
        assertEquals(e, PhotoEdit.decode(e.encode()))
        assertNull(PhotoEdit.decode("x"))
        assertNull(PhotoEdit.decode("1,1,0.9,0,0.1,1"))      // left > right
        assertTrue(PhotoEdit().isIdentity)
    }

    private fun NRect.rounded() = NRect(left.r(), top.r(), right.r(), bottom.r())
    private fun Float.r() = Math.round(this * 1e4f) / 1e4f
}
