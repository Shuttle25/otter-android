package app.ottermsg.feature.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ottermsg.core.data.backup.BackupState
import app.ottermsg.core.data.security.PinResult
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

/** M18 Task 5: Lock off, Backup off and Phrase needs-lock, light/dark x 360/411 dp x font 1.0/1.3. SHOT_SET=before records the before set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class IntroScreensScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(screen: String, mode: ThemeMode, width: Int, font: Float, name: String) {
        RuntimeEnvironment.setQualifiers("+w${width}dp-h640dp")
        RuntimeEnvironment.setFontScale(font)
        compose.setContent {
            OtterTheme(mode) {
                when (screen) {
                    "lock" -> androidx.compose.material3.Scaffold { p -> androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(p)) {
                        AppLockSetupContent(AppLockUi(), { _, _ -> }, {}, {}, { PinResult.Ok }, { _, _ -> }, {}) } }
                    "backup" -> BackupScreen(BackupState.Off, true, BackupViewModel.Form(), SnackbarHostState(), {}, {}, {}, {}, {}, {})
                    else -> androidx.compose.material3.Scaffold { p -> androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(p)) {
                        RecoveryPhraseContent(null, canAuthenticate = false, pinPad = false, check = { PinResult.Ok }, onPinOk = {}, onAuthenticate = {}) } }
                }
            }
        }
        val set = System.getenv("SHOT_SET") ?: "after"
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$set/${screen}_$name.png")
    }

    @Test fun lock_light_360_f10() = capture("lock", ThemeMode.LIGHT, 360, 1.0f, "light_360_f10")
    @Test fun lock_light_360_f13() = capture("lock", ThemeMode.LIGHT, 360, 1.3f, "light_360_f13")
    @Test fun lock_light_411_f10() = capture("lock", ThemeMode.LIGHT, 411, 1.0f, "light_411_f10")
    @Test fun lock_light_411_f13() = capture("lock", ThemeMode.LIGHT, 411, 1.3f, "light_411_f13")
    @Test fun lock_dark_360_f10() = capture("lock", ThemeMode.DARK, 360, 1.0f, "dark_360_f10")
    @Test fun lock_dark_360_f13() = capture("lock", ThemeMode.DARK, 360, 1.3f, "dark_360_f13")
    @Test fun lock_dark_411_f10() = capture("lock", ThemeMode.DARK, 411, 1.0f, "dark_411_f10")
    @Test fun lock_dark_411_f13() = capture("lock", ThemeMode.DARK, 411, 1.3f, "dark_411_f13")
    @Test fun backup_light_360_f10() = capture("backup", ThemeMode.LIGHT, 360, 1.0f, "light_360_f10")
    @Test fun backup_light_360_f13() = capture("backup", ThemeMode.LIGHT, 360, 1.3f, "light_360_f13")
    @Test fun backup_light_411_f10() = capture("backup", ThemeMode.LIGHT, 411, 1.0f, "light_411_f10")
    @Test fun backup_light_411_f13() = capture("backup", ThemeMode.LIGHT, 411, 1.3f, "light_411_f13")
    @Test fun backup_dark_360_f10() = capture("backup", ThemeMode.DARK, 360, 1.0f, "dark_360_f10")
    @Test fun backup_dark_360_f13() = capture("backup", ThemeMode.DARK, 360, 1.3f, "dark_360_f13")
    @Test fun backup_dark_411_f10() = capture("backup", ThemeMode.DARK, 411, 1.0f, "dark_411_f10")
    @Test fun backup_dark_411_f13() = capture("backup", ThemeMode.DARK, 411, 1.3f, "dark_411_f13")
    @Test fun phrase_light_360_f10() = capture("phrase", ThemeMode.LIGHT, 360, 1.0f, "light_360_f10")
    @Test fun phrase_light_360_f13() = capture("phrase", ThemeMode.LIGHT, 360, 1.3f, "light_360_f13")
    @Test fun phrase_light_411_f10() = capture("phrase", ThemeMode.LIGHT, 411, 1.0f, "light_411_f10")
    @Test fun phrase_light_411_f13() = capture("phrase", ThemeMode.LIGHT, 411, 1.3f, "light_411_f13")
    @Test fun phrase_dark_360_f10() = capture("phrase", ThemeMode.DARK, 360, 1.0f, "dark_360_f10")
    @Test fun phrase_dark_360_f13() = capture("phrase", ThemeMode.DARK, 360, 1.3f, "dark_360_f13")
    @Test fun phrase_dark_411_f10() = capture("phrase", ThemeMode.DARK, 411, 1.0f, "dark_411_f10")
    @Test fun phrase_dark_411_f13() = capture("phrase", ThemeMode.DARK, 411, 1.3f, "dark_411_f13")
}
