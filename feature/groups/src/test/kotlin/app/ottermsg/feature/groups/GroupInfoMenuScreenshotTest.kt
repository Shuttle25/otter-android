package app.ottermsg.feature.groups

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** F5: the member menu (shared AnchoredMenu) still opens at the member row after the anchoring change. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class GroupInfoMenuScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun member(seed: Int, name: String, admin: Boolean = false, me: Boolean = false) =
        MemberUi(ByteArray(16) { seed.toByte() }, name, admin, me)

    private val ui = GroupInfoUi(loaded = true, groupId = ByteArray(16) { 7 }, name = "Семья", iAmAdmin = true, members = listOf(
        member(1, "Вы", admin = true, me = true), member(2, "Мама"), member(3, "Борис"),
    ))

    private fun capture(mode: ThemeMode, name: String) {
        compose.setContent { OtterTheme(mode) { GroupInfoScreen(ui, false, {}, {}, GroupActions()) } }
        compose.onNodeWithContentDescription("Мама").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("$DIR/$name.png")
    }

    @Test fun memberMenuLight() = capture(ThemeMode.LIGHT, "group_member_menu_light")
    @Test fun memberMenuDark() = capture(ThemeMode.DARK, "group_member_menu_dark")

    private companion object { const val DIR = "build/outputs/roborazzi" }
}
