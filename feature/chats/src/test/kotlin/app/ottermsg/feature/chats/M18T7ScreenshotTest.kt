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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** M18 Task 7: Invite and New chat, 360 dp, font 1.3. SHOT_SET=before records the before set. */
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

    @androidx.compose.runtime.Composable private fun invite() = InviteScreen(InviteUiState.Ready("https://example.org/i/abc"), onBack = {}, onRetry = {})
    @androidx.compose.runtime.Composable private fun newChat() = NewChatScreen(emptyList(), "", {}, onFind = {}, searching = false, failed = null, onPick = {}, onBack = {},
        onInvite = {}, onNewGroup = {})

    @Test fun invite_light() = capture(ThemeMode.LIGHT, "invite") { invite() }
    @Test fun invite_dark() = capture(ThemeMode.DARK, "invite") { invite() }
    @Test fun newchat_light() = capture(ThemeMode.LIGHT, "newchat") { newChat() }
    @Test fun newchat_dark() = capture(ThemeMode.DARK, "newchat") { newChat() }
}
