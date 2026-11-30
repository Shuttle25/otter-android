package app.ottermsg.core.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** D162: [OtterAvatar] draws a person's photo from [LocalAvatarPhotos]; groups, news and family stay as they were. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class OtterAvatarPhotoTest {
    @get:Rule val compose = createComposeRule()

    private class MapPhotos : AvatarPhotos {
        val map = mutableStateMapOf<String, ImageBitmap>()
        override fun small(userId: ByteArray): ImageBitmap? = map[userId.toHexKey()]
    }

    private val anna = ByteArray(16) { 1 }
    private val boris = ByteArray(16) { 2 }

    private fun photo(): ImageBitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
        .asImageBitmap()

    @Test fun photoForAPersonWithOne_initialsOtherwise_recomposesOnChange() {
        val photos = MapPhotos().apply { map[anna.toHexKey()] = photo() }
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            CompositionLocalProvider(LocalAvatarPhotos provides photos) {
                Row {
                    OtterAvatar("Анна", anna, size = 48.dp)
                    OtterAvatar("Борис", boris, size = 48.dp)
                }
            }
        } }
        compose.onAllNodesWithTag(AVATAR_PHOTO_TAG).assertCountEquals(1)
        compose.onAllNodesWithTag(AVATAR_INITIALS_TAG, useUnmergedTree = true).assertCountEquals(1)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m16_avatar_photo.png")

        compose.runOnIdle { photos.map[boris.toHexKey()] = photo() }        // a photo arrives
        compose.onAllNodesWithTag(AVATAR_PHOTO_TAG).assertCountEquals(2)
        compose.runOnIdle { photos.map.clear() }                             // both removed
        compose.onAllNodesWithTag(AVATAR_PHOTO_TAG).assertCountEquals(0)
        compose.onAllNodesWithTag(AVATAR_INITIALS_TAG, useUnmergedTree = true).assertCountEquals(2)
    }

    @Test fun newsAndFamilyIgnorePhotos() {
        val photos = MapPhotos().apply { map[anna.toHexKey()] = photo() }
        compose.setContent { OtterTheme(ThemeMode.LIGHT) {
            CompositionLocalProvider(LocalAvatarPhotos provides photos) {
                Row {
                    OtterAvatar("Новости", anna, news = true)
                    OtterAvatar("Семья", anna, family = true)
                }
            }
        } }
        compose.onAllNodesWithTag(AVATAR_PHOTO_TAG).assertCountEquals(0)
    }

    @Test fun noProviderMeansInitials() {
        compose.setContent { OtterTheme(ThemeMode.LIGHT) { OtterAvatar("Анна", anna) } }
        compose.onAllNodesWithTag(AVATAR_PHOTO_TAG).assertCountEquals(0)
        compose.onAllNodesWithTag(AVATAR_INITIALS_TAG, useUnmergedTree = true).assertCountEquals(1)
    }
}
