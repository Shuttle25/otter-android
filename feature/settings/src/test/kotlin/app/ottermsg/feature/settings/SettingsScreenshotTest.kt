package app.ottermsg.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ottermsg.core.network.ConnectionState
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

/** Roborazzi captures of the whole Settings list at 360/411 dp, font 1.0/1.3, light and dark; PNGs stay under build/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h1700dp-xxhdpi")
class SettingsScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(width: Int, font: String, mode: ThemeMode) {
        RuntimeEnvironment.setQualifiers("+w${width}dp-h1700dp")
        RuntimeEnvironment.setFontScale(font.toFloat())
        val ui = SettingsUi(
            ProfileHeader("Алиса", "alice", ByteArray(16) { it.toByte() }),
            onlineState(), fsiBlocked = true, backupNeedsUpdate = true,
        )
        compose.setContent { OtterTheme(mode) { SettingsScreen(ui, versionText = "Otter 0.21.0 (abc1234)") } }
        val theme = if (mode == ThemeMode.DARK) "dark" else "light"
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings_${width}_${font}_$theme.png")
    }

    @Test fun w360F10Light() = capture(360, "1.0", ThemeMode.LIGHT)
    @Test fun w360F10Dark() = capture(360, "1.0", ThemeMode.DARK)
    @Test fun w360F13Light() = capture(360, "1.3", ThemeMode.LIGHT)
    @Test fun w360F13Dark() = capture(360, "1.3", ThemeMode.DARK)
    @Test fun w411F10Light() = capture(411, "1.0", ThemeMode.LIGHT)
    @Test fun w411F10Dark() = capture(411, "1.0", ThemeMode.DARK)
    @Test fun w411F13Light() = capture(411, "1.3", ThemeMode.LIGHT)
    @Test fun w411F13Dark() = capture(411, "1.3", ThemeMode.DARK)
}
