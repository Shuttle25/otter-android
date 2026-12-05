package app.ottermsg.feature.groups

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** M18 Task 7: New group, 360 dp, font 1.3. SHOT_SET=before records the before set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class M18T7ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(mode: ThemeMode, name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers("+w360dp-h640dp")
        RuntimeEnvironment.setFontScale(1.3f)
        compose.setContent { OtterTheme(mode) { content() } }
        val set = System.getenv("SHOT_SET") ?: "after"
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$set/${name}_${mode.name.lowercase()}_360_f13.png")
    }

    @androidx.compose.runtime.Composable private fun group() = NewGroupScreen(NewGroupUi(name = "Семья", contacts = listOf(
        PickContact(ByteArray(16) { 1 }, "Анна", "anna", true), PickContact(ByteArray(16) { 2 }, "Борис", "boris", false)), selectedCount = 1),
        onBack = {}, onName = {}, onFamily = {}, onQuery = {}, onToggle = {}, onCreate = {})

    @Test fun newgroup_light() = capture(ThemeMode.LIGHT, "newgroup") { group() }
    @Test fun newgroup_dark() = capture(ThemeMode.DARK, "newgroup") { group() }
}
