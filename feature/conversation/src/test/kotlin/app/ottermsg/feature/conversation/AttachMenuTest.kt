package app.ottermsg.feature.conversation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** D143: the composer's leading button is 📎 with «Фото» and «Местоположение»; the camera stays in the field. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class AttachMenuTest {
    @get:Rule val compose = createComposeRule()

    private fun composer(mode: ThemeMode = ThemeMode.LIGHT, picked: (String) -> Unit = {}) = compose.setContent {
        OtterTheme(mode) {
            Box(Modifier.height(220.dp)) {
                MessageComposer(text = "", sending = false, onText = {}, onSend = {},
                    onPickPhoto = { picked("photo") }, onTakePhoto = { picked("camera") }, onPickLocation = { picked("location") },
                    onPickFile = { picked("file") })
            }
        }
    }

    @Test fun attachMenuHasPhotoAndLocation() {
        var picked = ""
        composer { picked = it }
        compose.onNodeWithContentDescription("Прикрепить").performClick()
        compose.onNodeWithText("Фото").assertIsDisplayed()
        compose.onNodeWithText("Местоположение").performClick()
        assertEquals("location", picked)
        compose.onNodeWithText("Местоположение").assertDoesNotExist() // the menu closed
    }

    /** D147: «Фото», «Файл», «Местоположение» in that order; «Файл» opens the document picker. */
    @Test fun attachMenuHasFileBetweenPhotoAndLocation() {
        var picked = ""
        composer { picked = it }
        compose.onNodeWithContentDescription("Прикрепить").performClick()
        val tops = listOf("Фото", "Файл", "Местоположение").map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        assertEquals(3, tops.toSet().size)
        compose.onNodeWithText("Файл").performClick()
        assertEquals("file", picked)
    }

    @Test fun photoItemOpensTheGalleryAndCameraStaysInTheField() {
        val picked = mutableListOf<String>()
        composer { picked += it }
        compose.onNodeWithContentDescription("Прикрепить").performClick()
        compose.onNodeWithText("Фото").performClick()
        compose.onNodeWithContentDescription("Сделать снимок").performClick()
        assertEquals(listOf("photo", "camera"), picked)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun screenshots() {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        compose.setContent {
            OtterTheme(mode) {
                androidx.compose.material3.Surface {
                    Box(Modifier.height(220.dp)) {
                        MessageComposer(text = "", sending = false, onText = {}, onSend = {})
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("Прикрепить").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/attach_menu_light.png") // the menu is a popup: the whole screen
        mode = ThemeMode.DARK
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/attach_menu_dark.png")
    }
}

