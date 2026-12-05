package app.ottermsg.feature.conversation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F5: the long-press menu at the bubble, with the row highlighted, for a bubble at the top, middle and bottom of the
 * list; 360 / 411 dp, light and dark. `captureScreenRoboImage` draws every window, so the popup is in the picture.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageMenuScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(mode: ThemeMode, id: Long, name: String) {
        compose.setContent { OtterTheme(mode) { ConversationScreen(menuChat(), "", false, {}, {}, {}, {}, {}) } }
        compose.bubble(id).performTouchInput { longClick() }
        compose.waitForIdle()
        captureScreenRoboImage("$DIR/$name.png")
    }

    @Config(qualifiers = Q360) @Test fun top360Light() = capture(ThemeMode.LIGHT, TOP, "msg_menu_360_top_light")
    @Config(qualifiers = Q360) @Test fun middle360Light() = capture(ThemeMode.LIGHT, MIDDLE, "msg_menu_360_middle_light")
    @Config(qualifiers = Q360) @Test fun bottom360Light() = capture(ThemeMode.LIGHT, BOTTOM, "msg_menu_360_bottom_light")
    @Config(qualifiers = Q360) @Test fun top360Dark() = capture(ThemeMode.DARK, TOP, "msg_menu_360_top_dark")
    @Config(qualifiers = Q360) @Test fun middle360Dark() = capture(ThemeMode.DARK, MIDDLE, "msg_menu_360_middle_dark")
    @Config(qualifiers = Q360) @Test fun bottom360Dark() = capture(ThemeMode.DARK, BOTTOM, "msg_menu_360_bottom_dark")
    @Config(qualifiers = Q411) @Test fun top411Light() = capture(ThemeMode.LIGHT, TOP, "msg_menu_411_top_light")
    @Config(qualifiers = Q411) @Test fun middle411Light() = capture(ThemeMode.LIGHT, MIDDLE, "msg_menu_411_middle_light")
    @Config(qualifiers = Q411) @Test fun bottom411Light() = capture(ThemeMode.LIGHT, BOTTOM, "msg_menu_411_bottom_light")
    @Config(qualifiers = Q411) @Test fun top411Dark() = capture(ThemeMode.DARK, TOP, "msg_menu_411_top_dark")
    @Config(qualifiers = Q411) @Test fun middle411Dark() = capture(ThemeMode.DARK, MIDDLE, "msg_menu_411_middle_dark")
    @Config(qualifiers = Q411) @Test fun bottom411Dark() = capture(ThemeMode.DARK, BOTTOM, "msg_menu_411_bottom_dark")

    private companion object {
        const val DIR = "build/outputs/roborazzi"
        const val Q360 = "ru-w360dp-h640dp-xxhdpi"
        const val Q411 = "ru-w411dp-h731dp-xxhdpi"
    }
}
