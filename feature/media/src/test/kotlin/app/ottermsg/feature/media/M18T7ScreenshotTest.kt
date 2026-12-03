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

import app.ottermsg.core.data.media.SharedCounts
import app.ottermsg.core.ui.components.MediaPreview

/** M18 Task 7: Shared media and Contact profile, 360 dp, font 1.3. SHOT_SET=before records the before set. */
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

    private val peer = ByteArray(16) { 3 }
    private val ui = ContactProfileUi(loaded = true, name = "Анна Петрова", username = "anna", seed = peer, canCall = true,
        counts = SharedCounts(12, 3, 5, 2))
    private val previews = listOf(MediaPreview(1, null), MediaPreview(2, null), MediaPreview(3, null), MediaPreview(4, null, file = true))

    @androidx.compose.runtime.Composable private fun shared() = SharedMediaScreen("Анна Петрова", MediaTab.PHOTOS, emptyList(), emptyList(), "", emptyList(), emptyList(), onBack = {})
    @androidx.compose.runtime.Composable private fun profile() = ContactProfileScreen(ui, previews, onBack = {}, onCall = {}, onToggleMute = {}, onOpenMedia = {})

    @Test fun shared_light() = capture(ThemeMode.LIGHT, "sharedmedia") { shared() }
    @Test fun shared_dark() = capture(ThemeMode.DARK, "sharedmedia") { shared() }
    @Test fun profile_light() = capture(ThemeMode.LIGHT, "profile") { profile() }
    @Test fun profile_dark() = capture(ThemeMode.DARK, "profile") { profile() }
}
