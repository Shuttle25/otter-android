package app.ottermsg.core.data.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34]) // on 26 Robolectric's region decoder returns a blank bitmap; on 34 it is unavailable, so the decode-and-cut fallback is tested
class PhotoPrepEditTest {
    @get:Rule val tmp = TemporaryFolder()
    private val prep = AndroidPhotoPrep()

    /** 400×300: TL red, TR green, BL blue, BR yellow; optional EXIF orientation and a GPS tag. */
    private fun quadrants(orientation: Int = ExifInterface.ORIENTATION_NORMAL): File {
        val b = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val p = Paint()
        fun fill(l: Int, t: Int, col: Int) { p.color = col; c.drawRect(l.toFloat(), t.toFloat(), l + 200f, t + 150f, p) }
        fill(0, 0, Color.RED); fill(200, 0, Color.GREEN); fill(0, 150, Color.BLUE); fill(200, 150, Color.YELLOW)
        val f = tmp.newFile("q${System.nanoTime()}.jpg")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        ExifInterface(f).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "55/1,45/1,0/1"); setAttribute(ExifInterface.TAG_MAKE, "TestCam")
            saveAttributes()
        }
        return f
    }

    private fun decode(p: PhotoPrep.Prepared): Bitmap = BitmapFactory.decodeByteArray(p.jpeg, 0, p.jpeg.size)
    /** Dominant colour name at a fractional position (JPEG is lossy: compare channels coarsely). */
    private fun at(b: Bitmap, fx: Float, fy: Float): String {
        val c = b.getPixel((fx * (b.width - 1)).toInt(), (fy * (b.height - 1)).toInt())
        val r = Color.red(c) > 128; val g = Color.green(c) > 128; val bl = Color.blue(c) > 128
        return when { r && g -> "Y"; r -> "R"; g -> "G"; bl -> "B"; else -> "?" }
    }
    private fun corners(b: Bitmap) = listOf(at(b, .1f, .1f), at(b, .9f, .1f), at(b, .1f, .9f), at(b, .9f, .9f)).joinToString("")

    @Test fun cropRightHalf() {
        val out = prep.prepare(quadrants(), 2560, PhotoEdit(crop = NRect(0.5f, 0f, 1f, 1f)), 90)
        assertEquals(200, out.width); assertEquals(300, out.height)
        assertEquals("GGYY", corners(decode(out)))
    }

    @Test fun oneCcwTurn() {
        val out = prep.prepare(quadrants(), 2560, PhotoEdit(rotation = 1), 90)
        assertEquals(300, out.width); assertEquals(400, out.height)
        assertEquals("GYRB", corners(decode(out)))           // TR→TL, BR→TR, TL→BL, BL→BR
    }

    @Test fun mirror() {
        assertEquals("GRYB", corners(decode(prep.prepare(quadrants(), 2560, PhotoEdit(flipH = true), 90))))
    }

    @Test fun turnMirrorAndCrop_topLeftQuarterOfResult() {
        // after one CCW turn + mirror the picture is (TL..BR) Y G B R; its top-left quarter is all yellow
        val out = prep.prepare(quadrants(), 2560, PhotoEdit(1, true, NRect(0f, 0f, 0.5f, 0.5f)), 90)
        assertEquals("YYYY", corners(decode(out)))
    }

    @Test fun exifRotatedSource() {
        // ROTATE_90 (clockwise) shows the file turned: TL=B, TR=R, BL=Y, BR=G; crop the shown left half
        val out = prep.prepare(quadrants(ExifInterface.ORIENTATION_ROTATE_90), 2560, PhotoEdit(crop = NRect(0f, 0f, 0.5f, 1f)), 90)
        assertEquals(150, out.width); assertEquals(400, out.height)
        assertEquals("BBYY", corners(decode(out)))
    }

    @Test fun noMetadataAndMaxEdge() {
        val out = prep.prepare(quadrants(), 100, PhotoEdit(rotation = 2), 90)
        assertEquals(100, maxOf(out.width, out.height))
        val f = tmp.newFile("out.jpg").apply { writeBytes(out.jpeg) }
        val exif = ExifInterface(f)
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE)); assertNull(exif.getAttribute(ExifInterface.TAG_MAKE))
    }

    @Test fun identityEdit_isTheUsualPrepare() {
        val f = quadrants()
        assertEquals(prep.prepare(f).width, prep.prepare(f, PhotoPrep.MAX_EDGE, PhotoEdit(), PhotoPrep.QUALITY).width)
    }
}
