package app.ottermsg.feature.chats

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.unit.dp
import app.ottermsg.core.ui.theme.OtterTheme
import app.ottermsg.core.ui.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** D165 / D160: the outdated strip on 360 and 411 dp at font 1.0 and 1.3: text on the 16 dp gutter, button ending on it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
class OutdatedBannerScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun check(name: String, widthDp: Int, update: Boolean = true) {
        var clicked = 0
        compose.setContent {
            OtterTheme(ThemeMode.LIGHT) { Surface(color = MaterialTheme.colorScheme.background) { OutdatedBanner(if (update) ({ clicked++ }) else null) } }
        }
        val root = compose.onRoot().getBoundsInRoot()
        assertEquals(widthDp.toFloat(), root.width.value, 1f)
        assertEquals(16f, compose.onNodeWithTag(OUTDATED_TEXT_TAG, useUnmergedTree = true).getBoundsInRoot().left.value, 0.5f)
        if (update) {
            val b = compose.onNodeWithTag(OUTDATED_UPDATE_TAG, useUnmergedTree = true).getBoundsInRoot()
            assertEquals("button ends on the gutter", (root.right - 16.dp).value, b.right.value, 0.5f)
            assertTrue("button is a 48 dp target", b.height.value >= 48f - 0.5f)
            val t = compose.onNodeWithTag(OUTDATED_TEXT_TAG, useUnmergedTree = true).getBoundsInRoot()
            assertTrue("text and button do not overlap", t.right <= b.left)
        } else assertEquals(0, compose.onAllNodesWithTag(OUTDATED_UPDATE_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun w360Font10() = check("outdated_360_f10", 360)
    @Config(qualifiers = "ru-w360dp-h640dp-xxhdpi", fontScale = 1.3f)
    @Test fun w360Font13() = check("outdated_360_f13", 360)
    @Config(qualifiers = "ru-w411dp-h800dp-xxhdpi")
    @Test fun w411Font10() = check("outdated_411_f10", 411)
    @Config(qualifiers = "ru-w411dp-h800dp-xxhdpi", fontScale = 1.3f)
    @Test fun w411Font13() = check("outdated_411_f13", 411)
    @Config(qualifiers = "en-w360dp-h640dp-xxhdpi", fontScale = 1.3f)
    @Test fun withoutUpdateButton() = check("outdated_360_f13_no_button_en", 360, update = false)
}
