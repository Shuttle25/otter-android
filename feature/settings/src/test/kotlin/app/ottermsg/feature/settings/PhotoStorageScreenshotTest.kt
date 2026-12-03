package app.ottermsg.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ottermsg.core.data.push.PushMode
import app.ottermsg.core.data.settings.Settings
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

/** M18 Task 6: Photos and storage, light/dark x 360/411 dp x font 1.0/1.3. SHOT_SET=before records the before set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class PhotoStorageScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(mode: ThemeMode, width: Int, font: Float, name: String) {
        RuntimeEnvironment.setQualifiers("+w${width}dp-h640dp")
        RuntimeEnvironment.setFontScale(font)
        compose.setContent {
            OtterTheme(mode) {
                PhotoStorageScreen(Settings.AUTO_WIFI, save = false, sizes = 5_000L to 123_000L, onBack = {}, onAuto = {},
                    onSave = {}, onClear = {})
            }
        }
        val set = System.getenv("SHOT_SET") ?: "after"
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$set/photostorage_$name.png")
    }

    @Test fun light_360_f10() = capture(ThemeMode.LIGHT, 360, 1.0f, "light_360_f10")
    @Test fun light_360_f13() = capture(ThemeMode.LIGHT, 360, 1.3f, "light_360_f13")
    @Test fun light_411_f10() = capture(ThemeMode.LIGHT, 411, 1.0f, "light_411_f10")
    @Test fun light_411_f13() = capture(ThemeMode.LIGHT, 411, 1.3f, "light_411_f13")
    @Test fun dark_360_f10() = capture(ThemeMode.DARK, 360, 1.0f, "dark_360_f10")
    @Test fun dark_360_f13() = capture(ThemeMode.DARK, 360, 1.3f, "dark_360_f13")
    @Test fun dark_411_f10() = capture(ThemeMode.DARK, 411, 1.0f, "dark_411_f10")
    @Test fun dark_411_f13() = capture(ThemeMode.DARK, 411, 1.3f, "dark_411_f13")
}
