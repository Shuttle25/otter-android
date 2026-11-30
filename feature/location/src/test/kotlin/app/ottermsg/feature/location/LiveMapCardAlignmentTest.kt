package app.ottermsg.feature.location

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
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
import kotlin.math.absoluteValue

private fun near(a: Dp, b: Dp, tol: Dp = 1.dp) = assertTrue("$a vs $b", (a - b).value.absoluteValue <= tol.value)

/** D160 item 25: «Открыть в картах» starts on the card's text line (no inner start padding of the TextButton). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class LiveMapCardAlignmentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun openInMapsLabelStartsOnTheNameLine() {
        val own = ShareUi(byteArrayOf(1), "", GeoPoint(55.7558, 37.6173), 12, own = true, staleSince = null)
        val other = ShareUi(byteArrayOf(2), "Анна", GeoPoint(55.7539, 37.6208), 20, own = false, staleSince = "14:05")
        compose.setContent {
            OtterTheme(ThemeMode.LIGHT) {
                CompositionLocalProvider(LocalMapRenderer provides { spec, m -> MapPlaceholder(spec, m) }) {
                    LiveMapScreen(listOf(own, other), onBack = {}, onStop = {}, onOpenInMaps = {},
                        focus = FocusUi("ended", GeoPoint(55.75, 37.62), 30))
                }
            }
        }
        val names = compose.onAllNodesWithTag("livemap_name", useUnmergedTree = true).fetchSemanticsNodes()
        val links = compose.onAllNodesWithTag("livemap_open", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(3, names.size) // the pin row and two shares
        assertEquals(names.size, links.size)
        val d = compose.density.density
        names.zip(links).forEach { (n, l) -> near((l.boundsInRoot.left / d).dp, (n.boundsInRoot.left / d).dp) }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_livemap_card.png")
    }
}
