package app.ottermsg.core.data.avatar

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** D162: [JpegHeader] on real encoder output (Android's Bitmap.compress). Robolectric, so not in jvm-tests.txt. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JpegHeaderBitmapTest {
    private fun jpeg(w: Int, h: Int): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(40, 120, 200))
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    @Test fun realJpegs() {
        assertEquals(640 to 640, JpegHeader.size(jpeg(640, 640)))
        assertEquals(100 to 80, JpegHeader.size(jpeg(100, 80)))
        assertEquals(4000 to 10, JpegHeader.size(jpeg(4000, 10)))
    }

    @Test fun avatarRulesOnRealJpegs() {
        assertTrue(AvatarRules.valid(jpeg(640, 640)))
        assertTrue(AvatarRules.valid(jpeg(100, 80)))
        assertTrue(AvatarRules.valid(jpeg(64, 64)))
        assertFalse(AvatarRules.valid(jpeg(4000, 10)))    // too wide and too thin
        assertFalse(AvatarRules.valid(jpeg(641, 640)))
        assertFalse(AvatarRules.valid(jpeg(63, 64)))
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        assertFalse(AvatarRules.valid(png))
    }
}
