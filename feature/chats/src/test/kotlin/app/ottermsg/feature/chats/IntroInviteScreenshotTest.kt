package app.ottermsg.feature.chats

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
import org.robolectric.RuntimeEnvironment

/** M18 Task 5: the Invite error state, light/dark x 360/411 dp x font 1.0/1.3. Set SHOT_SET=before to record the before set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class IntroInviteScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(mode: ThemeMode, width: Int, font: Float, name: String) {
        RuntimeEnvironment.setQualifiers("+w${width}dp-h640dp")
        RuntimeEnvironment.setFontScale(font)
        compose.setContent { OtterTheme(mode) { InviteScreen(InviteUiState.Error, onBack = {}, onRetry = {}) } }
        val set = System.getenv("SHOT_SET") ?: "after"
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$set/invite_error_${name}.png")
    }

    @Test fun light360() = capture(ThemeMode.LIGHT, 360, 1.0f, "light_360_f10")
    @Test fun light360Big() = capture(ThemeMode.LIGHT, 360, 1.3f, "light_360_f13")
    @Test fun light411() = capture(ThemeMode.LIGHT, 411, 1.0f, "light_411_f10")
    @Test fun light411Big() = capture(ThemeMode.LIGHT, 411, 1.3f, "light_411_f13")
    @Test fun dark360() = capture(ThemeMode.DARK, 360, 1.0f, "dark_360_f10")
    @Test fun dark360Big() = capture(ThemeMode.DARK, 360, 1.3f, "dark_360_f13")
    @Test fun dark411() = capture(ThemeMode.DARK, 411, 1.0f, "dark_411_f10")
    @Test fun dark411Big() = capture(ThemeMode.DARK, 411, 1.3f, "dark_411_f13")
}
