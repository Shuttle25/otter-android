package app.ottermsg.feature.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import app.ottermsg.core.data.media.SharedCounts
import app.ottermsg.core.ui.components.AvatarPhotos
import app.ottermsg.core.ui.components.LocalAvatarPhotos
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import app.ottermsg.core.ui.components.MediaPreview
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** D162: the full-screen profile photo and how the contact profile opens it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class AvatarViewerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val anna = ByteArray(16) { (it * 17).toByte() }

    private fun portrait(edge: Int): ImageBitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this); val p = Paint(Paint.ANTI_ALIAS_FLAG); val k = edge / 256f
        c.drawColor(0xFF9EC5E8.toInt())
        p.color = 0xFF5A3A22.toInt(); c.drawCircle(128f * k, 110f * k, 70f * k, p)
        p.color = 0xFFF1C9A5.toInt(); c.drawCircle(128f * k, 125f * k, 58f * k, p); c.drawOval(48f * k, 200f * k, 208f * k, 330f * k, p)
    }.asImageBitmap()

    @Test fun viewer_closeButtonBackAndPinch() {
        var closed = 0
        compose.setContent { OtterTheme(ThemeMode.LIGHT) { AvatarViewerScreen(portrait(640)) { closed++ } } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m16_viewer.png")
        compose.onNodeWithTag(AVATAR_VIEWER_IMAGE_TAG).performTouchInput {
            pinch(center - Offset(20f, 0f), center - Offset(200f, 0f), center + Offset(20f, 0f), center + Offset(200f, 0f))
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m16_viewer_zoomed.png")
        compose.onNodeWithContentDescription("Закрыть").performClick()
        assertEquals(1, closed)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(2, closed)
    }

    @Test fun routes() {
        assertEquals("avatar/00112233445566778899aabbccddeeff", MediaRoutes.avatar(anna))
        assertArrayEquals(anna, MediaRoutes.userId("00112233445566778899aabbccddeeff"))
        assertNull(MediaRoutes.userId(null))
        assertNull(MediaRoutes.userId("0011"))
        assertNull(MediaRoutes.userId("zz112233445566778899aabbccddeeff"))
        assertNull(MediaRoutes.userId("00112233445566778899AABBCCDDEEFF"))
    }

    private val ui = ContactProfileUi(loaded = true, name = "Анна Петрова", username = "anna", seed = anna, canCall = true,
        counts = SharedCounts(0, 0, 0, 0))

    @Test fun contactProfileOpensThePhotoOnlyWhenThereIsOne() {
        var opened = 0
        val photos = object : AvatarPhotos { override fun small(userId: ByteArray) = if (userId.contentEquals(anna)) portrait(256) else null }
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            CompositionLocalProvider(LocalAvatarPhotos provides photos) {
                ContactProfileScreen(ui, emptyList<MediaPreview>(), onBack = {}, onCall = {}, onToggleMute = {}, onOpenMedia = {},
                    onOpenAvatar = { opened++ })
            }
        } }
        compose.onNodeWithContentDescription("Фото профиля").performClick()
        assertEquals(1, opened)
    }

    @Test fun contactProfileWithoutPhotoHasNoViewer() {
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            ContactProfileScreen(ui, emptyList(), onBack = {}, onCall = {}, onToggleMute = {}, onOpenMedia = {})
        } }
        compose.onNodeWithTag(CONTACT_AVATAR_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Фото профиля").assertDoesNotExist()
    }
}
