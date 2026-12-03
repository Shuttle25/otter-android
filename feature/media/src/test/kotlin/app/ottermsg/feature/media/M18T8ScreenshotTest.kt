package app.ottermsg.feature.media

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

/** M18 Task 8: the four empty Shared media tabs, 360 dp, font 1.3. SHOT_SET=before records the before set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class M18T8ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(mode: ThemeMode, tab: MediaTab) {
        RuntimeEnvironment.setQualifiers("+w360dp-h640dp")
        RuntimeEnvironment.setFontScale(1.3f)
        compose.setContent {
            OtterTheme(mode) {
                SharedMediaScreen("Анна Петрова", tab, emptyList(), emptyList(), "", emptyList(), emptyList(), onBack = {})
            }
        }
        val set = System.getenv("SHOT_SET") ?: "after"
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$set/empty_${tab.name.lowercase()}_${mode.name.lowercase()}_360_f13.png")
    }

    @Test fun photos_light() = capture(ThemeMode.LIGHT, MediaTab.PHOTOS)
    @Test fun photos_dark() = capture(ThemeMode.DARK, MediaTab.PHOTOS)
    @Test fun files_light() = capture(ThemeMode.LIGHT, MediaTab.FILES)
    @Test fun files_dark() = capture(ThemeMode.DARK, MediaTab.FILES)
    @Test fun links_light() = capture(ThemeMode.LIGHT, MediaTab.LINKS)
    @Test fun links_dark() = capture(ThemeMode.DARK, MediaTab.LINKS)
    @Test fun places_light() = capture(ThemeMode.LIGHT, MediaTab.PLACES)
    @Test fun places_dark() = capture(ThemeMode.DARK, MediaTab.PLACES)
}
