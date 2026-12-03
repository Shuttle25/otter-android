package app.ottermsg.core.ui.theme

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.components.OtterStatusBanner
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M18 F1: surfaces that used Material's baseline lilac (menu, dialog, bottom sheet, switch, banner), light and dark,
 * 360 dp, font 1.0. Popups render in their own window, so menu/dialog/sheet are drawn as the same container role
 * Material gives them (menu = surfaceContainer, dialog = surfaceContainerHigh, sheet = surfaceContainerLow).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class ThemeSurfacesScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Composable private fun Surfaces() {
        val cs = MaterialTheme.colorScheme
        Surface(color = cs.background) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.extraSmall, shadowElevation = 3.dp) {
                    Column { DropdownMenuItem(text = { Text("Copy") }, onClick = {}); DropdownMenuItem(text = { Text("Delete") }, onClick = {}) }
                }
                Surface(color = cs.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(top = 12.dp)) {
                    Column(Modifier.padding(24.dp)) {
                        Text("Delete chat?", style = MaterialTheme.typography.headlineSmall, color = cs.onSurface)
                        Text("This cannot be undone.", color = cs.onSurfaceVariant)
                        TextButton(onClick = {}) { Text("Delete") }
                    }
                }
                Surface(color = cs.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(top = 12.dp)) {
                    Column(Modifier.padding(24.dp)) { Text("Sheet content", color = cs.onSurface) }
                }
                Column(Modifier.padding(top = 12.dp)) { Switch(checked = false, onCheckedChange = {}); Switch(checked = true, onCheckedChange = {}) }
                OtterStatusBanner("Connecting…", Modifier.padding(top = 12.dp))
            }
        }
    }

    private fun shot(mode: ThemeMode, name: String) {
        compose.setContent { OtterTheme(mode) { Surfaces() } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun light() = shot(ThemeMode.LIGHT, "m18_theme_surfaces_light")
    @Test fun dark() = shot(ThemeMode.DARK, "m18_theme_surfaces_dark")
}
