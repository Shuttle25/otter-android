package app.ottermsg.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Roborazzi captures of the call rows («Экономить трафик в видеозвонках»), light and dark; PNGs stay under build/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class CallSettingsScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(mode: ThemeMode, saver: Boolean, name: String) {
        compose.setContent {
            OtterTheme(mode) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column { CallSettingsRows(true, {}, fsiBlocked = false, onFsiFix = {}, saver = saver, onSaver = {}) }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun saverRowLight() = capture(ThemeMode.LIGHT, saver = true, "settings_video_saver_light")
    @Test fun saverRowDark() = capture(ThemeMode.DARK, saver = true, "settings_video_saver_dark")
}
