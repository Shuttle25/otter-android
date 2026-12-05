package app.ottermsg.feature.conversation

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
import java.time.ZoneOffset

/** M18 Task 8: the empty pinned list, 360 dp, font 1.3. SHOT_SET=before records the before set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class M18T8ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(mode: ThemeMode) {
        RuntimeEnvironment.setQualifiers("+w360dp-h640dp")
        RuntimeEnvironment.setFontScale(1.3f)
        compose.setContent {
            OtterTheme(mode) { PinnedListScreen(PinnedListUi(loaded = true), {}, {}, { _, _ -> }, zone = ZoneOffset.UTC) }
        }
        val set = System.getenv("SHOT_SET") ?: "after"
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$set/empty_pinned_${mode.name.lowercase()}_360_f13.png")
    }

    @Test fun pinned_light() = capture(ThemeMode.LIGHT)
    @Test fun pinned_dark() = capture(ThemeMode.DARK)
}
