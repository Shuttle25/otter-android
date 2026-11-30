package app.ottermsg.core.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private fun near(a: Dp, b: Dp, tol: Dp) = assertTrue("$a vs $b", (a - b).value.absoluteValue <= tol.value)

/**
 * D160 items 11–12: avatar initials are sized in dp (the same at every font setting); the delivery status icons next
 * to text follow the text size (16 sp in dp).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
class AvatarScaleTest {
    @get:Rule val compose = createComposeRule()

    private val sizes = listOf(32.dp, 40.dp, 48.dp, 96.dp)
    private lateinit var own: Density

    @Composable private fun Avatars(tagPrefix: String) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            sizes.forEachIndexed { i, s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OtterAvatar("Анна Петрова", ByteArray(16) { i.toByte() }, size = s, modifier = Modifier.testTag("$tagPrefix$i"))
                    Spacer(Modifier.width(12.dp))
                    Text("Анна Петрова", style = MaterialTheme.typography.titleMedium)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                DeliveryStatusIcon(DeliveryStatus.DELIVERED, Modifier.testTag("${tagPrefix}tick"))
                Spacer(Modifier.width(4.dp))
                DeliveryStatusIcon(DeliveryStatus.READ, Modifier.testTag("${tagPrefix}read"))
                Spacer(Modifier.width(4.dp))
                Text("12:30", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    /** The screen at its own font scale on top; the same avatars forced to [otherScale] below. */
    private fun show(otherScale: Float) = compose.setContent {
        OtterTheme(ThemeMode.LIGHT) {
            val d = LocalDensity.current
            own = d
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Avatars("own")
                CompositionLocalProvider(LocalDensity provides Density(d.density, otherScale)) { Avatars("other") }
            }
        }
    }

    /** The initials of every avatar are the same height at both scales, and sized from the avatar (not the font). */
    private fun assertInitialsIgnoreFontScale() {
        val initials = compose.onAllNodesWithTag("avatar_initials", useUnmergedTree = true)
        assertEquals(sizes.size * 2, initials.fetchSemanticsNodes().size)
        sizes.indices.forEach { i ->
            val own = initials[i].getBoundsInRoot()
            val other = initials[sizes.size + i].getBoundsInRoot()
            near(own.bottom - own.top, other.bottom - other.top, 0.5.dp)
            // the line is about 1.2 × the font size (0.38 × the avatar), never taller than the circle
            val h = own.bottom - own.top
            assertTrue("initials $h in a ${sizes[i]} avatar", h < sizes[i] && h > sizes[i] * 0.38f)
        }
    }

    private fun assertTicksFollowText(fontScale: Float) {
        assertEquals(fontScale, own.fontScale, 0.01f)
        val expected = with(own) { 16.sp.toDp() }
        for (tag in listOf("owntick", "ownread")) {
            val b = compose.onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()
            near(b.right - b.left, expected, 0.5.dp)
            near(b.bottom - b.top, expected, 0.5.dp)
        }
    }

    @Test fun fontScale10() {
        show(otherScale = 1.3f)
        assertInitialsIgnoreFontScale()
        assertTicksFollowText(1f)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_avatars_fs10.png")
    }

    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi", fontScale = 1.3f)
    @Test fun fontScale13() {
        show(otherScale = 1f)
        assertInitialsIgnoreFontScale()
        assertTicksFollowText(1.3f)
        // the icons really grew: 16 sp at 1.3 is more than 16 dp
        val b = compose.onNodeWithTag("owntick", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("tick ${b.right - b.left}", b.right - b.left > 17.dp)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/m14_avatars_fs13.png")
    }
}
